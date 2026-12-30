package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.integration.SignClient;
import com.boss.service.ApprovalService;
import com.boss.service.AxisService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/boss/admin-api")
@RequiredArgsConstructor
public class AxisApprovalController {

    private final AxisService axisService;
    private final ApprovalService approvalService;

    @GetMapping("/axis/events")
    public Map<String, Object> events(@RequestParam(required = false) String lane,
                                      @RequestParam(required = false) String bizKey,
                                      @RequestParam(required = false) String system,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) String since,
                                      @RequestParam(required = false) String customer,
                                      @RequestParam(required = false) String bizType,
                                      @RequestParam(required = false) String ownerDept,
                                      @RequestParam(required = false) String ownerName,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "50") int size) {
        return ApiResponse.ok(axisService.page(lane, bizKey, system, keyword, since,
                customer, bizType, ownerDept, ownerName, page, size));
    }

    @GetMapping("/axis/chains")
    public Map<String, Object> chains(@RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) String customer,
                                      @RequestParam(required = false) String bizKey,
                                      @RequestParam(required = false) String bizType,
                                      @RequestParam(required = false) String ownerDept,
                                      @RequestParam(required = false) String ownerName,
                                      @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(axisService.chains(keyword, customer, bizKey, bizType, ownerDept, ownerName, limit));
    }

    @GetMapping("/axis/options")
    public Map<String, Object> options() {
        return ApiResponse.ok(axisService.options());
    }

    @GetMapping("/axis/unlinked")
    public Map<String, Object> unlinked(@RequestParam(required = false) String system,
                                        @RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(axisService.unlinked(system, limit));
    }

    @GetMapping("/axis/subjects")
    public Map<String, Object> subjects(@RequestParam(required = false) String keyword,
                                        @RequestParam(defaultValue = "100") int limit) {
        return ApiResponse.ok(axisService.subjects(keyword, limit));
    }

    @GetMapping("/axis/summary")
    public Map<String, Object> summary() {
        return ApiResponse.ok(axisService.summary());
    }

    /** 有序总轴：某条业务的全部节点按发生时间升序返回。 */
    @GetMapping("/axis/business")
    public Map<String, Object> business(@RequestParam("bizKey") String bizKey) {
        return ApiResponse.ok(axisService.business(bizKey));
    }

    /** 节点详情。 */
    @GetMapping("/axis/node/{id}")
    public Map<String, Object> node(@PathVariable("id") long id) {
        return ApiResponse.ok(axisService.node(id));
    }

    /** 项目阶段轴：销售阶段 + EPC 阶段合成一条整轴（节点名沿用两系统阶段名）。 */
    @GetMapping("/axis/stageboard")
    public Map<String, Object> stageBoard(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(axisService.stageBoard(keyword));
    }

    /** 阶段记录与待填写内容（弹窗用）：转发到 CRM/EPC 适配器。 */
    @GetMapping("/axis/stage-record")
    public Map<String, Object> stageRecord(@RequestParam("bizKey") String bizKey,
                                           @RequestParam(required = false) String stage,
                                           @RequestParam(required = false) String stageCode,
                                           @RequestParam(required = false, defaultValue = "CRM") String system,
                                           @RequestParam(required = false, defaultValue = "false") boolean isCurrent) {
        return ApiResponse.ok(axisService.stageRecord(bizKey, stage, stageCode, system, isCurrent));
    }

    /**
     * 资料下载代理：按前端传的 kind + 数值 id 调源系统（EPC/CRM）下载接口，返回文件字节。
     * 只接受白名单 kind，路径由 boss 拼（不接受任意 URL）。
     */
    @GetMapping("/axis/download")
    public ResponseEntity<?> download(@RequestParam("kind") String kind,
                                      @RequestParam(required = false) Long projectId,
                                      @RequestParam(required = false) Long attachmentId,
                                      @RequestParam(required = false) Long docId,
                                      @RequestParam(required = false) Long orderId,
                                      @RequestParam(required = false) Long voucherId,
                                      @RequestParam(required = false) Long archiveId) {
        SignClient.DownloadResult r = axisService.downloadFile(kind, projectId, attachmentId, docId, orderId, voucherId, archiveId);
        if (r == null || r.bytes() == null) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ApiResponse.error(502, "下载失败：源系统未返回文件"));
        }
        String encoded = URLEncoder.encode(r.fileName() == null ? "file" : r.fileName(), StandardCharsets.UTF_8)
                .replace("+", "%20");
        MediaType ct = MediaType.APPLICATION_OCTET_STREAM;
        try {
            if (r.contentType() != null && !r.contentType().isBlank()) {
                ct = MediaType.parseMediaType(r.contentType());
            }
        } catch (Exception ignored) {
            // 非法 Content-Type 退回 octet-stream
        }
        return ResponseEntity.ok()
                .contentType(ct)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION)
                .body(r.bytes());
    }

    @GetMapping("/approvals")
    public Map<String, Object> approvals(@RequestParam(required = false) String status,
                                         @RequestParam(required = false) String type,
                                         @RequestParam(required = false) String scope) {
        return ApiResponse.ok(approvalService.list(status, type, scope));
    }

    @GetMapping("/approvals/pending-count")
    public Map<String, Object> pendingCount() {
        return ApiResponse.ok(Map.of("count", approvalService.pendingCount()));
    }

    @PostMapping("/approvals/{key}/decide")
    public Map<String, Object> decide(@PathVariable String key, @RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> b = body == null ? Map.of() : body;
        String decision = b.get("decision") == null ? null : String.valueOf(b.get("decision"));
        String comment = b.get("comment") == null ? null : String.valueOf(b.get("comment"));
        return ApiResponse.ok(approvalService.decide(key, decision, comment));
    }

    @PostMapping("/approvals/{key}/approve")
    public Map<String, Object> approve(@PathVariable String key, @RequestBody(required = false) Map<String, Object> body) {
        String comment = body != null && body.get("comment") != null ? String.valueOf(body.get("comment")) : null;
        return ApiResponse.ok(approvalService.decide(key, "APPROVE", comment));
    }

    @PostMapping("/approvals/{key}/reject")
    public Map<String, Object> reject(@PathVariable String key, @RequestBody(required = false) Map<String, Object> body) {
        String comment = body != null && body.get("comment") != null ? String.valueOf(body.get("comment")) : null;
        if (comment == null || comment.isBlank()) {
            Map<String, Object> res = new LinkedHashMap<>();
            return ApiResponse.error(400, "驳回时请填写原因");
        }
        return ApiResponse.ok(approvalService.decide(key, "REJECT", comment));
    }
}
