package io.github.xiaowuiot.vehicle.platform.dashboard;

import io.github.xiaowuiot.vehicle.core.common.ApiResponse;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.archive.MediaFile;
import io.github.xiaowuiot.vehicle.platform.archive.MediaFileRepository;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecord;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecordRepository;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.device.Terminal;
import io.github.xiaowuiot.vehicle.platform.device.TerminalRepository;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

@Tag(name = "首页概览")
@RestController
@RequestMapping("/api/v1/dashboard")
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DashboardController {

    private final MonitorService monitor;
    private final TerminalRepository terminals;
    private final SafetyAlarmRecordRepository safetyAlarms;
    private final MediaFileRepository media;
    private final DataScopeResolver scopes;
    private final Clock clock;
    private final ZoneId zone;

    /**
     * @param vehicles          车辆状态统计（在线、行驶、报警……）
     * @param terminals         可见终端总数
     * @param safetyAlarmsToday 今天（业务时区）的主动安全报警数
     * @param mediaToday        今天收到的多媒体数
     */
    public record Summary(MonitorService.Summary vehicles, long terminals, long safetyAlarmsToday, long mediaToday,
                          Instant generatedAt) {
    }

    @Operation(summary = "首页概览", description = "当前用户数据范围内的车辆状态、终端数、今日报警和多媒体数量")
    @PreAuthorize("hasAuthority('monitor:view')")
    @GetMapping("/summary")
    public ApiResponse<Summary> summary() {
        DataScope scope = scopes.current();
        Instant now = clock.instant();
        Instant today = LocalDate.ofInstant(now, zone).atStartOfDay(zone).toInstant();
        long terminalCount = terminals.count(scope.<Terminal>spec("orgId"));
        long alarms = safetyAlarms.count(scope.<SafetyAlarmRecord>spec("orgId")
                .and(Specs.between("occurredAt", today, null)));
        long mediaCount = media.count(scope.<MediaFile>spec("orgId")
                .and(Specs.between("occurredAt", today, null)));
        return ApiResponse.ok(new Summary(monitor.summary(null), terminalCount, alarms, mediaCount, now));
    }
}
