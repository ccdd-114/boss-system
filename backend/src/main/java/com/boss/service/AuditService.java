package com.boss.service;

import com.boss.auth.AuthContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuditService {

    private final JdbcTemplate jdbc;

    public void log(String action, String targetType, String targetId, String detail) {
        try {
            jdbc.update("INSERT INTO boss_audit_log (actor, action, target_type, target_id, detail) VALUES (?,?,?,?,?)",
                    AuthContext.displayName(), action, targetType, targetId, detail);
        } catch (Exception ignored) {
            // 审计失败不影响主流程
        }
    }

    public void log(String action, String targetType, String targetId) {
        log(action, targetType, targetId, null);
    }
}
