package io.github.xiaowuiot.vehicle.platform.common;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.archive.EnergyRecordRepository;
import io.github.xiaowuiot.vehicle.platform.audit.AuditLogRepository;
import io.github.xiaowuiot.vehicle.platform.audit.LoginLogRepository;
import io.github.xiaowuiot.vehicle.platform.command.CommandRecordRepository;
import io.github.xiaowuiot.vehicle.platform.shadow.OnlineLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.ToIntFunction;

/**
 * 每天凌晨按保留天数清理流水类数据（审计、登录、上下线、指令、新能源数据）。轨迹表的清理见 TrackWriter。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class RetentionJob {

    private final AuditLogRepository audits;
    private final LoginLogRepository logins;
    private final OnlineLogRepository onlineLogs;
    private final CommandRecordRepository commands;
    private final EnergyRecordRepository energy;
    private final PlatformProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Scheduled(cron = "0 30 3 * * *")
    public void purge() {
        var r = props.getRetention();
        purge("审计日志", r.getAuditLogDays(), audits::deleteBefore);
        purge("登录日志", r.getLoginLogDays(), logins::deleteBefore);
        purge("上下线记录", r.getOnlineLogDays(), onlineLogs::deleteBefore);
        purge("指令记录", r.getCommandRecordDays(), commands::deleteBefore);
        purge("新能源数据", r.getEnergyRecordDays(), energy::deleteBefore);
    }

    private void purge(String what, int days, ToIntFunction<Instant> delete) {
        if (days <= 0) {
            return;
        }
        try {
            Instant before = clock.instant().minus(Duration.ofDays(days));
            Integer n = tx.execute(s -> delete.applyAsInt(before));
            if (n != null && n > 0) {
                log.info("清理 {} 天前的{} {} 条", days, what, n);
            }
        } catch (RuntimeException e) {
            log.warn("清理{}失败：{}", what, e.toString());
        }
    }
}
