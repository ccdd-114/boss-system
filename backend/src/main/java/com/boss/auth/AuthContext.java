package com.boss.auth;

import com.boss.common.ApiException;

import java.util.Map;

/** 当前登录用户（由 AuthInterceptor 写入）。 */
public final class AuthContext {

    private static final ThreadLocal<Map<String, Object>> HOLDER = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(Map<String, Object> user) {
        HOLDER.set(user);
    }

    public static Map<String, Object> current() {
        return HOLDER.get();
    }

    public static Map<String, Object> require() {
        Map<String, Object> user = HOLDER.get();
        if (user == null) {
            throw new ApiException(401, "登录已失效，请重新登录");
        }
        return user;
    }

    public static boolean isBoss() {
        Map<String, Object> user = HOLDER.get();
        return user != null && "BOSS".equals(user.get("role"));
    }

    public static void requireBoss() {
        if (!isBoss()) {
            throw new ApiException(403, "仅总经理账号可执行该操作");
        }
    }

    public static String displayName() {
        Map<String, Object> user = HOLDER.get();
        if (user == null) {
            return "系统";
        }
        Object nickname = user.get("nickname");
        Object username = user.get("username");
        return nickname != null ? String.valueOf(nickname)
                : (username != null ? String.valueOf(username) : "系统");
    }

    public static void clear() {
        HOLDER.remove();
    }
}
