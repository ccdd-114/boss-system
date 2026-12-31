package com.boss.service;

import com.boss.common.JsonUtil;
import com.boss.config.BossProperties;
import com.boss.integration.EpcBizClient;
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
    private final EpcBizClient epcBizClient;
    private final BossProperties bossProps;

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
                        + "biz_type, event_type, entity_type, refs_json, title FROM boss_axis_event");
        if (rows.isEmpty()) {
            return 0;
        }
        UnionFind uf = new UnionFind();
        Map<String, Integer> aliasPriority = new HashMap<>();
        List<Set<String>> rowAliases = new ArrayList<>(rows.size());
        // EPC 报价状态事件（QUOTATION）的 refs_json 里只有 quoteNo（BJ-2026…），
        // 没有 opportunityNo，之前会被丢成 MISC:EPC:<id> 孤立业务。
        // 用「同名商机唯一」做桥：OPPORTUNITY 事件里 biz_name 与 QUOTATION 事件 biz_name 相同、
        // 且该 biz_name 只对应一个 opportunityNo 时，把这个 quoteNo 并到该商机。
        Map<String, String> opportunityNoByBizName = new HashMap<>();
        Map<String, Integer> opportunityNoCountByBizName = new HashMap<>();
        for (Map<String, Object> row : rows) {
            if (!"OPPORTUNITY".equalsIgnoreCase(str(row.get("entity_type")))) {
                continue;
            }
            Map<String, Object> refs = parseRefs(row.get("refs_json"));
            String oppNo = str(refs.get("opportunityNo"));
            String bn = str(row.get("biz_name"));
            if (oppNo == null || bn == null) {
                continue;
            }
            String prev = opportunityNoByBizName.put(bn, oppNo);
            if (prev == null) {
                opportunityNoCountByBizName.merge(bn, 1, Integer::sum);
            } else if (!prev.equals(oppNo)) {
                opportunityNoCountByBizName.merge(bn, 1, Integer::sum);
            }
        }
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
            addRefAliases(aliases, aliasPriority, refs.get("quoteNo"), 4);
            // QUOTATION 事件的 quoteNo → 同名唯一 OPPORTUNITY 的 opportunityNo
            if ("QUOTATION".equalsIgnoreCase(str(row.get("entity_type")))) {
                String quoteNo = str(refs.get("quoteNo"));
                String bn = str(row.get("biz_name"));
                if (quoteNo != null && bn != null
                        && opportunityNoCountByBizName.getOrDefault(bn, 0) == 1) {
                    String oppNo = opportunityNoByBizName.get(bn);
                    if (oppNo != null) {
                        addRefAliases(aliases, aliasPriority, oppNo, 1);
                    }
                }
            }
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
                row.put("stages", collapseQuoteNodes(stages));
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
            // 销售前段：到「赢单签约」为止；EPC 六阶段；销售后段：履约交付/回款完结/售后服务。
            // 2026-12-29：CRM「履约交付(7)」的语义是「把合同移交给工程部，工程部完成后反馈」——工程部
            // （EPC 立项筹备→…→竣工验收）是在「履约交付」里干活的，不是赢单签约之后。所以把 EPC 六阶段
            // 插在「履约交付(7)」之后、「回款完结(8)」之前；「生产跟进(13)」是销售自己的节点（销货单），
            // 保留在赢单签约之后、履约交付之前，与工程部无关。
            // MIXED 行只保留 CRM 的「售后服务」节点：EPC 的售后维修（afterSale）与它指向同一段业务，
            // 去掉以免同一链上出现两个售后节点；纯 EPC 行仍保留自己的 afterSale 节点。
            List<Map<String, Object>> combined = new ArrayList<>();
            String splitCode = "5";
            List<Map<String, Object>> pre = new ArrayList<>();
            List<Map<String, Object>> post = new ArrayList<>();
            // 合并时去掉 CRM 侧追加的「售后维修」节点（CRM 主线自带「售后服务」，避免重复）
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> crmNoAfter = new ArrayList<>();
            for (Map<String, Object> st : (List<Map<String, Object>>) target.get("stages")) {
                if (Boolean.TRUE.equals(st.get("afterSale"))) {
                    continue;
                }
                crmNoAfter.add(st);
            }
            crmStages = crmNoAfter;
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
            List<Map<String, Object>> epcCore = new ArrayList<>();
            for (Map<String, Object> st : epcStages) {
                if (Boolean.TRUE.equals(st.get("afterSale"))) {
                    continue;
                }
                epcCore.add(st);
            }
            // post 按「履约交付(7)」切两段：mid = 7 之前（13 生产跟进），head = 7 本身，tail = 7 之后（8/12）
            List<Map<String, Object>> mid = new ArrayList<>();
            List<Map<String, Object>> head = new ArrayList<>();
            List<Map<String, Object>> tail = new ArrayList<>();
            boolean seenDeliver = false;
            for (Map<String, Object> st : post) {
                if (!seenDeliver) {
                    if ("7".equals(String.valueOf(st.get("key")))) {
                        head.add(st);
                        seenDeliver = true;
                    } else {
                        mid.add(st);
                    }
                } else {
                    tail.add(st);
                }
            }
            combined.addAll(pre);
            combined.addAll(mid);
            combined.addAll(head);
            combined.addAll(epcCore);
            combined.addAll(tail);
            dedupeCurrent(combined);
            annotateProducerStage(combined);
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

    /**
     * CRM 适配器把一张报价申请单拆成 6 个过程节点（QUOTE_APPLY…QUOTE_SENT），点开内容完全相同。
     * 这里折叠成一个「报价」节点（保留单号/申请单号），过程状态不再当作当前阶段。
     */
    private static List<Map<String, Object>> collapseQuoteNodes(List<Map<String, Object>> stages) {
        List<Map<String, Object>> out = new ArrayList<>(stages.size());
        List<Map<String, Object>> group = new ArrayList<>();
        for (Map<String, Object> st : stages) {
            if (Boolean.TRUE.equals(st.get("quoteNode"))) {
                group.add(st);
            } else {
                flushQuoteGroup(out, group);
                out.add(st);
            }
        }
        flushQuoteGroup(out, group);
        // 顺序修正（2026-12-31 用户要求）：方案报价(3) → 报价(QUOTE) 交换位置。
        // CRM 适配器原把报价节点插在「方案报价(3)」之后；旧逻辑曾把它挪到「方案报价」之前，
        // 现在改回「方案报价(3) 在前、报价(QUOTE) 在后」：QUOTE 挪到「方案报价」之后。
        int quoteIdx = -1;
        int planIdx = -1;
        for (int i = 0; i < out.size(); i++) {
            Object k = out.get(i).get("key");
            if ("QUOTE".equals(String.valueOf(k))) {
                quoteIdx = i;
            } else if ("3".equals(String.valueOf(k))) {
                planIdx = i;
            }
        }
        if (quoteIdx >= 0 && planIdx >= 0 && quoteIdx < planIdx) {
            Map<String, Object> quoteNode = out.remove(quoteIdx);
            out.add(planIdx, quoteNode);
        }
        return out;
    }

    private static void flushQuoteGroup(List<Map<String, Object>> out, List<Map<String, Object>> group) {
        if (group.isEmpty()) {
            return;
        }
        Map<String, Object> last = group.get(group.size() - 1);
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("key", "QUOTE");
        node.put("code", "QUOTE");
        node.put("label", "报价");
        node.put("quoteNode", true);
        node.put("system", last.get("system"));
        // 报价申请单已结束（epc_status=SENT / epc_stage=ENDED）即视为报价节点完成
        boolean quoteEnded = "SENT".equalsIgnoreCase(String.valueOf(last.get("quoteStatus")))
                || "ENDED".equalsIgnoreCase(String.valueOf(last.get("epcStage")));
        node.put("done", Boolean.TRUE.equals(last.get("done")) || quoteEnded);
        node.put("current", false);
        if (last.get("quoteNo") != null) {
            node.put("quoteNo", last.get("quoteNo"));
        }
        if (last.get("applicationNo") != null) {
            node.put("applicationNo", last.get("applicationNo"));
        }
        if (last.get("quoteStatus") != null) {
            node.put("quoteStatus", last.get("quoteStatus"));
        }
        if (last.get("epcStage") != null) {
            node.put("epcStage", last.get("epcStage"));
        }
        out.add(node);
        group.clear();
    }

    /**
     * 一条链只能有一个「当前阶段」：以 CRM 主线（销售商机的实际阶段）为准；
     * 没有 CRM 主线阶段时取 EPC 的当前阶段。其余 current 节点改为已完成。
     */
    private static void dedupeCurrent(List<Map<String, Object>> stages) {
        Map<String, Object> actual = null;
        for (Map<String, Object> st : stages) {
            if (Boolean.TRUE.equals(st.get("current"))
                    && "CRM".equals(String.valueOf(st.get("system")))
                    && !Boolean.TRUE.equals(st.get("quoteNode"))) {
                actual = st;
                break;
            }
        }
        if (actual == null) {
            for (Map<String, Object> st : stages) {
                if (Boolean.TRUE.equals(st.get("current"))) {
                    actual = st;
                    break;
                }
            }
        }
        if (actual == null) {
            return;
        }
        for (Map<String, Object> st : stages) {
            if (st != actual && Boolean.TRUE.equals(st.get("current"))) {
                st.put("current", false);
                st.put("done", true);
            }
        }
    }

    /**
     * CRM 的「生产中(13)」是销售口径（跟进生产与发货、审核电子销货单），
     * 与 EPC 的「设备制造」不是同一件事；合并链上把它标注成销售侧节点，避免误解为"第二遍生产"。
     */
    private static void annotateProducerStage(List<Map<String, Object>> stages) {
        for (Map<String, Object> st : stages) {
            if ("13".equals(String.valueOf(st.get("key")))
                    && "CRM".equals(String.valueOf(st.get("system")))
                    && !Boolean.TRUE.equals(st.get("quoteNode"))) {
                st.put("label", "生产跟进（销货单）");
                st.put("note", "销售口径：跟进生产与发货、完成电子销货单审核；实际生产见 EPC「设备制造」");
            }
        }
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
     *
     * boss 侧的收敛：
     * - 折叠后的「报价」节点映射成 CRM 认得的 QUOTE_APPLY；
     * - CRM 的「关联合同」在 4/5/13/7 都返回同一张合同 → 只在 5 展开，其余指向「赢单签约」；
     * - EPC 原样透传（项目基础信息+项目附件），是否折叠由前端按 isCurrent 决定。
     */
    public Map<String, Object> stageRecord(String bizKey, String stage, String stageCode, String system) {
        return stageRecord(bizKey, stage, stageCode, system, false);
    }

    public Map<String, Object> stageRecord(String bizKey, String stage, String stageCode, String system, boolean isCurrent) {
        String sys = system == null ? "" : system.trim().toUpperCase(java.util.Locale.ROOT);
        Map<String, String> q = new LinkedHashMap<>();
        String path = "/boss/stage-record";
        if ("EPC".equals(sys)) {
            q.put("projectNo", bizKey);
            q.put("stageCode", stageCode);
        } else {
            q.put("opportunityNo", bizKey);
            // CRM 阶段是数字字符串（0/2/10…），报价节点是 QUOTE_xxx 字符串，统一按字符串透传
            String st = stage != null && stage.isBlank() ? null : stage;
            if (st == null && stageCode != null && stageCode.toUpperCase(java.util.Locale.ROOT).startsWith("QUOTE_")) {
                st = stageCode;
            }
            // 折叠后的「报价」节点：CRM 适配器只认 QUOTE_ 前缀，任取一个 QUOTE_* 都返回同一张报价申请单
            if ("QUOTE".equalsIgnoreCase(st)) {
                st = "QUOTE_APPLY";
            }
            q.put("stage", st);
        }
        if ("EPC".equals(sys) && "ALL_ATTACHMENTS".equalsIgnoreCase(String.valueOf(stageCode))) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("projectNo", bizKey);
            res.put("stageCode", "ALL_ATTACHMENTS");
            res.put("stageLabel", "项目附件资料");
            Map<String, Object> rec = new LinkedHashMap<>();
            rec.put("stage", "ALL_ATTACHMENTS");
            rec.put("groups", new ArrayList<Map<String, Object>>());
            res.put("record", rec);
            fillEpcAllAttachments(res, bizKey);
            markStageMeta(res, stageCode, stage, sys, isCurrent);
            return res;
        }
        Map<String, Object> res = JsonUtil.toMap(signClient.get(sys, path, q));
        if (!"EPC".equals(sys)) {
            String st = stage == null ? "" : stage.trim();
            if ("QUOTE".equalsIgnoreCase(st)) {
                // 「报价」= EPC 系统的报价：EPC 报价员提供的全部资料 + 沟通记录
                fillEpcQuoteNode(res, bizKey);
                fillGroupChat(res, bizKey, stage);
            } else if ("3".equals(st)) {
                // 「方案报价」= 销售系统的方案报价：展示销售提交的报价申请单
                fillQuoteApplicationIntoPlan(res, bizKey);
            }
            localizeCrmEnumFields(res);
            localizeCrmTags(res);
            if ("12".equals(st)) {
                fillBusinessStatusFromStage8(res, bizKey);
            }
            enrichContractEpcLink(res, stage, bizKey);
        } else {
            fillEpcStageData(res, bizKey, stageCode);
        }
        markStageMeta(res, stageCode, stage, sys, isCurrent);
        return res;
    }

    /**
     * CRM 弹窗里有些字段值是英文枚举（报价类型 PRODUCT_QUOTE、项目类型 NEW、水源类型 SOFTENED、
     * 水质状态 CONFIRMED、售后类型 REPAIR、工程配合 CONVERTED 等），用户要求不显示英文，
     * 这里按「字段标签 + 英文代码」换成 CRM 字典里的中文。
     */
    @SuppressWarnings("unchecked")
    private static void localizeCrmEnumFields(Map<String, Object> res) {
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?>)) {
            return;
        }
        Object groupsObj = ((Map<String, Object>) record).get("groups");
        if (!(groupsObj instanceof List<?> groups)) {
            return;
        }
        for (Object go : groups) {
            if (!(go instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> g = (Map<String, Object>) go;
            localizeCrmFieldList((List<Map<String, Object>>) g.get("fields"));
            Object entries = g.get("entries");
            if (entries instanceof List<?> el) {
                for (Object eo : el) {
                    if (eo instanceof Map<?, ?>) {
                        localizeCrmFieldList((List<Map<String, Object>>) ((Map<String, Object>) eo).get("fields"));
                    }
                }
            }
        }
    }

    /**
     * CRM 有些条目的 tag 是数字状态码（现场勘探申请 status=5「已使用」、售后单 status=1「已完结」），
     * 按 group 的 key 把数字 tag 换成中文（CRM 适配器 surveyApprovalLabel 只认 0~3，5 漏了）。
     */
    @SuppressWarnings("unchecked")
    private static void localizeCrmTags(Map<String, Object> res) {
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?>)) {
            return;
        }
        Object groupsObj = ((Map<String, Object>) record).get("groups");
        if (!(groupsObj instanceof List<?> groups)) {
            return;
        }
        for (Object go : groups) {
            if (!(go instanceof Map<?, ?>)) {
                continue;
            }
            Map<String, Object> g = (Map<String, Object>) go;
            String key = String.valueOf(g.get("key"));
            Object entries = g.get("entries");
            if (!(entries instanceof List<?> el) || el.isEmpty()) {
                continue;
            }
            for (Object eo : el) {
                if (!(eo instanceof Map<?, ?>)) {
                    continue;
                }
                Map<String, Object> e = (Map<String, Object>) eo;
                Object tag = e.get("tag");
                if (tag == null) {
                    continue;
                }
                String t = String.valueOf(tag).trim();
                if (t.isEmpty()) {
                    continue;
                }
                String mapped = crmNumericTagLabel(key, t);
                if (mapped != null) {
                    e.put("tag", mapped);
                }
            }
        }
    }

    /** 数字状态码 tag → 中文；未知返回 null（不动）。 */
    private static String crmNumericTagLabel(String groupKey, String tag) {
        if ("surveyApprovals".equals(groupKey)) {
            return switch (tag) {
                case "1" -> "审批中";
                case "2" -> "已通过";
                case "3" -> "已驳回";
                case "4" -> "已撤回";
                case "5" -> "已使用";
                case "0" -> "待审批";
                default -> null;
            };
        }
        if ("afterSales".equals(groupKey)) {
            return switch (tag) {
                case "0" -> "处理中";
                case "1" -> "已完结";
                default -> null;
            };
        }
        return null;
    }

    /**
     * 12 售后服务节点：CRM 适配器 case 12 只回 afterSales + techRequests，前端 case 12 有「业务状态」。
     * 这里拿 CRM stage=8 的 businessStatus 分组补到 12 的 groups 最前面。
     */
    @SuppressWarnings("unchecked")
    private void fillBusinessStatusFromStage8(Map<String, Object> res, String bizKey) {
        if (bizKey == null || bizKey.isBlank()) {
            return;
        }
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?>)) {
            return;
        }
        Map<String, Object> rec = (Map<String, Object>) record;
        Object groupsObj = rec.get("groups");
        if (!(groupsObj instanceof List<?> gList)) {
            return;
        }
        List<Map<String, Object>> groups = (List<Map<String, Object>>) gList;
        for (Map<String, Object> g : groups) {
            if ("businessStatus".equals(String.valueOf(g.get("key")))) {
                return; // 已有
            }
        }
        try {
            Map<String, String> q8 = new LinkedHashMap<>();
            q8.put("opportunityNo", bizKey);
            q8.put("stage", "8");
            Map<String, Object> r8 = JsonUtil.toMap(signClient.get("CRM", "/boss/stage-record", q8));
            Object r8rec = r8.get("record");
            if (!(r8rec instanceof Map<?, ?>)) {
                return;
            }
            Object r8groups = ((Map<String, Object>) r8rec).get("groups");
            if (!(r8groups instanceof List<?> r8gList)) {
                return;
            }
            for (Object go : r8gList) {
                if (go instanceof Map<?, ?> gm && "businessStatus".equals(String.valueOf(gm.get("key")))) {
                    groups.add(0, (Map<String, Object>) gm);
                    return;
                }
            }
        } catch (Exception e) {
            log.warn("[boss-crm] 读 stage=8 businessStatus 失败 bizKey={}: {}", bizKey, e.getMessage());
        }
    }

    /**
     * 合同条目补「EPC 项目」链接：CRM 适配器 contractGroup 没给。boss 从 boss_axis_event 找该业务关联的
     * EPC 项目号（entity_type=PROJECT / refs_json.projectNo），再用 EPC 业务接口取项目名/状态。
     */
    @SuppressWarnings("unchecked")
    private void enrichContractEpcLink(Map<String, Object> res, String stage, String bizKey) {
        String st = stage == null ? "" : stage.trim();
        if (!("4".equals(st) || "5".equals(st) || "7".equals(st) || "13".equals(st)) || bizKey == null || bizKey.isBlank()) {
            return;
        }
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?>)) {
            return;
        }
        Object groupsObj = ((Map<String, Object>) record).get("groups");
        if (!(groupsObj instanceof List<?> gList)) {
            return;
        }
        List<Map<String, Object>> contractEntries = new ArrayList<>();
        for (Object go : gList) {
            if (go instanceof Map<?, ?> gm && "contracts".equals(String.valueOf(gm.get("key")))) {
                Object entries = ((Map<String, Object>) gm).get("entries");
                if (entries instanceof List<?> el) {
                    for (Object eo : el) {
                        if (eo instanceof Map<?, ?>) {
                            contractEntries.add((Map<String, Object>) eo);
                        }
                    }
                }
                break;
            }
        }
        if (contractEntries.isEmpty()) {
            return;
        }
        try {
            // 找该项目号：boss_axis_event 里 entity_type=PROJECT 且 biz_key 匹配本业务的 entity_no（项目号）
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT entity_no FROM boss_axis_event WHERE biz_key = ? AND entity_type = 'PROJECT' "
                            + "AND entity_no IS NOT NULL ORDER BY occurred_at DESC LIMIT 1", bizKey);
            if (rows.isEmpty()) {
                return;
            }
            String projectNo = str(rows.get(0).get("entity_no"));
            Long projectId = epcProjectId(projectNo);
            if (projectId == null) {
                return;
            }
            JsonNode d = epcBizClient.get("/project/projects/" + projectId, null);
            if (d == null || d.isMissingNode() || d.isNull()) {
                return;
            }
            String pn = d.path("projectName").asText("");
            String ps = d.path("projectStatus").asText("");
            String label = (projectNo == null ? "" : projectNo)
                    + (pn.isBlank() ? "" : " " + pn)
                    + (ps.isBlank() ? "" : "（" + epcProjectStatusLabel(ps) + "）");
            for (Map<String, Object> e : contractEntries) {
                List<Map<String, Object>> fields = (List<Map<String, Object>>) e.get("fields");
                if (fields == null) {
                    fields = new ArrayList<>();
                    e.put("fields", fields);
                }
                boolean exists = false;
                for (Map<String, Object> f : fields) {
                    if ("EPC 项目".equals(String.valueOf(f.get("label")))) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    fields.add(field("EPC 项目", label.trim()));
                }
            }
        } catch (Exception ex) {
            log.warn("[boss-crm] 补合同 EPC 项目链接失败 bizKey={}: {}", bizKey, ex.getMessage());
        }
    }

    private static String epcProjectStatusLabel(String s) {
        if (s == null || s.isBlank()) return "";
        return switch (s) {
            case "COMPLETED" -> "已竣工";
            case "DELIVERED" -> "已交付";
            case "IN_PROGRESS", "EXECUTING" -> "进行中";
            case "ABANDONED" -> "已废弃";
            case "PAUSED" -> "已暂停";
            default -> s;
        };
    }

    private static void localizeCrmFieldList(List<Map<String, Object>> fields) {
        if (fields == null) {
            return;
        }
        for (Map<String, Object> f : fields) {
            Object label = f.get("label");
            Object value = f.get("value");
            if (label == null || value == null) {
                continue;
            }
            String localized = crmEnumLabel(String.valueOf(label), String.valueOf(value));
            if (localized != null) {
                f.put("value", localized);
            }
        }
    }

    /** 按「字段标签 + 英文枚举值」查 CRM 中文；不是已知枚举返回 null（保持原值）。 */
    private static String crmEnumLabel(String label, String value) {
        String v = value.trim();
        if (v.isEmpty()) {
            return null;
        }
        return switch (label) {
            case "报价类型" -> switch (v) {
                case "PRODUCT_QUOTE" -> "产品报价";
                case "ENGINEERING_QUOTE" -> "工程方案报价";
                default -> null;
            };
            case "项目类型" -> switch (v) {
                case "NEW" -> "新建";
                case "REPLACE" -> "替换（换膜）";
                case "RETROFIT" -> "改造";
                default -> null;
            };
            case "水源类型" -> switch (v) {
                case "SOFTENED" -> "软化水";
                case "SURFACE" -> "地表水";
                case "GROUND" -> "地下水";
                case "MUNICIPAL" -> "市政用水";
                case "REUSE" -> "回用水";
                case "MINE" -> "矿井水";
                case "SEA" -> "海水";
                case "OTHER" -> "其他";
                case "RO_NF_PERMEATE" -> "反渗透/纳滤产水";
                case "WELL" -> "井水";
                case "WASTEWATER" -> "废水";
                case "RIVER" -> "河水";
                case "LAKE" -> "湖水";
                case "RESERVOIR" -> "水库水";
                case "RAIN" -> "雨水";
                case "CONDENSATE" -> "冷凝水";
                case "CIRCULATING" -> "循环水";
                case "DEMIN" -> "脱盐水";
                case "BOILER" -> "锅炉水";
                default -> null;
            };
            case "状态" -> switch (v) {
                case "CONFIRMED" -> "定稿";
                case "DRAFT" -> "暂存";
                default -> null;
            };
            case "售后类型" -> switch (v) {
                case "SITE_SURVEY" -> "现场勘探";
                case "PLAN_DESIGN" -> "方案设计";
                case "REPAIR" -> "异常问题现场处理";
                case "MEMBRANE" -> "换膜";
                case "INSTALL" -> "安装调试";
                case "OTHER" -> "其他";
                case "CLEANING" -> "化学清洗";
                case "REVISIT" -> "售后回访";
                case "ONSITE_COMM" -> "现场交流";
                case "ONLINE_ANALYSIS" -> "线上分析";
                case "WATER_SAMPLE" -> "外出送水样";
                default -> null;
            };
            case "工程配合" -> switch (v) {
                case "PENDING" -> "待发送";
                case "FAILED" -> "发送失败";
                case "SENT" -> "已发送";
                case "PENDING_RECEIVE" -> "待确认";
                case "RECEIVED" -> "已确认";
                case "ASSIGNED" -> "已指派";
                case "REJECTED" -> "已驳回";
                case "CONVERTED" -> "已转工单";
                default -> null;
            };
            default -> null;
        };
    }

    /** 抽屉里的「项目附件资料」入口：返回 EPC 项目的全部附件（不按阶段过滤），分组=分类。 */
    @SuppressWarnings("unchecked")
    private void fillEpcAllAttachments(Map<String, Object> res, String projectNo) {
        try {
            Long projectId = epcProjectId(projectNo);
            if (projectId == null) {
                return;
            }
            JsonNode atts = epcBizClient.get("/project/projects/" + projectId + "/attachments", null);
            Map<String, Object> rec = (Map<String, Object>) res.get("record");
            List<Map<String, Object>> groups = (List<Map<String, Object>>) rec.get("groups");
            if (atts == null || !atts.isArray()) {
                return;
            }
            int gi = 0;
            for (JsonNode cat : atts) {
                String categoryName = cat.path("categoryName").asText(cat.path("categoryCode").asText(""));
                List<Map<String, Object>> entries = new ArrayList<>();
                int i = 0;
                for (JsonNode f : cat.path("files")) {
                    String fileName = f.path("fileName").asText("");
                    for (JsonNode v : f.path("versions")) {
                        if (!v.path("latest").asBoolean(true)) {
                            continue;
                        }
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("key", "att-" + v.path("id").asText("") + "-" + i);
                        entry.put("title", fileName);
                        List<Map<String, Object>> fields = new ArrayList<>();
                        fields.add(field("文件名称", fileName));
                        fields.add(field("分类", categoryName));
                        if (!v.path("uploadedByName").isMissingNode() && !v.path("uploadedByName").isNull()) {
                            fields.add(field("上传人", v.path("uploadedByName").asText("")));
                        }
                        if (!v.path("uploadedAt").isMissingNode() && !v.path("uploadedAt").isNull()) {
                            fields.add(field("上传时间", v.path("uploadedAt").asText("")));
                        }
                        entry.put("fields", fields);
                        entry.put("download", epcProjectAttachmentDownload(projectId, v.path("id").asLong()));
                        entries.add(entry);
                        i++;
                    }
                }
                if (!entries.isEmpty()) {
                    groups.add(epcGroup("attcat-" + (gi++), categoryName + "（" + entries.size() + "）", entries));
                }
            }
        } catch (Exception e) {
            log.warn("[boss-epc-stage] 读取全部项目附件失败 projectNo={}: {}", projectNo, e.getMessage());
        }
    }

    /**
     * CRM 适配器的「最新报价资料（EPC 报价员发送，自动归档）」分组是硬编码空（没查 m04_tech_archive）。
     * 报价员在协作群发的报价资料已作为 TECH_ARCHIVE 事件同步进 boss_axis_event。
     *
     * 「最终版」口径（2026-12-28 用户说明的报价流程）：报价员把最终版发给销售 = 报价完成
     * （EPC 报价状态「已发销售」/ final_sent_at 非空）。所以取「已发销售」时间点之前最后一条
     * 报价资料作为最终版；若还没有「已发销售」，不把草稿当最终版，显示空态提示。
     *
     * EPC 的 QUOTATION 事件 biz_key 是 MISC:EPC:<id>（未并入商机），按 refs_json.quoteNo
     * （与 CRM 报价申请 epc_quote_no 一致）或业务名 biz_name 关联。
     */
    /**
     * 「方案报价」节点（CRM stage=3）→ 展示销售提交的报价申请单。
     * CRM 适配器把报价申请单放在 QUOTE_APPLY 的 quote-N 分组（10 个字段：报价申请单号/EPC 报价单号/项目名称/
     * 报价员/申请人/报价类型/交付物/EPC 报价状态/报价状态/申请时间）；把它插到 stage=3 的 groups 最前。
     * 同时去掉 CRM 适配器在 stage=3 里那个「最新报价资料（EPC 报价员发送）」分组（EPC 报价员资料改在「报价」节点展示）。
     */
    @SuppressWarnings("unchecked")
    private void fillQuoteApplicationIntoPlan(Map<String, Object> res, String bizKey) {
        if (bizKey == null || bizKey.isBlank()) {
            return;
        }
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?> rm)) {
            return;
        }
        Object groupsObj = rm.get("groups");
        if (!(groupsObj instanceof List<?>)) {
            return;
        }
        List<Map<String, Object>> groups = (List<Map<String, Object>>) groupsObj;
        // 去掉「最新报价资料」（EPC 报价员资料不在方案报价节点展示）
        groups.removeIf(g -> "quoteMaterials".equals(String.valueOf(g.get("key"))));
        try {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("opportunityNo", bizKey);
            q.put("stage", "QUOTE_APPLY");
            JsonNode r = signClient.get("CRM", "/boss/stage-record", q);
            JsonNode qGroups = r == null ? null : r.path("record").path("groups");
            if (qGroups == null || !qGroups.isArray()) {
                return;
            }
            List<Map<String, Object>> add = new ArrayList<>();
            for (JsonNode g : qGroups) {
                String k = g.path("key").asText("");
                if (k.startsWith("quote-") || "QUOTE_APPLY".equalsIgnoreCase(g.path("stage").asText(""))) {
                    add.add(JsonUtil.toMap(g));
                }
            }
            if (!add.isEmpty()) {
                groups.addAll(0, add);
            }
        } catch (Exception e) {
            log.warn("[boss-quote-app] 取报价申请单失败 bizKey={}: {}", bizKey, e.getMessage());
        }
    }

    /**
     * 「报价」节点（折叠后的 QUOTE）→ EPC 系统的报价：
     *   1) EPC 报价员提供的全部资料（TECH_ARCHIVE：报价方案各版本、计算书…，按 leader 价员归档，带下载）；
     *   2) EPC 报价的沟通记录（EPC /quotation/requests/{id}/comms）；
     *   3) EPC 报价单的 files/calcFiles/initFiles/versions（有就展示，目前多为空）。
     * 不再显示 CRM 的报价申请单（quote-N 已在「方案报价」节点展示）。
     */
    @SuppressWarnings("unchecked")
    private void fillEpcQuoteNode(Map<String, Object> res, String bizKey) {
        if (bizKey == null || bizKey.isBlank()) {
            return;
        }
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?> rm)) {
            return;
        }
        Object groupsObj = rm.get("groups");
        if (!(groupsObj instanceof List<?>)) {
            return;
        }
        List<Map<String, Object>> groups = (List<Map<String, Object>>) groupsObj;
        // 去掉 CRM 的报价申请单 quote-N（已挪到「方案报价」节点）
        groups.removeIf(g -> String.valueOf(g.get("key")).startsWith("quote-"));

        // 报价员姓名（EPC 报价单上的 quoter_name）——用于筛「报价员资料」；取不到就展示全部 TECH_ARCHIVE
        Long epcQuotationId = epcQuotationIdForBiz(bizKey);
        String quoterName = null;
        JsonNode detail = null;
        if (epcQuotationId != null) {
            try {
                detail = epcBizClient.get("/quotation/requests/" + epcQuotationId, null);
                if (detail != null) {
                    quoterName = detail.path("quoterName").asText(null);
                }
            } catch (Exception e) {
                log.warn("[boss-quote-node] 读取 EPC 报价详情失败 bizKey={}: {}", bizKey, e.getMessage());
            }
        }
        if (quoterName == null || quoterName.isBlank()) {
            List<Map<String, Object>> qr = jdbc.queryForList(
                    "SELECT quoter_name FROM m04_crm.m04_quote_application WHERE opportunity_no = ? AND deleted = b'0' LIMIT 1",
                    bizKey);
            if (!qr.isEmpty()) {
                quoterName = str(qr.get(0).get("quoter_name"));
            }
        }

        // 1) EPC 报价员的最终版资料（只留最终版，历史版本不要）：
        //    「已发销售」时间点之前最后一条报价员归档资料 = 最终版。
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT entity_id, entity_name, occurred_at, owner_name FROM boss_axis_event "
                        + "WHERE source_system = 'CRM' AND entity_type = 'TECH_ARCHIVE' AND biz_key = ? "
                        + "ORDER BY occurred_at ASC, id ASC", bizKey);
        List<Map<String, Object>> quoterRows = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String ownerName = str(r.get("owner_name"));
            if (quoterName != null && !quoterName.isBlank() && ownerName != null
                    && !ownerName.equals(quoterName)) {
                continue; // 只取报价员的资料（水质资料/报价申请单等不是报价员发的）
            }
            quoterRows.add(r);
        }
        Map<String, Object> finalRow = null;
        if (!quoterRows.isEmpty()) {
            LocalDateTime sentAt = quoteSentAt(bizKey);
            if (sentAt != null) {
                for (Map<String, Object> r : quoterRows) {
                    Object oa = r.get("occurred_at");
                    LocalDateTime t = oa instanceof LocalDateTime ldt ? ldt
                            : (oa instanceof Timestamp ts ? ts.toLocalDateTime() : null);
                    if (t != null && !t.isAfter(sentAt)) {
                        finalRow = r; // 保留最后一条 <= 已发销售 的（最终版）
                    }
                }
            }
            if (finalRow == null) {
                finalRow = quoterRows.get(quoterRows.size() - 1); // 没发销售时取最后一条
            }
        }
        List<Map<String, Object>> matEntries = new ArrayList<>();
        if (finalRow != null) {
            Map<String, Object> r = finalRow;
            String fileName = str(r.get("entity_name"));
            if (fileName != null && !fileName.isBlank()) {
                String ownerName = str(r.get("owner_name"));
                String entityId = str(r.get("entity_id"));
                String occurredAt = fmt(r.get("occurred_at"));
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("key", "epcQuoteMat-" + (entityId == null ? "0" : entityId));
                entry.put("title", fileName);
                entry.put("tag", "最终版");
                entry.put("tagType", "success");
                entry.put("text", (ownerName == null ? "" : "报价员：" + ownerName + " · ")
                        + (occurredAt == null ? "" : "归档时间：" + occurredAt));
                List<Map<String, Object>> fields = new ArrayList<>();
                fields.add(field("文件名称", fileName));
                if (ownerName != null && !ownerName.isBlank()) {
                    fields.add(field("报价员", ownerName));
                }
                if (occurredAt != null && !occurredAt.isBlank()) {
                    fields.add(field("归档时间", occurredAt));
                }
                entry.put("fields", fields);
                if (entityId != null && !entityId.isBlank()) {
                    try {
                        long aid = Long.parseLong(entityId.trim());
                        if (aid > 0) {
                            entry.put("download", downloadMeta("CRM", "crm-quote-material", "archiveId", aid, null, null));
                        }
                    } catch (NumberFormatException ignored) {
                        // entityId 非数字时不提供下载
                    }
                }
                matEntries.add(entry);
            }
        }
        if (!matEntries.isEmpty()) {
            Map<String, Object> grp = new LinkedHashMap<>();
            grp.put("key", "epcQuoteMaterials");
            grp.put("title", "EPC 报价员资料（最终版）");
            grp.put("entries", matEntries);
            groups.add(0, grp);
        }

        // 2) EPC 报价的沟通记录 + 报价文件/版本（detail 里）
        if (detail != null && !detail.isMissingNode() && !detail.isNull()) {
            List<Map<String, Object>> commEntries = new ArrayList<>();
            for (JsonNode c : detail.path("comms")) {
                String contact = c.path("contactName").asText("");
                String content = c.path("content").asText("");
                String ctype = c.path("contactType").asText("");
                String commTime = c.path("commTime").asText("");
                String byName = c.path("createdByName").asText("");
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("key", "epcComm-" + c.path("id").asLong());
                e.put("title", (contact.isBlank() ? "沟通" : contact + "：" + content));
                e.put("tag", epcContactTypeLabel(ctype));
                e.put("tagType", "info");
                if (!content.isBlank()) {
                    e.put("text", content);
                }
                List<Map<String, Object>> fields = new ArrayList<>();
                if (!contact.isBlank()) fields.add(field("联系人", contact));
                if (!ctype.isBlank()) fields.add(field("联系对象", epcContactTypeLabel(ctype)));
                if (!commTime.isBlank()) fields.add(field("沟通时间", commTime));
                if (!byName.isBlank()) fields.add(field("记录人", byName));
                e.put("fields", fields);
                commEntries.add(e);
            }
            if (!commEntries.isEmpty()) {
                Map<String, Object> grp = new LinkedHashMap<>();
                grp.put("key", "epcQuoteComms");
                grp.put("title", "EPC 报价沟通记录（" + commEntries.size() + "）");
                grp.put("entries", commEntries);
                groups.add(grp);
            }
            List<Map<String, Object>> fileEntries = new ArrayList<>();
            collectEpcQuoteFiles(detail.path("files"), "报价文件", fileEntries);
            collectEpcQuoteFiles(detail.path("calcFiles"), "计算书", fileEntries);
            collectEpcQuoteFiles(detail.path("initFiles"), "立项附件", fileEntries);
            for (JsonNode v : detail.path("versions")) {
                String vn = v.path("versionNo").asText("");
                String by = v.path("createdByName").asText("");
                String at = v.path("createdAt").asText("");
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("key", "epcQVer-" + v.path("id").asLong());
                e.put("title", "报价版本 V" + vn + (v.has("quoteAmount") && !v.get("quoteAmount").isNull()
                        ? "（¥" + v.get("quoteAmount").asText() + "）" : ""));
                e.put("tag", "报价版本");
                e.put("tagType", "info");
                List<Map<String, Object>> fields = new ArrayList<>();
                fields.add(field("版本号", "V" + vn));
                if (!by.isBlank()) fields.add(field("报价员", by));
                if (!at.isBlank()) fields.add(field("时间", at));
                e.put("fields", fields);
                fileEntries.add(e);
            }
            if (!fileEntries.isEmpty()) {
                Map<String, Object> grp = new LinkedHashMap<>();
                grp.put("key", "epcQuoteFiles");
                grp.put("title", "EPC 报价文件（" + fileEntries.size() + "）");
                grp.put("entries", fileEntries);
                groups.add(grp);
            }
        }
    }

    private void collectEpcQuoteFiles(JsonNode arr, String tag, List<Map<String, Object>> out) {
        if (arr == null || !arr.isArray()) {
            return;
        }
        for (JsonNode f : arr) {
            String name = f.path("name").asText("");
            if (name.isBlank()) {
                continue;
            }
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("key", "epcQFile-" + tag + "-" + name);
            e.put("title", name);
            e.put("tag", tag);
            e.put("tagType", "info");
            List<Map<String, Object>> fields = new ArrayList<>();
            fields.add(field("文件名称", name));
            String upBy = f.path("uploadedByName").asText("");
            String upAt = f.path("uploadedAt").asText("");
            if (!upBy.isBlank()) fields.add(field("上传人", upBy));
            if (!upAt.isBlank()) fields.add(field("上传时间", upAt));
            e.put("fields", fields);
            out.add(e);
        }
    }

    /** EPC 报价 id：从 boss_axis_event 的 QUOTATION 事件 entity_id（已按 bizKey 归并）取；无则 null。 */
    private Long epcQuotationIdForBiz(String bizKey) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT entity_id FROM boss_axis_event WHERE biz_key = ? AND source_system = 'EPC' "
                        + "AND entity_type = 'QUOTATION' AND entity_id IS NOT NULL "
                        + "ORDER BY occurred_at DESC, id DESC LIMIT 1", bizKey);
        if (rows.isEmpty()) {
            return null;
        }
        try {
            long v = Long.parseLong(str(rows.get(0).get("entity_id")));
            return v > 0 ? v : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String epcContactTypeLabel(String t) {
        if (t == null || t.isBlank()) {
            return "";
        }
        return switch (t.toUpperCase(java.util.Locale.ROOT)) {
            case "CUSTOMER" -> "客户";
            case "INTERNAL" -> "内部";
            case "SUPPLIER" -> "供应商";
            default -> t;
        };
    }

    /**
     * 业务（商机）名称：优先 OPPORTUNITY 事件的 biz_name（合同/项目事件的 biz_name 带「合同」后缀，不能用 MAX）。
     */
    private String opportunityBizName(String bizKey) {
        String name = str(jdbc.queryForList(
                "SELECT biz_name FROM boss_axis_event WHERE biz_key = ? AND entity_type = 'OPPORTUNITY' "
                        + "ORDER BY occurred_at ASC LIMIT 1", bizKey).stream()
                .findFirst().map(m -> m.get("biz_name")).orElse(null));
        if (name == null || name.isBlank()) {
            name = str(jdbc.queryForList(
                    "SELECT MAX(biz_name) FROM boss_axis_event WHERE biz_key = ?", bizKey).stream()
                    .findFirst().map(m -> m.get("MAX(biz_name)")).orElse(null));
        }
        return name;
    }

    /**
     * EPC 报价「已发销售」时间（报价完成）。QUOTATION 事件的 biz_key 是 MISC:EPC:<id>，没并入商机，
     * 所以按 refs_json.quoteNo 或业务名（商机名）关联到本业务；取不到返回 null。
     */
    private LocalDateTime quoteSentAt(String bizKey) {
        String bizName = opportunityBizName(bizKey);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT occurred_at FROM boss_axis_event "
                        + "WHERE source_system = 'EPC' AND entity_type = 'QUOTATION' "
                        + "AND (phase = '已发销售' OR status_after = '已发销售') "
                        + "AND (JSON_UNQUOTE(JSON_EXTRACT(refs_json, '$.quoteNo')) IN ("
                        + "  SELECT JSON_UNQUOTE(JSON_EXTRACT(refs_json, '$.quoteNo')) FROM boss_axis_event "
                        + "  WHERE source_system = 'CRM' AND entity_type = 'TECH_ARCHIVE' AND biz_key = ? "
                        + "  AND JSON_UNQUOTE(JSON_EXTRACT(refs_json, '$.quoteNo')) IS NOT NULL"
                        + ") OR biz_name = ?) "
                        + "ORDER BY occurred_at DESC LIMIT 1", bizKey, bizName == null ? "" : bizName);
        Object v = rows.isEmpty() ? null : rows.get(0).get("occurred_at");
        if (v instanceof LocalDateTime ldt) {
            return ldt;
        }
        if (v instanceof Timestamp ts) {
            return ts.toLocalDateTime();
        }
        return null;
    }

    /**
     * 「报价」节点：把项目协作群（CRM m04_project_group*）的沟通记录/附件映射到 boss 弹窗里。
     * 走 CRM 已暴露的集成接口（签名 BOSS）：
     *   POST /integration/v1/project-groups/list          （actor=crmUserId，按成员列出群）
     *   POST /integration/v1/project-groups/messages/page （按 groupId 读消息 + attachments）
     * 只对折叠后的「报价」节点（stage=QUOTE）追加；失败降级（不显示该分组）。
     */
    private void fillGroupChat(Map<String, Object> res, String bizKey, String stage) {
        if (stage == null || !"QUOTE".equalsIgnoreCase(stage.trim()) || bizKey == null || bizKey.isBlank()) {
            return;
        }
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?> rm)) {
            return;
        }
        Object groupsObj = rm.get("groups");
        if (!(groupsObj instanceof List<?>)) {
            return;
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) groupsObj;
        long readerId = bossProps.getIntegration().getCrmGroupReaderUserId();
        try {
            // 1. 找该业务的协作群（list 按 actor 的成员关系返回群；用 opportunityName 匹配商机名）
            String bizName = opportunityBizName(bizKey);
            Map<String, Object> listBody = new LinkedHashMap<>();
            listBody.put("crmUserId", readerId);
            JsonNode listResp = signClient.postFlat("CRM", "/integration/v1/project-groups/list", listBody);
            Long groupId = null;
            String groupName = null;
            for (JsonNode g : listResp.path("list")) {
                String oppName = g.path("opportunityName").asText(null);
                if (oppName != null && bizName != null && oppName.equals(bizName)) {
                    groupId = g.path("id").asLong();
                    groupName = g.path("name").asText(null);
                    break;
                }
            }
            if (groupId == null || groupId <= 0) {
                return;
            }
            // 2. 读消息
            Map<String, Object> pageBody = new LinkedHashMap<>();
            pageBody.put("crmUserId", readerId);
            pageBody.put("groupId", groupId);
            pageBody.put("pageNo", 1);
            pageBody.put("pageSize", 100);
            JsonNode pageResp = signClient.postFlat("CRM", "/integration/v1/project-groups/messages/page", pageBody);
            JsonNode list = pageResp.path("list");
            if (!list.isArray() || list.isEmpty()) {
                return;
            }
            List<Map<String, Object>> entries = new ArrayList<>();
            List<JsonNode> msgNodes = new ArrayList<>();
            list.forEach(msgNodes::add);
            // 倒序：最新在前
            msgNodes.sort((a, b) -> Long.compare(b.path("createTime").asLong(0), a.path("createTime").asLong(0)));
            for (JsonNode m : msgNodes) {
                String content = m.path("content").asText("");
                String messageType = m.path("messageType").asText("");
                if (m.path("recalled").asBoolean(false)) {
                    continue;
                }
                String senderName = m.path("senderName").asText("");
                String senderSource = m.path("senderSource").asText("");
                String senderSegment = m.path("senderSegment").asText("");
                String phase = m.path("phase").asText("");
                long createTime = m.path("createTime").asLong(0);
                String time = createTime > 0
                        ? LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(createTime), java.time.ZoneId.systemDefault()).format(FMT)
                        : "";
                String title = senderName + (content == null || content.isBlank() ? "" : "：" + (content.length() > 40 ? content.substring(0, 40) + "…" : content));
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("key", "msg-" + m.path("id").asLong());
                entry.put("title", title);
                entry.put("tag", senderLabel(senderSegment, senderSource));
                entry.put("tagType", "info");
                if (content != null && !content.isBlank()) {
                    entry.put("text", content);
                }
                List<Map<String, Object>> fields = new ArrayList<>();
                fields.add(field("发送人", senderName));
                fields.add(field("来源", senderLabel(senderSegment, senderSource)));
                if (!time.isBlank()) {
                    fields.add(field("时间", time));
                }
                if (phase != null && !phase.isBlank()) {
                    fields.add(field("阶段", "PRE_SALE".equalsIgnoreCase(phase) ? "售前" : ("AFTER_SALE".equalsIgnoreCase(phase) ? "售后" : phase)));
                }
                List<String> attNames = new ArrayList<>();
                List<Map<String, Object>> attFiles = new ArrayList<>();
                for (JsonNode att : m.path("attachments")) {
                    String fn = att.path("fileName").asText(null);
                    if (fn != null && !fn.isBlank()) {
                        attNames.add(fn);
                        long attId = att.path("id").asLong(0);
                        if (attId > 0) {
                            Map<String, Object> f = new LinkedHashMap<>();
                            f.put("name", fn);
                            f.put("download", downloadMeta("CRM", "crm-group-attachment", "attachmentId", attId, null, null));
                            attFiles.add(f);
                        }
                    }
                }
                if (!attNames.isEmpty()) {
                    fields.add(field("附件", String.join("、", attNames)));
                }
                entry.put("fields", fields);
                if (!attFiles.isEmpty()) {
                    entry.put("attachments", attFiles);
                }
                entries.add(entry);
            }
            if (entries.isEmpty()) {
                return;
            }
            Map<String, Object> grp = new LinkedHashMap<>();
            grp.put("key", "groupChat");
            grp.put("title", "协作群沟通记录（" + entries.size() + "）");
            grp.put("entries", entries);
            groups.add(grp);
        } catch (Exception e) {
            log.warn("[boss-group-chat] 读取协作群记录失败 bizKey={}: {}", bizKey, e.getMessage());
        }
    }

    /**
     * EPC 阶段弹窗数据（不改 EPC）：boss 用 EPC 账号登录 EPC 业务接口，按 stageCode 实时拉取
     * 该阶段在 EPC 系统「阶段资料」弹窗里的内容，拼成 group/entries 形状给前端折叠列表展示。
     * 数据都落到对应节点：立项筹备→项目团队、工程设计→设计类附件、采购→预算+采购单、
     * 设备制造→检测记录+制造类附件、现场施工→施工日志+外出日志、竣工验收→竣工资料清单、售后→维修工单。
     * 原来每个 EPC 节点都一样的「项目附件资料」拆开：只保留本阶段分类的附件。
     */
    @SuppressWarnings("unchecked")
    private void fillEpcStageData(Map<String, Object> res, String projectNo, String stageCode) {
        if (projectNo == null || projectNo.isBlank()) {
            return;
        }
        String code = stageCode == null ? "" : stageCode.trim().toUpperCase(java.util.Locale.ROOT);
        Object record = res.get("record");
        if (!(record instanceof Map<?, ?>)) {
            return;
        }
        Map<String, Object> rec = (Map<String, Object>) record;
        List<Map<String, Object>> groups = (List<Map<String, Object>>) rec.get("groups");
        if (groups == null) {
            groups = new ArrayList<>();
            rec.put("groups", groups);
        }
        try {
            Long projectId = epcProjectId(projectNo);
            if (projectId == null) {
                return;
            }
            // 先按阶段过滤项目附件（去掉原来每个节点都一样的 13 条）
            List<Map<String, Object>> stageAttachments = epcAttachmentsForStage(projectId, code);
            // 移除旧的泛化 attachments group，后面按阶段重新追加
            groups.removeIf(g -> "attachments".equals(String.valueOf(g.get("key"))));
            // 丰富「项目基础信息」：补上 EPC 弹窗顶部展示的字段 + 该阶段的制造/施工方式
            enrichEpcProjectGroup(groups, projectId, code);

            switch (code) {
                case "INITIATION" -> {
                    JsonNode team = epcBizClient.get("/project/projects/" + projectId + "/team", null);
                    if (team != null && team.isArray() && !team.isEmpty()) {
                        List<Map<String, Object>> entries = new ArrayList<>();
                        int i = 0;
                        for (JsonNode t : team) {
                            String slot = t.path("slotName").asText("");
                            String userName = t.path("userName").asText("");
                            String empNo = t.path("employeeNo").asText("");
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("key", "team-" + i);
                            entry.put("title", slot);
                            entry.put("tag", userName);
                            List<Map<String, Object>> fields = new ArrayList<>();
                            fields.add(field("岗位", slot));
                            if (!userName.isBlank()) {
                                fields.add(field("人员", empNo.isBlank() ? userName : userName + "（" + empNo + "）"));
                            }
                            entry.put("fields", fields);
                            entries.add(entry);
                            i++;
                        }
                        groups.add(epcGroup("team", "项目团队（" + entries.size() + "）", entries));
                    }
                }
                case "DESIGN_DONE" -> {
                    if (!stageAttachments.isEmpty()) {
                        groups.add(epcGroup("attachments", "设计相关资料（" + stageAttachments.size() + "）", stageAttachments));
                    }
                }
                case "PROCUREMENT" -> {
                    // 项目预算（需项目经理/总经理账号）
                    JsonNode budget = epcBizClient.getAsPm("/project/projects/" + projectId + "/budget?stageView=true", null);
                    if (budget != null && !budget.isMissingNode() && !budget.isNull()) {
                        List<Map<String, Object>> fields = new ArrayList<>();
                        if (!budget.path("versionNo").isMissingNode()) {
                            fields.add(field("版本", "V" + budget.path("versionNo").asInt()));
                        }
                        if (!budget.path("status").isMissingNode()) {
                            fields.add(field("状态", epcBudgetStatus(budget.path("status").asText(""))));
                        }
                        if (!budget.path("totalAmount").isMissingNode()) {
                            fields.add(field("预算总额", budget.path("totalAmount").asText("")));
                        }
                        if (!budget.path("approvedByName").isMissingNode()) {
                            fields.add(field("审批人", budget.path("approvedByName").asText("")));
                        }
                        if (!budget.path("approvedAt").isMissingNode()) {
                            fields.add(field("审批时间", budget.path("approvedAt").asText("")));
                        }
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("key", "budget");
                        entry.put("title", "项目预算");
                        entry.put("tag", "V" + budget.path("versionNo").asInt());
                        entry.put("fields", fields);
                        long oaId = budget.path("oaAttachmentId").asLong(0);
                        if (oaId > 0) {
                            entry.put("download", downloadMeta("EPC", "epc-voucher", "voucherId", oaId, null, null));
                        }
                        List<Map<String, Object>> single = new ArrayList<>();
                        single.add(entry);
                        groups.add(epcGroup("budget", "项目预算", single));
                    }
                    // 采购单
                    JsonNode po = epcBizClient.get("/purchase-orders", Map.of("projectId", String.valueOf(projectId), "pageNo", "1", "pageSize", "50"));
                    if (po != null && po.path("list").isArray() && !po.path("list").isEmpty()) {
                        List<Map<String, Object>> entries = new ArrayList<>();
                        int i = 0;
                        for (JsonNode o : po.path("list")) {
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("key", "po-" + (o.path("id").asText("0") + "-" + i));
                            entry.put("title", o.path("orderNo").asText("采购单"));
                            if (!o.path("supplier").isMissingNode() && !o.path("supplier").isNull()) {
                                entry.put("tag", o.path("supplier").asText(""));
                            }
                            List<Map<String, Object>> fields = new ArrayList<>();
                            fields.add(field("采购单号", o.path("orderNo").asText("")));
                            if (!o.path("supplier").isMissingNode() && !o.path("supplier").isNull()) {
                                fields.add(field("供应商", o.path("supplier").asText("")));
                            }
                            if (!o.path("orderDate").isMissingNode() && !o.path("orderDate").isNull()) {
                                fields.add(field("采购日期", o.path("orderDate").asText("")));
                            }
                            if (!o.path("totalAmount").isMissingNode()) {
                                fields.add(field("金额", o.path("totalAmount").asText("")));
                            }
                            if (!o.path("content").isMissingNode() && !o.path("content").isNull()) {
                                fields.add(field("内容", o.path("content").asText("")));
                            }
                            if (!o.path("remark").isMissingNode() && !o.path("remark").isNull()) {
                                fields.add(field("备注", o.path("remark").asText("")));
                            }
                            if (!o.path("createdAt").isMissingNode()) {
                                fields.add(field("创建时间", o.path("createdAt").asText("")));
                            }
                            entry.put("fields", fields);
                            // 采购单附件（每条可下载）：/purchase-orders/{orderId}/attachments
                            long orderId = o.path("id").asLong(0);
                            if (orderId > 0) {
                                JsonNode atts = epcBizClient.get("/purchase-orders/" + orderId + "/attachments", null);
                                if (atts != null && atts.isArray() && !atts.isEmpty()) {
                                    List<Map<String, Object>> files = new ArrayList<>();
                                    for (JsonNode a : atts) {
                                        long attId = a.path("id").asLong(0);
                                        String attName = a.path("fileName").asText("附件");
                                        if (attId <= 0) {
                                            continue;
                                        }
                                        Map<String, Object> f = new LinkedHashMap<>();
                                        f.put("name", attName);
                                        f.put("download", downloadMeta("EPC", "epc-purchase-attachment",
                                                "orderId", orderId, "attachmentId", attId));
                                        files.add(f);
                                    }
                                    if (!files.isEmpty()) {
                                        entry.put("attachments", files);
                                    }
                                }
                            }
                            entries.add(entry);
                            i++;
                        }
                        groups.add(epcGroup("purchaseOrders", "采购单（" + entries.size() + "）", entries));
                    }
                }
                case "FACTORY_INTEGRATION" -> {
                    if (!stageAttachments.isEmpty()) {
                        groups.add(epcGroup("attachments", "制造相关资料（" + stageAttachments.size() + "）", stageAttachments));
                    }
                    // 气密/水压检测记录
                    JsonNode pt = epcBizClient.get("/integration/pressure-tests",
                            Map.of("projectId", String.valueOf(projectId), "pageNo", "1", "pageSize", "100"));
                    if (pt != null && pt.path("list").isArray() && !pt.path("list").isEmpty()) {
                        List<Map<String, Object>> entries = new ArrayList<>();
                        int i = 0;
                        for (JsonNode t : pt.path("list")) {
                            String testType = t.path("testType").asText("");
                            String testDate = t.path("testDate").asText("");
                            String result = t.path("result").asText("");
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("key", "pt-" + t.path("id").asText(String.valueOf(i)));
                            entry.put("title", epcPressureTestTitle(testType) + " · " + (testDate.isBlank() ? "—" : testDate));
                            entry.put("tag", epcPressureResult(result));
                            List<Map<String, Object>> fields = new ArrayList<>();
                            fields.add(field("检测单号", t.path("testNo").asText("")));
                            fields.add(field("检测类型", epcPressureTestTitle(testType)));
                            if (!t.path("equipmentNo").isMissingNode()) {
                                fields.add(field("设备编号", t.path("equipmentNo").asText("")));
                            }
                            if (!t.path("equipmentModel").isMissingNode() && !t.path("equipmentModel").isNull()) {
                                fields.add(field("设备型号", t.path("equipmentModel").asText("")));
                            }
                            if (!t.path("testPressure").isMissingNode()) {
                                fields.add(field("实测压力", t.path("testPressure").asText("")));
                            }
                            if (!t.path("holdSeconds").isMissingNode()) {
                                fields.add(field("保压时间（秒）", t.path("holdSeconds").asText("")));
                            }
                            fields.add(field("检测日期", testDate));
                            fields.add(field("检测结果", epcPressureResult(result)));
                            fields.add(field("状态", epcPressureStatus(t.path("status").asText(""))));
                            if (!t.path("inspectorName").isMissingNode() && !t.path("inspectorName").isNull()) {
                                fields.add(field("检测人", t.path("inspectorName").asText("")));
                            }
                            if (!t.path("defectDescription").isMissingNode() && !t.path("defectDescription").isNull()) {
                                fields.add(field("缺陷描述", t.path("defectDescription").asText("")));
                            }
                            if (!t.path("disposition").isMissingNode() && !t.path("disposition").isNull()) {
                                fields.add(field("处理意见", t.path("disposition").asText("")));
                            }
                            entry.put("fields", fields);
                            // 检测记录附件（可下载）：/integration/pressure-tests/{id}/attachments
                            long ptId = t.path("id").asLong(0);
                            if (ptId > 0) {
                                JsonNode pts = t.path("attachments");
                                if (pts == null || !pts.isArray() || pts.isEmpty()) {
                                    pts = epcBizClient.get("/integration/pressure-tests/" + ptId + "/attachments", null);
                                }
                                if (pts != null && pts.isArray() && !pts.isEmpty()) {
                                    List<Map<String, Object>> files = new ArrayList<>();
                                    for (JsonNode a : pts) {
                                        long attId = a.path("id").asLong(0);
                                        String attName = a.path("fileName").asText("附件");
                                        if (attId <= 0) {
                                            continue;
                                        }
                                        Map<String, Object> f = new LinkedHashMap<>();
                                        f.put("name", attName);
                                        f.put("download", downloadMeta("EPC", "epc-pressure-attachment",
                                                "attachmentId", attId, null, null));
                                        files.add(f);
                                    }
                                    if (!files.isEmpty()) {
                                        entry.put("attachments", files);
                                    }
                                }
                            }
                            entries.add(entry);
                            i++;
                        }
                        groups.add(epcGroup("pressureTests", "气密 / 水压检测记录（" + entries.size() + "）", entries));
                    }
                }
                case "SITE_COMMISSIONED" -> {
                    // 施工日志
                    JsonNode sl = epcBizClient.get("/construction/site-logs",
                            Map.of("projectId", String.valueOf(projectId), "pageNo", "1", "pageSize", "50"));
                    if (sl != null && sl.path("list").isArray() && !sl.path("list").isEmpty()) {
                        List<Map<String, Object>> entries = new ArrayList<>();
                        int i = 0;
                        for (JsonNode log : sl.path("list")) {
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("key", "sitelog-" + log.path("id").asText(String.valueOf(i)));
                            entry.put("title", log.path("logDate").asText("") + " · " + log.path("recorderName").asText("—"));
                            entry.put("tag", epcSiteLogStatusLabel(log.path("status").asText("")));
                            List<Map<String, Object>> fields = new ArrayList<>();
                            fields.add(field("日志编号", log.path("logNo").asText("")));
                            fields.add(field("日志日期", log.path("logDate").asText("")));
                            fields.add(field("记录人", log.path("recorderName").asText("")));
                            if (!log.path("workContent").isMissingNode() && !log.path("workContent").isNull()) {
                                fields.add(field("施工内容", log.path("workContent").asText("")));
                            }
                            entry.put("fields", fields);
                            entries.add(entry);
                            i++;
                        }
                        groups.add(epcGroup("siteLogs", "施工日志（" + entries.size() + "）", entries));
                    }
                    // 外出日志（出差每日日志）
                    JsonNode dl = epcBizClient.get("/travel/projects/" + projectId + "/day-logs", null);
                    if (dl != null && dl.isArray() && !dl.isEmpty()) {
                        List<Map<String, Object>> entries = new ArrayList<>();
                        int i = 0;
                        for (JsonNode day : dl) {
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("key", "travel-" + i);
                            entry.put("title", day.path("date").asText("") + " · " + day.path("userName").asText("—"));
                            entry.put("tag", day.path("statusLabel").asText(""));
                            List<Map<String, Object>> fields = new ArrayList<>();
                            fields.add(field("日期", day.path("date").asText("")));
                            fields.add(field("人员", day.path("userName").asText("")));
                            fields.add(field("出差单号", day.path("applyNo").asText("")));
                            if (!day.path("workContent").isMissingNode() && !day.path("workContent").isNull()) {
                                fields.add(field("施工内容", day.path("workContent").asText("")));
                            }
                            entry.put("fields", fields);
                            entries.add(entry);
                            i++;
                        }
                        groups.add(epcGroup("travelLogs", "外出日志（" + entries.size() + "）", entries));
                    }
                }
                case "ACCEPTANCE" -> {
                    // 竣工资料清单
                    JsonNode deliv = epcBizClient.get("/acceptance/projects/" + projectId + "/deliverables", null);
                    if (deliv != null && deliv.path("categories").isArray() && !deliv.path("categories").isEmpty()) {
                        List<Map<String, Object>> entries = new ArrayList<>();
                        int i = 0;
                        for (JsonNode c : deliv.path("categories")) {
                            JsonNode docs = c.path("docs");
                            if (!docs.isArray()) {
                                continue;
                            }
                            for (JsonNode doc : docs) {
                                Map<String, Object> entry = new LinkedHashMap<>();
                                entry.put("key", "deliv-" + doc.path("id").asText(String.valueOf(i)));
                                entry.put("title", doc.path("title").asText(doc.path("fileName").asText("")));
                                entry.put("tag", c.path("categoryName").asText(""));
                                List<Map<String, Object>> fields = new ArrayList<>();
                                fields.add(field("资料名称", doc.path("title").asText("")));
                                fields.add(field("文件名", doc.path("fileName").asText("")));
                                fields.add(field("分类", c.path("categoryName").asText("")));
                                if (!doc.path("sourceType").isMissingNode()) {
                                    fields.add(field("来源类型", epcArchiveSourceTypeLabel(doc.path("sourceType").asText(""))));
                                }
                                if (!doc.path("sourceNo").isMissingNode() && !doc.path("sourceNo").isNull()) {
                                    fields.add(field("来源单号", doc.path("sourceNo").asText("")));
                                }
                                if (!doc.path("collectedAt").isMissingNode()) {
                                    fields.add(field("归集时间", doc.path("collectedAt").asText("")));
                                }
                                entry.put("fields", fields);
                                long docId = doc.path("id").asLong(0);
                                if (docId > 0) {
                                    entry.put("download", downloadMeta("EPC", "epc-deliverable",
                                            "docId", docId, null, null));
                                }
                                entries.add(entry);
                                i++;
                            }
                        }
                        if (!entries.isEmpty()) {
                            groups.add(epcGroup("deliverables", "竣工资料清单（" + entries.size() + "）", entries));
                        }
                    }
                }
                case "AFTER_SALE" -> {
                    JsonNode orders = epcBizClient.get("/service/orders",
                            Map.of("projectId", String.valueOf(projectId), "page", "1", "size", "50"));
                    if (orders != null && orders.path("list").isArray() && !orders.path("list").isEmpty()) {
                        List<Map<String, Object>> entries = new ArrayList<>();
                        int i = 0;
                        for (JsonNode o : orders.path("list")) {
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("key", "so-" + o.path("id").asText(String.valueOf(i)));
                            entry.put("title", o.path("orderNo").asText("维修工单"));
                            entry.put("tag", epcServiceOrderStatusLabel(o.path("status").asText("")));
                            List<Map<String, Object>> fields = new ArrayList<>();
                            fields.add(field("工单号", o.path("orderNo").asText("")));
                            if (!o.path("status").isMissingNode()) {
                                fields.add(field("状态", epcServiceOrderStatusLabel(o.path("status").asText(""))));
                            }
                            if (!o.path("serviceType").isMissingNode()) {
                                fields.add(field("类型", epcServiceTypeLabel(o.path("serviceType").asText(""))));
                            }
                            if (!o.path("reporterName").isMissingNode() && !o.path("reporterName").isNull()) {
                                fields.add(field("上报人", o.path("reporterName").asText("")));
                            }
                            if (!o.path("occurredAt").isMissingNode() && !o.path("occurredAt").isNull()) {
                                fields.add(field("发生时间", o.path("occurredAt").asText("")));
                            }
                            entry.put("fields", fields);
                            entries.add(entry);
                            i++;
                        }
                        groups.add(epcGroup("serviceOrders", "售后维修工单（" + entries.size() + "）", entries));
                    }
                }
                default -> {
                    // 其它阶段：仅保留 project，不再重复项目附件
                }
            }
        } catch (Exception e) {
            log.warn("[boss-epc-stage] 读取 EPC 阶段资料失败 projectNo={} stage={}: {}", projectNo, code, e.getMessage());
        }
    }

    /** EPC 项目 id：用 BOSS 签名调 EPC 的 /integration/v1/projects/query 拿 id。 */
    private Long epcProjectId(String projectNo) {
        try {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("epcProjectNo", projectNo);
            JsonNode data = signClient.post("EPC", "/integration/v1/projects/query", q, "boss.project.query");
            if (data == null || data.isMissingNode() || data.isNull()) {
                return null;
            }
            long id = data.path("id").asLong(0);
            return id > 0 ? id : null;
        } catch (Exception e) {
            log.warn("[boss-epc-stage] 查 EPC 项目 id 失败 projectNo={}: {}", projectNo, e.getMessage());
            return null;
        }
    }

    /** 按阶段过滤 EPC 项目附件（设计类/制造类/施工类），返回 entries；其它阶段返回空。 */
    private List<Map<String, Object>> epcAttachmentsForStage(Long projectId, String stageCode) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (projectId == null) {
            return out;
        }
        java.util.Set<String> categories = epcCategoriesOf(stageCode);
        if (categories.isEmpty()) {
            return out;
        }
        JsonNode atts = epcBizClient.get("/project/projects/" + projectId + "/attachments", null);
        if (atts == null || !atts.isArray()) {
            return out;
        }
        int i = 0;
        for (JsonNode cat : atts) {
            String code = cat.path("categoryCode").asText("");
            if (!categories.contains(code)) {
                continue;
            }
            String categoryName = cat.path("categoryName").asText(code);
            for (JsonNode f : cat.path("files")) {
                String fileName = f.path("fileName").asText("");
                for (JsonNode v : f.path("versions")) {
                    if (!v.path("latest").asBoolean(true)) {
                        continue;
                    }
                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("key", "att-" + (v.path("id").asText("") + "-" + i));
                    entry.put("title", fileName);
                    entry.put("tag", categoryName);
                    List<Map<String, Object>> fields = new ArrayList<>();
                    fields.add(field("文件名称", fileName));
                    fields.add(field("分类", categoryName));
                    if (!v.path("uploadedByName").isMissingNode() && !v.path("uploadedByName").isNull()) {
                        fields.add(field("上传人", v.path("uploadedByName").asText("")));
                    }
                    if (!v.path("uploadedAt").isMissingNode() && !v.path("uploadedAt").isNull()) {
                        fields.add(field("上传时间", v.path("uploadedAt").asText("")));
                    }
                    entry.put("fields", fields);
                    entry.put("download", epcProjectAttachmentDownload(projectId, v.path("id").asLong()));
                    out.add(entry);
                    i++;
                }
            }
        }
        return out;
    }

    /** 下载标识：{system:"EPC", kind:"epc-project-attachment", projectId, attachmentId}。 */
    private static Map<String, Object> epcProjectAttachmentDownload(Long projectId, long attachmentId) {
        if (attachmentId <= 0) {
            return null;
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("system", "EPC");
        d.put("kind", "epc-project-attachment");
        d.put("projectId", projectId);
        d.put("attachmentId", attachmentId);
        return d;
    }

    private static Map<String, Object> downloadMeta(String system, String kind, String k1, Object v1, String k2, Object v2) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("system", system);
        d.put("kind", kind);
        if (k1 != null && v1 != null) {
            d.put(k1, v1);
        }
        if (k2 != null && v2 != null) {
            d.put(k2, v2);
        }
        return d;
    }

    private static java.util.Set<String> epcCategoriesOf(String stageCode) {
        if ("DESIGN_DONE".equals(stageCode) || "ACCEPTANCE".equals(stageCode)) {
            return java.util.Set.of("TECH_AGREEMENT", "PROCESS_FLOW_DIAGRAM", "PROCESS_DRAWING",
                    "EQUIPMENT_QUOTE_LIST", "EQUIPMENT_MANUFACTURE_LIST", "ELECTRICAL_SCHEMATIC",
                    "OPERATION_MANUAL", "SPECIAL_EQUIPMENT_CERT", "MAINTENANCE_MANUAL", "COMMISSIONING_REPORT");
        }
        if ("FACTORY_INTEGRATION".equals(stageCode)) {
            return java.util.Set.of("MANUFACTURE_MODE_VOUCHER", "AIR_TIGHT_TEST_RECORD", "WATER_PRESSURE_TEST_RECORD");
        }
        if ("SITE_COMMISSIONED".equals(stageCode)) {
            return java.util.Set.of("CONSTRUCTION_MODE_VOUCHER", "SITE_LOG_CLOCK");
        }
        return java.util.Set.of();
    }

    private static Map<String, Object> epcGroup(String key, String title, List<Map<String, Object>> entries) {
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("key", key);
        g.put("title", title);
        g.put("entries", entries);
        return g;
    }

    /**
     * 丰富 EPC 的「项目基础信息」group：补上 EPC 阶段弹窗顶部展示的字段（项目来源/项目类型/合同金额/
     * 签订日期/计划开工日/现场地址/业主联系人/工程范围/备注），以及该阶段的方式字段
     * （设备制造→制造方式+外包说明；现场施工→施工方式+进度/外包说明）。
     */
    @SuppressWarnings("unchecked")
    private void enrichEpcProjectGroup(List<Map<String, Object>> groups, Long projectId, String stageCode) {
        Map<String, Object> project = null;
        for (Map<String, Object> g : groups) {
            if ("project".equals(String.valueOf(g.get("key")))) {
                project = g;
                break;
            }
        }
        if (project == null) {
            return;
        }
        List<Map<String, Object>> fields = (List<Map<String, Object>>) project.get("fields");
        if (fields == null) {
            fields = new ArrayList<>();
            project.put("fields", fields);
        }
        JsonNode d = epcBizClient.get("/project/projects/" + projectId, null);
        if (d == null || d.isMissingNode() || d.isNull()) {
            return;
        }
        addEpField(fields, "项目来源", epcSourceLabel(d.path("projectSource").asText("")));
        addEpField(fields, "项目类型", epcProjectTypeLabel(d.path("projectType").asText("")));
        addEpField(fields, "合同金额", d.hasNonNull("contractAmount") ? "¥" + d.path("contractAmount").asText("") : null);
        addEpField(fields, "签订日期", d.path("signedDate").asText(""));
        addEpField(fields, "计划开工日", d.path("plannedStartDate").asText(""));
        addEpField(fields, "现场地址", d.path("siteAddress").asText(""));
        addEpField(fields, "业主联系人", joinContact(d.path("ownerContact").asText(""), d.path("ownerPhone").asText("")));
        addEpField(fields, "工程范围", d.path("scopeText").asText(""));
        addEpField(fields, "备注", d.path("remark").asText(""));
        if ("FACTORY_INTEGRATION".equals(stageCode)) {
            String mode = d.path("manufactureMode").asText("");
            addEpField(fields, "制造方式", epcModeLabel(mode));
            if ("OUTSOURCED".equals(mode)) {
                addEpField(fields, "外包说明", d.path("manufactureOutsourceRemark").asText(""));
            }
        } else if ("SITE_COMMISSIONED".equals(stageCode)) {
            String mode = d.path("constructionMode").asText("");
            addEpField(fields, "施工方式", epcModeLabel(mode));
            if ("SELF".equals(mode)) {
                addEpField(fields, "工作进度", d.path("constructionWorkProgress").asText(""));
            } else if ("OUTSOURCED".equals(mode)) {
                addEpField(fields, "外包说明", d.path("constructionOutsourceRemark").asText(""));
            }
        }
    }

    private static void addEpField(List<Map<String, Object>> fields, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        String v = value.trim();
        if ("—".equals(v)) {
            return;
        }
        for (Map<String, Object> f : fields) {
            if (label.equals(f.get("label"))) {
                return; // 已有该字段就不重复
            }
        }
        fields.add(field(label, v));
    }

    private static String joinContact(String name, String phone) {
        String n = name == null ? "" : name.trim();
        String p = phone == null ? "" : phone.trim();
        if (n.isEmpty() && p.isEmpty()) {
            return null;
        }
        return p.isEmpty() ? n : (n.isEmpty() ? p : n + " " + p);
    }

    private static String epcSourceLabel(String s) {
        if (s == null || s.isBlank()) return null;
        return "CRM_AUTO".equals(s) ? "销售移交（CRM）" : ("NEW".equals(s) ? "工程部自建" : s);
    }

    private static String epcProjectTypeLabel(String s) {
        if (s == null || s.isBlank()) return null;
        return switch (s) {
            case "EPC" -> "EPC 总包";
            case "EQUIPMENT_SET" -> "成套集成";
            case "MANUFACTURE" -> "制造";
            case "SALES" -> "设备销售";
            default -> s;
        };
    }

    private static String epcModeLabel(String s) {
        if (s == null) return null;
        return switch (s) {
            case "SELF" -> "自制";
            case "OUTSOURCED" -> "外包";
            default -> s;
        };
    }

    private static String epcBudgetStatus(String s) {
        if (s == null) return "";
        return switch (s) {
            case "ACTIVE" -> "已生效";
            case "APPROVED" -> "已审批";
            case "PENDING" -> "待审批";
            case "DRAFT" -> "草稿";
            default -> s;
        };
    }

    private static String epcPressureTestTitle(String type) {
        if (type == null) return "检测";
        return switch (type) {
            case "AIR_TIGHT" -> "气密检测";
            case "WATER_PRESSURE" -> "水压检测";
            default -> type;
        };
    }

    private static String epcPressureResult(String r) {
        if (r == null) return "";
        return switch (r) {
            case "PASS" -> "合格";
            case "FAIL" -> "不合格";
            default -> r;
        };
    }

    private static String epcPressureStatus(String s) {
        if (s == null) return "";
        return switch (s) {
            case "PASSED" -> "已通过";
            case "FAILED" -> "未通过";
            case "REVIEW" -> "待复核";
            case "DRAFT" -> "草稿";
            default -> s;
        };
    }

    /** 竣工资料「来源类型」中文（对齐 EPC 前端 archiveSource.ts 的映射表）。 */
    private static String epcArchiveSourceTypeLabel(String s) {
        if (s == null || s.isBlank()) return "";
        return switch (s) {
            case "MANUAL_UPLOAD" -> "手工上传";
            case "PROJECT_ATTACHMENT" -> "技术资料";
            case "ACCEPTANCE_SHEET" -> "验收单";
            case "VARIATION_ATTACHMENT" -> "工程变更";
            case "MATERIAL_CERTIFICATE" -> "材质证明/合格证";
            case "SITE_MEDIA" -> "现场影像";
            case "SITE_LOG" -> "施工日志";
            case "SAFETY_BRIEFING" -> "安全交底";
            case "PRESSURE_TEST" -> "气密/水压自检";
            case "COMMISSIONING_REPORT" -> "调试报告";
            default -> s;
        };
    }

    /** 施工日志状态中文（EPC SiteLog：DRAFT 草稿 / CONFIRMED 已确认）。 */
    private static String epcSiteLogStatusLabel(String s) {
        if (s == null || s.isBlank()) return "";
        return switch (s) {
            case "DRAFT" -> "草稿";
            case "CONFIRMED" -> "已确认";
            case "SUBMITTED" -> "已提交";
            case "REJECTED" -> "已驳回";
            default -> s;
        };
    }

    /** 售后维修工单状态中文（EPC ServiceOrderStatus.labelOf）。 */
    private static String epcServiceOrderStatusLabel(String s) {
        if (s == null || s.isBlank()) return "";
        return switch (s) {
            case "PENDING_ASSIGN" -> "待派单";
            case "HANDLING" -> "处理中";
            case "HANDLED" -> "待验收";
            case "CLOSED" -> "已完成";
            default -> s;
        };
    }

    /** 售后维修类型中文（EPC ServiceOrderService.serviceTypeLabel）。 */
    private static String epcServiceTypeLabel(String s) {
        if (s == null || s.isBlank()) return "";
        return switch (s) {
            case "QUALITY" -> "质量问题";
            case "MAINTENANCE_DAILY" -> "日常保养";
            case "TRAINING" -> "培训";
            case "SPARE_PART" -> "备件";
            case "ONSITE" -> "现场";
            case "WARRANTY" -> "质保维修";
            case "PAID" -> "有偿维修";
            case "MAINTENANCE" -> "周期保养";
            case "SITE_SURVEY" -> "现场勘探";
            case "PLAN_DESIGN" -> "方案设计";
            case "REPAIR" -> "异常问题现场处理";
            case "MEMBRANE" -> "换膜";
            case "INSTALL" -> "安装调试";
            case "OTHER" -> "其他";
            case "CLEANING" -> "化学清洗";
            case "REVISIT" -> "售后回访";
            case "ONSITE_COMM" -> "现场交流";
            case "ONLINE_ANALYSIS" -> "线上分析";
            case "WATER_SAMPLE" -> "外出送水样";
            case "TECH_ASSIST" -> "技术请求";
            case "ENGINEERING_SUPPORT" -> "工程支援";
            default -> s;
        };
    }

    private static String senderLabel(String segment, String source) {
        if ("ENGINEERING".equalsIgnoreCase(segment)) return "工程部";
        if ("TECH".equalsIgnoreCase(segment)) return "技术部";
        if ("SALES".equalsIgnoreCase(segment)) return "销售";
        if ("SYSTEM".equalsIgnoreCase(segment)) return "系统";
        if (source != null && !source.isBlank()) return source;
        return "成员";
    }

    private static Map<String, Object> field(String label, String value) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("label", label);
        f.put("value", value);
        return f;
    }

    private static void markStageMeta(Map<String, Object> res, String stageCode, String stage, String sys, boolean isCurrent) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("system", sys);
        meta.put("stageCode", stageCode != null && !stageCode.isBlank() ? stageCode : stage);
        meta.put("isCurrent", isCurrent);
        res.put("stageMeta", meta);
    }

    /**
     * 统一下载代理：根据前端的下载标识（kind + 数值 id）调到对应源系统的下载接口，返回文件字节。
     * kind 白名单（防 SSRF）：只允许下列几种，路径全部由 boss 拼，不接受任意 URL。
     */
    public SignClient.DownloadResult downloadFile(String kind, Long projectId, Long attachmentId,
                                                  Long docId, Long orderId, Long voucherId, Long archiveId) {
        String k = kind == null ? "" : kind.trim();
        switch (k) {
            case "epc-project-attachment" -> {
                if (projectId == null || projectId <= 0 || attachmentId == null || attachmentId <= 0) {
                    return null;
                }
                return epcBizClient.download("/project/projects/" + projectId + "/attachments/" + attachmentId + "/download");
            }
            case "epc-deliverable" -> {
                if (docId == null || docId <= 0) {
                    return null;
                }
                return epcBizClient.download("/acceptance/deliverables/" + docId + "/download");
            }
            case "epc-purchase-attachment" -> {
                if (orderId == null || orderId <= 0 || attachmentId == null || attachmentId <= 0) {
                    return null;
                }
                return epcBizClient.download("/purchase-orders/" + orderId + "/attachments/" + attachmentId + "/download");
            }
            case "epc-voucher" -> {
                if (voucherId == null || voucherId <= 0) {
                    return null;
                }
                return epcBizClient.download("/cost/vouchers/" + voucherId + "/file");
            }
            case "epc-pressure-attachment" -> {
                if (attachmentId == null || attachmentId <= 0) {
                    return null;
                }
                return epcBizClient.download("/integration/attachments/" + attachmentId + "/download");
            }
            case "crm-quote-material" -> {
                if (archiveId == null || archiveId <= 0) {
                    return null;
                }
                long reader = bossProps.getIntegration().getCrmGroupReaderUserId();
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("crmUserId", reader);
                body.put("id", archiveId);
                return signClient.downloadPost("CRM", "/integration/v1/deliverables/download", body);
            }
            case "crm-group-attachment" -> {
                if (attachmentId == null || attachmentId <= 0) {
                    return null;
                }
                long reader = bossProps.getIntegration().getCrmGroupReaderUserId();
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("crmUserId", reader);
                body.put("attachmentId", attachmentId);
                return signClient.downloadPost("CRM", "/integration/v1/project-groups/attachment/download", body);
            }
            default -> {
                return null;
            }
        }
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
