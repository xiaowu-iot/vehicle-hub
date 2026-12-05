package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.jt809.lower.Jt809LowerService;
import io.github.xiaowuiot.vehicle.integration.jt809.mock.MockUpperPlatform;
import io.github.xiaowuiot.vehicle.integration.jt809.upper.Jt809UpperService;
import io.github.xiaowuiot.vehicle.integration.jt809.upper.UpperServer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/**
 * JT/T 809 上下级平台：上报链路、往来事件（查岗、督办……）、下级平台台账、模拟上级。
 */
@Tag(name = "JT/T 809", description = "作为下级向监管平台上报；作为上级接收下级平台接入")
@RestController
@RequestMapping("/api/v1/jt809")
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class Jt809Controller {

    private static final String VIEW = "hasAuthority('jt809:view')";
    private static final String MANAGE = "hasAuthority('jt809:manage')";

    private final Jt809AdminService admin;
    private final Jt809EventStore events;
    private final ObjectProvider<Jt809LowerService> lower;
    private final ObjectProvider<Jt809UpperService> upper;
    private final ObjectProvider<MockUpperPlatform> mock;
    private final AccessGuard guard;

    // ======================= 请求体 =======================

    public record AnswerRequest(@NotBlank @Size(max = 500) String answer) {
    }

    /**
     * @param result 0 处理中 1 已处理完毕 2 不作处理 3 将来处理
     */
    public record SupervisionRequest(@Min(0) @Max(3) int result, @Size(max = 200) String remark) {
    }

    /**
     * @param subType 0x1207 申请交换 / 0x1208 取消交换 / 0x1209 补发定位（十进制 4615 / 4616 / 4617）
     */
    public record ExchangeRequest(int subType, @NotBlank String plateNo, int plateColor, Instant from, Instant to) {
    }

    /**
     * @param objectType 查岗对象类型：1 当前连接的下级平台 2 下级平台所属单一业户 3 所有业户（待核对原文）
     */
    public record PostQueryRequest(@NotBlank @Size(max = 500) String question, Integer objectType, String objectId) {
    }

    public record InfoRequest(@NotBlank @Size(max = 500) String content) {
    }

    /**
     * @param deadlineMinutes 督办截止时间（分钟后）
     * @param level           0 紧急 1 一般
     */
    public record UrgeTodoRequest(@NotBlank String plateNo, int plateColor, @Min(1) int warnType, Instant warnTime,
                                  @Min(1) @Max(1440) int deadlineMinutes, @Min(0) @Max(1) int level, String supervisor,
                                  String tel, String email) {
    }

    public record PhotoRequest(@NotBlank String plateNo, int plateColor, @Min(0) @Max(255) int lensId,
                               @Min(0) @Max(255) int size) {
    }

    public record VehicleRequest(@NotBlank String plateNo, int plateColor) {
    }

    public record MockUrgeRequest(@NotBlank String plateNo, int plateColor, @Min(1) int warnType,
                                  @Min(1) @Max(1440) int deadlineMinutes) {
    }

    public record IdResult(long id) {
    }

    // ======================= 上报链路（我方是下级） =======================

    @Operation(summary = "上报链路列表（含主从链路状态、上报计数、对账结果）")
    @PreAuthorize(VIEW)
    @GetMapping("/links")
    public ApiResponse<List<Jt809AdminService.LinkView>> links() {
        return ApiResponse.ok(admin.links());
    }

    @Operation(summary = "上报链路详情")
    @PreAuthorize(VIEW)
    @GetMapping("/links/{id}")
    public ApiResponse<Jt809AdminService.LinkView> link(@PathVariable long id) {
        return ApiResponse.ok(admin.link(id));
    }

    @Operation(summary = "新建上报链路", description = "口令、加密参数加密存库；保存后立即启动")
    @PreAuthorize(MANAGE)
    @PostMapping("/links")
    public ApiResponse<Jt809AdminService.LinkView> createLink(@Valid @RequestBody Jt809AdminService.LinkForm form) {
        return ApiResponse.ok(admin.createLink(form));
    }

    @Operation(summary = "修改上报链路", description = "口令留空表示不改；M1/IA1/IC1 都不填表示不改")
    @PreAuthorize(MANAGE)
    @PutMapping("/links/{id}")
    public ApiResponse<Jt809AdminService.LinkView> updateLink(@PathVariable long id,
                                                              @Valid @RequestBody Jt809AdminService.LinkForm form) {
        return ApiResponse.ok(admin.updateLink(id, form));
    }

    @Operation(summary = "删除上报链路")
    @PreAuthorize(MANAGE)
    @DeleteMapping("/links/{id}")
    public ApiResponse<Void> deleteLink(@PathVariable long id) {
        admin.deleteLink(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用上报链路")
    @PreAuthorize(MANAGE)
    @PostMapping("/links/{id}/enable")
    public ApiResponse<Jt809AdminService.LinkView> enableLink(@PathVariable long id) {
        return ApiResponse.ok(admin.setLinkEnabled(id, true));
    }

    @Operation(summary = "停用上报链路", description = "会先发注销（0x1003）和关闭链路通知（0x1008）")
    @PreAuthorize(MANAGE)
    @PostMapping("/links/{id}/disable")
    public ApiResponse<Jt809AdminService.LinkView> disableLink(@PathVariable long id) {
        return ApiResponse.ok(admin.setLinkEnabled(id, false));
    }

    @Operation(summary = "申请交换 / 取消交换 / 补发指定车辆定位", description = "0x1207 / 0x1208 / 0x1209")
    @PreAuthorize(MANAGE)
    @PostMapping("/links/{id}/exchange-requests")
    public ApiResponse<Void> exchange(@PathVariable long id, @Valid @RequestBody ExchangeRequest request) {
        lowerService().requestExchange(id, request.subType(), request.plateNo(), request.plateColor(), request.from(),
                request.to());
        return ApiResponse.ok();
    }

    // ======================= 往来事件 =======================

    @Operation(summary = "809 事件列表", description = "查岗、督办、拍照、监听……新的在前；待处理的带剩余秒数")
    @PreAuthorize(VIEW)
    @GetMapping("/events")
    public ApiResponse<PageResult<Jt809EventStore.View>> events(
            @RequestParam(required = false) Jt809Event.Role role, @RequestParam(required = false) Long linkId,
            @RequestParam(required = false) Jt809EventKind kind, @RequestParam(required = false) Jt809Event.Status status,
            @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(events.search(role, linkId, kind, status, page, size));
    }

    @Operation(summary = "809 事件详情")
    @PreAuthorize(VIEW)
    @GetMapping("/events/{id}")
    public ApiResponse<Jt809EventStore.View> event(@PathVariable long id) {
        return ApiResponse.ok(events.view(events.get(id)));
    }

    @Operation(summary = "回答查岗", description = "经主链路回 0x1301；查岗必须由值班人员回答，平台不会自动应答")
    @PreAuthorize(MANAGE)
    @PostMapping("/events/{id}/answer")
    public ApiResponse<Jt809EventStore.View> answer(@PathVariable long id, @Valid @RequestBody AnswerRequest request) {
        lowerService().answerPostQuery(id, request.answer().trim(), operator());
        return ApiResponse.ok(events.view(events.get(id)));
    }

    @Operation(summary = "应答报警督办", description = "经主链路回 0x1401；「处理中」之后还要再报最终结果")
    @PreAuthorize(MANAGE)
    @PostMapping("/events/{id}/supervision")
    public ApiResponse<Jt809EventStore.View> supervision(@PathVariable long id,
                                                         @Valid @RequestBody SupervisionRequest request) {
        lowerService().answerSupervision(id, request.result(), request.remark(), operator());
        return ApiResponse.ok(events.view(events.get(id)));
    }

    // ======================= 下级平台（我方是上级） =======================

    @Operation(summary = "下级平台台账")
    @PreAuthorize(VIEW)
    @GetMapping("/subordinates")
    public ApiResponse<List<Jt809AdminService.SubordinateView>> subordinates() {
        return ApiResponse.ok(admin.subordinates());
    }

    @Operation(summary = "新建下级平台")
    @PreAuthorize(MANAGE)
    @PostMapping("/subordinates")
    public ApiResponse<Jt809AdminService.SubordinateView> createSubordinate(
            @Valid @RequestBody Jt809AdminService.SubordinateForm form) {
        return ApiResponse.ok(admin.createSubordinate(form));
    }

    @Operation(summary = "修改下级平台", description = "改了之后该下级会被断开，按新配置重新登录")
    @PreAuthorize(MANAGE)
    @PutMapping("/subordinates/{id}")
    public ApiResponse<Jt809AdminService.SubordinateView> updateSubordinate(
            @PathVariable long id, @Valid @RequestBody Jt809AdminService.SubordinateForm form) {
        return ApiResponse.ok(admin.updateSubordinate(id, form));
    }

    @Operation(summary = "删除下级平台")
    @PreAuthorize(MANAGE)
    @DeleteMapping("/subordinates/{id}")
    public ApiResponse<Void> deleteSubordinate(@PathVariable long id) {
        admin.deleteSubordinate(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "启用下级平台")
    @PreAuthorize(MANAGE)
    @PostMapping("/subordinates/{id}/enable")
    public ApiResponse<Jt809AdminService.SubordinateView> enableSubordinate(@PathVariable long id) {
        return ApiResponse.ok(admin.setSubordinateEnabled(id, true));
    }

    @Operation(summary = "停用下级平台")
    @PreAuthorize(MANAGE)
    @PostMapping("/subordinates/{id}/disable")
    public ApiResponse<Jt809AdminService.SubordinateView> disableSubordinate(@PathVariable long id) {
        return ApiResponse.ok(admin.setSubordinateEnabled(id, false));
    }

    @Operation(summary = "在线的下级平台", description = "主从链路状态、收到的定位数")
    @PreAuthorize(VIEW)
    @GetMapping("/subordinates/sessions")
    public ApiResponse<Collection<UpperServer.SessionStatus>> sessions() {
        return ApiResponse.ok(upperService().sessions());
    }

    @Operation(summary = "对下级平台查岗（0x9301）")
    @PreAuthorize(MANAGE)
    @PostMapping("/subordinates/{id}/post-query")
    public ApiResponse<Jt809EventStore.View> postQuery(@PathVariable long id, @Valid @RequestBody PostQueryRequest r) {
        return ApiResponse.ok(upperService().postQuery(id, r.objectType() == null ? 1 : r.objectType(), r.objectId(),
                r.question()));
    }

    @Operation(summary = "下发平台间报文（0x9302）")
    @PreAuthorize(MANAGE)
    @PostMapping("/subordinates/{id}/info")
    public ApiResponse<Jt809EventStore.View> info(@PathVariable long id, @Valid @RequestBody InfoRequest r) {
        return ApiResponse.ok(upperService().sendInfo(id, r.content()));
    }

    @Operation(summary = "报警督办（0x9401）")
    @PreAuthorize(MANAGE)
    @PostMapping("/subordinates/{id}/urge-todo")
    public ApiResponse<Jt809EventStore.View> urgeTodo(@PathVariable long id, @Valid @RequestBody UrgeTodoRequest r) {
        return ApiResponse.ok(upperService().urgeTodo(id, r.plateNo().trim(), r.plateColor(), r.warnType(),
                r.warnTime() == null ? Instant.now() : r.warnTime(), Duration.ofMinutes(r.deadlineMinutes()), r.level(),
                r.supervisor(), r.tel(), r.email()));
    }

    @Operation(summary = "要求下级拍照（0x9502）", description = "照片随 0x1502 回来后存为事件附件")
    @PreAuthorize(MANAGE)
    @PostMapping("/subordinates/{id}/take-photo")
    public ApiResponse<Void> takePhoto(@PathVariable long id, @Valid @RequestBody PhotoRequest r) {
        upperService().takePhoto(id, r.plateNo().trim(), r.plateColor(), r.lensId(), r.size());
        return ApiResponse.ok();
    }

    // ======================= 模拟上级平台 =======================

    @Operation(summary = "模拟上级平台状态", description = "收到的定位、查岗应答、报警、拍照应答")
    @PreAuthorize(VIEW)
    @GetMapping("/mock-upper")
    public ApiResponse<MockUpperPlatform.Status> mockStatus() {
        return ApiResponse.ok(mockUpper().status());
    }

    @Operation(summary = "模拟上级：查岗")
    @PreAuthorize(MANAGE)
    @PostMapping("/mock-upper/post-query")
    public ApiResponse<IdResult> mockPostQuery(@Valid @RequestBody PostQueryRequest r) {
        return ApiResponse.ok(new IdResult(mockUpper().postQuery(r.question())));
    }

    @Operation(summary = "模拟上级：下发平台间报文")
    @PreAuthorize(MANAGE)
    @PostMapping("/mock-upper/info")
    public ApiResponse<IdResult> mockInfo(@Valid @RequestBody InfoRequest r) {
        return ApiResponse.ok(new IdResult(mockUpper().sendInfo(r.content())));
    }

    @Operation(summary = "模拟上级：报警督办")
    @PreAuthorize(MANAGE)
    @PostMapping("/mock-upper/urge-todo")
    public ApiResponse<IdResult> mockUrge(@Valid @RequestBody MockUrgeRequest r) {
        return ApiResponse.ok(new IdResult(mockUpper().urgeTodo(r.plateNo().trim(), r.plateColor(), r.warnType(),
                r.deadlineMinutes())));
    }

    @Operation(summary = "模拟上级：拍照")
    @PreAuthorize(MANAGE)
    @PostMapping("/mock-upper/take-photo")
    public ApiResponse<Void> mockPhoto(@Valid @RequestBody VehicleRequest r) {
        mockUpper().takePhoto(r.plateNo().trim(), r.plateColor());
        return ApiResponse.ok();
    }

    @Operation(summary = "模拟上级：要求补报静态信息")
    @PreAuthorize(MANAGE)
    @PostMapping("/mock-upper/static-info")
    public ApiResponse<Void> mockStaticInfo(@Valid @RequestBody VehicleRequest r) {
        mockUpper().requestStaticInfo(r.plateNo().trim(), r.plateColor());
        return ApiResponse.ok();
    }

    @Operation(summary = "模拟上级：定位数量通知（0x9101）", description = "下级会和自己发出的数量对账")
    @PreAuthorize(MANAGE)
    @PostMapping("/mock-upper/notify-total")
    public ApiResponse<Void> mockNotifyTotal(@RequestParam(defaultValue = "600") @NotNull Integer seconds) {
        mockUpper().notifyTotal(Math.clamp(seconds, 1, 86_400));
        return ApiResponse.ok();
    }

    // ======================= 工具 =======================

    private Jt809LowerService lowerService() {
        Jt809LowerService s = lower.getIfAvailable();
        if (s == null) {
            throw BizException.i18n(IntegrationError.JT809_LINK_OFFLINE, "jt809.lowerDisabled");
        }
        return s;
    }

    private Jt809UpperService upperService() {
        Jt809UpperService s = upper.getIfAvailable();
        if (s == null) {
            throw new BizException(IntegrationError.JT809_UPPER_DISABLED);
        }
        return s;
    }

    private MockUpperPlatform mockUpper() {
        MockUpperPlatform m = mock.getIfAvailable();
        if (m == null) {
            throw new BizException(IntegrationError.JT809_MOCK_DISABLED);
        }
        return m;
    }

    private String operator() {
        return guard.currentUser().map(AccessGuard.CurrentUser::username).orElse("system");
    }
}
