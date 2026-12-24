package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.service.BoardService;
import com.boss.service.EmbedSessionService;
import com.boss.service.SyncService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/boss/admin-api")
@RequiredArgsConstructor
public class OverviewSystemController {

    private final BoardService boardService;
    private final SyncService syncService;
    private final EmbedSessionService embedSessionService;

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        return ApiResponse.ok(boardService.overview());
    }

    @GetMapping("/overview/risks")
    public Map<String, Object> risks() {
        return ApiResponse.ok(Map.of("items", boardService.risks()));
    }

    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(boardService.search(keyword));
    }

    @GetMapping("/systems/{code}/board")
    public Map<String, Object> board(@PathVariable String code) {
        return ApiResponse.ok(boardService.board(code));
    }

    @GetMapping("/systems/{code}/embed-session")
    public Map<String, Object> embedSession(@PathVariable String code) {
        return ApiResponse.ok(embedSessionService.session(code));
    }

    @PostMapping("/systems/{code}/refresh")
    public Map<String, Object> refresh(@PathVariable String code) {
        return ApiResponse.ok(syncService.syncSystem(code));
    }

    @PostMapping("/sync/run")
    public Map<String, Object> syncRun() {
        return ApiResponse.ok(syncService.syncAll());
    }

    @GetMapping("/sync/status")
    public Map<String, Object> syncStatus() {
        return ApiResponse.ok(syncService.status());
    }
}
