package com.boss.auth;

import com.boss.config.BossProperties;
import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import com.boss.service.AuditService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final JdbcTemplate jdbc;
    private final BossProperties props;
    private final AuditService audit;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    /** 启动时基于环境变量初始化两个账号；仓库不保存任何默认密码。 */
    public void seedUsers() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM boss_user", Integer.class);
        String bossPass = props.getInit().getBossPassword();
        String adminPass = props.getInit().getAdminPassword();
        if (count != null && count > 0) {
            return;
        }
        int created = 0;
        if (bossPass != null && !bossPass.isBlank()) {
            insertUser("boss", bossPass, "总经理", "BOSS");
            created++;
        }
        if (adminPass != null && !adminPass.isBlank()) {
            insertUser("admin", adminPass, "调度台管理员", "ADMIN");
            created++;
        }
        if (created < 2) {
            log.warn("[boss-auth] 已创建 {} 个账号，部分初始密码环境变量未配置，缺失账号无法登录", created);
        } else {
            log.info("[boss-auth] 已初始化 boss / admin 两个账号");
        }
    }

    private void insertUser(String username, String rawPassword, String nickname, String role) {
        jdbc.update("INSERT IGNORE INTO boss_user (username, password_hash, nickname, role, status) VALUES (?,?,?,?,0)",
                username, encoder.encode(rawPassword), nickname, role);
    }

    public Map<String, Object> login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw new ApiException(400, "请输入账号与密码");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, username, password_hash, nickname, role, status FROM boss_user WHERE username = ? LIMIT 1",
                username.trim());
        if (rows.isEmpty()) {
            throw new ApiException(400, "账号或密码错误");
        }
        Map<String, Object> row = rows.get(0);
        if (JsonUtil.intVal(row.get("status"), 0) != 0) {
            throw new ApiException(403, "账号已停用");
        }
        String hash = row.get("password_hash") == null ? "" : String.valueOf(row.get("password_hash"));
        if (!encoder.matches(password, hash)) {
            throw new ApiException(400, "账号或密码错误");
        }
        long userId = JsonUtil.longVal(row.get("id"));
        String token = UUID.randomUUID().toString().replace("-", "");
        LocalDateTime expires = LocalDateTime.now().plusDays(Math.max(1, props.getSessionDays()));
        jdbc.update("DELETE FROM boss_session WHERE expires_at < NOW()");
        jdbc.update("INSERT INTO boss_session (token, user_id, expires_at) VALUES (?,?,?)",
                token, userId, Timestamp.valueOf(expires));
        jdbc.update("UPDATE boss_user SET last_login_at = NOW() WHERE id = ?", userId);
        Map<String, Object> user = userView(row);
        user.put("token", token);
        user.put("expiresAt", expires.toString().replace('T', ' '));
        return user;
    }

    public Map<String, Object> validate(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT u.id, u.username, u.nickname, u.role FROM boss_session s "
                        + "JOIN boss_user u ON u.id = s.user_id "
                        + "WHERE s.token = ? AND s.expires_at > NOW() AND u.status = 0 LIMIT 1", token);
        if (rows.isEmpty()) {
            return null;
        }
        return userView(rows.get(0));
    }

    /** 修改当前登录账号密码：校验原密码，更新 BCrypt 哈希，并让其他设备上的会话失效。 */
    public Map<String, Object> changePassword(String oldPassword, String newPassword, String currentToken) {
        Map<String, Object> user = AuthContext.require();
        long userId = JsonUtil.longVal(user.get("id"));
        if (oldPassword == null || oldPassword.isEmpty()) {
            throw new ApiException(400, "请输入原密码");
        }
        if (newPassword == null || newPassword.isEmpty()) {
            throw new ApiException(400, "请输入新密码");
        }
        if (newPassword.length() < 8 || newPassword.length() > 64) {
            throw new ApiException(400, "新密码长度需为 8~64 位");
        }
        if (!newPassword.matches(".*[A-Za-z].*") || !newPassword.matches(".*\\d.*")) {
            throw new ApiException(400, "新密码需同时包含字母和数字");
        }
        if (newPassword.equals(oldPassword)) {
            throw new ApiException(400, "新密码不能与原密码相同");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT password_hash FROM boss_user WHERE id = ? LIMIT 1", userId);
        if (rows.isEmpty()) {
            throw new ApiException(404, "账号不存在");
        }
        String hash = rows.get(0).get("password_hash") == null ? "" : String.valueOf(rows.get(0).get("password_hash"));
        if (!encoder.matches(oldPassword, hash)) {
            throw new ApiException(400, "原密码不正确");
        }
        jdbc.update("UPDATE boss_user SET password_hash = ? WHERE id = ?", encoder.encode(newPassword), userId);
        if (currentToken != null && !currentToken.isBlank()) {
            jdbc.update("DELETE FROM boss_session WHERE user_id = ? AND token <> ?", userId, currentToken);
        } else {
            jdbc.update("DELETE FROM boss_session WHERE user_id = ?", userId);
        }
        audit.log("CHANGE_PASSWORD", "USER", String.valueOf(userId), "修改登录密码");
        return Map.of("changed", true);
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            jdbc.update("DELETE FROM boss_session WHERE token = ?", token);
        }
    }

    public Map<String, Object> currentUser() {
        Map<String, Object> user = AuthContext.require();
        Map<String, Object> view = new LinkedHashMap<>(user);
        view.remove("password_hash");
        return view;
    }

    private Map<String, Object> userView(Map<String, Object> row) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", JsonUtil.longVal(row.get("id")));
        view.put("username", row.get("username"));
        view.put("nickname", row.get("nickname"));
        view.put("role", row.get("role"));
        return view;
    }
}
