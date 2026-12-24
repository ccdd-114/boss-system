package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.service.AnnouncementService;
import com.boss.service.ConfigService;
import com.boss.service.SyncService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/boss/admin-api/settings")
@RequiredArgsConstructor
public class SettingsController {

    private final ConfigService configService;
    private final SyncService syncService;
    private final AnnouncementService announcementService;

    @GetMapping("/thresholds")
    public Map<String, Object> thresholds() {
        return ApiResponse.ok(configService.getThresholds());
    }

    @PutMapping("/thresholds")
    public Map<String, Object> updateThresholds(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(configService.updateThresholds(body));
    }

    @GetMapping("/systems")
    public Map<String, Object> systems() {
        return ApiResponse.ok(Map.of("items", configService.systems(false)));
    }

    @PutMapping("/systems/{code}")
    public Map<String, Object> updateSystem(@PathVariable String code, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(configService.updateSystem(code.toUpperCase(), body));
    }

    @GetMapping("/audit")
    public Map<String, Object> audit(@RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(Map.of("items", configService.auditLogs(limit)));
    }

    @GetMapping("/sync/status")
    public Map<String, Object> syncStatus() {
        return ApiResponse.ok(syncService.status());
    }

    @PostMapping("/sync/run")
    public Map<String, Object> syncRun() {
        return ApiResponse.ok(syncService.syncAll());
    }

    @PostMapping("/announcements/{id}/repush")
    public Map<String, Object> repush(@PathVariable long id) {
        announcementService.pushToTargets(id);
        return ApiResponse.ok(announcementService.deliveries(id));
    }
}
