package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.service.AiService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/boss/admin-api/ai")
@RequiredArgsConstructor
public class AiController {

    private final AiService aiService;

    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestBody Map<String, Object> body) {
        Long conversationId = null;
        Object cid = body.get("conversationId");
        if (cid instanceof Number n) {
            conversationId = n.longValue();
        } else if (cid != null && !String.valueOf(cid).isBlank()) {
            try {
                conversationId = Long.parseLong(String.valueOf(cid));
            } catch (Exception ignored) {
            }
        }
        String message = body.get("message") == null ? null : String.valueOf(body.get("message"));
        return ApiResponse.ok(aiService.chat(conversationId, message));
    }

    @GetMapping("/conversations")
    public Map<String, Object> conversations() {
        return ApiResponse.ok(Map.of("items", aiService.conversations()));
    }

    @GetMapping("/conversations/{id}")
    public Map<String, Object> messages(@PathVariable long id) {
        return ApiResponse.ok(aiService.conversationMessages(id));
    }
}
