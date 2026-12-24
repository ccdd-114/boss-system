package com.boss.service;

import com.boss.auth.AuthContext;
import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import com.boss.integration.SignClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 审批中心：来源系统待审批（公告、经理出差）+ BOSS 本地待审批公告。 */
@Service
@RequiredArgsConstructor
public class ApprovalService {

    private final JdbcTemplate jdbc;
    private final SignClient signClient;
    private final AnnouncementService announcementService;
    private final AuditService audit;

    /** 来源系统返回的待审批列表；本次未出现且本地仍为 PENDING 的记录标记为 CLOSED（来源已处理）。 */
    public int syncSource(String system, String type, JsonNode items) {
        List<String> seen = new ArrayList<>();
        int count = 0;
        if (items != null && items.isArray()) {
            for (JsonNode node : items) {
                Map<String, Object> item = JsonUtil.toMap(node);
                String sourceId = JsonUtil.str(item, "id");
                if (sourceId == null) {
                    continue;
                }
                seen.add(sourceId);
                String approvalType = JsonUtil.str(item, "type");
                if (approvalType == null) {
                    approvalType = type;
                }
                String title = JsonUtil.str(item, "title");
                String summary = JsonUtil.str(item, "summary");
                String applicant = JsonUtil.str(item, "applicantName");
                String applicantRole = JsonUtil.str(item, "applicantRole");
                Object detailObj = item.get("detail");
                String detailJson = detailObj == null ? "{}" : JsonUtil.toJson(detailObj);
                String sourceUrl = JsonUtil.str(item, "sourceUrl");
                Timestamp createdAt = AxisService.parseTs(JsonUtil.str(item, "createdAt"));
                jdbc.update("INSERT INTO boss_approval (source_system, approval_type, source_id, title, summary, "
                                + "applicant_name, applicant_role, detail_json, status, created_at, source_url) "
                                + "VALUES (?,?,?,?,?,?,?,?,'PENDING',?,?) "
                                + "ON DUPLICATE KEY UPDATE title=VALUES(title), summary=VALUES(summary), "
                                + "applicant_name=VALUES(applicant_name), applicant_role=VALUES(applicant_role), "
                                + "detail_json=VALUES(detail_json), created_at=COALESCE(VALUES(created_at), created_at), "
                                + "source_url=VALUES(source_url), synced_at=NOW(), "
                                + "status=IF(status='PENDING','PENDING',status)",
                        system, approvalType, sourceId, title, summary, applicant, applicantRole, detailJson,
                        createdAt, sourceUrl);
                count++;
            }
        }
        if (seen.isEmpty()) {
            jdbc.update("UPDATE boss_approval SET status='CLOSED' WHERE source_system=? AND approval_type=? AND status='PENDING'",
                    system, type);
        } else {
            String placeholders = String.join(",", java.util.Collections.nCopies(seen.size(), "?"));
            List<Object> args = new ArrayList<>();
            args.add(system);
            args.add(type);
            args.addAll(seen);
            jdbc.update("UPDATE boss_approval SET status='CLOSED' WHERE source_system=? AND approval_type=? "
                    + "AND status='PENDING' AND source_id NOT IN (" + placeholders + ")", args.toArray());
        }
        return count;
    }

