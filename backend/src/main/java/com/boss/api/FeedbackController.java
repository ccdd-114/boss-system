package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.service.FeedbackService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/boss/admin-api")
@RequiredArgsConstructor
public class FeedbackController {

    private final FeedbackService feedbackService;

    @GetMapping("/feedback/threads")
    public Map<String, Object> threads(@RequestParam(required = false) String system,
                                       @RequestParam(required = false) Integer unread,
                                       @RequestParam(required = false) String keyword,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(feedbackService.list(system, unread, keyword, page, size));
    }

    @GetMapping("/feedback/threads/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        return ApiResponse.ok(feedbackService.detail(id));
    }

    @PostMapping("/feedback/threads")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(feedbackService.create(body));
    }

    @PostMapping("/feedback/threads/{id}/reply")
    public Map<String, Object> reply(@PathVariable long id, @RequestBody Map<String, Object> body) {
        String content = body.get("content") == null ? null : String.valueOf(body.get("content"));
        return ApiResponse.ok(feedbackService.reply(id, content));
    }

    @PostMapping("/feedback/threads/{id}/read")
    public Map<String, Object> read(@PathVariable long id) {
        return ApiResponse.ok(feedbackService.markRead(id));
    }

    @GetMapping("/feedback/targets")
    public Map<String, Object> targets(@RequestParam String system) {
        return ApiResponse.ok(feedbackService.targets(system));
    }
}
