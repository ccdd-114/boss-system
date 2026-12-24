package com.boss.service;

import com.boss.auth.AuthContext;
import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 督办台账：总经理交办事项、进度与闭环记录。 */
@Service
@RequiredArgsConstructor
public class DispatchService {

    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public Map<String, Object> list(String status, String keyword, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND status = ?");
            args.add(status.toUpperCase());
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (title LIKE ? OR content LIKE ? OR owner_name LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM boss_dispatch" + where, Integer.class, args.toArray());
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        List<Object> qargs = new ArrayList<>(args);
        qargs.add(s);
        qargs.add(p * s);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_dispatch" + where
                        + " ORDER BY FIELD(status,'OPEN','IN_PROGRESS','DONE','CANCELED'), "
                        + "FIELD(priority,'HIGH','NORMAL','LOW'), due_date IS NULL, due_date ASC, id DESC LIMIT ? OFFSET ?",
                qargs.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            items.add(toView(r));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("total", total == null ? 0 : total);
        out.put("page", p);
        out.put("size", s);
        out.put("stats", stats());
        return out;
    }

    public Map<String, Object> stats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        for (String st : List.of("OPEN", "IN_PROGRESS", "DONE", "CANCELED")) {
            Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM boss_dispatch WHERE status = ?", Integer.class, st);
            stats.put(st, c == null ? 0 : c);
        }
        Integer overdue = jdbc.queryForObject(
                "SELECT COUNT(*) FROM boss_dispatch WHERE status IN ('OPEN','IN_PROGRESS') AND due_date IS NOT NULL AND due_date < CURDATE()",
                Integer.class);
        stats.put("OVERDUE", overdue == null ? 0 : overdue);
        return stats;
    }

    public Map<String, Object> detail(long id) {
        Map<String, Object> row = find(id);
        Map<String, Object> view = toView(row);
        view.put("logs", jdbc.queryForList(
                "SELECT id, action, content, operator_name operatorName, created_at createdAt "
                        + "FROM boss_dispatch_log WHERE dispatch_id = ? ORDER BY id DESC", id));
        return view;
    }

    public Map<String, Object> create(Map<String, Object> body) {
        String title = JsonUtil.str(body, "title");
        if (title == null) {
            throw new ApiException("督办事项标题不能为空");
        }
        String content = JsonUtil.str(body, "content");
        String category = JsonUtil.str(body, "category");
        String owner = JsonUtil.str(body, "ownerName");
        String priority = normPriority(JsonUtil.str(body, "priority"));
        Date due = parseDate(JsonUtil.str(body, "dueDate"));
        String operator = AuthContext.displayName();
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO boss_dispatch (title, content, category, owner_name, due_date, priority, status, created_by) "
                            + "VALUES (?,?,?,?,?,?,'OPEN',?)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            ps.setString(2, content == null ? "" : content);
            ps.setString(3, category);
            ps.setString(4, owner);
            ps.setDate(5, due);
            ps.setString(6, priority);
            ps.setString(7, operator);
            return ps;
        }, kh);
        long id = kh.getKey().longValue();
        log(id, "CREATE", "创建督办事项", operator);
        audit.log("DISPATCH_CREATE", "DISPATCH", String.valueOf(id), title);
        return detail(id);
    }

    public Map<String, Object> update(long id, Map<String, Object> body) {
        Map<String, Object> old = find(id);
        String operator = AuthContext.displayName();
        String title = JsonUtil.str(body, "title");
        String content = JsonUtil.str(body, "content");
        String category = JsonUtil.str(body, "category");
        String owner = JsonUtil.str(body, "ownerName");
        String priority = body.containsKey("priority") ? normPriority(JsonUtil.str(body, "priority"))
                : String.valueOf(old.get("priority"));
        Date due = body.containsKey("dueDate") ? parseDate(JsonUtil.str(body, "dueDate")) : toDate(old.get("due_date"));
        String status = body.containsKey("status") ? normStatus(JsonUtil.str(body, "status"))
                : String.valueOf(old.get("status"));
        jdbc.update("UPDATE boss_dispatch SET title=?, content=?, category=?, owner_name=?, due_date=?, priority=?, "
                        + "status=?, completed_at=? WHERE id=?",
                title == null ? old.get("title") : title,
                content == null ? old.get("content") : content,
                category == null ? old.get("category") : category,
                owner == null ? old.get("owner_name") : owner,
                due, priority, status,
                "DONE".equals(status) ? (old.get("completed_at") != null ? old.get("completed_at") : new Timestamp(System.currentTimeMillis())) : null,
                id);
        if (!status.equals(String.valueOf(old.get("status")))) {
            log(id, "STATUS", "状态变更为 " + status, operator);
        }
        audit.log("DISPATCH_UPDATE", "DISPATCH", String.valueOf(id), null);
        return detail(id);
    }

    public Map<String, Object> addLog(long id, String action, String content) {
        find(id);
        if (content == null || content.isBlank()) {
            throw new ApiException("进展内容不能为空");
        }
        log(id, action == null || action.isBlank() ? "PROGRESS" : action.toUpperCase(), content.trim(), AuthContext.displayName());
        return detail(id);
    }

    private void log(long id, String action, String content, String operator) {
        jdbc.update("INSERT INTO boss_dispatch_log (dispatch_id, action, content, operator_name) VALUES (?,?,?,?)",
                id, action, content, operator);
    }

    private Map<String, Object> find(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM boss_dispatch WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new ApiException(404, "督办事项不存在");
        }
        return rows.get(0);
    }

    private Map<String, Object> toView(Map<String, Object> r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", r.get("id"));
        v.put("title", r.get("title"));
        v.put("content", r.get("content"));
        v.put("category", r.get("category"));
        v.put("ownerName", r.get("owner_name"));
        v.put("dueDate", r.get("due_date") == null ? null : String.valueOf(r.get("due_date")));
        v.put("priority", r.get("priority"));
        v.put("status", r.get("status"));
        v.put("createdBy", r.get("created_by"));
        v.put("createdAt", AxisService.fmt(r.get("created_at")));
        v.put("updatedAt", AxisService.fmt(r.get("updated_at")));
        v.put("completedAt", AxisService.fmt(r.get("completed_at")));
        Object due = r.get("due_date");
        boolean overdue = false;
        if (due != null && !"DONE".equals(r.get("status")) && !"CANCELED".equals(r.get("status"))) {
            try {
                overdue = LocalDate.parse(String.valueOf(due)).isBefore(LocalDate.now());
            } catch (Exception ignored) {
            }
        }
        v.put("overdue", overdue);
        return v;
    }

    private static String normPriority(String p) {
        if (p == null) {
            return "NORMAL";
        }
        String u = p.toUpperCase();
        return List.of("HIGH", "NORMAL", "LOW").contains(u) ? u : "NORMAL";
    }

    private static String normStatus(String s) {
        if (s == null) {
            return "OPEN";
        }
        String u = s.toUpperCase();
        return List.of("OPEN", "IN_PROGRESS", "DONE", "CANCELED").contains(u) ? u : "OPEN";
    }

    private static Date parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Date.valueOf(text.trim().substring(0, Math.min(10, text.trim().length())));
        } catch (Exception e) {
            return null;
        }
    }

    private static Date toDate(Object value) {
        if (value instanceof Date d) {
            return d;
        }
        return parseDate(value == null ? null : String.valueOf(value));
    }
}
