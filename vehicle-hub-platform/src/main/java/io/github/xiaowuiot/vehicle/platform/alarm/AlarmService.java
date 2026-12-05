package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.PageResult;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.archive.AttachmentFileRepository;
import io.github.xiaowuiot.vehicle.platform.command.CommandService;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.common.DbTimes;
import io.github.xiaowuiot.vehicle.platform.common.PageQuery;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.common.Specs;
import io.github.xiaowuiot.vehicle.platform.common.SqlConditions;
import io.github.xiaowuiot.vehicle.platform.device.CachedDeviceDirectory;
import io.github.xiaowuiot.vehicle.platform.org.OrgHierarchy;
import io.github.xiaowuiot.vehicle.platform.security.AuthPrincipal;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import io.github.xiaowuiot.vehicle.platform.security.SecurityContexts;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import io.github.xiaowuiot.vehicle.platform.track.TrackStore;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 报警查询、统计、处置。
 */
@Slf4j
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AlarmService {

    private static final int MAX_BATCH = 500;
    private static final int EXPORT_BATCH = 1000;

    private final AlarmRecordRepository alarms;
    private final AlarmHandleLogRepository handles;
    private final AttachmentFileRepository attachments;
    private final TrackStore tracks;
    private final CommandService commands;
    private final CachedDeviceDirectory directory;
    private final DataScopeResolver scopes;
    private final OrgHierarchy hierarchy;
    private final EventBus bus;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final PlatformProperties props;
    private final Clock clock;
    private final ZoneId zone;

    /**
     * @param types    报警类型编码，逗号分隔
     * @param orgId    组织（含下级）
     * @param active   true 只看未结束 / false 只看已结束
     * @param minLevel 级别不低于
     * @param keyword  车牌或终端号
     */
    public record AlarmQuery(Long vehicleId, String terminalId, Long orgId, AlarmInfo.Source source, String types,
                             Integer level, Integer minLevel, Boolean active, HandleStatus handleStatus,
                             Instant from, Instant to, String keyword) {
    }

    public record AlarmView(long id, String terminalId, Long vehicleId, Long orgId, String plateNo,
                            AlarmInfo.Source source, String type, String typeName, int level, String levelName,
                            boolean active, Instant startedAt, Instant endedAt, long durationSeconds,
                            Double startLng, Double startLat, Double startSpeed, Double lastLng, Double lastLat,
                            Instant lastAt, Double maxSpeed, int hits, String detail, Long ruleId, Long fenceId,
                            String alarmKey, HandleStatus handleStatus, Instant handledAt, String handledBy,
                            String handleRemark) {
    }

    public record HandleView(long id, HandleStatus result, String remark, String operatorName, Long confirmCommandId,
                             String confirmNote, Instant handledAt) {
    }

    /** @param url 下载地址（需要登录） */
    public record AttachmentView(long id, String fileName, long size, Instant occurredAt, String url) {
    }

    public record TrackPointView(Instant t, double lng, double lat, double speed, int direction) {
    }

    public record AlarmDetail(AlarmView alarm, List<HandleView> handles, List<AttachmentView> attachments,
                              CoordinateSystem coord, List<TrackPointView> track) {
    }

    /**
     * @param result            CONFIRMED 确认 / FALSE_ALARM 误报 / IGNORED 忽略 / RESOLVED 已处理
     * @param confirmToTerminal 同时给终端下发 0x8203 人工确认报警（只对终端报警位产生的报警有效）
     */
    public record HandleRequest(@NotNull HandleStatus result, @Size(max = 500) String remark,
                                Boolean confirmToTerminal) {
    }

    public record BatchHandleRequest(@NotEmpty @Size(max = MAX_BATCH) List<Long> ids, @NotNull HandleStatus result,
                                     @Size(max = 500) String remark, Boolean confirmToTerminal) {
    }

    /**
     * @param confirmCommandId 下发了 0x8203 时的指令记录 ID
     * @param confirmNote      没下发的原因
     */
    public record HandleResult(long alarmId, boolean success, String error, Long confirmCommandId,
                               String confirmNote) {
    }

    public enum GroupBy {TYPE, LEVEL, VEHICLE, DAY, SOURCE, HANDLE_STATUS}

    public record StatItem(String key, String label, long count) {
    }

    public record AlarmStats(long total, long active, long unhandled, GroupBy groupBy, List<StatItem> items) {
    }

    public record TypeView(String code, String name, AlarmInfo.Source source, int level) {
    }

    // ======================= 查询 =======================

    public List<TypeView> types() {
        return AlarmCatalog.all().stream().map(t -> new TypeView(t.code(), t.name(), t.source(), t.level())).toList();
    }

    @Transactional(readOnly = true)
    public PageResult<AlarmView> page(AlarmQuery q, PageQuery page) {
        return PageQuery.result(alarms.findAll(spec(q, scopes.current()),
                page.pageable(Sort.by(Sort.Direction.DESC, "startedAt"))), AlarmService::view);
    }

    @Transactional(readOnly = true)
    public AlarmDetail detail(long id, CoordinateSystem coord) {
        AlarmRecord a = load(id);
        CoordinateSystem cs = coord == null ? CoordinateSystem.WGS84 : coord;
        List<HandleView> handleViews = handles.findByAlarmIdOrderByHandledAtAsc(id).stream()
                .map(h -> new HandleView(h.getId(), h.getResult(), h.getRemark(), h.getOperatorName(),
                        h.getConfirmCommandId(), h.getConfirmNote(), h.getHandledAt())).toList();
        List<AttachmentView> files = a.getAlarmKey() == null ? List.of()
                : attachments.findByAlarmKeyOrderByOccurredAtAsc(a.getAlarmKey()).stream()
                .filter(f -> f.getTerminalId().equals(a.getTerminalId()))
                .map(f -> new AttachmentView(f.getId(), f.getFileName(), f.getSize(), f.getOccurredAt(),
                        "/api/v1/attachments/" + f.getId() + "/content")).toList();
        return new AlarmDetail(view(a), handleViews, files, cs, track(a, cs));
    }

    /** 报警前后一小段轨迹，地图上看报警是在什么情况下发生的。 */
    private List<TrackPointView> track(AlarmRecord a, CoordinateSystem cs) {
        if (a.getVehicleId() == null) {
            return List.of();
        }
        var cfg = props.getAlarm();
        Instant from = a.getStartedAt().minus(cfg.getTrackPadding());
        Instant end = a.getEndedAt() != null ? a.getEndedAt() : clock.instant();
        Instant latest = a.getStartedAt().plus(cfg.getTrackMaxSpan());
        Instant to = (end.isAfter(latest) ? latest : end).plus(cfg.getTrackPadding());
        try {
            return tracks.query(a.getVehicleId(), from, to, cfg.getTrackMaxPoints()).stream().map(p -> {
                GeoPoint g = CoordinateSystem.WGS84.convert(p.point(), cs);
                return new TrackPointView(p.gpsTime(), g.lng(), g.lat(), p.speed(), p.direction());
            }).toList();
        } catch (RuntimeException e) {
            log.debug("报警 {} 轨迹片段查询失败：{}", a.getId(), e.toString());
            return List.of();
        }
    }

    // ======================= 统计 =======================

    public AlarmStats stats(AlarmQuery q, GroupBy groupBy) {
        GroupBy by = groupBy == null ? GroupBy.TYPE : groupBy;
        SqlConditions w = where(q, scopes.current());
        Map<String, Object> totals = jdbc.queryForMap("SELECT COUNT(*) AS total, "
                + "SUM(CASE WHEN ended_at IS NULL THEN 1 ELSE 0 END) AS active, "
                + "SUM(CASE WHEN handle_status = 'UNHANDLED' THEN 1 ELSE 0 END) AS unhandled FROM vh_alarm"
                + w.where(), w.args());
        String sql = switch (by) {
            case TYPE -> "SELECT alarm_type AS k, MAX(type_name) AS label, COUNT(*) AS c FROM vh_alarm" + w.where()
                    + " GROUP BY alarm_type ORDER BY c DESC";
            case LEVEL -> "SELECT alarm_level AS k, NULL AS label, COUNT(*) AS c FROM vh_alarm" + w.where()
                    + " GROUP BY alarm_level ORDER BY alarm_level DESC";
            case SOURCE -> "SELECT source AS k, NULL AS label, COUNT(*) AS c FROM vh_alarm" + w.where()
                    + " GROUP BY source ORDER BY c DESC";
            case HANDLE_STATUS -> "SELECT handle_status AS k, NULL AS label, COUNT(*) AS c FROM vh_alarm" + w.where()
                    + " GROUP BY handle_status ORDER BY c DESC";
            case VEHICLE -> "SELECT vehicle_id AS k, MAX(plate_no) AS label, COUNT(*) AS c FROM vh_alarm" + w.where()
                    + (w.where().isEmpty() ? " WHERE" : " AND") + " vehicle_id IS NOT NULL"
                    + " GROUP BY vehicle_id ORDER BY c DESC LIMIT 100";
            // 按业务时区分天：先把 UTC 时间平移时区偏移再取日期（固定偏移，夏令时地区按查询起点的偏移算）
            case DAY -> "SELECT CAST(TIMESTAMPADD(SECOND, " + offsetSeconds(q.from()) + ", started_at) AS DATE) AS k, "
                    + "NULL AS label, COUNT(*) AS c FROM vh_alarm" + w.where() + " GROUP BY k ORDER BY k";
        };
        List<StatItem> items = jdbc.query(sql, (rs, n) -> {
            String key = rs.getString("k");
            String label = rs.getString("label");
            if (by == GroupBy.TYPE && key != null) {
                label = AlarmCatalog.find(key).map(AlarmCatalog.AlarmType::name).orElse(label);
            }
            if (label == null) {
                label = switch (by) {
                    case LEVEL -> AlarmCatalog.levelName(rs.getInt("k"));
                    case HANDLE_STATUS -> key == null ? null : HandleStatus.valueOf(key).label();
                    default -> key;
                };
            }
            return new StatItem(key, label, rs.getLong("c"));
        }, w.args());
        return new AlarmStats(number(totals.get("total")), number(totals.get("active")),
                number(totals.get("unhandled")), by, items);
    }

    private int offsetSeconds(Instant at) {
        return zone.getRules().getOffset(at != null ? at : clock.instant()).getTotalSeconds();
    }

    private static long number(Object v) {
        return v instanceof Number n ? n.longValue() : 0;
    }

    /** 统计用的手写 SQL 条件（GROUP BY 用 JPA 规格不方便），和 {@link #spec} 的语义一致。 */
    private SqlConditions where(AlarmQuery q, DataScope scope) {
        SqlConditions c = new SqlConditions().scope(scope, "org_id")
                .eq("vehicle_id", q.vehicleId())
                .eq("terminal_id", blankToNull(q.terminalId()))
                .eq("source", q.source() == null ? null : q.source().name())
                .eq("alarm_level", q.level())
                .eq("handle_status", q.handleStatus() == null ? null : q.handleStatus().name());
        if (q.orgId() != null) {
            c.in("org_id", hierarchy.subtree(q.orgId()));
        }
        List<String> types = typeList(q.types());
        if (!types.isEmpty()) {
            c.in("alarm_type", types);
        }
        if (q.minLevel() != null) {
            c.raw("alarm_level >= ?", q.minLevel());
        }
        if (q.active() != null) {
            c.raw(q.active() ? "ended_at IS NULL" : "ended_at IS NOT NULL");
        }
        if (q.from() != null) {
            c.raw("started_at >= ?", DbTimes.toDb(q.from()));
        }
        if (q.to() != null) {
            c.raw("started_at <= ?", DbTimes.toDb(q.to()));
        }
        if (q.keyword() != null && !q.keyword().isBlank()) {
            String like = "%" + q.keyword().trim().toUpperCase(Locale.ROOT).replace("%", "").replace("_", "") + "%";
            c.raw("(UPPER(plate_no) LIKE ? OR terminal_id LIKE ?)", like, like);
        }
        return c;
    }

    // ======================= 处置 =======================

    public HandleResult handle(long id, HandleRequest req) {
        return handleAll(List.of(id), req.result(), req.remark(), Boolean.TRUE.equals(req.confirmToTerminal()))
                .getFirst();
    }

    public List<HandleResult> handleBatch(BatchHandleRequest req) {
        return handleAll(req.ids().stream().distinct().toList(), req.result(), req.remark(),
                Boolean.TRUE.equals(req.confirmToTerminal()));
    }

    private List<HandleResult> handleAll(List<Long> ids, HandleStatus result, String remark, boolean confirm) {
        if (result == HandleStatus.UNHANDLED) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.alarm.handleResultInvalid");
        }
        if (ids.size() > MAX_BATCH) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.alarm.handleMax", MAX_BATCH);
        }
        AuthPrincipal user = SecurityContexts.principal().orElse(null);
        String operator = user == null ? "system" : user.username();
        Instant now = clock.instant();
        List<HandleResult> results = new ArrayList<>(ids.size());
        List<AlarmInfo> handled = new ArrayList<>();
        DataScope scope = scopes.current();
        Map<Long, AlarmRecord> loaded = alarms.findAllById(ids).stream()
                .collect(Collectors.toMap(AlarmRecord::getId, a -> a));
        for (Long id : ids) {
            AlarmRecord a = loaded.get(id);
            if (a == null || !scope.allows(a.getOrgId())) {
                results.add(new HandleResult(id, false, Messages.get(a == null ? "platform.alarm.notFound" : "platform.alarm.noScope"), null, null));
                continue;
            }
            Long commandId = null;
            String note = null;
            if (confirm) {
                try {
                    commandId = confirmToTerminal(a);
                } catch (BizException e) {
                    note = e.getMessage();
                }
            }
            Long finalCommandId = commandId;
            String finalNote = note;
            try {
                tx.executeWithoutResult(s -> {
                    AlarmRecord fresh = alarms.findById(id).orElseThrow();
                    fresh.setHandleStatus(result);
                    fresh.setHandledAt(now);
                    fresh.setHandledBy(operator);
                    fresh.setHandleRemark(remark);
                    AlarmHandleLog h = new AlarmHandleLog();
                    h.setAlarmId(id);
                    h.setResult(result);
                    h.setRemark(remark);
                    h.setOperatorId(user == null ? null : user.userId());
                    h.setOperatorName(operator);
                    h.setConfirmCommandId(finalCommandId);
                    h.setConfirmNote(finalNote);
                    h.setHandledAt(now);
                    handles.save(h);
                });
                handled.add(info(a));
                results.add(new HandleResult(id, true, null, commandId, note));
            } catch (RuntimeException e) {
                log.warn("处置报警 {} 失败：{}", id, e.toString());
                results.add(new HandleResult(id, false, Messages.get("platform.alarm.saveFailed"), commandId, note));
            }
        }
        // 事务都提交之后再发事件，订阅者（推送、AI 归档）看到的一定是已经落库的处置
        handled.forEach(info -> bus.publish(new HubEvent.AlarmHandled(info, result.name(), remark, operator, now)));
        return results;
    }

    /** 0x8203 人工确认报警：流水号填 0 表示确认该类型的全部报警，报警类型按报警位。 */
    private Long confirmToTerminal(AlarmRecord a) {
        if (a.getSource() != AlarmInfo.Source.TERMINAL || !AlarmKeys.isTerminal(a.getStateKey())) {
            throw new BizException(PlatformError.ALARM_NOT_TERMINAL);
        }
        long types = 1L << AlarmKeys.bitOf(a.getStateKey());
        var view = commands.send(new CommandService.SendRequest(a.getTerminalId(), null,
                new DeviceCommand.ConfirmAlarm(0, types), null, true));
        return view.id();
    }

    /** 报警记录 → core 的对外视图（处置事件用）。 */
    AlarmInfo info(AlarmRecord a) {
        DeviceRef ref = directory.resolve(a.getTerminalId());
        if (!ref.registered()) {
            ref = new DeviceRef(a.getTerminalId(), null, a.getVehicleId(), a.getPlateNo(), null, null, a.getOrgId());
        }
        Position p = a.getStartLng() == null || a.getStartLat() == null ? null : Position.builder()
                .lng(a.getStartLng()).lat(a.getStartLat()).speed(a.getStartSpeed() == null ? 0 : a.getStartSpeed())
                .gpsTime(a.getStartedAt()).statusFlags(0b10).build();
        return new AlarmInfo(a.getId(), ref, a.getSource(), a.getAlarmType(), a.getTypeName(), a.getLevel(), p,
                a.getStartedAt(), a.getEndedAt(), a.getDetail());
    }

    // ======================= 增量拉取 =======================

    /**
     * 按 ID 游标增量拉取（开放接口用）：返回 ID 大于 cursor、且不晚于 maxId 的报警，按 ID 升序。
     * maxId 由调用方按「当前时间 − 落库延迟」算出，保证游标之前的报警都已经落库，不会漏。
     */
    @Transactional(readOnly = true)
    public List<AlarmView> feed(long cursor, long maxId, int limit, String types, Integer minLevel) {
        AlarmQuery q = new AlarmQuery(null, null, null, null, types, null, minLevel, null, null, null, null, null);
        Specification<AlarmRecord> spec = spec(q, scopes.current()).and(Specs.idAfter(cursor))
                .and((root, cq, cb) -> cb.lessThanOrEqualTo(root.get("id"), maxId));
        return alarms.findAll(spec, PageRequest.of(0, Math.clamp(limit, 1, 500), Sort.by("id"))).getContent()
                .stream().map(AlarmService::view).toList();
    }

    // ======================= 导出、清理 =======================

    public List<TabularExport.Column<AlarmRecord>> exportColumns() {
        return List.of(
                TabularExport.column("platform.col.plateNo", AlarmRecord::getPlateNo),
                TabularExport.column("platform.col.terminalNo", AlarmRecord::getTerminalId),
                TabularExport.column("platform.col.alarmType", AlarmService::typeName),
                TabularExport.column("platform.col.typeCode", AlarmRecord::getAlarmType),
                TabularExport.column("platform.col.source", AlarmRecord::getSource),
                TabularExport.column("platform.col.level", a -> AlarmCatalog.levelName(a.getLevel())),
                TabularExport.column("platform.col.startTime", AlarmRecord::getStartedAt),
                TabularExport.column("platform.col.endTime", AlarmRecord::getEndedAt),
                TabularExport.column("platform.col.durationSeconds", AlarmRecord::getDurationSeconds),
                TabularExport.column("platform.col.longitude", AlarmRecord::getStartLng),
                TabularExport.column("platform.col.latitude", AlarmRecord::getStartLat),
                TabularExport.column("platform.col.maxSpeed", AlarmRecord::getMaxSpeed),
                TabularExport.column("platform.col.detail", AlarmRecord::getDetail),
                TabularExport.column("platform.col.handleStatus", a -> a.getHandleStatus().label()),
                TabularExport.column("platform.col.handledBy", AlarmRecord::getHandledBy),
                TabularExport.column("platform.col.handleRemark", AlarmRecord::getHandleRemark));
    }

    public Consumer<Consumer<AlarmRecord>> exportSource(AlarmQuery q, DataScope scope) {
        Specification<AlarmRecord> base = spec(q, scope);
        return TabularExport.keyset(cursor -> alarms.findAll(base.and(Specs.idAfter(cursor)),
                PageRequest.of(0, EXPORT_BATCH, Sort.by("id"))).getContent(), AlarmRecord::getId);
    }

    @Scheduled(cron = "0 40 3 * * *")
    public void purge() {
        int days = props.getAlarm().getRetentionDays();
        if (days <= 0) {
            return;
        }
        try {
            Instant before = clock.instant().minus(Duration.ofDays(days));
            Integer n = tx.execute(s -> {
                handles.deleteBefore(before);
                return alarms.deleteBefore(before);
            });
            if (n != null && n > 0) {
                log.info("清理 {} 天前的报警记录 {} 条", days, n);
            }
        } catch (RuntimeException e) {
            log.warn("清理报警记录失败：{}", e.toString());
        }
    }

    // ======================= 内部 =======================

    Specification<AlarmRecord> spec(AlarmQuery q, DataScope scope) {
        Specification<AlarmRecord> spec = scope.<AlarmRecord>spec("orgId")
                .and(Specs.eq("vehicleId", q.vehicleId()))
                .and(Specs.eq("terminalId", blankToNull(q.terminalId())))
                .and(Specs.eq("source", q.source()))
                .and(Specs.eq("level", q.level()))
                .and(Specs.eq("handleStatus", q.handleStatus()))
                .and(Specs.between("startedAt", q.from(), q.to()))
                .and(Specs.keyword(q.keyword(), "plateNo", "terminalId"));
        List<String> types = typeList(q.types());
        if (!types.isEmpty()) {
            spec = spec.and(Specs.in("alarmType", types));
        }
        if (q.orgId() != null) {
            spec = spec.and(Specs.in("orgId", hierarchy.subtree(q.orgId())));
        }
        if (q.minLevel() != null) {
            int min = q.minLevel();
            spec = spec.and((root, cq, cb) -> cb.greaterThanOrEqualTo(root.get("level"), min));
        }
        if (q.active() != null) {
            spec = spec.and(Specs.isNull("endedAt", q.active()));
        }
        return spec;
    }

    private static List<String> typeList(String types) {
        if (types == null || types.isBlank()) {
            return List.of();
        }
        return Arrays.stream(types.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .map(s -> s.toUpperCase(Locale.ROOT)).distinct().toList();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private AlarmRecord load(long id) {
        AlarmRecord a = alarms.findById(id).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.alarm")));
        scopes.checkOrg(a.getOrgId());
        return a;
    }

    /** 已知类型按当前语言显示，库里自定义的类型用保存的名称。 */
    static String typeName(AlarmRecord a) {
        return AlarmCatalog.find(a.getAlarmType()).map(AlarmCatalog.AlarmType::name).orElse(a.getTypeName());
    }

    static AlarmView view(AlarmRecord a) {
        return new AlarmView(a.getId(), a.getTerminalId(), a.getVehicleId(), a.getOrgId(), a.getPlateNo(),
                a.getSource(), a.getAlarmType(), typeName(a), a.getLevel(), AlarmCatalog.levelName(a.getLevel()),
                a.getEndedAt() == null, a.getStartedAt(), a.getEndedAt(), a.getDurationSeconds(), a.getStartLng(),
                a.getStartLat(), a.getStartSpeed(), a.getLastLng(), a.getLastLat(), a.getLastAt(), a.getMaxSpeed(),
                a.getHits(), a.getDetail(), a.getRuleId(), a.getFenceId(), a.getAlarmKey(), a.getHandleStatus(),
                a.getHandledAt(), a.getHandledBy(), a.getHandleRemark());
    }
}
