package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.service.AnnouncementService;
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
public class AnnouncementController {

    private final AnnouncementService announcementService;

    @GetMapping("/announcements")
    public Map<String, Object> list(@RequestParam(required = false) String status,
                                    @RequestParam(required = false) String origin,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(announcementService.list(status, origin, keyword, page, size));
    }

    @GetMapping("/announcements/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        return ApiResponse.ok(announcementService.detail(id));
    }

    @PostMapping("/announcements")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(announcementService.create(body));
    }

    @PostMapping("/announcements/{id}/approve")
    public Map<String, Object> approve(@PathVariable long id,
                                       @RequestBody(required = false) Map<String, Object> body) {
        String comment = body != null && body.get("comment") != null ? String.valueOf(body.get("comment")) : "";
        return ApiResponse.ok(announcementService.approve(id, comment));
    }

    @PostMapping("/announcements/{id}/reject")
    public Map<String, Object> reject(@PathVariable long id,
                                      @RequestBody(required = false) Map<String, Object> body) {
        String comment = body != null && body.get("comment") != null ? String.valueOf(body.get("comment")) : "";
        if (comment.isBlank()) {
            return ApiResponse.error(400, "驳回时请填写原因");
        }
        return ApiResponse.ok(announcementService.reject(id, comment));
    }

    @PostMapping("/announcements/{id}/offline")
    public Map<String, Object> offline(@PathVariable long id) {
        return ApiResponse.ok(announcementService.offline(id));
    }

    @PostMapping("/announcements/{id}/read")
    public Map<String, Object> read(@PathVariable long id) {
        return ApiResponse.ok(announcementService.markRead(id));
    }
}
