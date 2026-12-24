package com.boss.service;

import com.boss.auth.AuthContext;
import com.boss.common.ApiException;
import com.boss.common.JsonUtil;
import com.boss.config.BossProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 小澈：只读智能助理，基于同步快照汇总查询；未配置 AI 或调用失败时回落本地检索。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiService {

    private static final String SYSTEM_PROMPT = """
            你是「小澈」，总经理经营调度台的智能助理。你的职责是基于提供的实时数据快照，为总经理汇总经营情况、定位问题、给出可执行的建议。
            规则：
            1. 只依据快照中的数据回答，不编造数字或事实；数据没有覆盖的内容要明确说“当前快照没有相关数据”。
            2. 回答先给结论，再列要点；涉及数字时给出系统来源（销售 CRM / 技术支持 TECH / 工程 EPC）与数据时间。
            3. 你只能查询与分析，不能直接发布公告、审批或修改任何系统；如总经理需要办理，给出建议并提示到审批中心 / 公告中心 / 督办台账 / 留言反馈中确认操作。
            4. 业务全轴中 bizKey 是贯穿销售、技术、工程的一条业务主线，可用它说明跨系统联动。
            5. 使用简体中文，Markdown 排版，简洁务实，避免长篇客套。
            """;

    private final JdbcTemplate jdbc;
    private final BossProperties props;
    private final BoardService boardService;
    private final ApprovalService approvalService;
    private final FeedbackService feedbackService;
    private final AnnouncementService announcementService;
    private final DispatchService dispatchService;
    private final AxisService axisService;
    private final AuditService audit;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    public Map<String, Object> chat(Long conversationId, String message) {
        Map<String, Object> user = AuthContext.require();
        long userId = JsonUtil.longVal(user.get("id"));
        if (message == null || message.isBlank()) {
            throw new ApiException("请输入您想了解的问题");
        }
        String question = message.trim();
        long convId;
        if (conversationId == null) {
            String title = question.length() > 40 ? question.substring(0, 40) + "…" : question;
            KeyHolder kh = new GeneratedKeyHolder();
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO boss_ai_conversation (user_id, title) VALUES (?,?)", Statement.RETURN_GENERATED_KEYS);
                ps.setLong(1, userId);
                ps.setString(2, title);
                return ps;
            }, kh);
            convId = kh.getKey().longValue();
        } else {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT id FROM boss_ai_conversation WHERE id = ? AND user_id = ?", conversationId, userId);
            if (rows.isEmpty()) {
                throw new ApiException(404, "会话不存在");
            }
            convId = conversationId;
        }
        jdbc.update("INSERT INTO boss_ai_message (conversation_id, role, content) VALUES (?,?,?)", convId, "user", question);

        Snapshot snapshot = buildSnapshot(question);
        String contextJson = snapshot.contextJson;
        String dataAsOf = snapshot.dataAsOf;
        String answer;
        String mode = "local";
        String model = props.getAi().getModel();
        String notice = null;
        String apiKey = props.getAi().getApiKey();
        if (apiKey != null && !apiKey.isBlank()) {
            try {
                answer = callAi(snapshot.systemPrompt(), question, contextJson);
                mode = "ai";
            } catch (Exception e) {
                log.warn("[boss-ai] 模型调用失败，回落本地检索: {}", e.getMessage());
                answer = localAnswer(question, snapshot);
                notice = "模型服务暂不可用，已使用本地检索汇总";
            }
        } else {
            answer = localAnswer(question, snapshot);
            notice = "尚未配置 AI 模型密钥，当前使用本地检索汇总";
        }
        if (answer == null || answer.isBlank()) {
            answer = localAnswer(question, snapshot);
            mode = "local";
            notice = "模型返回为空，已使用本地检索汇总";
        }
        String sourcesJson = JsonUtil.toJson(snapshot.sources);
        jdbc.update("INSERT INTO boss_ai_message (conversation_id, role, content, sources_json) VALUES (?,?,?,?)",
                convId, "assistant", answer, sourcesJson);
        jdbc.update("UPDATE boss_ai_conversation SET updated_at = NOW() WHERE id = ?", convId);
        audit.log("AI_CHAT", "AI", String.valueOf(convId), "提问：" + (question.length() > 80 ? question.substring(0, 80) : question));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("conversationId", convId);
        out.put("answer", answer);
        out.put("sources", snapshot.sources);
        out.put("mode", mode);
        out.put("model", "ai".equals(mode) ? model : null);
        out.put("notice", notice);
        out.put("dataAsOf", dataAsOf);
        return out;
    }

    public List<Map<String, Object>> conversations() {
        Map<String, Object> user = AuthContext.require();
        long userId = JsonUtil.longVal(user.get("id"));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, title, created_at, updated_at FROM boss_ai_conversation WHERE user_id = ? ORDER BY updated_at DESC LIMIT 50",
                userId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("id", r.get("id"));
            v.put("title", r.get("title"));
            v.put("createdAt", AxisService.fmt(r.get("created_at")));
            v.put("updatedAt", AxisService.fmt(r.get("updated_at")));
            out.add(v);
        }
        return out;
    }

    public Map<String, Object> conversationMessages(long id) {
        Map<String, Object> user = AuthContext.require();
        long userId = JsonUtil.longVal(user.get("id"));
        List<Map<String, Object>> conv = jdbc.queryForList(
                "SELECT id, title FROM boss_ai_conversation WHERE id = ? AND user_id = ?", id, userId);
        if (conv.isEmpty()) {
            throw new ApiException(404, "会话不存在");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, role, content, sources_json, created_at FROM boss_ai_message WHERE conversation_id = ? ORDER BY id ASC", id);
        List<Map<String, Object>> messages = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.get("id"));
            m.put("role", r.get("role"));
            m.put("content", r.get("content"));
            m.put("sources", JsonUtil.toList(r.get("sources_json") == null ? null : String.valueOf(r.get("sources_json"))));
            m.put("createdAt", AxisService.fmt(r.get("created_at")));
            messages.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", conv.get(0).get("id"));
        out.put("title", conv.get(0).get("title"));
        out.put("messages", messages);
        return out;
    }

    // ===================== 快照构建 =====================

    private static class Snapshot {
        String dataAsOf;
        String contextJson;
        String contextJsonBrief;
        List<Map<String, Object>> sources;
        Map<String, Object> overview;

        String systemPrompt() {
            return SYSTEM_PROMPT;
        }
    }

    private Snapshot buildSnapshot(String question) {
        Snapshot s = new Snapshot();
        Map<String, Object> overview = boardService.overview();
        s.overview = overview;
        Map<String, Object> ctx = new LinkedHashMap<>();
        s.dataAsOf = str(overview.get("generatedAt"));
        ctx.put("dataAsOf", s.dataAsOf);
        Map<String, Object> ov = new LinkedHashMap<>();
        ov.put("kpis", overview.get("kpis"));
        ov.put("riskTotal", overview.get("riskTotal"));
        ov.put("risks", overview.get("risks"));
        ov.put("systems", overview.get("systems"));
        ov.put("pendingApprovalCount", overview.get("pendingApprovalCount"));
        ov.put("pendingApprovals", overview.get("pendingApprovals"));
        ov.put("feedbackUnread", overview.get("feedbackUnread"));
        ov.put("feedbackThreads", overview.get("feedbackThreads"));
        ov.put("announcements", overview.get("announcements"));
        ov.put("axisSummary", overview.get("axisSummary"));
        ov.put("axisRecent", overview.get("axisRecent"));
        ov.put("dispatchOpen", overview.get("dispatchOpen"));
        ctx.put("overview", ov);

        Map<String, Object> boards = new LinkedHashMap<>();
        for (String code : List.of("CRM", "TECH", "EPC")) {
            try {
                Map<String, Object> board = boardService.board(code);
                Map<String, Object> b = new LinkedHashMap<>();
                b.put("meta", board.get("meta"));
                b.put("kpis", board.get("kpis"));
                b.put("counts", board.get("counts"));
                b.put("risks", board.get("risks"));
                b.put("sections", trimSections(board.get("sections")));
                boards.put(code, b);
            } catch (Exception ignored) {
            }
        }
        ctx.put("boards", boards);
        ctx.put("pendingApprovalItems", limit(approvalService.list("PENDING", null, "SOURCE").get("items"), 30));
        ctx.put("recentAnnouncements", limit(announcementService.list(null, null, null, 0, 15).get("items"), 15));
        ctx.put("feedbackUnreadThreads", limit(feedbackService.list(null, 1, null, 0, 20).get("items"), 20));
        ctx.put("dispatches", limit(dispatchService.list(null, null, 0, 20).get("items"), 20));
        ctx.put("axisEvents", limit(axisService.page(null, null, null, null, null, 0, 50).get("items"), 50));
        Map<String, Object> search = boardService.search(question);
        Map<String, Object> searchTrim = new LinkedHashMap<>();
        searchTrim.put("keyword", search.get("keyword"));
        searchTrim.put("axisEvents", limit(search.get("axisEvents"), 10));
        searchTrim.put("announcements", limit(search.get("announcements"), 6));
        searchTrim.put("feedback", limit(search.get("feedback"), 6));
        searchTrim.put("approvals", limit(search.get("approvals"), 6));
        searchTrim.put("dispatches", limit(search.get("dispatches"), 6));
        ctx.put("search", searchTrim);

        s.contextJson = JsonUtil.toJson(ctx);
        if (s.contextJson.length() > 45000) {
            // 数据量太大时去掉看板明细 sections，保留 KPI 与风险
            for (Object b : boards.values()) {
                if (b instanceof Map<?, ?> m) {
                    m.remove("sections");
                }
            }
            s.contextJson = JsonUtil.toJson(ctx);
        }
        if (s.contextJson.length() > 60000) {
            s.contextJson = s.contextJson.substring(0, 60000);
        }
        s.contextJsonBrief = s.contextJson;

        List<Map<String, Object>> sources = new ArrayList<>();
        sources.add(source("看板快照", "销售 CRM / 技术支持 TECH / 工程 EPC 看板", s.dataAsOf));
        sources.add(source("经营总览", "核心 KPI、风险与待决策", s.dataAsOf));
        sources.add(source("业务全轴", "近期 " + sizeOf(search.get("axisEvents")) + " 条关联事件", s.dataAsOf));
        if (hasItems(searchTrim.get("axisEvents"))) {
            sources.add(source("关键词检索", "命中业务轴事件：" + question, s.dataAsOf));
        }
        if (hasItems(searchTrim.get("dispatches"))) {
            sources.add(source("督办台账", "命中督办事项", s.dataAsOf));
        }
        s.sources = sources;
        return s;
    }

    private static Object trimSections(Object sections) {
        if (!(sections instanceof List<?> list)) {
            return List.of();
        }
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < Math.min(12, list.size()); i++) {
            Object sec = list.get(i);
            if (sec instanceof Map<?, ?> m) {
                Map<String, Object> copy = new LinkedHashMap<>();
                m.forEach((k, v) -> copy.put(String.valueOf(k), v));
                Object data = copy.get("data");
                if (data instanceof List<?> rows && rows.size() > 10) {
                    copy.put("data", rows.subList(0, 10));
                } else if (data instanceof Map<?, ?> dm) {
                    Map<String, Object> dc = new LinkedHashMap<>();
                    dm.forEach((k, v) -> dc.put(String.valueOf(k), v));
                    for (String key : List.of("items", "rows", "list")) {
                        Object inner = dc.get(key);
                        if (inner instanceof List<?> rows && rows.size() > 10) {
                            dc.put(key, rows.subList(0, 10));
                        }
                    }
                    copy.put("data", dc);
                }
                out.add(copy);
            }
        }
        return out;
    }

    // ===================== 模型调用 =====================

    private String callAi(String systemPrompt, String question, String contextJson) throws Exception {
        BossProperties.Ai ai = props.getAi();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", ai.getModel());
        body.put("stream", false);
        body.put("temperature", 0.2);
        body.put("max_tokens", Math.max(1024, ai.getMaxTokens()));
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        messages.add(Map.of("role", "user", "content",
                "【实时数据快照 JSON】\n" + contextJson + "\n\n【总经理问题】\n" + question));
        body.put("messages", messages);
        String base = ai.getBaseUrl() == null ? "" : ai.getBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String url = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(3000, ai.getTimeoutMs())))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + ai.getApiKey())
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtil.toJson(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new IllegalStateException("AI HTTP " + resp.statusCode());
        }
        String content = JsonUtil.tree(resp.body()).path("choices").path(0).path("message").path("content").asText("");
        if (content.isBlank()) {
            throw new IllegalStateException("AI 返回为空");
        }
        return content.trim();
    }

    // ===================== 本地回落 =====================

    private String localAnswer(String question, Snapshot snapshot) {
        Map<String, Object> ov = snapshot.overview;
        StringBuilder sb = new StringBuilder();
        sb.append("**小澈 · 本地检索汇总**（数据时间：").append(snapshot.dataAsOf).append("）\n\n");
        List<Map<String, Object>> kpis = maps(ov.get("kpis"));
        sb.append("**核心指标**\n");
        for (Map<String, Object> k : kpis) {
            sb.append("- ").append(k.get("label")).append("：").append(k.get("display"));
            if (k.get("targetRate") != null) {
                sb.append("（目标达成 ").append(k.get("targetRate")).append("%）");
            }
            sb.append("\n");
        }
        List<Map<String, Object>> risks = maps(ov.get("risks"));
        int riskTotal = JsonUtil.intVal(ov.get("riskTotal"), risks.size());
        sb.append("\n**风险与待办**（共 ").append(riskTotal).append(" 项）\n");
        int shown = 0;
        for (Map<String, Object> r : risks) {
            if (shown++ >= 5) {
                break;
            }
            sb.append("- [").append(r.get("level")).append("] ").append(r.get("title"))
                    .append("（").append(r.get("sourceSystem")).append("）\n");
        }
        if (risks.isEmpty()) {
            sb.append("- 暂无重大风险\n");
        }
        sb.append("\n**待总经理决策** ").append(ov.get("pendingApprovalCount")).append(" 项；")
                .append("**未回复留言** ").append(ov.get("feedbackUnread")).append(" 条；")
                .append("**待闭环督办** ").append(ov.get("dispatchOpen")).append(" 项。\n");

        Map<String, Object> search = boardService.search(question);
        List<Map<String, Object>> hits = maps(search.get("axisEvents"));
        if (!hits.isEmpty()) {
            sb.append("\n**与“").append(question).append("”相关的业务轴事件**\n");
            int n = 0;
            for (Map<String, Object> e : hits) {
                if (n++ >= 5) {
                    break;
                }
                sb.append("- ").append(e.get("occurredAt")).append(" [").append(e.get("sourceSystem")).append("/")
                        .append(e.get("lane")).append("] ").append(e.get("title"));
                if (e.get("bizKey") != null) {
                    sb.append("（主线 ").append(e.get("bizKey")).append("）");
                }
                sb.append("\n");
            }
        }
        List<Map<String, Object>> dHits = maps(search.get("dispatches"));
        if (!dHits.isEmpty()) {
            sb.append("\n**相关督办事项**\n");
            for (Map<String, Object> d : dHits) {
                sb.append("- ").append(d.get("title")).append(" · 负责人 ").append(d.get("owner_name"))
                        .append(" · 状态 ").append(d.get("status")).append("\n");
            }
        }
        sb.append("\n> 提示：本地检索仅汇总现有快照；配置 AI 模型后可获得更完整的分析建议。需要发布公告、审批或新增督办，请在对应功能模块中确认办理。");
        return sb.toString();
    }

    // ===================== 工具 =====================

    private static Map<String, Object> source(String type, String title, String time) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", type);
        s.put("title", title);
        s.put("dataAsOf", time);
        return s;
    }

    private static Object limit(Object list, int max) {
        if (list instanceof List<?> l) {
            return l.size() > max ? new ArrayList<>(l.subList(0, max)) : l;
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> maps(Object value) {
        if (value instanceof List<?> list) {
            return (List<Map<String, Object>>) list;
        }
        return List.of();
    }

    private static boolean hasItems(Object value) {
        return value instanceof List<?> l && !l.isEmpty();
    }

    private static int sizeOf(Object value) {
        return value instanceof List<?> l ? l.size() : 0;
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }
}
