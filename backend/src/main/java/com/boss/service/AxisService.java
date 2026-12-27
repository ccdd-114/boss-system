package com.boss.service;

import com.boss.common.JsonUtil;
import com.boss.integration.SignClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 业务全轴：事件入库、跨系统业务归并（按显式业务键/合同号/项目号/报价申请号，不做模糊匹配）、四维筛选查询。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AxisService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Map<String, String> TYPE_LABELS = Map.ofEntries(
            Map.entry("NEW", "新建"),
            Map.entry("REPLACE", "替换（换膜）"),
            Map.entry("RETROFIT", "改造"),
            Map.entry("RENOVATION", "改造"),
            Map.entry("EPC", "EPC工程"),
            Map.entry("EQUIPMENT_SET", "设备成套"),
            Map.entry("MANUFACTURE", "制造"),
            Map.entry("ENGINEERING", "工程报价"),
            Map.entry("EQUIPMENT", "设备报价"),
            Map.entry("SMALL_EQUIPMENT", "小额设备")
    );

    private final JdbcTemplate jdbc;
    private final SignClient signClient;

    public int ingest(String system, JsonNode events) {
        if (events == null || !events.isArray()) {
            return 0;
        }
        int count = 0;
        for (JsonNode node : events) {
            Map<String, Object> e = JsonUtil.toMap(node);
            String eventId = JsonUtil.str(e, "eventId");
            if (eventId == null) {
                eventId = system + "-" + JsonUtil.str(e, "entityType") + "-" + JsonUtil.str(e, "entityId")
                        + "-" + JsonUtil.str(e, "eventType");
            }
            String lane = JsonUtil.str(e, "lane");
            if (lane == null) {
                lane = laneOf(system);
            }
            Map<String, Object> refs = refsOf(e.get("refs"));
            String refsJson = refs.isEmpty() ? "{}" : JsonUtil.toJson(refs);
            BigDecimal amount = decimal(e.get("amount"));
            Timestamp occurred = parseTs(JsonUtil.str(e, "occurredAt"));
            String customerName = JsonUtil.str(e, "customerName");
            String customerKey = JsonUtil.str(e, "customerKey");
            if (customerKey == null) {
                customerKey = customerName;
            }
            String ownerDept = JsonUtil.str(e, "ownerDept");
            if (ownerDept == null) {
                ownerDept = laneOf(system);
            }
            String bizType = JsonUtil.str(e, "bizType");
            jdbc.update("INSERT INTO boss_axis_event (source_system, event_id, biz_key, biz_name, customer_name, customer_key, "
                            + "owner_name, owner_dept, biz_type, amount, lane, entity_type, entity_id, entity_no, entity_name, event_type, phase, "
                            + "occurred_at, actor, title, summary, status_before, status_after, severity, refs_json, source_url) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) "
                            + "ON DUPLICATE KEY UPDATE biz_key=COALESCE(VALUES(biz_key),biz_key), "
                            + "biz_name=COALESCE(VALUES(biz_name),biz_name), customer_name=COALESCE(VALUES(customer_name),customer_name), "
                            + "customer_key=COALESCE(VALUES(customer_key),customer_key), "
                            + "owner_name=COALESCE(VALUES(owner_name),owner_name), owner_dept=COALESCE(VALUES(owner_dept),owner_dept), "
                            + "biz_type=COALESCE(VALUES(biz_type),biz_type), amount=COALESCE(VALUES(amount),amount), "
                            + "lane=VALUES(lane), entity_no=VALUES(entity_no), entity_name=VALUES(entity_name), "
                            + "event_type=VALUES(event_type), phase=VALUES(phase), occurred_at=VALUES(occurred_at), "
                            + "actor=VALUES(actor), title=VALUES(title), summary=VALUES(summary), "
                            + "status_before=VALUES(status_before), status_after=VALUES(status_after), "
                            + "severity=VALUES(severity), refs_json=VALUES(refs_json), source_url=VALUES(source_url), "
                            + "synced_at=NOW()",
                    system, eventId, JsonUtil.str(e, "bizKey"), JsonUtil.str(e, "bizName"),
                    customerName, customerKey, JsonUtil.str(e, "ownerName"), ownerDept, bizType, amount, lane,
                    JsonUtil.str(e, "entityType"), JsonUtil.str(e, "entityId"), JsonUtil.str(e, "entityNo"),
                    JsonUtil.str(e, "entityName"), JsonUtil.str(e, "eventType"), JsonUtil.str(e, "phase"),
                    occurred, JsonUtil.str(e, "actor"), JsonUtil.str(e, "title"), JsonUtil.str(e, "summary"),
                    JsonUtil.str(e, "statusBefore"), JsonUtil.str(e, "statusAfter"), JsonUtil.str(e, "severity"),
                    refsJson, JsonUtil.str(e, "sourceUrl"));
            count++;
        }
        return count;
    }

    /**
     * 跨系统业务归并：把同一业务/项目下 CRM 商机号、CRM 合同号、EPC 项目号、TECH 关联号、
     * CRM 报价申请号（QA）与 EPC 报价单（sourceTicketNo）合并到同一个业务键，并补齐
     * 客户、业务名称、业务类型、负责人部门。归并后不再存在未关联事件。
     */
    public int relink() {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, source_system, event_id, biz_key, biz_name, customer_name, owner_name, owner_dept, "
                        + "biz_type, event_type, refs_json, title FROM boss_axis_event");
        if (rows.isEmpty()) {
            return 0;
        }
        UnionFind uf = new UnionFind();
        Map<String, Integer> aliasPriority = new HashMap<>();
        List<Set<String>> rowAliases = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Map<String, Object> refs = parseRefs(row.get("refs_json"));
            Set<String> aliases = new LinkedHashSet<>();
            addAlias(aliases, aliasPriority, cleanBizKey(str(row.get("biz_key"))), 5);
            addRefAliases(aliases, aliasPriority, refs.get("opportunityNo"), 1);
            addRefAliases(aliases, aliasPriority, refs.get("sourceBizNo"), 1);
            addRefAliases(aliases, aliasPriority, refs.get("contractNo"), 2);
            addRefAliases(aliases, aliasPriority, refs.get("contractNos"), 2);
            addRefAliases(aliases, aliasPriority, refs.get("projectNo"), 3);
            addRefAliases(aliases, aliasPriority, refs.get("applicationNo"), 4);
            addRefAliases(aliases, aliasPriority, refs.get("sourceTicketNo"), 4);
            List<String> list = new ArrayList<>(aliases);
            for (String a : list) {
                uf.find(a);
                uf.union(list.get(0), a);
            }
            rowAliases.add(aliases);
        }

        // 每个归并组选出优先级最高的业务键（商机号 > 合同号 > 项目号 > 报价申请号 > 其他）
        Map<String, String> canonicalByRoot = new HashMap<>();
        Map<String, String> rootAlias = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : aliasPriority.entrySet()) {
            String root = uf.find(e.getKey());
            String current = rootAlias.get(root);
            if (current == null) {
                rootAlias.put(root, e.getKey());
                continue;
            }
            int cp = aliasPriority.getOrDefault(current, 9);
            if (e.getValue() < cp || (e.getValue() == cp && e.getKey().compareTo(current) < 0)) {
                rootAlias.put(root, e.getKey());
            }
        }
        for (Map.Entry<String, String> e : rootAlias.entrySet()) {
            canonicalByRoot.put(e.getKey(), e.getValue());
        }

        // 每个归并组聚合业务名称、客户、业务类型（商机类型优先）
        Map<String, String> compBizName = new HashMap<>();
        Map<String, String> compCustomer = new HashMap<>();
        Map<String, String> compType = new HashMap<>();
        Map<String, Integer> compTypePriority = new HashMap<>();
        Map<String, Integer> compNamePriority = new HashMap<>();
        List<String> rowRoot = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            Set<String> aliases = rowAliases.get(i);
            String root;
            if (!aliases.isEmpty()) {
                root = uf.find(aliases.iterator().next());
            } else {
                root = "row:" + row.get("id");
                canonicalByRoot.put(root, fallbackKey(row));
            }
            rowRoot.add(root);
            String bizName = str(row.get("biz_name"));
            String customer = str(row.get("customer_name"));
            String type = str(row.get("biz_type"));
            String eventType = str(row.get("event_type"));
            int namePrio = namePriority(eventType, str(row.get("source_system")));
            if (bizName != null && namePrio < compNamePriority.getOrDefault(root, 99)) {
                compBizName.put(root, bizName);
                compNamePriority.put(root, namePrio);
            }
            if (customer != null) {
                compCustomer.putIfAbsent(root, customer);
            }
            int typePrio = typePriority(eventType, str(row.get("source_system")));
            if (type != null && typePrio < compTypePriority.getOrDefault(root, 99)) {
                compType.put(root, type);
                compTypePriority.put(root, typePrio);
            }
        }

        List<Object[]> updates = new ArrayList<>();
        int changed = 0;
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            String root = rowRoot.get(i);
            String canonical = canonicalByRoot.get(root);
            String newBizName = str(row.get("biz_name"));
            if (newBizName == null) {
                newBizName = compBizName.get(root);
            }
            String newCustomer = str(row.get("customer_name"));
            if (newCustomer == null) {
                newCustomer = compCustomer.get(root);
            }
            String newType = compType.get(root);
            if (newType == null) {
                newType = str(row.get("biz_type"));
            }
            String newDept = str(row.get("owner_dept"));
            if (newDept == null) {
                newDept = laneOf(str(row.get("source_system")));
            }
            boolean diff = !Objects.equals(canonical, str(row.get("biz_key")))
                    || !Objects.equals(newBizName, str(row.get("biz_name")))
                    || !Objects.equals(newCustomer, str(row.get("customer_name")))
                    || !Objects.equals(newCustomer, str(row.get("customer_name")))
                    || !Objects.equals(newType, str(row.get("biz_type")))
                    || !Objects.equals(newDept, str(row.get("owner_dept")));
            if (diff) {
                changed++;
            }
            updates.add(new Object[]{canonical, newBizName, newCustomer, newCustomer, newType, newDept, row.get("id")});
        }
        if (!updates.isEmpty()) {
            jdbc.batchUpdate("UPDATE boss_axis_event SET biz_key=?, biz_name=?, customer_name=?, customer_key=?, "
                    + "biz_type=?, owner_dept=? WHERE id=?", updates);
        }
        if (changed > 0) {
            log.info("[boss-axis] 重新关联完成，更新 {} 条事件", changed);
        }
        return changed;
    }

    public Map<String, Object> page(String lane, String bizKey, String system, String keyword,
                                    String since, int page, int size) {
        return page(lane, bizKey, system, keyword, since, null, null, null, null, page, size);
    }

    public Map<String, Object> page(String lane, String bizKey, String system, String keyword, String since,
                                    String customer, String bizType, String ownerDept, String ownerName,
                                    int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (lane != null && !lane.isBlank()) {
            where.append(" AND lane = ?");
            args.add(lane);
        }
        appendBusinessFilters(where, args, customer, bizKey, bizType, ownerDept, ownerName);
        if (system != null && !system.isBlank()) {
            where.append(" AND source_system = ?");
            args.add(system);
        }
        if (since != null && !since.isBlank()) {
            Timestamp ts = parseTs(since);
            if (ts != null) {
                where.append(" AND occurred_at >= ?");
                args.add(ts);
            }
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (title LIKE ? OR summary LIKE ? OR biz_name LIKE ? OR customer_name LIKE ? OR entity_no LIKE ? OR biz_key LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            for (int i = 0; i < 6; i++) {
                args.add(like);
            }
        }
        String whereSql = where.toString();
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM boss_axis_event" + whereSql, Integer.class, args.toArray());
        int p = Math.max(0, page);
        int s = Math.min(200, Math.max(1, size));
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add(p * s);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_axis_event" + whereSql + " ORDER BY occurred_at DESC, id DESC LIMIT ? OFFSET ?",
                pageArgs.toArray());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", rows.stream().map(this::toView).toList());
        result.put("total", total == null ? 0 : total);
        result.put("page", p);
        result.put("size", s);
        return result;
    }

    /**
     * 有序总轴：某条业务（bizKey）下的全部节点，按发生时间升序排列。
     * 每个节点带来源系统、实体类型/单号、refs、sourceUrl，供前端「点节点看详情」。
     */
    public Map<String, Object> business(String bizKey) {
        if (bizKey == null || bizKey.isBlank()) {
            return Map.of("bizKey", "", "events", List.of(), "total", 0);
        }
        String key = bizKey.trim();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_axis_event WHERE biz_key = ? ORDER BY occurred_at ASC, id ASC", key);
        List<Map<String, Object>> events = rows.stream().map(this::toView).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bizKey", key);
        out.put("events", events);
        out.put("total", events.size());
        if (!rows.isEmpty()) {
            Map<String, Object> first = rows.get(0);
            out.put("bizName", first.get("biz_name"));
            out.put("customerName", first.get("customer_name"));
            out.put("ownerName", first.get("owner_name"));
            out.put("amount", first.get("amount"));
            String type = str(first.get("biz_type"));
            out.put("bizType", type);
            out.put("bizTypeLabel", type == null ? null : bizTypeLabel(type));
        }
        return out;
    }

    /** 节点详情：按事件主键取完整字段（含 refs / sourceUrl / 实体信息）。 */
    public Map<String, Object> node(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_axis_event WHERE id = ?", id);
        if (rows.isEmpty()) {
            return Map.of();
        }
        return toView(rows.get(0));
    }

    /**
     * 项目阶段轴（调度系统用）：把 CRM 销售阶段轴 + EPC 项目阶段轴合成一条整轴。
     * 节点名完全沿用两个系统的阶段名；只显示「已到达」的节点（由各适配器截断）。
     * EPC 项目带 source_biz_no（= CRM 商机号）时并入该商机所在行：销售前段 → EPC 六阶段 → 销售后段。
     */
    public Map<String, Object> stageBoard(String keyword) {
        String kw = keyword == null ? null : keyword.trim().toLowerCase();
        List<Map<String, Object>> items = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();

        List<Map<String, Object>> crmRows = new ArrayList<>();
        try {
            JsonNode crm = signClient.get("CRM", "/boss/stage-axis");
            for (JsonNode n : crm.path("items")) {
                Map<String, Object> it = JsonUtil.toMap(n);
                List<Map<String, Object>> stages = new ArrayList<>();
                for (JsonNode sn : n.path("stages")) {
                    Map<String, Object> st = JsonUtil.toMap(sn);
                    st.put("system", "CRM");
                    stages.add(st);
                }
                // 情况3：只有销售、售后找了工程部（CRM m04_after_sales 有工程支援）→ 追加「售后维修」节点（EPC 系统）
                if (n.has("afterSale") && n.get("afterSale").isObject()) {
                    Map<String, Object> st = JsonUtil.toMap(n.get("afterSale"));
                    st.put("key", "AFTER_SALE");
                    st.put("system", "EPC");
                    st.put("afterSale", true);
                    stages.add(st);
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("key", it.get("opportunityNo"));
                row.put("kind", "SALES");
                row.put("system", "CRM");
                row.put("bizName", it.get("name"));
                row.put("customerName", it.get("customerName"));
                row.put("ownerName", it.get("ownerName"));
                row.put("currentStageLabel", it.get("stageLabel"));
                row.put("stages", stages);
                row.put("sourceBizNo", null);
                row.put("hasCrmAfterSale", n.has("afterSale") && n.get("afterSale").isObject());
                // CRM 移交工程链接（m04_epc_project_link）：EPC 项目 source_biz_no 丢失时用 epcProjectNo 回退匹配
                if (n.has("epcLink") && n.get("epcLink").isObject()) {
                    String linkProjectNo = n.get("epcLink").path("epcProjectNo").asText(null);
                    if (linkProjectNo != null && !linkProjectNo.isBlank()) {
                        row.put("epcLinkProjectNo", linkProjectNo);
                    }
                }
                crmRows.add(row);
            }
        } catch (Exception e) {
            errors.add(Map.of("system", "CRM", "message", shortMsg(e)));
        }

        List<Map<String, Object>> epcRows = new ArrayList<>();
        try {
            JsonNode epc = signClient.get("EPC", "/boss/stage-axis");
            for (JsonNode n : epc.path("items")) {
                Map<String, Object> it = JsonUtil.toMap(n);
                List<Map<String, Object>> stages = new ArrayList<>();
                for (JsonNode sn : n.path("stages")) {
                    Map<String, Object> st = JsonUtil.toMap(sn);
                    st.put("system", "EPC");
                    stages.add(st);
                }
                if (n.has("afterSale") && n.get("afterSale").isObject()) {
                    Map<String, Object> st = JsonUtil.toMap(n.get("afterSale"));
                    st.put("system", "EPC");
                    st.put("afterSale", true);
                    stages.add(st);
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("key", it.get("projectNo"));
                row.put("kind", "EPC");
                row.put("system", "EPC");
                row.put("bizName", it.get("projectName"));
                row.put("customerName", it.get("customerName"));
                row.put("ownerName", null);
                row.put("currentStageLabel", it.get("currentStageLabel"));
                row.put("stages", stages);
                row.put("sourceBizNo", it.get("sourceBizNo"));
                row.put("projectSource", it.get("projectSource"));
                epcRows.add(row);
            }
        } catch (Exception e) {
            errors.add(Map.of("system", "EPC", "message", shortMsg(e)));
        }

        // 合并：EPC 项目若带 source_biz_no(商机号) 且匹配到 CRM 商机 → 并入该商机一行
        Map<String, Map<String, Object>> crmByKey = new LinkedHashMap<>();
        for (Map<String, Object> r : crmRows) {
            crmByKey.put(String.valueOf(r.get("key")), r);
        }
        // 回退匹配表：CRM 行 epcLinkProjectNo -> CRM 行
        Map<String, Map<String, Object>> crmByEpcProjectNo = new LinkedHashMap<>();
        for (Map<String, Object> r : crmRows) {
            Object pn = r.get("epcLinkProjectNo");
            if (pn != null && !String.valueOf(pn).isBlank()) {
                crmByEpcProjectNo.put(String.valueOf(pn), r);
            }
        }
        List<Map<String, Object>> merged = new ArrayList<>(crmRows);
        for (Map<String, Object> e : epcRows) {
            String src = e.get("sourceBizNo") == null ? null : String.valueOf(e.get("sourceBizNo"));
            Map<String, Object> target = src == null ? null : crmByKey.get(src);
            // 回退：EPC 项目 source_biz_no 被编辑覆盖成 null 时，按 CRM 移交链接的 epc_project_no 匹配
            if (target == null) {
                String epcKey = e.get("key") == null ? null : String.valueOf(e.get("key"));
                target = epcKey == null ? null : crmByEpcProjectNo.get(epcKey);
            }
            if (target == null) {
                merged.add(e);
                continue;
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> crmStages = (List<Map<String, Object>>) target.get("stages");
            List<Map<String, Object>> epcStages = new ArrayList<>();
            for (Map<String, Object> st : toStageList(e.get("stages"))) {
                epcStages.add(st);
            }
            // 销售前段：到「赢单签约」为止；EPC 六阶段；销售后段：履约交付/回款完结/售后服务
            List<Map<String, Object>> combined = new ArrayList<>();
            String splitCode = "5";
            List<Map<String, Object>> pre = new ArrayList<>();
            List<Map<String, Object>> post = new ArrayList<>();
            boolean seenSplit = false;
            for (Map<String, Object> st : crmStages) {
                if (!seenSplit) {
                    pre.add(st);
                    if (splitCode.equals(String.valueOf(st.get("key")))) {
                        seenSplit = true;
                    }
                } else {
                    post.add(st);
                }
            }
            // 合并时去掉 CRM 侧追加的「售后维修」节点（EPC 行自带 afterSale，避免重复）
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> crmNoAfter = new ArrayList<>();
            for (Map<String, Object> st : (List<Map<String, Object>>) target.get("stages")) {
                if (Boolean.TRUE.equals(st.get("afterSale"))) {
                    continue;
                }
                crmNoAfter.add(st);
            }
            crmStages = crmNoAfter;
            pre.clear();
            post.clear();
            seenSplit = false;
            for (Map<String, Object> st : crmStages) {
                if (!seenSplit) {
                    pre.add(st);
                    if (splitCode.equals(String.valueOf(st.get("key")))) {
                        seenSplit = true;
                    }
                } else {
                    post.add(st);
                }
            }
            combined.addAll(pre);
            combined.addAll(epcStages);
            combined.addAll(post);
            target.put("stages", combined);
            target.put("kind", "MIXED");
            target.put("epcKey", e.get("key"));
            target.put("epcName", e.get("bizName"));
            target.put("epcCurrentStageLabel", e.get("currentStageLabel"));
        }

        // keyword 过滤（bizName / key / customerName）
        List<Map<String, Object>> filtered = new ArrayList<>();
        for (Map<String, Object> row : merged) {
            if (kw == null || kw.isEmpty() || matchesKeyword(row, kw)) {
                filtered.add(row);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", filtered);
        out.put("total", filtered.size());
        out.put("errors", errors);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> toStageList(Object o) {
        if (o instanceof List<?> l) {
            return (List<Map<String, Object>>) l;
        }
        return new ArrayList<>();
    }

    private static boolean matchesKeyword(Map<String, Object> row, String kw) {
        // 支持多词（按空白拆）：每个词都要能在任一字段命中（如 "EPC-20261222-0002 河北化工项目"）
        String[] tokens = kw.trim().toLowerCase().split("\\s+");
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            boolean hit = false;
            for (String field : new String[]{"bizName", "key", "customerName", "epcKey", "epcName"}) {
                Object v = row.get(field);
                if (v != null && String.valueOf(v).toLowerCase().contains(token)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                return false;
            }
        }
        return tokens.length > 0;
    }

    private static String shortMsg(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return m.length() > 120 ? m.substring(0, 120) : m;
    }

    /**
     * 阶段记录/待办指南（boss 弹窗用）：按 system 转发到对应系统的 stage-record 适配器。
     * CRM: /boss/stage-record?opportunityNo=&stage=；EPC: /boss/stage-record?projectNo=&stageCode=
     */
    public Map<String, Object> stageRecord(String bizKey, String stage, String stageCode, String system) {
        String sys = system == null ? "" : system.trim().toUpperCase(java.util.Locale.ROOT);
        Map<String, String> q = new LinkedHashMap<>();
        String path = "/boss/stage-record";
        if ("EPC".equals(sys)) {
            q.put("projectNo", bizKey);
            q.put("stageCode", stageCode);
        } else {
            q.put("opportunityNo", bizKey);
            // CRM 阶段是数字字符串（0/2/10…），报价节点是 QUOTE_xxx 字符串，统一按字符串透传
            q.put("stage", stage != null && stage.isBlank() ? null : stage);
            if (stageCode != null && stageCode.toUpperCase(java.util.Locale.ROOT).startsWith("QUOTE_")
                    && (stage == null || stage.isBlank())) {
                q.put("stage", stageCode);
            }
        }
        return JsonUtil.toMap(signClient.get(sys, path, q));
    }

    public List<Map<String, Object>> recent(int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_axis_event ORDER BY occurred_at DESC, id DESC LIMIT ?", Math.min(100, Math.max(1, limit)));
        return rows.stream().map(this::toView).toList();
    }

    public Map<String, Object> chains(String keyword, int limit) {
        return chains(keyword, null, null, null, null, null, limit);
    }

    public Map<String, Object> chains(String keyword, String customer, String bizKey, String bizType,
                                      String ownerDept, String ownerName, int limit) {
        int lim = Math.min(200, Math.max(1, limit));
        StringBuilder sql = new StringBuilder(
                "SELECT biz_key, MAX(biz_name) biz_name, MAX(customer_name) customer_name, "
                        + "MAX(owner_name) owner_name, MAX(amount) amount, MAX(biz_type) biz_type, COUNT(*) event_count, "
                        + "MAX(occurred_at) last_at, MIN(occurred_at) first_at, "
                        + "COUNT(DISTINCT source_system) system_count, "
                        + "GROUP_CONCAT(DISTINCT lane ORDER BY FIELD(lane,'SALES','TECH','EPC') SEPARATOR ',') lanes "
                        + "FROM boss_axis_event WHERE biz_key IS NOT NULL ");
        List<Object> args = new ArrayList<>();
        appendBusinessFilters(sql, args, customer, bizKey, bizType, ownerDept, ownerName);
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (biz_key LIKE ? OR biz_name LIKE ? OR customer_name LIKE ?) ");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" GROUP BY biz_key ORDER BY last_at DESC LIMIT ?");
        args.add(lim);
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = new LinkedHashMap<>();
            String key = str(row.get("biz_key"));
            view.put("bizKey", key);
            view.put("bizName", row.get("biz_name"));
            view.put("customerName", row.get("customer_name"));
            view.put("ownerName", row.get("owner_name"));
            view.put("amount", row.get("amount"));
            String type = str(row.get("biz_type"));
            view.put("bizType", type);
            view.put("bizTypeLabel", type == null ? null : bizTypeLabel(type));
            view.put("eventCount", JsonUtil.intVal(row.get("event_count"), 0));
            view.put("systemCount", JsonUtil.intVal(row.get("system_count"), 0));
            String lanes = str(row.get("lanes"));
            view.put("lanes", lanes == null ? List.of() : List.of(lanes.split(",")));
            view.put("firstAt", fmt(row.get("first_at")));
            view.put("lastAt", fmt(row.get("last_at")));
            List<Map<String, Object>> evs = jdbc.queryForList(
                    "SELECT * FROM boss_axis_event WHERE biz_key = ? ORDER BY occurred_at DESC, id DESC LIMIT 6", key);
            view.put("recentEvents", evs.stream().map(this::toView).toList());
            items.add(view);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", items.size());
        return out;
    }

    public Map<String, Object> unlinked(String system, int limit) {
        int lim = Math.min(100, Math.max(1, limit));
        List<Map<String, Object>> rows;
        if (system != null && !system.isBlank()) {
            rows = jdbc.queryForList(
                    "SELECT * FROM boss_axis_event WHERE biz_key IS NULL AND source_system = ? "
                            + "ORDER BY occurred_at DESC, id DESC LIMIT ?", system, lim);
        } else {
            rows = jdbc.queryForList(
                    "SELECT * FROM boss_axis_event WHERE biz_key IS NULL ORDER BY occurred_at DESC, id DESC LIMIT ?", lim);
        }
        return Map.of("items", rows.stream().map(this::toView).toList());
    }

    public Map<String, Object> subjects(String keyword, int limit) {
        int lim = Math.min(300, Math.max(1, limit));
        StringBuilder sql = new StringBuilder(
                "SELECT biz_key, MAX(biz_name) biz_name, MAX(customer_name) customer_name, "
                        + "MAX(owner_name) owner_name, MAX(amount) amount, MAX(biz_type) biz_type, "
                        + "COUNT(*) event_count, MAX(occurred_at) last_at "
                        + "FROM boss_axis_event WHERE biz_key IS NOT NULL ");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (biz_key LIKE ? OR biz_name LIKE ? OR customer_name LIKE ?) ");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        sql.append(" GROUP BY biz_key ORDER BY last_at DESC LIMIT ?");
        args.add(lim);
        return Map.of("items", jdbc.queryForList(sql.toString(), args.toArray()));
    }

    /** 业务时间轴筛选下拉选项：全部来自系统真实数据。 */
    public Map<String, Object> options() {
        List<Map<String, Object>> customers = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT customer_name, COUNT(DISTINCT biz_key) biz_count FROM boss_axis_event "
                        + "WHERE biz_key IS NOT NULL AND customer_name IS NOT NULL AND customer_name <> '' "
                        + "GROUP BY customer_name ORDER BY customer_name")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("value", r.get("customer_name"));
            item.put("label", r.get("customer_name"));
            item.put("count", JsonUtil.intVal(r.get("biz_count"), 0));
            customers.add(item);
        }

        List<Map<String, Object>> businesses = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT biz_key, MAX(biz_name) biz_name, MAX(customer_name) customer_name, MAX(biz_type) biz_type, "
                        + "COUNT(*) event_count, MAX(occurred_at) last_at FROM boss_axis_event "
                        + "WHERE biz_key IS NOT NULL GROUP BY biz_key ORDER BY last_at DESC LIMIT 1000")) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("value", r.get("biz_key"));
            item.put("label", r.get("biz_name") == null ? r.get("biz_key") : r.get("biz_name"));
            item.put("bizKey", r.get("biz_key"));
            item.put("bizName", r.get("biz_name"));
            item.put("customerName", r.get("customer_name"));
            String type = str(r.get("biz_type"));
            item.put("bizType", type);
            item.put("bizTypeLabel", type == null ? null : bizTypeLabel(type));
            item.put("eventCount", JsonUtil.intVal(r.get("event_count"), 0));
            businesses.add(item);
        }

        Map<String, List<Map<String, Object>>> ownerByDept = new LinkedHashMap<>();
        ownerByDept.put("SALES", new ArrayList<>());
        ownerByDept.put("TECH", new ArrayList<>());
        ownerByDept.put("EPC", new ArrayList<>());
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT owner_dept, owner_name, COUNT(DISTINCT biz_key) biz_count FROM boss_axis_event "
                        + "WHERE biz_key IS NOT NULL AND owner_name IS NOT NULL AND owner_name <> '' "
                        + "GROUP BY owner_dept, owner_name ORDER BY owner_name")) {
            String dept = str(r.get("owner_dept"));
            if (dept == null) {
                dept = "OTHER";
            }
            String name = str(r.get("owner_name"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("value", dept + "|" + name);
            item.put("label", name);
            item.put("name", name);
            item.put("dept", dept);
            item.put("count", JsonUtil.intVal(r.get("biz_count"), 0));
            ownerByDept.computeIfAbsent(dept, k -> new ArrayList<>()).add(item);
        }
        List<Map<String, Object>> ownerGroups = new ArrayList<>();
        for (String dept : List.of("SALES", "TECH", "EPC")) {
            List<Map<String, Object>> opts = ownerByDept.getOrDefault(dept, List.of());
            if (opts.isEmpty()) {
                continue;
            }
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("dept", dept);
            g.put("label", deptLabel(dept));
            g.put("options", opts);
            ownerGroups.add(g);
        }

        List<Map<String, Object>> bizTypes = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT biz_type, COUNT(DISTINCT biz_key) biz_count FROM boss_axis_event "
                        + "WHERE biz_key IS NOT NULL AND biz_type IS NOT NULL AND biz_type <> '' "
                        + "GROUP BY biz_type ORDER BY biz_count DESC, biz_type")) {
            String type = str(r.get("biz_type"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("value", type);
            item.put("label", bizTypeLabel(type));
            item.put("count", JsonUtil.intVal(r.get("biz_count"), 0));
            bizTypes.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("customers", customers);
        out.put("businesses", businesses);
        out.put("ownerGroups", ownerGroups);
        out.put("bizTypes", bizTypes);
        return out;
    }

    public Map<String, Object> summary() {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM boss_axis_event", Integer.class);
        Integer linked = jdbc.queryForObject("SELECT COUNT(*) FROM boss_axis_event WHERE biz_key IS NOT NULL", Integer.class);
        Integer subjects = jdbc.queryForObject("SELECT COUNT(DISTINCT biz_key) FROM boss_axis_event WHERE biz_key IS NOT NULL", Integer.class);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total == null ? 0 : total);
        result.put("linked", linked == null ? 0 : linked);
        result.put("unlinked", (total == null ? 0 : total) - (linked == null ? 0 : linked));
        result.put("subjects", subjects == null ? 0 : subjects);
        return result;
    }

    private void appendBusinessFilters(StringBuilder where, List<Object> args, String customer, String bizKey,
                                       String bizType, String ownerDept, String ownerName) {
        if (customer != null && !customer.isBlank()) {
            where.append(" AND biz_key IN (SELECT biz_key FROM boss_axis_event WHERE biz_key IS NOT NULL AND customer_name = ?)");
            args.add(customer.trim());
        }
        if (bizKey != null && !bizKey.isBlank()) {
            where.append(" AND biz_key = ?");
            args.add(bizKey.trim());
        }
        if (bizType != null && !bizType.isBlank()) {
            where.append(" AND biz_key IN (SELECT biz_key FROM boss_axis_event WHERE biz_key IS NOT NULL AND biz_type = ?)");
            args.add(bizType.trim());
        }
        if (ownerName != null && !ownerName.isBlank()) {
            where.append(" AND biz_key IN (SELECT biz_key FROM boss_axis_event WHERE biz_key IS NOT NULL AND owner_name = ?");
            args.add(ownerName.trim());
            if (ownerDept != null && !ownerDept.isBlank()) {
                where.append(" AND owner_dept = ?");
                args.add(ownerDept.trim().toUpperCase());
            }
            where.append(")");
        }
    }

    private Map<String, Object> toView(Map<String, Object> row) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", row.get("id"));
        v.put("sourceSystem", row.get("source_system"));
        v.put("eventId", row.get("event_id"));
        v.put("bizKey", row.get("biz_key"));
        v.put("bizName", row.get("biz_name"));
        v.put("customerName", row.get("customer_name"));
        v.put("ownerName", row.get("owner_name"));
        String dept = str(row.get("owner_dept"));
        v.put("ownerDept", dept);
        v.put("ownerDeptLabel", dept == null ? null : deptLabel(dept));
        String type = str(row.get("biz_type"));
        v.put("bizType", type);
        v.put("bizTypeLabel", type == null ? null : bizTypeLabel(type));
        v.put("amount", row.get("amount"));
        v.put("lane", row.get("lane"));
        v.put("entityType", row.get("entity_type"));
        v.put("entityId", row.get("entity_id"));
        v.put("entityNo", row.get("entity_no"));
        v.put("entityName", row.get("entity_name"));
        v.put("eventType", row.get("event_type"));
        v.put("phase", row.get("phase"));
        v.put("occurredAt", fmt(row.get("occurred_at")));
        v.put("actor", row.get("actor"));
        v.put("title", row.get("title"));
        v.put("summary", row.get("summary"));
        v.put("statusBefore", row.get("status_before"));
        v.put("statusAfter", row.get("status_after"));
        v.put("severity", row.get("severity"));
        v.put("refs", parseRefs(row.get("refs_json")));
        v.put("sourceUrl", row.get("source_url"));
        v.put("linked", row.get("biz_key") != null);
        return v;
    }

    public static String bizTypeLabel(String type) {
        if (type == null) {
            return null;
        }
        return TYPE_LABELS.getOrDefault(type, type);
    }

    private static String deptLabel(String dept) {
        return switch (dept == null ? "" : dept.toUpperCase()) {
            case "SALES" -> "销售部";
            case "TECH" -> "技术部";
            case "EPC" -> "工程部";
            default -> dept;
        };
    }

    private static String laneOf(String system) {
        return switch (system == null ? "" : system.toUpperCase()) {
            case "CRM" -> "SALES";
            case "TECH" -> "TECH";
            case "EPC" -> "EPC";
            default -> "OTHER";
        };
    }

    private static String cleanBizKey(String key) {
        if (key == null) {
            return null;
        }
        String s = key.trim();
        if (s.startsWith("EPC:")) {
            s = s.substring(4).trim();
        }
        return s.isEmpty() ? null : s;
    }

    private static void addAlias(Set<String> aliases, Map<String, Integer> priority, String alias, int prio) {
        if (alias == null || alias.isBlank()) {
            return;
        }
        aliases.add(alias);
        priority.merge(alias, prio, Math::min);
    }

    private static void addRefAliases(Set<String> aliases, Map<String, Integer> priority, Object value, int prio) {
        if (value == null) {
            return;
        }
        if (value instanceof Iterable<?> it) {
            for (Object item : it) {
                addRefAliases(aliases, priority, item, prio);
            }
            return;
        }
        String s = String.valueOf(value).trim();
        if (!s.isEmpty()) {
            addAlias(aliases, priority, s, prio);
        }
    }

    private static int namePriority(String eventType, String system) {
        if ("opportunity.stage".equals(eventType)) {
            return 0;
        }
        if ("PROJECT".equals(eventType)) {
            return 1;
        }
        if ("CRM".equalsIgnoreCase(system)) {
            return 2;
        }
        return 5;
    }

    private static int typePriority(String eventType, String system) {
        if ("opportunity.stage".equals(eventType)) {
            return 0;
        }
        if ("PROJECT".equals(eventType)) {
            return 1;
        }
        if ("QUOTE_APPLICATION".equals(eventType) || "sales.quote.application".equals(eventType)) {
            return 2;
        }
        if ("QUOTATION".equals(eventType)) {
            return 3;
        }
        return 5;
    }

    private static String fallbackKey(Map<String, Object> row) {
        String source = str(row.get("source_system"));
        return "MISC:" + (source == null ? "SYS" : source) + ":" + row.get("id");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> refsOf(Object refs) {
        if (refs instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            m.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        return new LinkedHashMap<>();
    }

    private static Map<String, Object> parseRefs(Object refsJson) {
        if (refsJson == null) {
            return new LinkedHashMap<>();
        }
        if (refsJson instanceof Map<?, ?> m) {
            return refsOf(m);
        }
        String text = String.valueOf(refsJson).trim();
        if (text.isEmpty() || "null".equals(text)) {
            return new LinkedHashMap<>();
        }
        try {
            return JsonUtil.toMap(JsonUtil.MAPPER.readTree(text));
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) {
            return null;
        }
        try {
            String s = String.valueOf(value).trim();
            return s.isEmpty() ? null : new BigDecimal(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }

    public static Timestamp parseTs(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String s = text.trim().replace('T', ' ');
        if (s.length() > 19) {
            s = s.substring(0, 19);
        }
        try {
            return Timestamp.valueOf(LocalDateTime.parse(s, FMT));
        } catch (Exception e) {
            try {
                return Timestamp.valueOf(s);
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    public static String fmt(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime().format(FMT);
        }
        if (value instanceof LocalDateTime ldt) {
            return ldt.format(FMT);
        }
        String s = String.valueOf(value).replace('T', ' ');
        return s.length() > 19 ? s.substring(0, 19) : s;
    }

    private static final class UnionFind {
        private final Map<String, String> parent = new HashMap<>();

        String find(String x) {
            String p = parent.get(x);
            if (p == null) {
                parent.put(x, x);
                return x;
            }
            if (p.equals(x)) {
                return x;
            }
            String root = find(p);
            parent.put(x, root);
            return root;
        }

        void union(String a, String b) {
            String ra = find(a);
            String rb = find(b);
            if (!ra.equals(rb)) {
                parent.put(rb, ra);
            }
        }
    }
}
