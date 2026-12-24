package com.boss.service;

import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 看板与经营总览读取：数据来自同步快照 + BOSS 自身待办。 */
@Service
@RequiredArgsConstructor
public class BoardService {

    private final JdbcTemplate jdbc;
    private final ApprovalService approvalService;
    private final FeedbackService feedbackService;
    private final AnnouncementService announcementService;
    private final ConfigService configService;
    private final SyncService syncService;
    private final AxisService axisService;

    public Map<String, Object> board(String code) {
        String system = code == null ? "" : code.toUpperCase();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_system_registry WHERE system_code = ?", system);
        if (rows.isEmpty()) {
            throw new ApiException(404, "系统不存在");
        }
        Map<String, Object> reg = rows.get(0);
        if (JsonUtil.intVal(reg.get("enabled"), 0) != 1) {
            throw new ApiException(400, "该系统为预留口子，尚未接入数据");
        }
        String json = reg.get("board_json") == null ? null : String.valueOf(reg.get("board_json"));
        Map<String, Object> payload = JsonUtil.toMap(json);
        if (payload.isEmpty()) {
            payload = new LinkedHashMap<>();
            payload.put("meta", Map.of("systemCode", system, "systemName", reg.get("system_name")));
            payload.put("kpis", List.of());
            payload.put("sections", List.of());
            payload.put("risks", List.of());
            payload.put("counts", Map.of());
        }
        Map<String, Object> meta = new LinkedHashMap<>(JsonUtil.toMap(payload.get("meta")));
        meta.put("systemCode", system);
        meta.put("systemName", reg.get("system_name"));
        meta.putIfAbsent("health", reg.get("health_status"));
        meta.put("boardUpdatedAt", AxisService.fmt(reg.get("board_updated_at")));
        meta.put("lastSyncAt", AxisService.fmt(reg.get("last_sync_at")));
        meta.put("lastSyncResult", reg.get("last_sync_result"));
        meta.put("lastSyncMessage", reg.get("last_sync_message"));
        payload.put("meta", meta);
        return payload;
    }

