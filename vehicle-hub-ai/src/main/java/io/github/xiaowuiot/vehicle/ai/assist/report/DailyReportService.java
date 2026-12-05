package io.github.xiaowuiot.vehicle.ai.assist.report;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.ai.AiGate;
import io.github.xiaowuiot.vehicle.ai.AiProperties;
import io.github.xiaowuiot.vehicle.ai.assist.alarm.AlarmFeed;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ChatResponse;
import io.github.xiaowuiot.vehicle.ai.model.ModelGateway;
import io.github.xiaowuiot.vehicle.ai.model.ModelRole;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.monitor.MonitorService;
import io.github.xiaowuiot.vehicle.platform.monitor.VehicleIndex;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 安全日报：平台把前一天的数字算好（上下线、主动安全报警、平台报警、AI 复核），模型只负责写成文字。
 * 没配模型时用模板拼出文字，日报照样生成。定时生成的是全平台日报；非超级管理员看到的是按自己数据权限现算的版本。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class DailyReportService {

    private static final String SYSTEM = """
            你是车辆运营平台的安全管理员，要根据平台统计好的数据写一份安全日报。
            要求：只使用给出的数字，不要推算、不要编造没有的数据；数字原样引用。
            结构：一、总体情况（一两句话）；二、主动安全报警（重点类型、重点车辆）；三、平台报警；四、终端在线；
            五、AI 复核（误报情况）；六、建议（2~3 条，针对数据里暴露的问题）。
            纯文本，不超过 500 字。
            """;

    private final AiGate gate;
    private final AiProperties props;
    private final ModelGateway gateway;
    private final DailyReportRepository reports;
    private final AlarmFeed alarmFeed;
    private final MonitorService monitor;
    private final VehicleIndex vehicles;
    private final DataScopeResolver scopes;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final ZoneId zone;
    private final Clock clock;

    /**
     * @param persisted 是否存过库（全平台日报）；按数据权限现算的为 false
     */
    public record ReportView(String day, ReportFacts facts, String content, String model, Instant generatedAt,
                             boolean persisted) {
    }

    /** 每天按配置时间生成前一天的全平台日报。 */
    @Scheduled(cron = "${vh.ai.report.cron:0 30 7 * * *}", zone = "${vh.zone:Asia/Shanghai}")
    public void scheduled() {
        if (!gate.enabled() || !props.getReport().isEnabled()) {
            return;
        }
        try {
            generate(LocalDate.now(clock.withZone(zone)).minusDays(1));
        } catch (RuntimeException e) {
            log.warn("生成安全日报失败：{}", e.toString());
        }
    }

    /** 生成（或重新生成）某天的全平台日报并保存。 */
    public ReportView generate(LocalDate day) {
        ReportFacts facts = facts(day, DataScope.ALL, Messages.get("ai.report.scopeAll"));
        Text text = write(facts);
        DailyReport saved = tx.execute(s -> {
            DailyReport r = reports.findByReportDay(day.toString()).orElseGet(DailyReport::new);
            r.setReportDay(day.toString());
            r.setFacts(json.writeValueAsString(facts));
            r.setContent(text.content());
            r.setModel(text.model());
            r.setGeneratedAt(clock.instant());
            return reports.save(r);
        });
        log.info("安全日报 {} 已生成（{}）", day, text.model() == null ? "模板" : text.model());
        return view(saved);
    }

    public PageResult<ReportView> page(PageQuery page) {
        if (!scopes.current().unrestricted()) {
            return PageResult.empty(page.page(), page.size());
        }
        return PageQuery.result(reports.findAllByOrderByReportDayDesc(page.pageable()), this::view);
    }

    /** 全平台用户取存好的日报；其他用户按自己的数据权限现算（不存库）。 */
    public ReportView get(LocalDate day) {
        DataScope scope = scopes.current();
        if (scope.unrestricted()) {
            return reports.findByReportDay(day.toString()).map(this::view)
                    .orElseThrow(() -> BizException.notFound(Messages.get("ai.report.of", day.toString())));
        }
        ReportFacts facts = facts(day, scope, Messages.get("ai.report.scopeMine"));
        Text text = write(facts);
        return new ReportView(day.toString(), facts, text.content(), text.model(), clock.instant(), false);
    }

    // ======================= 统计 =======================

    ReportFacts facts(LocalDate day, DataScope scope, String scopeName) {
        Instant from = day.atStartOfDay(zone).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(zone).toInstant();
        List<Object> args = new ArrayList<>(List.of(DbTimes.toDb(from), DbTimes.toDb(to)));
        String org = orgClause(scope, args);

        long terminalsOnline = count("SELECT COUNT(DISTINCT terminal_id) FROM vh_online_log WHERE occurred_at >= ? AND occurred_at < ? "
                + "AND online = TRUE" + org, args);
        long offline = count("SELECT COUNT(*) FROM vh_online_log WHERE occurred_at >= ? AND occurred_at < ? AND online = FALSE" + org, args);
        List<ReportFacts.Count> frequentOffline = counts("SELECT terminal_id, COUNT(*) c FROM vh_online_log WHERE occurred_at >= ? "
                + "AND occurred_at < ? AND online = FALSE" + org + " GROUP BY terminal_id ORDER BY c DESC", args, 5);

        long safetyTotal = count("SELECT COUNT(*) FROM vh_safety_alarm WHERE occurred_at >= ? AND occurred_at < ?" + org, args);
        List<ReportFacts.Count> byCategory = counts("SELECT category, COUNT(*) c FROM vh_safety_alarm WHERE occurred_at >= ? "
                + "AND occurred_at < ?" + org + " GROUP BY category ORDER BY c DESC", args, 10);
        List<ReportFacts.Count> byType = counts("SELECT type_name, COUNT(*) c FROM vh_safety_alarm WHERE occurred_at >= ? "
                + "AND occurred_at < ?" + org + " GROUP BY type_name ORDER BY c DESC", args, 10);
        List<ReportFacts.Count> topVehicles = counts("SELECT vehicle_id, COUNT(*) c FROM vh_safety_alarm WHERE occurred_at >= ? "
                        + "AND occurred_at < ? AND vehicle_id IS NOT NULL" + org + " GROUP BY vehicle_id ORDER BY c DESC", args, 5)
                .stream().map(c -> {
                    VehicleIndex.VehicleBrief v = vehicles.get(Long.parseLong(c.name()));
                    return new ReportFacts.Count(v == null || v.plateNo() == null ? Messages.get("ai.report.vehicle", c.name()) : v.plateNo(), c.count());
                }).toList();

        List<AlarmFeed.DailyRow> platformRows = alarmFeed.daily(day, day, scope::allows);
        long platformTotal = platformRows.stream().mapToLong(AlarmFeed.DailyRow::raised).sum();
        long platformHandled = platformRows.stream().mapToLong(AlarmFeed.DailyRow::handled).sum();
        Map<String, Long> byPlatformType = platformRows.stream().collect(Collectors.groupingBy(
                r -> r.typeName() == null ? r.type() : r.typeName(), LinkedHashMap::new,
                Collectors.summingLong(AlarmFeed.DailyRow::raised)));
        List<ReportFacts.Count> platformByType = byPlatformType.entrySet().stream().filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(10)
                .map(e -> new ReportFacts.Count(e.getKey(), e.getValue())).toList();

        List<Object> reviewArgs = new ArrayList<>(List.of(DbTimes.toDb(from), DbTimes.toDb(to)));
        String reviewOrg = orgClause(scope, reviewArgs);
        Map<String, Long> verdicts = new LinkedHashMap<>();
        jdbc.query("SELECT verdict, COUNT(*) FROM vh_ai_alarm_review WHERE reviewed_at >= ? AND reviewed_at < ? "
                + "AND status = 'DONE'" + reviewOrg + " GROUP BY verdict", rs -> {
            verdicts.put(rs.getString(1), rs.getLong(2));
        }, reviewArgs.toArray());
        long autoMarked = count("SELECT COUNT(*) FROM vh_ai_alarm_review WHERE reviewed_at >= ? AND reviewed_at < ? "
                + "AND auto_marked = TRUE" + reviewOrg, reviewArgs);
        long reviewed = verdicts.values().stream().mapToLong(Long::longValue).sum();
        long falseAlarm = verdicts.getOrDefault("FALSE_ALARM", 0L);
        ReportFacts.ReviewStats review = new ReportFacts.ReviewStats(reviewed, verdicts.getOrDefault("REAL", 0L), falseAlarm,
                verdicts.getOrDefault("UNCERTAIN", 0L), autoMarked,
                reviewed == 0 ? 0 : Math.round(falseAlarm * 1000.0 / reviewed) / 10.0);

        MonitorService.Summary summary = monitor.summary(null);
        return new ReportFacts(day.toString(), zone.getId(), scopeName, summary.total(), summary.online(), terminalsOnline,
                offline, frequentOffline, safetyTotal, byCategory, byType, topVehicles, platformTotal, platformHandled,
                platformByType, review);
    }

    private static String orgClause(DataScope scope, List<Object> args) {
        if (scope.unrestricted()) {
            return "";
        }
        if (scope.orgIds().isEmpty()) {
            return " AND 1 = 0";
        }
        args.addAll(scope.orgIds());
        return " AND org_id IN (" + scope.orgIds().stream().map(o -> "?").collect(Collectors.joining(",")) + ")";
    }

    private long count(String sql, List<Object> args) {
        Long n = jdbc.queryForObject(sql, Long.class, args.toArray());
        return n == null ? 0 : n;
    }

    private List<ReportFacts.Count> counts(String sql, List<Object> args, int limit) {
        List<ReportFacts.Count> out = new ArrayList<>();
        jdbc.query(sql, rs -> {
            if (out.size() < limit) {
                String name = rs.getString(1);
                out.add(new ReportFacts.Count(name == null ? Messages.get("ai.diag.unknown") : name, rs.getLong(2)));
            }
        }, args.toArray());
        out.sort(Comparator.comparingLong(ReportFacts.Count::count).reversed());
        return out;
    }

    // ======================= 成文 =======================

    record Text(String content, String model) {
    }

    Text write(ReportFacts f) {
        if (gateway.available(ModelRole.CHAT)) {
            try {
                ChatResponse resp = gateway.call(ChatRequest.simple(CallPurpose.REPORT, SYSTEM,
                        "统计数据（JSON）：" + json.writeValueAsString(f), false), null);
                if (!resp.text().isBlank()) {
                    return new Text(resp.text().strip(), resp.model());
                }
            } catch (BizException e) {
                log.warn("日报 {} 调用模型失败，改用模板：{}", f.day(), e.getMessage());
            }
        }
        return new Text(template(f), null);
    }

    /** 没有模型时的模板文字：只是把数字排成句子。 */
    static String template(ReportFacts f) {
        StringBuilder sb = new StringBuilder();
        String end = Messages.get("ai.report.end");
        sb.append(Messages.get("ai.report.title").formatted(f.day(), f.scope())).append('\n');
        sb.append(Messages.get("ai.report.overall")
                .formatted(f.vehicleTotal(), f.onlineNow(), f.terminalsOnlineDay(), f.offlineEvents())).append('\n');
        sb.append(Messages.get("ai.report.safety").formatted(f.safetyAlarmTotal()));
        if (!f.safetyByType().isEmpty()) {
            sb.append(Messages.get("ai.report.mainTypes", join(f.safetyByType())));
        }
        if (!f.safetyTopVehicles().isEmpty()) {
            sb.append(Messages.get("ai.report.topVehicles", join(f.safetyTopVehicles())));
        }
        sb.append(end).append('\n').append(Messages.get("ai.report.platform")
                .formatted(f.platformAlarmTotal(), f.platformAlarmHandled()));
        if (!f.platformByType().isEmpty()) {
            sb.append(Messages.get("ai.report.mainTypes", join(f.platformByType())));
        }
        sb.append(end).append('\n').append(Messages.get("ai.report.review")
                .formatted(f.review().reviewed(), f.review().real(), f.review().falseAlarm(), f.review().uncertain(),
                        f.review().falseAlarmRate(), f.review().autoMarked()));
        if (!f.frequentOffline().isEmpty()) {
            sb.append('\n').append(Messages.get("ai.report.offline", join(f.frequentOffline()))).append(end);
        }
        return sb.toString();
    }

    private static String join(List<ReportFacts.Count> list) {
        return list.stream().map(c -> c.name() + " " + c.count()).collect(Collectors.joining(Messages.get("ai.report.listSep")));
    }

    private ReportView view(DailyReport r) {
        return new ReportView(r.getReportDay(), json.readValue(r.getFacts(), ReportFacts.class), r.getContent(), r.getModel(),
                r.getGeneratedAt(), true);
    }
}
