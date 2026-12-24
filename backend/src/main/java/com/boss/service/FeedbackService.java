package com.boss.service;

import com.boss.auth.AuthContext;
import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import com.boss.integration.SignClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 留言反馈统一收件箱：聚合 CRM / TECH / EPC 三个来源，回复写回来源系统。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FeedbackService {

    private final JdbcTemplate jdbc;
    private final SignClient signClient;
    private final AuditService audit;

    public int ingestSource(String system, JsonNode items) {
        if (items == null || !items.isArray()) {
            return 0;
        }
        int count = 0;
        for (JsonNode node : items) {
            Map<String, Object> t = JsonUtil.toMap(node);
            String threadId = JsonUtil.str(t, "threadId");
            if (threadId == null) {
                continue;
            }
            ingestThread(system, threadId, t);
            count++;
        }
        return count;
    }

    @SuppressWarnings("unchecked")
    private void ingestThread(String system, String threadId, Map<String, Object> t) {
        Timestamp lastAt = AxisService.parseTs(JsonUtil.str(t, "lastMessageAt"));
        Timestamp createdAt = AxisService.parseTs(JsonUtil.str(t, "createdAt"));
        List<Map<String, Object>> messages = new ArrayList<>();
        if (t.get("messages") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> mm = new LinkedHashMap<>();
                    m.forEach((k, v) -> mm.put(String.valueOf(k), v));
                    messages.add(mm);
                }
            }
        }
        // 用最后一条消息兜底计算时间与来源，避免来源字段缺失
        boolean lastFromBoss = false;
        Timestamp lastMsgTime = lastAt;
        if (!messages.isEmpty()) {
            Map<String, Object> last = messages.get(messages.size() - 1);
            lastFromBoss = Boolean.TRUE.equals(last.get("fromGm")) || "true".equalsIgnoreCase(String.valueOf(last.get("fromGm")))
                    || "gm".equalsIgnoreCase(String.valueOf(last.get("authorRole")));
            Timestamp lm = AxisService.parseTs(JsonUtil.str(last, "createdAt"));
            if (lm != null && (lastMsgTime == null || lm.after(lastMsgTime))) {
                lastMsgTime = lm;
            }
        }
        String title = JsonUtil.str(t, "title");
        if (title == null) {
            title = "留言";
            if (!messages.isEmpty()) {
                String c = JsonUtil.str(messages.get(0), "content");
                if (c != null) {
                    title = c.length() > 40 ? c.substring(0, 40) + "…" : c;
                }
            }
        }
        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT id, last_message_at, unread_for_boss FROM boss_feedback_thread WHERE source_system = ? AND source_thread_id = ?",
                system, threadId);
        int unread;
        if (lastFromBoss) {
            unread = 0;
        } else if (existing.isEmpty()) {
            unread = 1;
        } else {
            Map<String, Object> old = existing.get(0);
            Timestamp oldLast = old.get("last_message_at") instanceof Timestamp ts ? ts : AxisService.parseTs(str(old.get("last_message_at")));
            boolean sameLast = oldLast != null && lastMsgTime != null && oldLast.equals(lastMsgTime);
            boolean oldUnread = JsonUtil.intVal(old.get("unread_for_boss"), 1) == 1;
            unread = (sameLast && !oldUnread) ? 0 : (oldUnread || !sameLast ? 1 : 0);
        }
        String targetName = JsonUtil.str(t, "targetName");
        String targetUserId = JsonUtil.str(t, "targetUserId");
        String projectNo = JsonUtil.str(t, "projectNo");
        String projectName = JsonUtil.str(t, "projectName");
        String status = lastFromBoss ? "REPLIED" : "OPEN";
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO boss_feedback_thread (source_system, source_thread_id, title, target_name, target_user_id, "
                            + "project_no, project_name, status, last_message_at, last_from_boss, unread_for_boss, created_at) "
                            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                    system, threadId, title, targetName, targetUserId, projectNo, projectName, status,
                    lastMsgTime, lastFromBoss ? 1 : 0, unread, createdAt);
        } else {
            long id = JsonUtil.longVal(existing.get(0).get("id"));
            jdbc.update("UPDATE boss_feedback_thread SET title=?, target_name=?, target_user_id=?, project_no=?, "
                            + "project_name=?, status=?, last_message_at=?, last_from_boss=?, unread_for_boss=?, "
                            + "created_at=COALESCE(?, created_at), synced_at=NOW() WHERE id = ?",
                    title, targetName, targetUserId, projectNo, projectName, status, lastMsgTime,
                    lastFromBoss ? 1 : 0, unread, createdAt, id);
        }
        Long localId = jdbc.queryForObject(
                "SELECT id FROM boss_feedback_thread WHERE source_system = ? AND source_thread_id = ?",
                Long.class, system, threadId);
        if (localId == null) {
            return;
        }
        jdbc.update("DELETE FROM boss_feedback_message WHERE thread_id = ?", localId);
        for (Map<String, Object> msg : messages) {
            boolean fromBoss = Boolean.TRUE.equals(msg.get("fromGm"))
                    || "true".equalsIgnoreCase(String.valueOf(msg.get("fromGm")))
                    || "gm".equalsIgnoreCase(String.valueOf(msg.get("authorRole")));
            String role = JsonUtil.str(msg, "authorRole");
            if (fromBoss && role == null) {
                role = "gm";
            }
            jdbc.update("INSERT INTO boss_feedback_message (thread_id, source_message_id, author_name, author_role, from_boss, content, created_at) "
                            + "VALUES (?,?,?,?,?,?,?)",
                    localId, JsonUtil.str(msg, "id"), JsonUtil.str(msg, "authorName"), role,
                    fromBoss ? 1 : 0, JsonUtil.str(msg, "content") == null ? "" : JsonUtil.str(msg, "content"),
                    AxisService.parseTs(JsonUtil.str(msg, "createdAt")));
        }
    }

    public Map<String, Object> list(String system, Integer unread, String keyword, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (system != null && !system.isBlank()) {
            where.append(" AND source_system = ?");
            args.add(system);
        }
        if (unread != null && unread == 1) {
            where.append(" AND unread_for_boss = 1");
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (title LIKE ? OR target_name LIKE ? OR project_name LIKE ? OR EXISTS ("
                    + "SELECT 1 FROM boss_feedback_message m WHERE m.thread_id = boss_feedback_thread.id AND m.content LIKE ?))");
            String like = "%" + keyword.trim() + "%";
            for (int i = 0; i < 4; i++) {
                args.add(like);
            }
        }
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM boss_feedback_thread" + where, Integer.class, args.toArray());
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        List<Object> qargs = new ArrayList<>(args);
        qargs.add(s);
        qargs.add(p * s);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_feedback_thread" + where + " ORDER BY unread_for_boss DESC, last_message_at DESC, id DESC LIMIT ? OFFSET ?",
                qargs.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(toView(row, false));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("total", total == null ? 0 : total);
        result.put("page", p);
        result.put("size", s);
        Integer unreadCount = jdbc.queryForObject("SELECT COUNT(*) FROM boss_feedback_thread WHERE unread_for_boss = 1", Integer.class);
        result.put("unreadCount", unreadCount == null ? 0 : unreadCount);
        return result;
    }

    public Map<String, Object> detail(long id) {
        return toView(find(id), true);
    }

    public Map<String, Object> markRead(long id) {
        find(id);
        jdbc.update("UPDATE boss_feedback_thread SET unread_for_boss = 0 WHERE id = ?", id);
        return Map.of("read", true);
    }

    public Map<String, Object> create(Map<String, Object> body) {
        Map<String, Object> user = AuthContext.require();
        String system = JsonUtil.str(body, "sourceSystem");
        if (system == null) {
            throw new ApiException("请选择接收留言的系统");
        }
        system = system.toUpperCase();
        String content = JsonUtil.str(body, "content");
        if (content == null) {
            throw new ApiException("留言内容不能为空");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", JsonUtil.str(body, "title"));
        data.put("content", content);
        data.put("targetUserId", body.get("targetUserId"));
        data.put("targetName", JsonUtil.str(body, "targetName"));
        data.put("projectId", body.get("projectId"));
        data.put("projectNo", JsonUtil.str(body, "projectNo"));
        data.put("operatorName", user.get("nickname"));
        JsonNode res = signClient.post(system, "/boss/feedback/threads", data, "boss.feedback.create");
        if (res != null && res.isObject()) {
            ArrayNode arr = JsonUtil.MAPPER.createArrayNode();
            arr.add(res);
            ingestSource(system, arr);
        }
        audit.log("FEEDBACK_CREATE", "FEEDBACK", system, "向 " + system + " 发送留言");
        return res == null ? Map.of() : JsonUtil.toMap(res);
    }

    public Map<String, Object> reply(long id, String content) {
        if (content == null || content.isBlank()) {
            throw new ApiException("回复内容不能为空");
        }
        Map<String, Object> user = AuthContext.require();
        Map<String, Object> thread = find(id);
        String system = str(thread.get("source_system"));
        String sourceThreadId = str(thread.get("source_thread_id"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("content", content.trim());
        data.put("operatorName", user.get("nickname"));
        signClient.post(system, "/boss/feedback/threads/"
                + URLEncoder.encode(sourceThreadId, StandardCharsets.UTF_8) + "/reply", data, "boss.feedback.reply");
        Timestamp now = new Timestamp(System.currentTimeMillis());
        jdbc.update("INSERT INTO boss_feedback_message (thread_id, source_message_id, author_name, author_role, from_boss, content, created_at) "
                        + "VALUES (?,?,?,?,?,?,?)",
                id, "boss-" + System.currentTimeMillis(), user.get("nickname"), "gm", 1, content.trim(), now);
        jdbc.update("UPDATE boss_feedback_thread SET last_message_at=?, last_from_boss=1, unread_for_boss=0, status='REPLIED' WHERE id = ?",
                now, id);
        audit.log("FEEDBACK_REPLY", "FEEDBACK", system + ":" + sourceThreadId, "回复留言");
        return detail(id);
    }

    public Map<String, Object> targets(String system) {
        if (system == null || system.isBlank()) {
            throw new ApiException("请指定系统");
        }
        JsonNode res = signClient.get(system.toUpperCase(), "/boss/feedback/targets");
        return res == null || res.isNull() ? Map.of("users", List.of(), "projects", List.of()) : JsonUtil.toMap(res);
    }

    private Map<String, Object> find(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM boss_feedback_thread WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new ApiException(404, "留言不存在");
        }
        return rows.get(0);
    }

    private Map<String, Object> toView(Map<String, Object> row, boolean withMessages) {
        long id = JsonUtil.longVal(row.get("id"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", id);
        v.put("sourceSystem", row.get("source_system"));
        v.put("threadId", row.get("source_thread_id"));
        v.put("title", row.get("title"));
        v.put("targetName", row.get("target_name"));
        v.put("targetUserId", row.get("target_user_id"));
        v.put("projectNo", row.get("project_no"));
        v.put("projectName", row.get("project_name"));
        v.put("status", row.get("status"));
        v.put("lastMessageAt", AxisService.fmt(row.get("last_message_at")));
        v.put("createdAt", AxisService.fmt(row.get("created_at")));
        v.put("unread", JsonUtil.intVal(row.get("unread_for_boss"), 0) == 1);
        v.put("lastFromBoss", JsonUtil.intVal(row.get("last_from_boss"), 0) == 1);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, source_message_id, author_name, author_role, from_boss, content, created_at "
                        + "FROM boss_feedback_message WHERE thread_id = ? ORDER BY created_at ASC, id ASC", id);
        List<Map<String, Object>> msgs = new ArrayList<>();
        for (Map<String, Object> m : rows) {
            Map<String, Object> mm = new LinkedHashMap<>();
            mm.put("id", m.get("id"));
            mm.put("sourceMessageId", m.get("source_message_id"));
            mm.put("authorName", m.get("author_name"));
            mm.put("authorRole", m.get("author_role"));
            mm.put("fromBoss", JsonUtil.intVal(m.get("from_boss"), 0) == 1);
            mm.put("content", m.get("content"));
            mm.put("createdAt", AxisService.fmt(m.get("created_at")));
            msgs.add(mm);
        }
        v.put("messageCount", msgs.size());
        if (!msgs.isEmpty()) {
            v.put("lastMessage", msgs.get(msgs.size() - 1).get("content"));
        }
        if (withMessages) {
            v.put("messages", msgs);
        }
        return v;
    }

    private static String str(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }
}
