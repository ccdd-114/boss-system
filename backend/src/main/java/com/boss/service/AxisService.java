package com.boss.service;

import com.boss.common.JsonUtil;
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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 业务全轴：事件入库、跨系统关联（仅按显式业务键/合同号/项目号，不做模糊匹配）、查询。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AxisService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;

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
            Object refs = e.get("refs");
            String refsJson = refs == null ? "{}" : JsonUtil.toJson(refs);
            BigDecimal amount = decimal(e.get("amount"));
            Timestamp occurred = parseTs(JsonUtil.str(e, "occurredAt"));
            jdbc.update("INSERT INTO boss_axis_event (source_system, event_id, biz_key, biz_name, customer_name, "
                            + "owner_name, amount, lane, entity_type, entity_id, entity_no, entity_name, event_type, phase, "
                            + "occurred_at, actor, title, summary, status_before, status_after, severity, refs_json, source_url) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) "
                            + "ON DUPLICATE KEY UPDATE biz_key=COALESCE(VALUES(biz_key),biz_key), "
                            + "biz_name=COALESCE(VALUES(biz_name),biz_name), customer_name=COALESCE(VALUES(customer_name),customer_name), "
                            + "owner_name=COALESCE(VALUES(owner_name),owner_name), amount=COALESCE(VALUES(amount),amount), "
                            + "lane=VALUES(lane), entity_no=VALUES(entity_no), entity_name=VALUES(entity_name), "
                            + "event_type=VALUES(event_type), phase=VALUES(phase), occurred_at=VALUES(occurred_at), "
                            + "actor=VALUES(actor), title=VALUES(title), summary=VALUES(summary), "
                            + "status_before=VALUES(status_before), status_after=VALUES(status_after), "
                            + "severity=VALUES(severity), refs_json=VALUES(refs_json), source_url=VALUES(source_url), "
                            + "synced_at=NOW()",
                    system, eventId, JsonUtil.str(e, "bizKey"), JsonUtil.str(e, "bizName"),
                    JsonUtil.str(e, "customerName"), JsonUtil.str(e, "ownerName"), amount, lane,
                    JsonUtil.str(e, "entityType"), JsonUtil.str(e, "entityId"), JsonUtil.str(e, "entityNo"),
                    JsonUtil.str(e, "entityName"), JsonUtil.str(e, "eventType"), JsonUtil.str(e, "phase"),
                    occurred, JsonUtil.str(e, "actor"), JsonUtil.str(e, "title"), JsonUtil.str(e, "summary"),
                    JsonUtil.str(e, "statusBefore"), JsonUtil.str(e, "statusAfter"), JsonUtil.str(e, "severity"),
                    refsJson, JsonUtil.str(e, "sourceUrl"));
            count++;
        }
        return count;
    }

    /** 用 CRM 合同事件里的 contractNo→bizKey、EPC 项目事件的 projectNo→bizKey 补全未关联事件。 */
    public int relink() {
        Map<String, String> contractMap = new LinkedHashMap<>();
        Map<String, String> projectMap = new LinkedHashMap<>();
        List<Map<String, Object>> crmRows = jdbc.queryForList(
                "SELECT biz_key, refs_json FROM boss_axis_event WHERE source_system='CRM' AND biz_key IS NOT NULL");
        for (Map<String, Object> row : crmRows) {
            String bizKey = str(row.get("biz_key"));
            Map<String, Object> refs = JsonUtil.toMap(str(row.get("refs_json")));
            collect(contractMap, refs.get("contractNo"), bizKey);
            collect(contractMap, refs.get("contractNos"), bizKey);
            collect(projectMap, refs.get("projectNo"), bizKey);
        }
        List<Map<String, Object>> epcRows = jdbc.queryForList(
                "SELECT biz_key, refs_json FROM boss_axis_event WHERE source_system='EPC' AND biz_key IS NOT NULL");
        for (Map<String, Object> row : epcRows) {
            String bizKey = str(row.get("biz_key"));
            Map<String, Object> refs = JsonUtil.toMap(str(row.get("refs_json")));
            collect(projectMap, refs.get("projectNo"), bizKey);
            collect(projectMap, str(row.get("biz_key")), bizKey);
            String key = str(row.get("biz_key"));
            if (key != null && key.startsWith("EPC:")) {
                projectMap.putIfAbsent(key.substring(4), bizKey);
            }
        }
        contractMap.values().removeIf(v -> v == null);
        projectMap.values().removeIf(v -> v == null);
        List<Map<String, Object>> unlinked = jdbc.queryForList(
                "SELECT id, source_system, refs_json FROM boss_axis_event WHERE biz_key IS NULL");
        int fixed = 0;
        for (Map<String, Object> row : unlinked) {
            Map<String, Object> refs = JsonUtil.toMap(str(row.get("refs_json")));
            String bizKey = null;
            String contractNo = firstStr(refs.get("contractNo"));
            if (contractNo != null && contractMap.containsKey(contractNo)) {
                bizKey = contractMap.get(contractNo);
            }
            if (bizKey == null) {
                String projectNo = firstStr(refs.get("projectNo"));
                if (projectNo != null && projectMap.containsKey(projectNo)) {
                    bizKey = projectMap.get(projectNo);
                }
            }
            if (bizKey == null) {
                String opportunityNo = firstStr(refs.get("opportunityNo"));
                if (opportunityNo != null) {
                    bizKey = opportunityNo;
                }
            }
            if (bizKey != null) {
                jdbc.update("UPDATE boss_axis_event SET biz_key = ? WHERE id = ?", bizKey, row.get("id"));
                fixed++;
            }
        }
        if (fixed > 0) {
            jdbc.update("UPDATE boss_axis_event e JOIN (SELECT biz_key, MAX(biz_name) biz_name, "
                    + "MAX(customer_name) customer_name, MAX(owner_name) owner_name, MAX(amount) amount "
                    + "FROM boss_axis_event WHERE biz_key IS NOT NULL GROUP BY biz_key) x ON e.biz_key = x.biz_key "
                    + "SET e.biz_name = COALESCE(e.biz_name, x.biz_name), "
                    + "e.customer_name = COALESCE(e.customer_name, x.customer_name), "
                    + "e.owner_name = COALESCE(e.owner_name, x.owner_name), "
                    + "e.amount = COALESCE(e.amount, x.amount) WHERE e.biz_key IS NOT NULL");
        }
        return fixed;
    }

    public Map<String, Object> page(String lane, String bizKey, String system, String keyword,
                                    String since, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (lane != null && !lane.isBlank()) {
            where.append(" AND lane = ?");
            args.add(lane);
        }
        if (bizKey != null && !bizKey.isBlank()) {
            where.append(" AND biz_key = ?");
            args.add(bizKey);
        }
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
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM boss_axis_event" + where, Integer.class, args.toArray());
        int p = Math.max(0, page);
        int s = Math.min(200, Math.max(1, size));
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add(p * s);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_axis_event" + where + " ORDER BY occurred_at DESC, id DESC LIMIT ? OFFSET ?",
                pageArgs.toArray());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", rows.stream().map(this::toView).toList());
        result.put("total", total == null ? 0 : total);
        result.put("page", p);
        result.put("size", s);
        return result;
    }

    public List<Map<String, Object>> recent(int limit) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_axis_event ORDER BY occurred_at DESC, id DESC LIMIT ?", Math.min(100, Math.max(1, limit)));
        return rows.stream().map(this::toView).toList();
    }

    public Map<String, Object> chains(String keyword, int limit) {
        int lim = Math.min(200, Math.max(1, limit));
        StringBuilder sql = new StringBuilder(
                "SELECT biz_key, MAX(biz_name) biz_name, MAX(customer_name) customer_name, "
                        + "MAX(owner_name) owner_name, MAX(amount) amount, COUNT(*) event_count, "
                        + "MAX(occurred_at) last_at, MIN(occurred_at) first_at, "
                        + "COUNT(DISTINCT source_system) system_count, "
                        + "GROUP_CONCAT(DISTINCT lane ORDER BY FIELD(lane,'SALES','TECH','EPC') SEPARATOR ',') lanes "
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
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = new LinkedHashMap<>();
            String bizKey = str(row.get("biz_key"));
            view.put("bizKey", bizKey);
            view.put("bizName", row.get("biz_name"));
            view.put("customerName", row.get("customer_name"));
            view.put("ownerName", row.get("owner_name"));
            view.put("amount", row.get("amount"));
            view.put("eventCount", JsonUtil.intVal(row.get("event_count"), 0));
            view.put("systemCount", JsonUtil.intVal(row.get("system_count"), 0));
            String lanes = str(row.get("lanes"));
            view.put("lanes", lanes == null ? List.of() : List.of(lanes.split(",")));
            view.put("firstAt", fmt(row.get("first_at")));
            view.put("lastAt", fmt(row.get("last_at")));
            List<Map<String, Object>> evs = jdbc.queryForList(
                    "SELECT * FROM boss_axis_event WHERE biz_key = ? ORDER BY occurred_at DESC, id DESC LIMIT 6", bizKey);
            view.put("recentEvents", evs.stream().map(this::toView).toList());
            items.add(view);
        }
        return Map.of("items", items);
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
                        + "MAX(owner_name) owner_name, MAX(amount) amount, COUNT(*) event_count, MAX(occurred_at) last_at "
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

    private Map<String, Object> toView(Map<String, Object> row) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", row.get("id"));
        v.put("sourceSystem", row.get("source_system"));
        v.put("eventId", row.get("event_id"));
        v.put("bizKey", row.get("biz_key"));
        v.put("bizName", row.get("biz_name"));
        v.put("customerName", row.get("customer_name"));
        v.put("ownerName", row.get("owner_name"));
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
        v.put("refs", JsonUtil.toMap(str(row.get("refs_json"))));
        v.put("sourceUrl", row.get("source_url"));
        v.put("linked", row.get("biz_key") != null);
        return v;
    }

    private static String laneOf(String system) {
        return switch (system == null ? "" : system.toUpperCase()) {
            case "CRM" -> "SALES";
            case "TECH" -> "TECH";
            case "EPC" -> "EPC";
            default -> "OTHER";
        };
    }

    private static void collect(Map<String, String> map, Object value, String bizKey) {
        if (value == null || bizKey == null) {
            return;
        }
        if (value instanceof Iterable<?> it) {
            for (Object item : it) {
                collect(map, item, bizKey);
            }
            return;
        }
        String s = String.valueOf(value).trim();
        if (!s.isEmpty()) {
            map.putIfAbsent(s, bizKey);
        }
    }

    private static String firstStr(Object value) {
        if (value instanceof Iterable<?> it) {
            for (Object item : it) {
                String s = firstStr(item);
                if (s != null) {
                    return s;
                }
            }
            return null;
        }
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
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
}