    public Map<String, Object> overview() {
        Map<String, Object> thresholds = configService.getThresholds();
        List<Map<String, Object>> systems = configService.systems(true);
        Map<String, Object> crmKpis = boardKpisSafe("CRM");
        Map<String, Object> epcKpis = boardKpisSafe("EPC");
        Map<String, Object> techKpis = boardKpisSafe("TECH");

        List<Map<String, Object>> risks = collectRisks(thresholds);
        long majorRisks = risks.stream()
                .filter(r -> "HIGH".equals(r.get("level")) || "CRITICAL".equals(r.get("level")))
                .count();
        int pendingDecisions = approvalService.pendingCount();
        Integer feedbackUnread = jdbc.queryForObject(
                "SELECT COUNT(*) FROM boss_feedback_thread WHERE unread_for_boss = 1", Integer.class);

        List<Map<String, Object>> kpis = new ArrayList<>();
        kpis.add(homeKpi("month_signed_amount", "本月签约", crmKpis.get("month_signed_amount"), "CRM", "signed"));
        kpis.add(homeKpi("month_received_amount", "本月回款", crmKpis.get("month_received_amount"), "CRM", "received"));
        kpis.add(homeKpi("active_project_count", "在手项目", epcKpis.get("active_project_count"), "EPC", "projects"));
        kpis.add(simpleKpi("major_risk_count", "重大风险", majorRisks, "项", majorRisks > 0 ? "HIGH" : "NORMAL", "risks"));
        kpis.add(simpleKpi("pending_decision_count", "待我决策", pendingDecisions, "项",
                pendingDecisions > 0 ? "WARN" : "NORMAL", "approvals"));
        kpis.add(simpleKpi("feedback_unread_count", "反馈留言", feedbackUnread == null ? 0 : feedbackUnread, "条",
                feedbackUnread != null && feedbackUnread > 0 ? "WARN" : "NORMAL", "feedback"));

        List<Map<String, Object>> systemCards = new ArrayList<>();
        for (Map<String, Object> reg : systems) {
            String code = String.valueOf(reg.get("systemCode"));
            Map<String, Object> card = new LinkedHashMap<>(reg);
            Map<String, Object> payload = boardPayloadSafe(code);
            Map<String, Object> meta = JsonUtil.toMap(payload.get("meta"));
            card.put("dataAsOf", meta.get("dataAsOf"));
            card.put("health", meta.get("health") != null ? meta.get("health") : reg.get("healthStatus"));
            card.put("refreshIntervalSec", meta.get("refreshIntervalSec"));
            List<Map<String, Object>> kpiHighlights = new ArrayList<>();
            Object k = payload.get("kpis");
            if (k instanceof List<?> list) {
                for (int i = 0; i < Math.min(5, list.size()); i++) {
                    if (list.get(i) instanceof Map<?, ?> m) {
                        Map<String, Object> mm = new LinkedHashMap<>();
                        m.forEach((kk, vv) -> mm.put(String.valueOf(kk), vv));
                        if (mm.containsKey("drill")) {
                            mm.remove("drill");
                        }
                        kpiHighlights.add(mm);
                    }
                }
            }
            card.put("kpiHighlights", kpiHighlights);
            systemCards.add(card);
        }

        Map<String, Object> approvalData = approvalService.list("PENDING", null, null);
        List<Map<String, Object>> pendingList = new ArrayList<>();
        if (approvalData.get("items") instanceof List<?> list) {
            for (int i = 0; i < Math.min(5, list.size()); i++) {
                if (list.get(i) instanceof Map<?, ?> m) {
                    Map<String, Object> mm = new LinkedHashMap<>();
                    m.forEach((kk, vv) -> mm.put(String.valueOf(kk), vv));
                    mm.remove("detail");
                    pendingList.add(mm);
                }
            }
        }
        Map<String, Object> feedbackData = feedbackService.list(null, 1, null, 0, 5);
        List<Map<String, Object>> announcements = new ArrayList<>();
        Object annItems = announcementService.list("PUBLISHED", null, null, 0, 5).get("items");
        if (annItems instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> mm = new LinkedHashMap<>();
                    m.forEach((kk, vv) -> mm.put(String.valueOf(kk), vv));
                    mm.remove("content");
                    announcements.add(mm);
                }
            }
        }
        Integer dispatchOpen = jdbc.queryForObject(
                "SELECT COUNT(*) FROM boss_dispatch WHERE status <> 'DONE'", Integer.class);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", AxisService.fmt(new java.sql.Timestamp(System.currentTimeMillis())));
        out.put("kpis", kpis);
        out.put("systems", systemCards);
        out.put("risks", risks.size() > 12 ? risks.subList(0, 12) : risks);
        out.put("riskTotal", risks.size());
        out.put("pendingApprovals", pendingList);
        out.put("pendingApprovalCount", pendingDecisions);
        out.put("feedbackUnread", feedbackUnread == null ? 0 : feedbackUnread);
        out.put("feedbackThreads", feedbackData.get("total") == null ? 0 : feedbackData.get("total"));
        out.put("feedbackUnreadItems", feedbackData.get("items"));
        out.put("announcements", announcements);
        out.put("axisRecent", axisService.recent(12));
        out.put("axisSummary", axisService.summary());
        out.put("dispatchOpen", dispatchOpen == null ? 0 : dispatchOpen);
        out.put("techKpis", techKpis);
        out.put("sync", syncService.status());
        return out;
    }

    public List<Map<String, Object>> risks() {
        return collectRisks(configService.getThresholds());
    }

    private List<Map<String, Object>> collectRisks(Map<String, Object> thresholds) {
        List<Map<String, Object>> risks = new ArrayList<>();
        List<Map<String, Object>> regs = configService.systems(true);
        for (Map<String, Object> reg : regs) {
            String code = String.valueOf(reg.get("systemCode"));
            Map<String, Object> payload = boardPayloadSafe(code);
            Object raw = payload.get("risks");
            if (raw instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> m) {
                        Map<String, Object> r = new LinkedHashMap<>();
                        m.forEach((k, v) -> r.put(String.valueOf(k), v));
                        r.put("sourceSystem", code);
                        risks.add(r);
                    }
                }
            }
        }
        int approvalHours = JsonUtil.intVal(thresholds.get("approvalPendingHours"), 24);
        int feedbackHours = JsonUtil.intVal(thresholds.get("feedbackUnrepliedHours"), 24);
        try {
            List<Map<String, Object>> oldApprovals = jdbc.queryForList(
                    "SELECT * FROM boss_approval WHERE status='PENDING' AND created_at IS NOT NULL "
                            + "AND created_at < DATE_SUB(NOW(), INTERVAL ? HOUR)", approvalHours);
            for (Map<String, Object> a : oldApprovals) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("level", "MEDIUM");
                r.put("title", "审批超时：" + safe(a.get("title")));
                r.put("detail", "由 " + safe(a.get("applicant_name")) + " 提交，已超过 " + approvalHours + " 小时未审批");
                r.put("owner", "总经理");
                r.put("since", AxisService.fmt(a.get("created_at")));
                r.put("sourceSystem", a.get("source_system"));
                r.put("refType", a.get("approval_type"));
                r.put("refId", a.get("source_id"));
                r.put("kind", "APPROVAL_TIMEOUT");
                risks.add(r);
            }
            List<Map<String, Object>> oldPendingAnn = jdbc.queryForList(
                    "SELECT * FROM boss_announcement WHERE origin_system='BOSS' AND status='PENDING_REVIEW' "
                            + "AND created_at < DATE_SUB(NOW(), INTERVAL ? HOUR)", approvalHours);
            for (Map<String, Object> a : oldPendingAnn) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("level", "MEDIUM");
                r.put("title", "公告待审批超时：" + safe(a.get("title")));
                r.put("detail", "调度台公告待总经理审批已超过 " + approvalHours + " 小时");
                r.put("owner", "总经理");
                r.put("since", AxisService.fmt(a.get("created_at")));
                r.put("sourceSystem", "BOSS");
                r.put("refType", "ANNOUNCEMENT");
                r.put("refId", a.get("id"));
                r.put("kind", "ANNOUNCEMENT_TIMEOUT");
                risks.add(r);
            }
            List<Map<String, Object>> oldFeedback = jdbc.queryForList(
                    "SELECT * FROM boss_feedback_thread WHERE unread_for_boss=1 AND last_message_at IS NOT NULL "
                            + "AND last_message_at < DATE_SUB(NOW(), INTERVAL ? HOUR)", feedbackHours);
            for (Map<String, Object> f : oldFeedback) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("level", "MEDIUM");
                r.put("title", "留言未回复：" + safe(f.get("title")));
                r.put("detail", "来自 " + safe(f.get("source_system")) + " · " + safe(f.get("target_name"))
                        + "，已超过 " + feedbackHours + " 小时未回复");
                r.put("owner", "总经理");
                r.put("since", AxisService.fmt(f.get("last_message_at")));
                r.put("sourceSystem", f.get("source_system"));
                r.put("refType", "FEEDBACK");
                r.put("refId", f.get("id"));
                r.put("kind", "FEEDBACK_TIMEOUT");
                risks.add(r);
            }
        } catch (Exception ignored) {
        }
        risks.sort(Comparator
                .comparingInt((Map<String, Object> r) -> levelWeight(safe(r.get("level"))))
                .thenComparing(r -> safe(r.get("since")), Comparator.reverseOrder()));
        return risks;
    }

    private Map<String, Object> homeKpi(String key, String label, Object kpiObj, String systemCode, String drill) {
        Map<String, Object> src = kpiObj instanceof Map<?, ?> m ? JsonUtil.toMap(m) : Map.of();
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("key", key);
        k.put("label", label);
        k.put("value", src.getOrDefault("value", 0));
        k.put("unit", src.getOrDefault("unit", "元"));
        k.put("display", src.get("display") != null ? src.get("display") : formatAmount(src.get("value")));
        k.put("target", src.get("target"));
        k.put("targetRate", src.get("targetRate"));
        k.put("trend", src.get("trend"));
        k.put("severity", src.get("severity") == null ? "NORMAL" : src.get("severity"));
        k.put("systemCode", systemCode);
        k.put("drill", drill);
        k.put("hasData", !src.isEmpty());
        return k;
    }

    private Map<String, Object> simpleKpi(String key, String label, long value, String unit, String severity, String drill) {
        Map<String, Object> k = new LinkedHashMap<>();
        k.put("key", key);
        k.put("label", label);
        k.put("value", value);
        k.put("unit", unit);
        k.put("display", String.valueOf(value));
        k.put("severity", severity);
        k.put("drill", drill);
        k.put("systemCode", "BOSS");
        k.put("hasData", true);
        return k;
    }

    public Map<String, Object> kpiByKey(String system, String key) {
        Object k = boardKpisSafe(system).get(key);
        return k instanceof Map<?, ?> m ? JsonUtil.toMap(m) : Map.of();
    }

    private Map<String, Object> boardKpisSafe(String code) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> payload = boardPayloadSafe(code);
        Object kpis = payload.get("kpis");
        if (kpis instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> mm = new LinkedHashMap<>();
                    m.forEach((k, v) -> mm.put(String.valueOf(k), v));
                    String key = mm.get("key") == null ? null : String.valueOf(mm.get("key"));
                    if (key != null) {
                        out.put(key, mm);
                    }
                }
            }
        }
        return out;
    }

    private Map<String, Object> boardPayloadSafe(String code) {
        try {
            List<String> rows = jdbc.queryForList(
                    "SELECT board_json FROM boss_system_registry WHERE system_code = ? AND enabled = 1",
                    String.class, code);
            if (rows.isEmpty() || rows.get(0) == null) {
                return Map.of();
            }
            return JsonUtil.toMap(rows.get(0));
        } catch (Exception e) {
            return Map.of();
        }
    }

    /** 供小澈检索使用的统一搜索（只读）。 */
    public Map<String, Object> search(String keyword) {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.isEmpty()) {
            return Map.of("keyword", "", "axisEvents", List.of(), "announcements", List.of(),
                    "feedback", List.of(), "approvals", List.of(), "dispatches", List.of());
        }
        String like = "%" + kw + "%";
        List<Map<String, Object>> axis = jdbc.queryForList(
                "SELECT * FROM boss_axis_event WHERE title LIKE ? OR summary LIKE ? OR biz_name LIKE ? OR customer_name LIKE ? "
                        + "OR entity_no LIKE ? OR biz_key LIKE ? ORDER BY occurred_at DESC LIMIT 20",
                like, like, like, like, like, like);
        List<Map<String, Object>> anns = jdbc.queryForList(
                "SELECT id, origin_system, title, status, publisher_name, published_at FROM boss_announcement "
                        + "WHERE title LIKE ? OR content LIKE ? ORDER BY id DESC LIMIT 10", like, like);
        List<Map<String, Object>> fbs = jdbc.queryForList(
                "SELECT id, source_system, title, target_name, status, unread_for_boss, last_message_at FROM boss_feedback_thread "
                        + "WHERE title LIKE ? OR target_name LIKE ? ORDER BY last_message_at DESC LIMIT 10", like, like);
        List<Map<String, Object>> approvals = jdbc.queryForList(
                "SELECT id, source_system, approval_type, title, applicant_name, status, created_at FROM boss_approval "
                        + "WHERE title LIKE ? OR applicant_name LIKE ? OR summary LIKE ? ORDER BY id DESC LIMIT 10",
                like, like, like);
        List<Map<String, Object>> dispatches = jdbc.queryForList(
                "SELECT id, title, owner_name, status, due_date, priority FROM boss_dispatch "
                        + "WHERE title LIKE ? OR content LIKE ? OR owner_name LIKE ? ORDER BY id DESC LIMIT 10",
                like, like, like);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("keyword", kw);
        out.put("axisEvents", axis);
        out.put("announcements", anns);
        out.put("feedback", fbs);
        out.put("approvals", approvals);
        out.put("dispatches", dispatches);
        return out;
    }

    private static int levelWeight(String level) {
        if (level == null) {
            return 3;
        }
        return switch (level.toUpperCase()) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            default -> 3;
        };
    }

    private static String formatAmount(Object value) {
        if (value == null) {
            return "—";
        }
        try {
            double v = Double.parseDouble(String.valueOf(value));
            if (Math.abs(v) >= 100000000) {
                return String.format("%.2f 亿", v / 100000000.0);
            }
            if (Math.abs(v) >= 10000) {
                return String.format("%.2f 万", v / 10000.0);
            }
            return String.format("%.0f", v);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    private static String safe(Object v) {
        return v == null ? "" : String.valueOf(v);
    }
}
