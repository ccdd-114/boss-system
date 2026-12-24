package com.boss.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;


@Data
@Component
@ConfigurationProperties(prefix = "boss")
public class BossProperties {

    private String uploadDir = "./uploads";
    private boolean syncEnabled = true;
    private long syncIntervalMs = 60000;
    private int sessionDays = 7;
    private Init init = new Init();
    private Integration integration = new Integration();
    private Ai ai = new Ai();

    @Data
    public static class Init {
        private String bossPassword;
        private String adminPassword;
    }

    @Data
    public static class Integration {
        private Endpoint crm = new Endpoint();
        private Endpoint tech = new Endpoint();
        private Endpoint epc = new Endpoint();
        private long timeoutMs = 15000;
    }

    @Data
    public static class Endpoint {
        private String baseUrl;
        private String secret;
    }

    @Data
    public static class Ai {
        private String baseUrl = "https://api.deepseek.com";
        private String apiKey;
        private String model = "deepseek-chat";
        private long timeoutMs = 60000;
        private int maxTokens = 8192;
    }
}
