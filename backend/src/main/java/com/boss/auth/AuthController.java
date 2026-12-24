package com.boss.auth;

import com.boss.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/boss/admin-api")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final JdbcTemplate jdbc;

    @PostMapping("/auth/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body) {
        String username = body.get("username") == null ? null : String.valueOf(body.get("username"));
        String password = body.get("password") == null ? null : String.valueOf(body.get("password"));
        Map<String, Object> result = authService.login(username, password);
        jdbc.update("INSERT INTO boss_audit_log (actor, action, target_type, target_id, detail) VALUES (?,?,?,?,?)",
                username, "LOGIN", "USER", String.valueOf(result.get("id")), "登录调度台");
        return ApiResponse.ok(result);
    }

    @PostMapping("/auth/change-password")
    public Map<String, Object> changePassword(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String oldPassword = body.get("oldPassword") == null ? null : String.valueOf(body.get("oldPassword"));
        String newPassword = body.get("newPassword") == null ? null : String.valueOf(body.get("newPassword"));
        return ApiResponse.ok(authService.changePassword(oldPassword, newPassword, AuthInterceptor.extractToken(request)));
    }

    @GetMapping("/auth/me")
    public Map<String, Object> me() {
        return ApiResponse.ok(authService.currentUser());
    }

    @PostMapping("/auth/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        authService.logout(AuthInterceptor.extractToken(request));
        return ApiResponse.ok(true);
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return ApiResponse.ok(Map.of("status", "UP", "service", "boss-backend"));
    }
}
