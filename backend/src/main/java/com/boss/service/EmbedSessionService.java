package com.boss.service;

import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import com.boss.integration.SignClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 系统看板嵌入会话：向被嵌入的源系统申请只读看板会话，并附带前端嵌入地址。
 * 令牌只在 BOSS 登录会话内透传给同源看板 iframe，不落库、不写日志。
 */
@Service
@RequiredArgsConstructor
public class EmbedSessionService {

    private static final Map<String, String> EMBED_PATHS = Map.of(
            "CRM", "/overview?embed=1",
            "TECH", "/tech/overview?embed=1",
            "EPC", "/eng/dashboard/board?embed=1");

    private final SignClient signClient;
    private final ConfigService configService;

    public Map<String, Object> session(String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim().toUpperCase(Locale.ROOT);
        String embedPath = EMBED_PATHS.get(code);
        if (embedPath == null) {
            throw new ApiException(400, "不支持的系统看板：" + rawCode);
        }
        Map<String, Object> registry = configService.systems(false).stream()
                .filter(s -> code.equalsIgnoreCase(String.valueOf(s.get("systemCode"))))
                .findFirst()
                .orElse(null);
        if (registry == null) {
            throw new ApiException(404, "系统不存在");
        }
        if (!Boolean.TRUE.equals(registry.get("enabled"))) {
            throw new ApiException(400, "该系统已停用");
        }

        JsonNode data = signClient.get(code, "/boss/embed-session");
        String accessToken = data.path("accessToken").asText("");
        if (accessToken.isBlank()) {
            throw new ApiException(502, "看板会话创建失败：未返回有效令牌");
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("systemCode", code);
        out.put("systemName", registry.get("systemName"));
        out.put("embedPath", embedPath);
        out.put("username", data.path("username").asText(""));
        out.put("nickname", data.path("nickname").asText(""));
        out.put("accessToken", accessToken);
        out.put("refreshToken", data.path("refreshToken").asText(""));
        if (data.has("expiresTime") && !data.get("expiresTime").isNull()) {
            out.put("expiresTime", data.get("expiresTime").asLong());
        }
        out.put("storage", data.path("storage").asText("localStorage"));
        out.put("tokenKeys", data.has("tokenKeys") ? JsonUtil.toMap(data.get("tokenKeys")) : Map.of());
        if (data.has("userInfo") && !data.get("userInfo").isNull()) {
            out.put("userInfo", JsonUtil.toMap(data.get("userInfo")));
        }
        return out;
    }
}
