package com.boss.service;

import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 系统设置：风险阈值（默认值 + 手动调节）、系统注册表、审计日志。 */
@Service
@RequiredArgsConstructor
public class ConfigService {

    private static final Map<String, Object> DEFAULT_THRESHOLDS = defaultThresholds();
    private static final Set<String> NUMERIC_KEYS = Set.of(
            "opportunityStallDays", "paymentOverdueDays", "milestoneLateDays", "costOverBudgetPct",
            "slaOverdueHours", "approvalPendingHours", "feedbackUnrepliedHours", "warningCount");

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    private static Map<String, Object> defaultThresholds() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("opportunityStallDays", 14);
        m.put("paymentOverdueDays", 7);
        m.put("milestoneLateDays", 3);
        m.put("costOverBudgetPct", 5);
        m.put("slaOverdueHours", 24);
        m.put("approvalPendingHours", 24);
        m.put("feedbackUnrepliedHours", 24);
        m.put("warningCount", 0);
        return m;
    }

    public Map<String, Object> getThresholds() {
        List<String> rows = jdbc.queryForList("SELECT config_value FROM boss_config WHERE config_key='thresholds'", String.class);
        Map<String, Object> saved = rows.isEmpty() ? Map.of() : JsonUtil.toMap(rows.get(0));
        Map<String, Object> result = new LinkedHashMap<>(DEFAULT_THRESHOLDS);
        for (String key : NUMERIC_KEYS) {
            Object v = saved.get(key);
            if (v != null) {
                result.put(key, JsonUtil.intVal(v, JsonUtil.intVal(DEFAULT_THRESHOLDS.get(key), 0)));
            }
        }
        return result;
    }

    public Map<String, Object> updateThresholds(Map<String, Object> body) {
        Map<String, Object> next = getThresholds();
        for (String key : NUMERIC_KEYS) {
            if (body.containsKey(key) && body.get(key) != null) {
                int v = JsonUtil.intVal(body.get(key), -1);
                if (v < 0 || v > 100000) {
                    throw new ApiException("阈值 " + key + " 需为 0~100000 之间的整数");
                }
                next.put(key, v);
            }
        }
        jdbc.update("INSERT INTO boss_config (config_key, config_value) VALUES ('thresholds', ?) "
                + "ON DUPLICATE KEY UPDATE config_value = VALUES(config_value)", JsonUtil.toJson(next));
        audit.log("UPDATE_THRESHOLDS", "CONFIG", "thresholds", JsonUtil.toJson(next));
        return next;
    }

    public List<Map<String, Object>> systems(boolean onlyEnabled) {
        String sql = "SELECT system_code, system_name, short_name, description, enabled, sort_order, color, icon, "
                + "base_url, entry_path, health_status, health_message, last_sync_at, last_sync_result, "
                + "last_sync_message, board_updated_at FROM boss_system_registry"
                + (onlyEnabled ? " WHERE enabled = 1" : "") + " ORDER BY sort_order";
        List<Map<String, Object>> rows = jdbc.queryForList(sql);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("systemCode", r.get("system_code"));
            v.put("systemName", r.get("system_name"));
            v.put("shortName", r.get("short_name"));
            v.put("description", r.get("description"));
            v.put("enabled", JsonUtil.intVal(r.get("enabled"), 0) == 1);
            v.put("sortOrder", r.get("sort_order"));
            v.put("color", r.get("color"));
            v.put("icon", r.get("icon"));
            v.put("baseUrl", r.get("base_url"));
            v.put("entryPath", r.get("entry_path"));
            v.put("healthStatus", r.get("health_status"));
            v.put("healthMessage", r.get("health_message"));
            v.put("lastSyncAt", AxisService.fmt(r.get("last_sync_at")));
            v.put("lastSyncResult", r.get("last_sync_result"));
            v.put("lastSyncMessage", r.get("last_sync_message"));
            v.put("boardUpdatedAt", AxisService.fmt(r.get("board_updated_at")));
            out.add(v);
        }
        return out;
    }

    public Map<String, Object> updateSystem(String code, Map<String, Object> body) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_system_registry WHERE system_code = ?", code);
        if (rows.isEmpty()) {
            throw new ApiException(404, "系统不存在");
        }
        Map<String, Object> old = rows.get(0);
        String name = JsonUtil.str(body, "systemName");
        String desc = JsonUtil.str(body, "description");
        String entryPath = JsonUtil.str(body, "entryPath");
        Object enabledObj = body.get("enabled");
        boolean enabled;
        if (enabledObj == null) {
            enabled = JsonUtil.intVal(old.get("enabled"), 0) == 1;
        } else if (enabledObj instanceof Boolean b) {
            enabled = b;
        } else {
            String text = String.valueOf(enabledObj).trim();
            enabled = "true".equalsIgnoreCase(text) || "1".equals(text);
        }
        jdbc.update("UPDATE boss_system_registry SET system_name=?, description=?, entry_path=?, enabled=? WHERE system_code=?",
                name == null ? old.get("system_name") : name,
                desc == null ? old.get("description") : desc,
                entryPath == null ? old.get("entry_path") : entryPath,
                enabled ? 1 : 0, code);
        audit.log("UPDATE_SYSTEM", "SYSTEM", code, "enabled=" + enabled);
        return systems(false).stream().filter(s -> code.equals(s.get("systemCode"))).findFirst().orElse(Map.of());
    }

    public List<Map<String, Object>> auditLogs(int limit) {
        int lim = Math.min(300, Math.max(1, limit));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, actor, action, target_type, target_id, detail, created_at FROM boss_audit_log ORDER BY id DESC LIMIT ?", lim);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", r.get("id"));
            v.put("actor", r.get("actor"));
            v.put("action", r.get("action"));
            v.put("targetType", r.get("target_type"));
            v.put("targetId", r.get("target_id"));
            v.put("detail", r.get("detail"));
            v.put("createdAt", AxisService.fmt(r.get("created_at")));
            out.add(v);
        }
        return out;
    }
}
