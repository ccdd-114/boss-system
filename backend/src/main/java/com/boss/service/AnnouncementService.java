package com.boss.service;

import com.boss.auth.AuthContext;
import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import com.boss.config.BossProperties;
import com.boss.integration.SignClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 公告中心：BOSS 主公告、来源公告聚合、总经理审批、分发镜像、阅读统计。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementService {

    private static final Set<String> VALID_CATEGORIES = Set.of("COMPANY", "SYSTEM", "BUSINESS", "URGENT");
    private static final List<String> PUSH_TARGETS = List.of("CRM", "TECH", "EPC");
    private static final String IMAGE_PREFIX = "/boss/admin-api/public/announcement-image/";

    private final JdbcTemplate jdbc;
    private final BossProperties props;
    private final SignClient signClient;
    private final AuditService audit;

    // ===================== 查询 =====================

    public Map<String, Object> list(String status, String origin, String keyword, int page, int size) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND status = ?");
            args.add(status);
        }
        if (origin != null && !origin.isBlank()) {
            where.append(" AND origin_system = ?");
            args.add(origin);
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (title LIKE ? OR content LIKE ? OR publisher_name LIKE ?)");
            String like = "%" + keyword.trim() + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM boss_announcement" + where, Integer.class, args.toArray());
        int p = Math.max(0, page);
        int s = Math.min(100, Math.max(1, size));
        List<Object> qargs = new ArrayList<>(args);
        qargs.add(s);
        qargs.add(p * s);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM boss_announcement" + where
                        + " ORDER BY FIELD(status,'PENDING_REVIEW','PUBLISHED','SCHEDULED','DRAFT','REJECTED','OFFLINE'), "
                        + "COALESCE(published_at, created_at) DESC LIMIT ? OFFSET ?", qargs.toArray());
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            items.add(toView(row, false));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items);
        result.put("total", total == null ? 0 : total);
        result.put("page", p);
        result.put("size", s);
        return result;
    }

    public Map<String, Object> detail(long id) {
        Map<String, Object> row = find(id);
        Map<String, Object> view = toView(row, true);
        view.put("deliveries", deliveries(id));
        return view;
    }

    public List<Map<String, Object>> deliveries(long id) {
        return jdbc.queryForList(
                "SELECT target_system targetSystem, status, remote_id remoteId, error_message error, "
                        + "pushed_at pushedAt, read_count readCount, total_users totalUsers "
                        + "FROM boss_announcement_delivery WHERE announcement_id = ? ORDER BY target_system", id);
    }

    // ===================== 本地创建 / 审批 / 下线 =====================

    public Map<String, Object> create(Map<String, Object> body) {
        Map<String, Object> user = AuthContext.require();
        String role = String.valueOf(user.get("role"));
        boolean boss = "BOSS".equals(role);
        String title = JsonUtil.str(body, "title");
        String content = JsonUtil.str(body, "content");
        if (title == null) {
            throw new ApiException("公告标题不能为空");
        }
        String category = JsonUtil.str(body, "category");
        if (category == null || !VALID_CATEGORIES.contains(category)) {
            category = "COMPANY";
        }
        boolean submitForReview = Boolean.TRUE.equals(body.get("submitForReview"))
                || "true".equals(String.valueOf(body.get("submitForReview")));
        boolean publish = boss && !submitForReview;
        String status = publish ? "PUBLISHED" : "PENDING_REVIEW";
        String publisherName = publish ? String.valueOf(user.get("nickname"))
                : String.valueOf(user.get("nickname"));
        long submittedById = JsonUtil.longVal(user.get("id"));
        String submittedByName = String.valueOf(user.get("nickname"));

        KeyHolder kh = new GeneratedKeyHolder();
        final String fTitle = title;
        final String fContent = content == null ? "" : content;
        final String fCategory = category;
        final String fStatus = status;
        final String fPublisher = publisherName;
        final long fSubmitterId = submittedById;
        final String fSubmitterName = submittedByName;
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO boss_announcement (origin_system, origin_id, title, content, category, status, "
                            + "publisher_name, submitted_by_id, submitted_by_name, published_at) VALUES ('BOSS','',?,?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, fTitle);
            ps.setString(2, fContent);
            ps.setString(3, fCategory);
            ps.setString(4, fStatus);
            ps.setString(5, fPublisher);
            ps.setLong(6, fSubmitterId);
            ps.setString(7, fSubmitterName);
            ps.setTimestamp(8, publish ? Timestamp.valueOf(LocalDateTime.now()) : null);
            return ps;
        }, kh);
        long id = kh.getKey().longValue();
        jdbc.update("UPDATE boss_announcement SET origin_id = ? WHERE id = ?", String.valueOf(id), id);
        saveImages(id, body.get("images"));
        audit.log(publish ? "ANNOUNCEMENT_PUBLISH" : "ANNOUNCEMENT_SUBMIT", "ANNOUNCEMENT", String.valueOf(id), title);
        if (publish) {
            pushToTargets(id);
        }
        return detail(id);
    }

    public Map<String, Object> approve(long id, String comment) {
        AuthContext.requireBoss();
        Map<String, Object> row = find(id);
        if (!"PENDING_REVIEW".equals(str(row.get("status")))) {
            throw new ApiException("该公告当前不在待审批状态");
        }
        if (!"BOSS".equals(str(row.get("origin_system")))) {
            throw new ApiException("来源系统公告请在对应系统内审批");
        }
        String publisher = str(row.get("submitted_by_name"));
        if (publisher == null) {
            publisher = str(row.get("publisher_name"));
        }
        jdbc.update("UPDATE boss_announcement SET status='PUBLISHED', publisher_name=?, published_at=NOW(), "
                + "review_comment=? WHERE id = ?", publisher, comment, id);
        audit.log("ANNOUNCEMENT_APPROVE", "ANNOUNCEMENT", String.valueOf(id), comment);
        pushToTargets(id);
        return detail(id);
    }

    public Map<String, Object> reject(long id, String reason) {
        AuthContext.requireBoss();
        Map<String, Object> row = find(id);
        if (!"PENDING_REVIEW".equals(str(row.get("status")))) {
            throw new ApiException("该公告当前不在待审批状态");
        }
        if (!"BOSS".equals(str(row.get("origin_system")))) {
            throw new ApiException("来源系统公告请在对应系统内审批");
        }
        jdbc.update("UPDATE boss_announcement SET status='REJECTED', review_comment=? WHERE id = ?", reason, id);
        audit.log("ANNOUNCEMENT_REJECT", "ANNOUNCEMENT", String.valueOf(id), reason);
        return detail(id);
    }

    public Map<String, Object> offline(long id) {
        AuthContext.requireBoss();
        Map<String, Object> row = find(id);
        if ("OFFLINE".equals(str(row.get("status")))) {
            return detail(id);
        }
        if (!"BOSS".equals(str(row.get("origin_system")))) {
            throw new ApiException("来源系统公告请在对应系统内下线");
        }
        jdbc.update("UPDATE boss_announcement SET status='OFFLINE', offline_at=NOW() WHERE id = ?", id);
        audit.log("ANNOUNCEMENT_OFFLINE", "ANNOUNCEMENT", String.valueOf(id), null);
        pushToTargets(id);
        return detail(id);
    }

    public Map<String, Object> markRead(long id) {
        Map<String, Object> user = AuthContext.require();
        find(id);
        long userId = JsonUtil.longVal(user.get("id"));
        jdbc.update("INSERT IGNORE INTO boss_announcement_read (announcement_id, user_id) VALUES (?,?)", id, userId);
        return Map.of("read", true);
    }

    // ===================== 分发到三系统镜像 =====================

    public void pushToTargets(long annId) {
        Map<String, Object> row;
        try {
            row = find(annId);
        } catch (Exception e) {
            return;
        }
        String origin = str(row.get("origin_system"));
        String status = str(row.get("status"));
        if (!"PUBLISHED".equals(status) && !"OFFLINE".equals(status)) {
            return;
        }
        List<String> targets = new ArrayList<>();
        if ("BOSS".equals(origin)) {
            targets.addAll(PUSH_TARGETS);
        } else if ("CRM".equals(origin) || "EPC".equals(origin)) {
            targets.add("TECH");
        }
        if (targets.isEmpty()) {
            return;
        }
        List<Map<String, Object>> images = imagePayload(annId);
        List<String> imageUrls = new ArrayList<>();
        for (Map<String, Object> img : images) {
            imageUrls.add(img.get("url") != null ? String.valueOf(img.get("url")) : "");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        // BOSS 来源公告使用 BOSS 主键作为镜像 sourceId；CRM/EPC 来源公告在 TECH 镜像中沿用来源系统主键
        Object mirrorSourceId = "BOSS".equals(origin) ? annId : str(row.get("origin_id"));
        if (mirrorSourceId == null || String.valueOf(mirrorSourceId).isBlank()) {
            mirrorSourceId = annId;
        }
        data.put("sourceId", mirrorSourceId);
        data.put("originSystem", origin);
        data.put("originId", str(row.get("origin_id")));
        data.put("title", row.get("title"));
        data.put("content", row.get("content"));
        data.put("category", row.get("category"));
        data.put("status", status);
        data.put("publisherName", row.get("publisher_name"));
        data.put("publishedAt", AxisService.fmt(row.get("published_at")));
        data.put("offlineAt", AxisService.fmt(row.get("offline_at")));
        data.put("images", images);
        data.put("imageUrls", imageUrls);
        for (String target : targets) {
            String resultStatus = "PUSHED";
            String remoteId = null;
            String error = null;
            try {
                JsonNode res = signClient.post(target, "/boss/announcements/upsert", data, "boss.announcement.upsert");
                if (res != null && res.hasNonNull("id")) {
                    remoteId = res.get("id").asText();
                }
            } catch (Exception e) {
                resultStatus = "FAILED";
                error = e.getMessage() == null ? "推送失败" : e.getMessage();
                if (error.length() > 480) {
                    error = error.substring(0, 480);
                }
                log.warn("[boss-ann] 公告 {} 推送到 {} 失败: {}", annId, target, error);
            }
            jdbc.update("INSERT INTO boss_announcement_delivery (announcement_id, target_system, status, remote_id, error_message, pushed_at, total_users) "
                            + "VALUES (?,?,?,?,?,NOW(),0) ON DUPLICATE KEY UPDATE status=VALUES(status), "
                            + "remote_id=VALUES(remote_id), error_message=VALUES(error_message), pushed_at=NOW()",
                    annId, target, resultStatus, remoteId, error);
        }
    }

    // ===================== 来源系统公告聚合 =====================

    /**
     * 写入来源系统公告；返回是否需要推送到 TECH。
     * 不接收 origin=BOSS 的镜像（那是 BOSS 自己分发出去的）。
     */
    public boolean upsertFromSource(String system, Map<String, Object> item, Map<String, Object> detail) {
        Map<String, Object> meta = detail != null && !detail.isEmpty() ? detail : item;
        String origin = upper(JsonUtil.str(meta, "origin"));
        if (origin == null) {
            origin = system;
        }
        if ("BOSS".equals(origin)) {
            return false;
        }
        String sourceId = JsonUtil.str(meta, "sourceId");
        if (sourceId == null) {
            return false;
        }
        String title = JsonUtil.str(meta, "title");
        if (title == null) {
            title = "（无标题公告）";
        }
        String content = JsonUtil.str(meta, "content");
        String category = JsonUtil.str(meta, "category");
        String status = JsonUtil.str(meta, "status");
        if (status == null) {
            status = "PUBLISHED";
        }
        String publisher = JsonUtil.str(meta, "publisherName");
        Timestamp publishedAt = AxisService.parseTs(JsonUtil.str(meta, "publishedAt"));
        Timestamp offlineAt = AxisService.parseTs(JsonUtil.str(meta, "offlineAt"));
        int readCount = JsonUtil.intVal(meta.get("readCount"), 0);
        int totalUsers = JsonUtil.intVal(meta.get("totalUsers"), 0);
        String sourceUrl = JsonUtil.str(meta, "sourceUrl");

        List<Map<String, Object>> existing = jdbc.queryForList(
                "SELECT * FROM boss_announcement WHERE origin_system = ? AND origin_id = ? LIMIT 1", system, sourceId);
        boolean changed = existing.isEmpty();
        long id;
        if (existing.isEmpty()) {
            KeyHolder kh = new GeneratedKeyHolder();
            final String fTitle = title;
            final String fContent = content == null ? "" : content;
            final String fCategory = category;
            final String fStatus = status;
            final String fPublisher = publisher;
            final String fSourceId = sourceId;
            final String fSystem = system;
            final Timestamp fPub = publishedAt;
            final Timestamp fOff = offlineAt;
            final String fUrl = sourceUrl;
            final int fRead = readCount;
            final int fTotal = totalUsers;
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO boss_announcement (origin_system, origin_id, title, content, category, status, "
                                + "publisher_name, published_at, offline_at, read_count, total_users, source_url) "
                                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, fSystem);
                ps.setString(2, fSourceId);
                ps.setString(3, fTitle);
                ps.setString(4, fContent);
                ps.setString(5, fCategory);
                ps.setString(6, fStatus);
                ps.setString(7, fPublisher);
                ps.setTimestamp(8, fPub);
                ps.setTimestamp(9, fOff);
                ps.setInt(10, fRead);
                ps.setInt(11, fTotal);
                ps.setString(12, fUrl);
                return ps;
            }, kh);
            id = kh.getKey().longValue();
        } else {
            Map<String, Object> old = existing.get(0);
            id = JsonUtil.longVal(old.get("id"));
            changed = !eq(old.get("title"), title) || !eq(old.get("content"), content)
                    || !eq(old.get("status"), status) || !eq(old.get("category"), category)
                    || !eq(old.get("publisher_name"), publisher) || !eq(old.get("offline_at"), offlineAt);
            jdbc.update("UPDATE boss_announcement SET title=?, content=?, category=?, status=?, publisher_name=?, "
                            + "published_at=COALESCE(?, published_at), offline_at=?, read_count=?, total_users=?, source_url=? "
                            + "WHERE id = ?",
                    title, content == null ? "" : content, category, status, publisher, publishedAt, offlineAt,
                    readCount, totalUsers, sourceUrl, id);
        }
        if (detail != null && detail.get("images") instanceof List<?> imgs) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Object o : imgs) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> mm = new LinkedHashMap<>();
                    m.forEach((k, v) -> mm.put(String.valueOf(k), v));
                    list.add(mm);
                }
            }
            if (!list.isEmpty() || changed) {
                saveImages(id, list);
            }
        }
        boolean shouldPush = changed && ("CRM".equals(origin) || "EPC".equals(origin));
        if (shouldPush) {
            pushToTargets(id);
        }
        return shouldPush;
    }

    /** 来源系统公告列表里的阅读数据回写。 */
    public void refreshReadStats(String system, JsonNode items) {
        if (items == null || !items.isArray()) {
            return;
        }
        for (JsonNode node : items) {
            Map<String, Object> item = JsonUtil.toMap(node);
            String origin = upper(JsonUtil.str(item, "origin"));
            if (origin == null) {
                origin = system;
            }
            String sourceId = JsonUtil.str(item, "sourceId");
            if (sourceId == null) {
                continue;
            }
            int readCount = JsonUtil.intVal(item.get("readCount"), 0);
            int totalUsers = JsonUtil.intVal(item.get("totalUsers"), 0);
            if ("BOSS".equals(origin)) {
                // 来源系统里的 BOSS 镜像：sourceId = BOSS 公告主键
                jdbc.update("UPDATE boss_announcement_delivery SET read_count=?, total_users=? "
                                + "WHERE announcement_id=? AND target_system=?",
                        readCount, totalUsers, JsonUtil.longVal(sourceId), system);
            } else {
                jdbc.update("UPDATE boss_announcement SET read_count=?, total_users=? "
                                + "WHERE origin_system=? AND origin_id=?",
                        readCount, totalUsers, origin, sourceId);
                // TECH 作为统一镜像，其阅读数作为 CRM/EPC 来源公告的参考
                if ("TECH".equals(system)) {
                    jdbc.update("UPDATE boss_announcement_delivery d JOIN boss_announcement a ON a.id = d.announcement_id "
                                    + "SET d.read_count=?, d.total_users=? WHERE a.origin_system=? AND a.origin_id=? AND d.target_system='TECH'",
                            readCount, totalUsers, origin, sourceId);
                }
            }
        }
    }

    // ===================== 内部工具 =====================

    private Map<String, Object> find(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM boss_announcement WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new ApiException(404, "公告不存在");
        }
        return rows.get(0);
    }

    private Map<String, Object> toView(Map<String, Object> row, boolean withContent) {
        long id = JsonUtil.longVal(row.get("id"));
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", id);
        v.put("originSystem", row.get("origin_system"));
        v.put("originId", row.get("origin_id"));
        v.put("title", row.get("title"));
        v.put("content", withContent ? row.get("content") : excerpt(row.get("content"), 160));
        v.put("category", row.get("category"));
        v.put("status", row.get("status"));
        v.put("publisherName", row.get("publisher_name"));
        v.put("submittedByName", row.get("submitted_by_name"));
        v.put("reviewComment", row.get("review_comment"));
        v.put("publishedAt", AxisService.fmt(row.get("published_at")));
        v.put("offlineAt", AxisService.fmt(row.get("offline_at")));
        v.put("createdAt", AxisService.fmt(row.get("created_at")));
        v.put("sourceUrl", row.get("source_url"));
        v.put("readCount", JsonUtil.intVal(row.get("read_count"), 0));
        v.put("totalUsers", JsonUtil.intVal(row.get("total_users"), 0));
        v.put("images", imageUrls(id));
        long localReads = 0;
        try {
            Long cnt = jdbc.queryForObject("SELECT COUNT(*) FROM boss_announcement_read WHERE announcement_id = ?", Long.class, id);
            localReads = cnt == null ? 0 : cnt;
        } catch (Exception ignored) {
        }
        v.put("localReadCount", localReads);
        v.put("read", isReadByCurrent(id));
        return v;
    }

    private boolean isReadByCurrent(long id) {
        try {
            Map<String, Object> user = AuthContext.current();
            if (user == null) {
                return false;
            }
            Integer c = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM boss_announcement_read WHERE announcement_id = ? AND user_id = ?",
                    Integer.class, id, JsonUtil.longVal(user.get("id")));
            return c != null && c > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private List<Map<String, Object>> imageUrls(long annId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, file_name, content_type, stored_name FROM boss_announcement_image WHERE announcement_id = ? ORDER BY id", annId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.get("id"));
            m.put("fileName", r.get("file_name"));
            m.put("contentType", r.get("content_type"));
            m.put("url", IMAGE_PREFIX + r.get("stored_name"));
            out.add(m);
        }
        return out;
    }

    /** 给分发 payload 用：图片带 base64 与公网 url。 */
    private List<Map<String, Object>> imagePayload(long annId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT file_name, content_type, stored_name FROM boss_announcement_image WHERE announcement_id = ? ORDER BY id", annId);
        List<Map<String, Object>> out = new ArrayList<>();
        Path dir = Paths.get(props.getUploadDir(), "announcement");
        for (Map<String, Object> r : rows) {
            String stored = String.valueOf(r.get("stored_name"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("fileName", r.get("file_name"));
            m.put("contentType", r.get("content_type"));
            m.put("url", IMAGE_PREFIX + stored);
            try {
                byte[] bytes = Files.readAllBytes(dir.resolve(stored));
                if (bytes.length <= 5 * 1024 * 1024) {
                    m.put("base64", Base64.getEncoder().encodeToString(bytes));
                }
            } catch (Exception ignored) {
            }
            out.add(m);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private void saveImages(long annId, Object rawImages) {
        if (rawImages == null) {
            return;
        }
        List<Map<String, Object>> images = new ArrayList<>();
        if (rawImages instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> mm = new LinkedHashMap<>();
                    m.forEach((k, v) -> mm.put(String.valueOf(k), v));
                    images.add(mm);
                }
            }
        } else {
            return;
        }
        jdbc.update("DELETE FROM boss_announcement_image WHERE announcement_id = ?", annId);
        Path dir = Paths.get(props.getUploadDir(), "announcement").toAbsolutePath().normalize();
        try {
            Files.createDirectories(dir);
        } catch (Exception ignored) {
        }
        for (Map<String, Object> img : images) {
            String b64 = JsonUtil.str(img, "base64");
            if (b64 == null) {
                b64 = JsonUtil.str(img, "dataUrl");
            }
            if (b64 == null) {
                continue;
            }
            int comma = b64.indexOf(',');
            String dataPrefix = "";
            if (b64.startsWith("data:")) {
                dataPrefix = b64.substring(0, comma + 1);
                b64 = b64.substring(comma + 1);
            }
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(b64.replaceAll("\\s", ""));
            } catch (Exception e) {
                continue;
            }
            if (bytes.length == 0 || bytes.length > 10 * 1024 * 1024) {
                continue;
            }
            String contentType = JsonUtil.str(img, "contentType");
            if (contentType == null && dataPrefix.contains(":")) {
                contentType = dataPrefix.substring(5, dataPrefix.indexOf(';'));
            }
            String fileName = JsonUtil.str(img, "fileName");
            String ext = extOf(fileName, contentType);
            String stored = UUID.randomUUID().toString().replace("-", "") + "." + ext;
            try {
                Files.write(dir.resolve(stored), bytes);
            } catch (Exception e) {
                log.warn("[boss-ann] 图片写入失败: {}", e.getMessage());
                continue;
            }
            jdbc.update("INSERT INTO boss_announcement_image (announcement_id, file_name, content_type, stored_name, file_size) "
                    + "VALUES (?,?,?,?,?)", annId, fileName == null ? stored : fileName, contentType, stored, bytes.length);
        }
    }

    private static String extOf(String fileName, String contentType) {
        String ext = null;
        if (fileName != null && fileName.contains(".")) {
            ext = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        }
        if (ext == null && contentType != null) {
            ext = switch (contentType.toLowerCase(Locale.ROOT)) {
                case "image/png" -> "png";
                case "image/gif" -> "gif";
                case "image/webp" -> "webp";
                default -> "jpg";
            };
        }
        if (ext == null || !Set.of("jpg", "jpeg", "png", "gif", "webp", "bmp").contains(ext)) {
            ext = "jpg";
        }
        return "jpeg".equals(ext) ? "jpg" : ext;
    }

    private static String excerpt(Object value, int max) {
        if (value == null) {
            return "";
        }
        String s = String.valueOf(value).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    private static String upper(String s) {
        return s == null ? null : s.trim().toUpperCase(Locale.ROOT);
    }

    private static String str(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean eq(Object a, Object b) {
        String x = a == null ? null : String.valueOf(a);
        String y = b == null ? null : String.valueOf(b);
        return x == null ? y == null : x.equals(y);
    }
}
