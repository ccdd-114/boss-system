package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.service.DispatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/boss/admin-api/dispatches")
@RequiredArgsConstructor
public class DispatchController {

    private final DispatchService dispatchService;

    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) String status,
                                    @RequestParam(required = false) String keyword,
                                    @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(dispatchService.list(status, keyword, page, size));
    }

    @GetMapping("/{id}")
    public Map<String, Object> detail(@PathVariable long id) {
        return ApiResponse.ok(dispatchService.detail(id));
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(dispatchService.create(body));
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(dispatchService.update(id, body));
    }

    @PostMapping("/{id}/logs")
    public Map<String, Object> addLog(@PathVariable long id, @RequestBody Map<String, Object> body) {
        String content = body.get("content") == null ? null : String.valueOf(body.get("content"));
        String action = body.get("action") == null ? null : String.valueOf(body.get("action"));
        return ApiResponse.ok(dispatchService.addLog(id, action, content));
    }
}
