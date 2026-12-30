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
        /** CRM 协作群接口的 actor（必须有权限读业务协作群；默认 2 = sales01 群主）。 */
        private long crmGroupReaderUserId = 2;
        /** EPC 业务接口客户端（登录 EPC 读各阶段弹窗数据）。 */
        private EpcBiz epcBiz = new EpcBiz();
    }

    @Data
    public static class EpcBiz {
        /** EPC 后端地址（含 /admin-api 上下文）。 */
        private String baseUrl = "http://127.0.0.1:8080/admin-api";
        private String username = "admin";
        private String password = "";
        /** 项目预算接口只允许项目经理/总经理查看 → 用 PM 账号读。 */
        private String pmUsername = "PM0001";
        private String pmPassword = "";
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