    public Map<String, Object> list(String status, String type, String scope) {
        List<Map<String, Object>> items = new ArrayList<>();
        boolean includeLocal = scope == null || scope.isBlank() || "BOSS".equalsIgnoreCase(scope);
        boolean includeSource = scope == null || scope.isBlank() || "SOURCE".equalsIgnoreCase(scope);
        if (includeLocal && (status == null || status.isBlank() || "PENDING".equalsIgnoreCase(status))) {
            if (type == null || type.isBlank() || "ANNOUNCEMENT".equalsIgnoreCase(type)) {
                List<Map<String, Object>> pending = jdbc.queryForList(
                        "SELECT * FROM boss_announcement WHERE origin_system='BOSS' AND status='PENDING_REVIEW' "
                                + "ORDER BY created_at DESC");
                for (Map<String, Object> row : pending) {
                    long id = JsonUtil.longVal(row.get("id"));
                    Map<String, Object> v = new LinkedHashMap<>();
                    v.put("key", "ann:" + id);
                    v.put("id", "ann:" + id);
                    v.put("scope", "BOSS");
                    v.put("sourceSystem", "BOSS");
                    v.put("type", "ANNOUNCEMENT");
                    v.put("sourceId", String.valueOf(id));
                    v.put("title", "公告待审批：" + row.get("title"));
                    v.put("summary", excerpt(row.get("content"), 120));
                    v.put("applicantName", row.get("submitted_by_name"));
                    v.put("applicantRole", "调度台管理员");
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("announcementId", id);
                    detail.put("title", row.get("title"));
                    detail.put("content", row.get("content"));
                    detail.put("category", row.get("category"));
                    v.put("detail", detail);
                    v.put("status", "PENDING");
                    v.put("createdAt", AxisService.fmt(row.get("created_at")));
                    v.put("sourceUrl", null);
                    items.add(v);
                }
            }
        }
        if (includeSource) {
            StringBuilder where = new StringBuilder(" WHERE 1=1");
            List<Object> args = new ArrayList<>();
            if (status != null && !status.isBlank()) {
                where.append(" AND status = ?");
                args.add(status.toUpperCase());
            }
            if (type != null && !type.isBlank()) {
                where.append(" AND approval_type = ?");
                args.add(type.toUpperCase());
            }
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT * FROM boss_approval" + where + " ORDER BY FIELD(status,'PENDING','APPROVED','REJECTED','CLOSED'), created_at DESC LIMIT 300",
                    args.toArray());
            for (Map<String, Object> row : rows) {
                long id = JsonUtil.longVal(row.get("id"));
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("key", "src:" + id);
                v.put("id", "src:" + id);
                v.put("scope", "SOURCE");
                v.put("sourceSystem", row.get("source_system"));
                v.put("type", row.get("approval_type"));
                v.put("sourceId", row.get("source_id"));
                v.put("title", row.get("title"));
                v.put("summary", row.get("summary"));
                v.put("applicantName", row.get("applicant_name"));
                v.put("applicantRole", row.get("applicant_role"));
                v.put("detail", JsonUtil.toMap(str(row.get("detail_json"))));
                v.put("status", row.get("status"));
                v.put("decisionComment", row.get("decision_comment"));
                v.put("decidedBy", row.get("decided_by"));
                v.put("decidedAt", AxisService.fmt(row.get("decided_at")));
                v.put("createdAt", AxisService.fmt(row.get("created_at")));
                v.put("sourceUrl", row.get("source_url"));
                items.add(v);
            }
        }
        items.sort((a, b) -> {
            int pa = "PENDING".equals(a.get("status")) ? 0 : 1;
            int pb = "PENDING".equals(b.get("status")) ? 0 : 1;
            if (pa != pb) {
                return pa - pb;
            }
            String ta = a.get("createdAt") == null ? "" : String.valueOf(a.get("createdAt"));
            String tb = b.get("createdAt") == null ? "" : String.valueOf(b.get("createdAt"));
            return tb.compareTo(ta);
        });
        long pending = items.stream().filter(i -> "PENDING".equals(i.get("status"))).count();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("pendingCount", pending);
        return result;
    }

    public int pendingCount() {
        Integer local = jdbc.queryForObject(
                "SELECT COUNT(*) FROM boss_announcement WHERE origin_system='BOSS' AND status='PENDING_REVIEW'", Integer.class);
        Integer source = jdbc.queryForObject(
                "SELECT COUNT(*) FROM boss_approval WHERE status='PENDING'", Integer.class);
        return (local == null ? 0 : local) + (source == null ? 0 : source);
    }

    public Map<String, Object> decide(String key, String decision, String comment) {
        AuthContext.requireBoss();
        if (key == null || key.isBlank()) {
            throw new ApiException("审批项不能为空");
        }
        String dec = decision == null ? "" : decision.trim().toUpperCase();
        if (!"APPROVE".equals(dec) && !"REJECT".equals(dec)) {
            throw new ApiException("审批结果只能是通过或驳回");
        }
        Map<String, Object> user = AuthContext.require();
        String operatorName = String.valueOf(user.get("nickname"));
        if (key.startsWith("ann:")) {
            long annId = Long.parseLong(key.substring(4));
            Map<String, Object> res = "APPROVE".equals(dec)
                    ? announcementService.approve(annId, comment)
                    : announcementService.reject(annId, comment);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("key", key);
            out.put("status", "APPROVE".equals(dec) ? "APPROVED" : "REJECTED");
            out.put("announcement", res);
            return out;
        }
        if (key.startsWith("src:")) {
            long id = Long.parseLong(key.substring(4));
            List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM boss_approval WHERE id = ?", id);
            if (rows.isEmpty()) {
                throw new ApiException(404, "审批项不存在");
            }
            Map<String, Object> row = rows.get(0);
            if (!"PENDING".equals(str(row.get("status")))) {
                throw new ApiException("该审批项已处理");
            }
            String system = str(row.get("source_system"));
            String type = str(row.get("approval_type"));
            String sourceId = str(row.get("source_id"));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("comment", comment == null ? "" : comment);
            data.put("operatorName", operatorName);
            String action = "APPROVE".equals(dec) ? "approve" : "reject";
            signClient.post(system, "/boss/approvals/" + type + "/"
                    + URLEncoder.encode(sourceId, StandardCharsets.UTF_8) + "/" + action, data,
                    "boss.approval." + action);
            String newStatus = "APPROVE".equals(dec) ? "APPROVED" : "REJECTED";
            jdbc.update("UPDATE boss_approval SET status=?, decision_comment=?, decided_by=?, decided_at=NOW() WHERE id = ?",
                    newStatus, comment, operatorName, id);
            audit.log("APPROVAL_" + dec, type, system + ":" + sourceId, comment);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("key", key);
            out.put("status", newStatus);
            return out;
        }
        throw new ApiException("未知审批项");
    }

    private static String excerpt(Object value, int max) {
        if (value == null) {
            return "";
        }
        String s = String.valueOf(value).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    private static String str(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }
}
