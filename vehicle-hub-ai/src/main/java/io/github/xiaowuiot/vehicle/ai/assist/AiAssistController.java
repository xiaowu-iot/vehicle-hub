package io.github.xiaowuiot.vehicle.ai.assist;

import io.github.xiaowuiot.vehicle.ai.agent.action.ActionView;
import io.github.xiaowuiot.vehicle.ai.assist.diagnosis.Diagnosis;
import io.github.xiaowuiot.vehicle.ai.assist.diagnosis.DiagnosisService;
import io.github.xiaowuiot.vehicle.ai.assist.packet.PacketExplainService;
import io.github.xiaowuiot.vehicle.ai.assist.postquery.PostQueryAssistant;
import io.github.xiaowuiot.vehicle.ai.assist.push.PushDraftService;
import io.github.xiaowuiot.vehicle.ai.tool.VehicleLocator;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 辅助：报文解读、接入诊断、推送配置助手、809 查岗起草。
 */
@Tag(name = "AI 辅助")
@RestController
@RequestMapping("/api/v1/ai")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AiAssistController {

    private final PacketExplainService packets;
    private final DiagnosisService diagnosis;
    private final VehicleLocator locator;
    private final PushDraftService pushDrafts;
    private final PostQueryAssistant postQueries;

    /**
     * @param protocol 指定协议 id，空表示自动识别
     * @param explain  要不要模型解释，默认要
     */
    public record ExplainForm(@NotBlank @Size(max = 40_000) String hex, @Size(max = 32) String protocol, Boolean explain) {
    }

    /**
     * 车辆三选一。
     *
     * @param kind    问题类型，默认 AUTO
     * @param explain 要不要模型把结论写成人话，默认要
     */
    public record DiagnoseForm(Long vehicleId, @Size(max = 16) String plateNo, @Size(max = 20) String terminalId,
                               Diagnosis.Kind kind, Boolean explain) {
    }

    public record PushDraftForm(@NotBlank @Size(max = 1000) String description) {
    }

    @Operation(summary = "支持解读的协议")
    @PreAuthorize("hasAuthority('ai:use')")
    @GetMapping("/packets/protocols")
    public ApiResponse<List<PacketExplainService.ProtocolInfo>> protocols() {
        return ApiResponse.ok(packets.protocols());
    }

    @Operation(summary = "报文解读：协议库拆字段树，模型解释含义、指出可疑字段")
    @PreAuthorize("hasAuthority('ai:use')")
    @PostMapping("/packets/explain")
    public ApiResponse<PacketExplainService.Explanation> explain(@Valid @RequestBody ExplainForm form) {
        return ApiResponse.ok(packets.explain(form.hex(), form.protocol(), !Boolean.FALSE.equals(form.explain())));
    }

    @Operation(summary = "接入诊断：为什么不在线 / 鉴权失败 / 定位漂移")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('monitor:view')")
    @PostMapping("/diagnoses")
    public ApiResponse<DiagnosisService.DiagnosisResult> diagnose(@Valid @RequestBody DiagnoseForm form) {
        return ApiResponse.ok(diagnosis.diagnose(locator.locate(form.vehicleId(), form.plateNo(), form.terminalId()),
                form.kind(), !Boolean.FALSE.equals(form.explain())));
    }

    @Operation(summary = "推送配置助手：一句话生成推送订阅草稿（校验通过后生成待确认动作）")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('push:manage')")
    @PostMapping("/push-drafts")
    public ApiResponse<PushDraftService.PushDraft> pushDraft(@Valid @RequestBody PushDraftForm form) {
        return ApiResponse.ok(pushDrafts.draft(form.description().strip()));
    }

    @Operation(summary = "为 809 查岗起草回答（生成待确认动作，已有未处理的直接返回）")
    @PreAuthorize("hasAuthority('ai:use') and hasAuthority('jt809:manage')")
    @PostMapping("/post-queries/{eventId}/draft")
    public ApiResponse<ActionView> draftPostQuery(@PathVariable long eventId) {
        return ApiResponse.ok(postQueries.draftNow(eventId));
    }
}
