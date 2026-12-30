package com.boss.integration;

import com.boss.common.JsonUtil;
import com.boss.config.BossProperties;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 调 EPC 业务接口（非 /integration/v1/boss 适配）的客户端：用 EPC 账号登录拿 Bearer token，
 * 读「EPC 阶段弹窗」的数据（项目团队、检测记录、采购单、预算、施工日志、竣工资料…）。
 *
 * 站点不改 EPC 的前提下，由 boss 侧实时拉取；token 缓存到过期前。
 * 预算接口只允许「该项目的项目经理 或 总经理」查看 → 第二个账号（pm）用于预算。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EpcBizClient {

    private final BossProperties props;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private volatile String token;
    private volatile long tokenExpireAt;
    private volatile String pmToken;
    private volatile long pmTokenExpireAt;

    /** 登录 EPC（admin 账号）并返回 token；失败返回 null。 */
    public synchronized String token() {
        if (token != null && System.currentTimeMillis() < tokenExpireAt - 30_000) {
            return token;
        }
        BossProperties.EpcBiz cfg = props.getIntegration().getEpcBiz();
        String t = login(cfg.getBaseUrl(), cfg.getUsername(), cfg.getPassword());
        if (t != null) {
            token = t;
            tokenExpireAt = System.currentTimeMillis() + 25 * 60_000L;
        }
        return t;
    }

    /** 登录 EPC 项目经理账号（用于读项目预算）；失败返回 null。 */
    public synchronized String pmToken() {
        if (pmToken != null && System.currentTimeMillis() < pmTokenExpireAt - 30_000) {
            return pmToken;
        }
        BossProperties.EpcBiz cfg = props.getIntegration().getEpcBiz();
        String t = login(cfg.getBaseUrl(), cfg.getPmUsername(), cfg.getPmPassword());
        if (t != null) {
            pmToken = t;
            pmTokenExpireAt = System.currentTimeMillis() + 25 * 60_000L;
        }
        return pmToken;
    }

    /** 用 admin token 调 EPC 业务接口，返回 data（失败返回 null）。 */
    public JsonNode get(String path, Map<String, String> query) {
        return getWithToken(token(), path, query);
    }

    /** 用 PM token 调 EPC 业务接口（预算等需要项目经理身份），返回 data（失败返回 null）。 */
    public JsonNode getAsPm(String path, Map<String, String> query) {
        return getWithToken(pmToken(), path, query);
    }

    /** 用 admin token 下载 EPC 文件（返回字节 + 文件名 + 内容类型，失败返回 null）。 */
    public SignClient.DownloadResult download(String path) {
        SignClient.DownloadResult r = downloadWithToken(token(), path);
        if (r == null) {
            // token 失效时重试一次
            r = downloadWithToken(token(), path);
        }
        return r;
    }

    private SignClient.DownloadResult downloadWithToken(String bearer, String path) {
        if (bearer == null || bearer.isBlank()) {
            return null;
        }
        BossProperties.EpcBiz cfg = props.getIntegration().getEpcBiz();
        String base = cfg.getBaseUrl();
        if (base == null || base.isBlank()) {
            return null;
        }
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + path))
                    .timeout(Duration.ofMillis(Math.max(1000, props.getIntegration().getTimeoutMs())))
                    .header("Authorization", "Bearer " + bearer)
                    .header("Accept", "*/*")
                    .GET()
                    .build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() == 401) {
                token = null;
                pmToken = null;
                return null;
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("[epc-biz] download {} HTTP {}", path, resp.statusCode());
                return null;
            }
            String ct = resp.headers().firstValue("Content-Type").orElse("application/octet-stream");
            String cd = resp.headers().firstValue("Content-Disposition").orElse("");
            String fileName = SignClient.parseFileName(cd);
            if (fileName == null || fileName.isBlank()) {
                int slash = path.lastIndexOf('/');
                fileName = slash >= 0 ? path.substring(slash + 1) : "file";
            }
            return new SignClient.DownloadResult(resp.body(), fileName, ct);
        } catch (Exception e) {
            log.warn("[epc-biz] download {} 异常: {}", path, e.getMessage());
            return null;
        }
    }

    private JsonNode getWithToken(String bearer, String path, Map<String, String> query) {
        if (bearer == null || bearer.isBlank()) {
            return null;
        }
        BossProperties.EpcBiz cfg = props.getIntegration().getEpcBiz();
        String base = cfg.getBaseUrl();
        if (base == null || base.isBlank()) {
            return null;
        }
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        StringBuilder url = new StringBuilder(base).append(path);
        if (query != null && !query.isEmpty()) {
            char sep = path.contains("?") ? '&' : '?';
            for (Map.Entry<String, String> e : query.entrySet()) {
                if (e.getValue() == null) {
                    continue;
                }
                url.append(sep).append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                        .append('=').append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
                sep = '&';
            }
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url.toString()))
                    .timeout(Duration.ofMillis(Math.max(1000, props.getIntegration().getTimeoutMs())))
                    .header("Authorization", "Bearer " + bearer)
                    .header("Accept", "application/json")
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 401) {
                // token 失效：清掉缓存，下次重新登录
                token = null;
                pmToken = null;
                return null;
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("[epc-biz] GET {} HTTP {}", path, resp.statusCode());
                return null;
            }
            JsonNode root = JsonUtil.tree(resp.body());
            if (root.path("code").asInt(-1) == 0) {
                return root.path("data");
            }
            log.warn("[epc-biz] GET {} code={} msg={}", path, root.path("code").asInt(-1), root.path("msg").asText(""));
            return null;
        } catch (Exception e) {
            log.warn("[epc-biz] GET {} 异常: {}", path, e.getMessage());
            return null;
        }
    }

    private String login(String base, String username, String password) {
        if (base == null || base.isBlank() || username == null || username.isBlank()) {
            return null;
        }
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("username", username);
            body.put("password", password);
            body.put("terminal", "PC");
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/system/auth/login"))
                    .timeout(Duration.ofMillis(Math.max(1000, props.getIntegration().getTimeoutMs())))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(JsonUtil.toJson(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() != 200) {
                log.warn("[epc-biz] 登录失败 HTTP {}", resp.statusCode());
                return null;
            }
            JsonNode root = JsonUtil.tree(resp.body());
            String t = root.path("data").path("accessToken").asText("");
            return t.isBlank() ? null : t;
        } catch (Exception e) {
            log.warn("[epc-biz] 登录异常: {}", e.getMessage());
            return null;
        }
    }
}
