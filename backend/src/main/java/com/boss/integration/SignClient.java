package com.boss.integration;

import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import com.boss.config.BossProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * BOSS → 三系统签名客户端。协议与现有集成一致：
 * X-App-Id / X-Timestamp / X-Signature = HMAC-SHA256(secret, appId+"\n"+ts+"\n"+sha256(rawBody))
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SignClient {

    public static final String APP_ID = "BOSS";
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final BossProperties props;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public JsonNode get(String system, String path) {
        return get(system, path, Map.of());
    }

    public JsonNode get(String system, String path, Map<String, String> query) {
        return execute(system, "GET", path, query, null);
    }

    public JsonNode post(String system, String path, Map<String, Object> data, String eventType) {
        Map<String, Object> envelope = new java.util.LinkedHashMap<>();
        envelope.put("request_id", "boss-" + UUID.randomUUID());
        envelope.put("source_system", APP_ID);
        envelope.put("event_type", eventType == null ? "boss.request" : eventType);
        envelope.put("occurred_at", LocalDateTime.now().format(TS));
        envelope.put("data", data == null ? Map.of() : data);
        return execute(system, "POST", path, Map.of(), JsonUtil.toJson(envelope));
    }

    /** 扁平 POST：body 直接是 data（不包 request_id/source_system/data 信封），供 CRM 协作群等接口使用。 */
    public JsonNode postFlat(String system, String path, Map<String, Object> data) {
        return execute(system, "POST", path, Map.of(), JsonUtil.toJson(data == null ? Map.of() : data));
    }

    /** 下载结果：字节 + 文件名 + 内容类型。 */
    public record DownloadResult(byte[] bytes, String fileName, String contentType) {
    }

    /**
     * 带签名 POST 下载文件（body 为扁平 JSON，如 CRM 的 deliverables/download、协作群附件下载）。
     * system 用 "CRM"/"EPC"，path 传完整路径（如 /integration/v1/deliverables/download）。
     * 失败返回 null。
     */
    public DownloadResult downloadPost(String system, String path, Map<String, Object> flatBody) {
        BossProperties.Endpoint endpoint = endpointOf(system);
        if (endpoint == null || endpoint.getBaseUrl() == null || endpoint.getBaseUrl().isBlank()) {
            return null;
        }
        String secret = endpoint.getSecret();
        if (secret == null || secret.isBlank()) {
            return null;
        }
        String base = endpoint.getBaseUrl().endsWith("/")
                ? endpoint.getBaseUrl().substring(0, endpoint.getBaseUrl().length() - 1)
                : endpoint.getBaseUrl();
        String remotePath = path.startsWith("/boss") ? "/integration/v1" + path : path;
        byte[] bodyBytes = JsonUtil.toJson(flatBody == null ? Map.of() : flatBody).getBytes(StandardCharsets.UTF_8);
        String ts = String.valueOf(System.currentTimeMillis());
        String signature = sign(secret, APP_ID, ts, bodyBytes);
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + remotePath))
                    .timeout(Duration.ofMillis(Math.max(1000, props.getIntegration().getTimeoutMs())))
                    .header("X-App-Id", APP_ID)
                    .header("X-Timestamp", ts)
                    .header("X-Signature", signature)
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("Accept", "*/*")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
                    .build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("[boss-sign] {} {} download HTTP {}", system, path, resp.statusCode());
                return null;
            }
            String ct = resp.headers().firstValue("Content-Type").orElse("application/octet-stream");
            String cd = resp.headers().firstValue("Content-Disposition").orElse("");
            String fileName = parseFileName(cd);
            if ((fileName == null || fileName.isBlank())) {
                fileName = resp.headers().firstValue("X-File-Name").orElse("file");
            }
            return new DownloadResult(resp.body(), fileName, ct);
        } catch (Exception e) {
            log.warn("[boss-sign] {} {} download 异常: {}", system, path, e.getMessage());
            return null;
        }
    }

    /** 从 Content-Disposition 解析文件名（支持 filename*=UTF-8''xxx 与 filename="xxx"）。 */
    public static String parseFileName(String cd) {
        if (cd == null || cd.isBlank()) {
            return null;
        }
        try {
            int i = cd.indexOf("filename*=");
            if (i >= 0) {
                String rest = cd.substring(i + "filename*=".length());
                int semi = rest.indexOf(';');
                if (semi >= 0) {
                    rest = rest.substring(0, semi);
                }
                int q = rest.indexOf("''");
                if (q >= 0) {
                    rest = rest.substring(q + 2);
                }
                return java.net.URLDecoder.decode(rest.trim(), StandardCharsets.UTF_8);
            }
            int j = cd.indexOf("filename=");
            if (j >= 0) {
                String rest = cd.substring(j + "filename=".length());
                int semi = rest.indexOf(';');
                if (semi >= 0) {
                    rest = rest.substring(0, semi);
                }
                rest = rest.trim();
                if (rest.startsWith("\"") && rest.endsWith("\"") && rest.length() >= 2) {
                    rest = rest.substring(1, rest.length() - 1);
                }
                return java.net.URLDecoder.decode(rest, StandardCharsets.UTF_8);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode execute(String system, String method, String path, Map<String, String> query, String body) {
        BossProperties.Endpoint endpoint = endpointOf(system);
        if (endpoint == null || endpoint.getBaseUrl() == null || endpoint.getBaseUrl().isBlank()) {
            throw new ApiException(502, "系统 " + system + " 未配置接口地址");
        }
        String secret = endpoint.getSecret();
        if (secret == null || secret.isBlank()) {
            throw new ApiException(502, "系统 " + system + " 未配置集成密钥");
        }
        String base = endpoint.getBaseUrl().endsWith("/")
                ? endpoint.getBaseUrl().substring(0, endpoint.getBaseUrl().length() - 1)
                : endpoint.getBaseUrl();
        // 三系统适配接口统一挂在 /integration/v1/boss 下（CRM/EPC 的 base 已含 /admin-api 上下文）
        String remotePath = path.startsWith("/boss") ? "/integration/v1" + path : path;
        StringBuilder url = new StringBuilder(base).append(remotePath);
        if (query != null && !query.isEmpty()) {
            char sep = path.contains("?") ? '&' : '?';
            for (Map.Entry<String, String> e : query.entrySet()) {
                if (e.getValue() == null) {
                    continue;
                }
                url.append(sep).append(enc(e.getKey())).append('=').append(enc(e.getValue()));
                sep = '&';
            }
        }
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        String ts = String.valueOf(System.currentTimeMillis());
        String signature = sign(secret, APP_ID, ts, bodyBytes);
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url.toString()))
                    .timeout(Duration.ofMillis(Math.max(1000, props.getIntegration().getTimeoutMs())))
                    .header("X-App-Id", APP_ID)
                    .header("X-Timestamp", ts)
                    .header("X-Signature", signature)
                    .header("Accept", "application/json");
            if ("POST".equals(method)) {
                builder.header("Content-Type", "application/json; charset=UTF-8")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes));
            } else {
                builder.GET();
            }
            HttpResponse<String> resp = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 401) {
                log.warn("[boss-sign] {} {} 签名校验失败 status=401 body={}", system, path, brief(resp.body()));
                throw new ApiException(502, "调用 " + system + " 失败：签名校验未通过，请检查集成密钥配置");
            }
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("[boss-sign] {} {} HTTP {} body={}", system, path, resp.statusCode(), brief(resp.body()));
                throw new ApiException(502, "调用 " + system + " 失败：HTTP " + resp.statusCode());
            }
            JsonNode root = JsonUtil.tree(resp.body());
            int code = root.path("code").asInt(-1);
            if (code == 0) {
                return root.path("data");
            }
            if (code == 40901) {
                return root.path("data");
            }
            String msg = root.hasNonNull("msg") ? root.get("msg").asText()
                    : (root.hasNonNull("message") ? root.get("message").asText() : "业务处理失败");
            log.warn("[boss-sign] {} {} code={} msg={}", system, path, code, msg);
            throw new ApiException(502, system + " 返回错误(" + code + ")：" + msg);
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[boss-sign] {} {} 调用异常: {}", system, path, e.getMessage());
            throw new ApiException(502, "调用 " + system + " 失败：" + shortMsg(e.getMessage()));
        }
    }

    private BossProperties.Endpoint endpointOf(String system) {
        if (system == null) {
            return null;
        }
        String key = system.toLowerCase(Locale.ROOT);
        return switch (key) {
            case "crm" -> props.getIntegration().getCrm();
            case "tech" -> props.getIntegration().getTech();
            case "epc" -> props.getIntegration().getEpc();
            default -> null;
        };
    }

    public static String sign(String secret, String appId, String timestamp, byte[] body) {
        try {
            String bodyHash = sha256Hex(body);
            String payload = appId + "\n" + timestamp + "\n" + bodyHash;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC 签名失败", e);
        }
    }

    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 失败", e);
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String brief(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > 200 ? body.substring(0, 200) : body;
    }

    private static String shortMsg(String msg) {
        if (msg == null) {
            return "网络异常";
        }
        return msg.length() > 120 ? msg.substring(0, 120) : msg;
    }
}
