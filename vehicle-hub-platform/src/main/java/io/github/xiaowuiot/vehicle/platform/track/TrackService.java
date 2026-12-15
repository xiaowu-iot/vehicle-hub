package io.github.xiaowuiot.vehicle.platform.track;

import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import io.github.xiaowuiot.vehicle.core.geo.GeoMath;
import io.github.xiaowuiot.vehicle.core.geo.GeoPoint;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.common.PlatformError;
import io.github.xiaowuiot.vehicle.platform.tabular.TabularExport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 轨迹查询：取原始点 → 过滤漂移 → 统计里程和停留 → 可选抽稀 → 按需转换坐标系。
 * 统计在抽稀之前做，抽稀只影响返回给地图的点数，不影响里程。
 */
@Service
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class TrackService {

    private final TrackStore store;
    private final AccessGuard guard;
    private final PlatformProperties props;

    /**
     * @param t         定位时间
     * @param mileage   终端里程 km
     */
    public record PointView(Instant t, double lng, double lat, double speed, int direction, int altitude, Double mileage,
                            long alarmFlags, long statusFlags, boolean replay) {
    }

    public record StopView(Instant start, Instant end, long seconds, double lng, double lat, boolean accOn) {
    }

    /**
     * @param distanceKm 按点累加的里程
     * @param meterKm    终端里程表差值（更准，终端没上报时为空）
     */
    public record Stats(int rawCount, int pointCount, int driftCount, double distanceKm, Double meterKm,
                        double maxSpeed, double avgSpeed, long durationSeconds) {
    }

    public record TrackResult(long vehicleId, CoordinateSystem coord, List<PointView> points, List<StopView> stops,
                              Stats stats, boolean truncated) {
    }

    /**
     * 历史数据的一行：一个定位点的全部字段（轨迹字段 + 附加信息），不过滤漂移、不抽稀。
     *
     * @param t          定位时间
     * @param receivedAt 平台收到的时间
     * @param fuel       油量 L
     * @param extras     其余附加信息（键为附加信息 ID 或解析后的名字）
     */
    public record HistoryRow(Instant t, Instant receivedAt, double lng, double lat, double speed, int direction,
                             int altitude, Double mileage, Double fuel, Double recorderSpeed, Integer signal,
                             Integer satellites, boolean accOn, boolean located, long alarmFlags, long statusFlags,
                             boolean replay, Map<String, Object> extras) {
    }

    /**
     * @param extraKeys 这段时间里出现过的其余附加信息的键（按第一次出现的顺序），页面按它生成列
     * @param truncated 点数到了单次查询上限，后面的没有返回
     */
    public record HistoryResult(long vehicleId, CoordinateSystem coord, List<String> extraKeys, List<HistoryRow> rows,
                                boolean truncated) {
    }

    /**
     * @param simplifyMeters 抽稀容差（米），0 或空表示不抽稀
     * @param filterDrift    是否过滤漂移点
     */
    public TrackResult query(long vehicleId, Instant from, Instant to, Double simplifyMeters, boolean filterDrift,
                             CoordinateSystem coord) {
        List<TrackPoint> raw = load(vehicleId, from, to);
        var cfg = props.getTrack();
        List<TrackPoint> kept = filterDrift ? TrackAnalyzer.filterDrift(raw, cfg.getDriftSpeedKmh()) : raw;
        List<TrackAnalyzer.Stop> stops = TrackAnalyzer.stops(kept, cfg.getStopMinDuration(), cfg.getStopSpeedThreshold());
        Stats stats = stats(raw.size(), kept);
        List<TrackPoint> shown = kept;
        if (simplifyMeters != null && simplifyMeters > 0 && kept.size() > 2) {
            int[] idx = GeoMath.simplifyIndexes(kept.stream().map(TrackPoint::point).toList(), simplifyMeters);
            shown = new ArrayList<>(idx.length);
            for (int i : idx) {
                shown.add(kept.get(i));
            }
        }
        CoordinateSystem cs = coord == null ? CoordinateSystem.WGS84 : coord;
        return new TrackResult(vehicleId, cs, shown.stream().map(p -> view(p, cs)).toList(),
                stops.stream().map(s -> view(s, cs)).toList(), stats, raw.size() >= cfg.getMaxQueryPoints());
    }

    /** 历史数据：一辆车一段时间内每个定位点的全部字段，按定位时间升序。 */
    public HistoryResult history(long vehicleId, Instant from, Instant to, CoordinateSystem coord) {
        List<TrackPoint> raw = load(vehicleId, from, to);
        CoordinateSystem cs = coord == null ? CoordinateSystem.WGS84 : coord;
        return new HistoryResult(vehicleId, cs, extraKeys(raw), raw.stream().map(p -> row(p, cs)).toList(),
                raw.size() >= props.getTrack().getMaxQueryPoints());
    }

    /** 历史数据导出的列：固定字段 + 这段时间出现过的附加信息（列名就是附加信息的键）。 */
    public TabularExport.Plan<HistoryRow> historyExport(long vehicleId, Instant from, Instant to, CoordinateSystem coord) {
        HistoryResult r = history(vehicleId, from, to, coord);
        List<TabularExport.Column<HistoryRow>> cols = new ArrayList<>(List.of(
                TabularExport.column("platform.col.gpsTime", HistoryRow::t),
                TabularExport.column("platform.col.receivedAt", HistoryRow::receivedAt),
                TabularExport.column("platform.col.longitude", HistoryRow::lng),
                TabularExport.column("platform.col.latitude", HistoryRow::lat),
                TabularExport.column("platform.col.speedKmh", HistoryRow::speed),
                TabularExport.column("platform.col.direction", HistoryRow::direction),
                TabularExport.column("platform.col.altitudeM", HistoryRow::altitude),
                TabularExport.column("platform.col.mileageKm", HistoryRow::mileage),
                TabularExport.column("platform.col.fuelL", HistoryRow::fuel),
                TabularExport.column("platform.col.recorderSpeedKmh", HistoryRow::recorderSpeed),
                TabularExport.column("platform.col.signal", HistoryRow::signal),
                TabularExport.column("platform.col.satellites", HistoryRow::satellites),
                TabularExport.column("platform.col.accOn", HistoryRow::accOn),
                TabularExport.column("platform.col.located", HistoryRow::located),
                TabularExport.column("platform.col.alarmFlags", x -> hex(x.alarmFlags())),
                TabularExport.column("platform.col.statusFlags", x -> hex(x.statusFlags())),
                TabularExport.column("platform.col.replay", HistoryRow::replay)));
        for (String key : r.extraKeys()) {
            cols.add(TabularExport.column(key, x -> x.extras().get(key)));
        }
        return new TabularExport.Plan<>(cols, sink -> r.rows().forEach(sink));
    }

    public List<StopView> stops(long vehicleId, Instant from, Instant to, Duration minDuration, CoordinateSystem coord) {
        var cfg = props.getTrack();
        List<TrackPoint> kept = TrackAnalyzer.filterDrift(load(vehicleId, from, to), cfg.getDriftSpeedKmh());
        CoordinateSystem cs = coord == null ? CoordinateSystem.WGS84 : coord;
        return TrackAnalyzer.stops(kept, minDuration == null ? cfg.getStopMinDuration() : minDuration,
                cfg.getStopSpeedThreshold()).stream().map(s -> view(s, cs)).toList();
    }

    private List<TrackPoint> load(long vehicleId, Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw BizException.i18n(CommonError.BAD_REQUEST, "platform.track.badRange");
        }
        if (Duration.between(from, to).compareTo(props.getTrack().getMaxQuerySpan()) > 0) {
            throw BizException.i18n(PlatformError.TRACK_SPAN_TOO_LARGE, "platform.track.maxDays",
                    props.getTrack().getMaxQuerySpan().toDays());
        }
        guard.checkVehicle(vehicleId);
        return store.query(vehicleId, from, to, props.getTrack().getMaxQueryPoints());
    }

    private static Stats stats(int rawCount, List<TrackPoint> kept) {
        double maxSpeed = 0;
        double speedSum = 0;
        int moving = 0;
        for (TrackPoint p : kept) {
            maxSpeed = Math.max(maxSpeed, p.speed());
            if (p.speed() >= 1) {
                speedSum += p.speed();
                moving++;
            }
        }
        long seconds = kept.size() < 2 ? 0 : Duration.between(kept.getFirst().gpsTime(), kept.getLast().gpsTime()).toSeconds();
        Double meter = TrackAnalyzer.meterKm(kept);
        return new Stats(rawCount, kept.size(), rawCount - kept.size(), round(TrackAnalyzer.distanceMeters(kept) / 1000),
                meter == null ? null : round(meter), round(maxSpeed), moving == 0 ? 0 : round(speedSum / moving), seconds);
    }

    private static PointView view(TrackPoint p, CoordinateSystem cs) {
        GeoPoint g = CoordinateSystem.WGS84.convert(p.point(), cs);
        return new PointView(p.gpsTime(), g.lng(), g.lat(), p.speed(), p.direction(), p.altitude(), p.mileage(),
                p.alarmFlags(), p.statusFlags(), p.replay());
    }

    private static HistoryRow row(TrackPoint p, CoordinateSystem cs) {
        GeoPoint g = CoordinateSystem.WGS84.convert(p.point(), cs);
        PointExtras x = p.extras();
        return new HistoryRow(p.gpsTime(), p.receivedAt(), g.lng(), g.lat(), p.speed(), p.direction(), p.altitude(),
                p.mileage(), x.fuel(), x.recorderSpeed(), x.signal(), x.satellites(), p.accOn(), p.located(),
                p.alarmFlags(), p.statusFlags(), p.replay(), x.values());
    }

    static List<String> extraKeys(List<TrackPoint> points) {
        Set<String> keys = new LinkedHashSet<>();
        points.forEach(p -> keys.addAll(p.extras().values().keySet()));
        return List.copyOf(keys);
    }

    private static String hex(long v) {
        return String.format("0x%08X", v);
    }

    private static StopView view(TrackAnalyzer.Stop s, CoordinateSystem cs) {
        GeoPoint g = CoordinateSystem.WGS84.convert(new GeoPoint(s.lng(), s.lat()), cs);
        return new StopView(s.start(), s.end(), s.seconds(), g.lng(), g.lat(), s.accOn());
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
