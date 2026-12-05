package io.github.xiaowuiot.vehicle.platform.ota;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.audit.Audited;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "远程升级")
@RestController
@RequestMapping("/api/v1/ota")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class OtaController {

    private final OtaService service;

    @Operation(summary = "上传升级包", description = "multipart：file + name、upgradeType（0 终端 12 IC 卡读卡器 52 北斗模块）、makerId、version，可选 sha256 校验")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "ota", action = "上传升级包", target = "#form.name() + ' ' + #form.version()")
    @PostMapping(path = "/packages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Long> upload(@RequestPart("file") MultipartFile file,
                                    @Valid @ModelAttribute OtaService.PackageForm form) {
        return ApiResponse.ok(service.upload(file, form));
    }

    @Operation(summary = "升级包列表")
    @PreAuthorize("hasAuthority('device:manage')")
    @GetMapping("/packages")
    public ApiResponse<PageResult<OtaService.PackageView>> packages(@RequestParam(required = false) String keyword,
                                                                    PageQuery page) {
        return ApiResponse.ok(service.packages(keyword, page));
    }

    @Operation(summary = "删除升级包", description = "有执行中的任务在用时不能删除")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "ota", action = "删除升级包", target = "#id")
    @DeleteMapping("/packages/{id}")
    public ApiResponse<Void> deletePackage(@PathVariable long id) {
        service.deletePackage(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "创建升级任务", description = """
            按 vehicleIds（发给车辆的主终端）或 terminalIds（直接按终端号，没绑车的终端也可以）下发 0x8108，
            两者至少一项；按 concurrency 并发，创建后立即开始执行""")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "ota", action = "创建升级任务", target = "#form.name() + ' x' + #form.targetCount()")
    @PostMapping("/tasks")
    public ApiResponse<Long> createTask(@Valid @RequestBody OtaService.TaskForm form) {
        return ApiResponse.ok(service.createTask(form));
    }

    @Operation(summary = "升级任务列表", description = "progress 为各状态的车辆数")
    @PreAuthorize("hasAuthority('device:manage')")
    @GetMapping("/tasks")
    public ApiResponse<PageResult<OtaService.TaskView>> tasks(PageQuery page) {
        return ApiResponse.ok(service.tasks(page));
    }

    @Operation(summary = "升级任务详情")
    @PreAuthorize("hasAuthority('device:manage')")
    @GetMapping("/tasks/{id}")
    public ApiResponse<OtaService.TaskView> task(@PathVariable long id) {
        return ApiResponse.ok(service.task(id));
    }

    @Operation(summary = "终端的升级记录", description = "一台终端在各升级任务里的明细，新的在前")
    @PreAuthorize("hasAuthority('device:manage')")
    @GetMapping("/terminals/{terminalId}/items")
    public ApiResponse<PageResult<OtaService.TerminalItemView>> terminalItems(@PathVariable String terminalId,
                                                                             PageQuery page) {
        return ApiResponse.ok(service.terminalItems(terminalId, page));
    }

    @Operation(summary = "升级任务明细", description = """
            每辆车的状态：WAITING / SENDING / SUCCESS（终端已收到升级包）/ UPGRADED（终端报告升级成功）/
            FAILED / OFFLINE / CANCELLED""")
    @PreAuthorize("hasAuthority('device:manage')")
    @GetMapping("/tasks/{id}/items")
    public ApiResponse<PageResult<OtaService.ItemView>> items(@PathVariable long id,
                                                              @RequestParam(required = false) UpgradeTaskItem.Status status,
                                                              PageQuery page) {
        return ApiResponse.ok(service.items(id, status, page));
    }

    @Operation(summary = "取消升级任务", description = "正在下发的几台发完为止，排队的不再发")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "ota", action = "取消升级任务", target = "#id")
    @PostMapping("/tasks/{id}/cancel")
    public ApiResponse<Void> cancel(@PathVariable long id) {
        service.cancel(id);
        return ApiResponse.ok();
    }

    @Operation(summary = "重试失败项", description = "失败、离线的车辆重新排队下发，返回重新排队的数量")
    @PreAuthorize("hasAuthority('device:manage')")
    @Audited(module = "ota", action = "重试升级失败项", target = "#id")
    @PostMapping("/tasks/{id}/retry")
    public ApiResponse<Integer> retry(@PathVariable long id) {
        return ApiResponse.ok(service.retry(id));
    }
}
