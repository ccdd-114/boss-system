package com.boss.service;

import com.boss.config.BossProperties;
import com.boss.common.JsonUtil;
import com.boss.integration.SignClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** 三系统数据同步：健康、看板快照、业务轴事件、待审批、公告、留言。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncService {

    private static final List<String> APPROVAL_TYPES = List.of("ANNOUNCEMENT", "MANAGER_TRAVEL");

    private final JdbcTemplate jdbc;
    private final SignClient signClient;
    private final AxisService axisService;
    private final ApprovalService approvalService;
    private final AnnouncementService announcementService;
    private final FeedbackService feedbackService;
    private final BossProperties props;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile long lastRunAt = 0L;
    private volatile String lastRunResult = "NEVER";
    private volatile String lastRunMessage = "";

    @Scheduled(fixedDelayString = "${boss.sync-interval-ms:60000}", initialDelayString = "${boss.sync-initial-delay-ms:8000}")
    public void scheduled() {
        if (!props.isSyncEnabled()) {
            return;
        }
        try {
            syncAll();
        } catch (Exception e) {
            log.warn("[boss-sync] 定时同步异常: {}", e.getMessage());
        }
    }

    public Map<String, Object> syncAll() {
        if (!running.compareAndSet(false, true)) {
            Map<String, Object> busy = new LinkedHashMap<>();
            busy.put("running", true);
            busy.put("message", "同步进行中，请稍后再试");
            return busy;
        }
        try {
            List<String> codes = jdbc.queryForList(
                    "SELECT system_code FROM boss_system_registry WHERE enabled = 1 ORDER BY sort_order", String.class);
            List<Map<String, Object>> systems = new ArrayList<>();
            boolean allOk = true;
            for (String code : codes) {
                if (!configured(code)) {
                    Map<String, Object> skipped = new LinkedHashMap<>();
                    skipped.put("systemCode", code);
                    skipped.put("result", "SKIPPED");
                    skipped.put("message", "未配置接口地址或密钥");
                    systems.add(skipped);
                    continue;
                }
                Map<String, Object> one = syncSystem(code);
                systems.add(one);
                if ("FAILED".equals(one.get("result"))) {
                    allOk = false;
                }
            }
            try {
                axisService.relink();
            } catch (Exception e) {
                log.warn("[boss-sync] 业务轴关联失败: {}", e.getMessage());
            }
            lastRunAt = System.currentTimeMillis();
            lastRunResult = allOk ? "SUCCESS" : "PARTIAL";
            lastRunMessage = summarize(systems);
            jdbc.update("INSERT INTO boss_config (config_key, config_value) VALUES ('last_sync', ?) "
                    + "ON DUPLICATE KEY UPDATE config_value = VALUES(config_value)",
                    JsonUtil.toJson(Map.of("at", lastRunAt, "result", lastRunResult, "message", lastRunMessage)));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("running", false);
            out.put("result", lastRunResult);
            out.put("message", lastRunMessage);
            out.put("systems", systems);
            out.put("at", AxisService.fmt(new java.sql.Timestamp(lastRunAt)));
            return out;
        } finally {
            running.set(false);
        }
    }

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("running", running.get());
        out.put("syncEnabled", props.isSyncEnabled());
        out.put("intervalMs", props.getSyncIntervalMs());
        out.put("lastRunAt", lastRunAt > 0 ? AxisService.fmt(new java.sql.Timestamp(lastRunAt)) : null);
        out.put("lastRunResult", lastRunResult);
        out.put("lastRunMessage", lastRunMessage);
        return out;
    }

    public Map<String, Object> syncSystem(String code) {
        long started = System.currentTimeMillis();
        List<String> errors = new ArrayList<>();
        String system = code.toUpperCase(Locale.ROOT);
        JsonNode health = safeCall("health", () -> signClient.get(system, "/boss/health"), errors);
        if (health != null) {
            String status = health.hasNonNull("status") ? health.get("status").asText() : "UP";
            jdbc.update("UPDATE boss_system_registry SET health_status=?, health_message=NULL WHERE system_code=?",
                    status, system);
        } else {
            jdbc.update("UPDATE boss_system_registry SET health_status='DOWN' WHERE system_code=?", system);
        }

        safeCall("board", () -> {
            JsonNode board = signClient.get(system, "/boss/board");
            if (board != null && !board.isNull()) {
                jdbc.update("UPDATE boss_system_registry SET board_json=?, board_updated_at=NOW() WHERE system_code=?",
                        JsonUtil.toJson(board), system);
            }
            return board;
        }, errors);

        safeCall("axis", () -> {
            int page = 1;
            int ingested = 0;
            while (page <= 5) {
                Map<String, String> q = new LinkedHashMap<>();
                q.put("page", String.valueOf(page));
                q.put("size", "200");
                JsonNode data = signClient.get(system, "/boss/axis/events", q);
                if (data == null) {
                    break;
                }
                JsonNode events = data.path("events");
                ingested += axisService.ingest(system, events);
                int total = data.path("total").asInt(0);
                if (events.size() < 200 || page * 200 >= total) {
                    break;
                }
                page++;
            }
            return ingested;
        }, errors);

        for (String type : APPROVAL_TYPES) {
            safeCall("approvals:" + type, () -> {
                Map<String, String> q = new LinkedHashMap<>();
                q.put("type", type);
                q.put("status", "PENDING");
                JsonNode data = signClient.get(system, "/boss/approvals", q);
                return approvalService.syncSource(system, type, data == null ? null : data.path("items"));
            }, errors);
        }

        safeCall("feedback", () -> {
            int page = 1;
            int ingested = 0;
            while (page <= 3) {
                Map<String, String> q = new LinkedHashMap<>();
                q.put("page", String.valueOf(page));
                q.put("size", "100");
                JsonNode data = signClient.get(system, "/boss/feedback/threads", q);
                if (data == null) {
                    break;
                }
                JsonNode items = data.path("items");
                ingested += feedbackService.ingestSource(system, items);
                int total = data.path("total").asInt(0);
                if (items.size() < 100 || page * 100 >= total) {
                    break;
                }
                page++;
            }
            return ingested;
        }, errors);

        safeCall("announcements", () -> syncAnnouncements(system), errors);

        long cost = System.currentTimeMillis() - started;
        String result = errors.isEmpty() ? "SUCCESS" : (health == null ? "FAILED" : "PARTIAL");
        String message = errors.isEmpty() ? ("同步成功，耗时 " + cost + "ms")
                : String.join("；", errors).substring(0, Math.min(480, String.join("；", errors).length()));
        jdbc.update("UPDATE boss_system_registry SET last_sync_at=NOW(), last_sync_result=?, last_sync_message=? WHERE system_code=?",
                result, message, system);
        Map<String, Object> one = new LinkedHashMap<>();
        one.put("systemCode", system);
        one.put("result", result);
        one.put("message", message);
        one.put("costMs", cost);
        return one;
    }

    private int syncAnnouncements(String system) {
        int page = 1;
        int processed = 0;
        while (page <= 3) {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("page", String.valueOf(page));
            q.put("size", "100");
            JsonNode data = signClient.get(system, "/boss/announcements", q);
            if (data == null) {
                break;
            }
            JsonNode items = data.path("items");
            try {
                announcementService.refreshReadStats(system, items);
            } catch (Exception e) {
                log.warn("[boss-sync] 公告阅读数回写失败 {}: {}", system, e.getMessage());
            }
            for (JsonNode node : items) {
                Map<String, Object> item = JsonUtil.toMap(node);
                String origin = item.get("origin") == null ? system
                        : String.valueOf(item.get("origin")).trim().toUpperCase(Locale.ROOT);
                // 其他系统的镜像只用于回写阅读数，不重复入库；仅同步来源系统的原生公告
                if (!origin.equals(system)) {
                    continue;
                }
                String sourceId = item.get("sourceId") == null ? null : String.valueOf(item.get("sourceId"));
                if (sourceId == null) {
                    continue;
                }
                boolean needDetail = needDetail(system, sourceId, item);
                Map<String, Object> detail = null;
                if (needDetail) {
                    try {
                        JsonNode d = signClient.get(system, "/boss/announcements/"
                                + URLEncoder.encode(sourceId, StandardCharsets.UTF_8));
                        if (d != null && d.isObject()) {
                            detail = JsonUtil.toMap(d);
                        }
                    } catch (Exception e) {
                        log.warn("[boss-sync] 拉取 {} 公告 {} 详情失败: {}", system, sourceId, e.getMessage());
                    }
                    announcementService.upsertFromSource(system, item, detail);
                    processed++;
                }
            }
            int total = data.path("total").asInt(0);
            if (items.size() < 100 || page * 100 >= total) {
                break;
            }
            page++;
        }
        return processed;
    }

    private boolean needDetail(String system, String sourceId, Map<String, Object> item) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT title, content, status FROM boss_announcement WHERE origin_system=? AND origin_id=?",
                system, sourceId);
        if (rows.isEmpty()) {
            return true;
        }
        Map<String, Object> row = rows.get(0);
        return !eq(row.get("title"), item.get("title")) || !eq(row.get("content"), item.get("content"))
                || !eq(row.get("status"), item.get("status"));
    }

    private boolean configured(String code) {
        BossProperties.Endpoint ep = switch (code.toUpperCase(Locale.ROOT)) {
            case "CRM" -> props.getIntegration().getCrm();
            case "TECH" -> props.getIntegration().getTech();
            case "EPC" -> props.getIntegration().getEpc();
            default -> null;
        };
        return ep != null && ep.getBaseUrl() != null && !ep.getBaseUrl().isBlank()
                && ep.getSecret() != null && !ep.getSecret().isBlank();
    }

    private interface Call {
        Object run() throws Exception;
    }

    private JsonNode safeCall(String step, Call call, List<String> errors) {
        try {
            Object res = call.run();
            return res instanceof JsonNode n ? n : null;
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (msg.length() > 160) {
                msg = msg.substring(0, 160);
            }
            errors.add(step + ": " + msg);
            log.warn("[boss-sync] {} 步骤失败: {}", step, msg);
            return null;
        }
    }

    private static String summarize(List<Map<String, Object>> systems) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> s : systems) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(s.get("systemCode")).append("=").append(s.get("result"));
        }
        return sb.toString();
    }

    private static boolean eq(Object a, Object b) {
        String x = a == null ? null : String.valueOf(a);
        String y = b == null ? null : String.valueOf(b);
        return x == null ? y == null : x.equals(y);
    }
}
