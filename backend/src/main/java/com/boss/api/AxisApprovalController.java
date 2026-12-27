package com.boss.api;

import com.boss.common.ApiResponse;
import com.boss.service.ApprovalService;
import com.boss.service.AxisService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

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
                                           @RequestParam(required = false, defaultValue = "CRM") String system) {
        return ApiResponse.ok(axisService.stageRecord(bizKey, stage, stageCode, system));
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
