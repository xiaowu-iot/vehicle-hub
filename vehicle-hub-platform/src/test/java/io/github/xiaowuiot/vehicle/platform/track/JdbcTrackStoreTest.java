package io.github.xiaowuiot.vehicle.platform.track;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 按月分表：跨月写入自动建表、跨月查询、重复点去重、按月清理。用 H2 的 MySQL 模式。
 */
class JdbcTrackStoreTest {

    private JdbcTemplate jdbc;
    private JdbcTrackStore store;

    @BeforeEach
    void setUp() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:track-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        store = new JdbcTrackStore(jdbc);
    }

    private static TrackPoint point(long vehicleId, Instant t, double lng, Double mileage, boolean replay) {
        return new TrackPoint(vehicleId, "13800000001", t, t.plusSeconds(1), lng, 39.9, 50, 36.5, 180, mileage,
                1L << 1, 0b11, replay);
    }

    @Test
    void writesIntoMonthlyTablesAndQueriesAcrossMonths() {
        Instant endOfNov = Instant.parse("2026-11-30T23:59:50Z");
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 450; i++) {
            // 每 1 秒一个点，跨过 11 月 / 12 月边界；共 450 个点，多行 insert 要分 3 条语句
            points.add(point(7L, endOfNov.plusSeconds(i), 116 + i * 1e-5, i % 2 == 0 ? 1000.0 + i : null, i > 400));
        }
        points.add(point(8L, endOfNov, 120, null, false));

        store.append(points);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + JdbcTrackStore.tableOf(YearMonth.of(2026, 11)), Long.class))
                .isEqualTo(11);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + JdbcTrackStore.tableOf(YearMonth.of(2026, 12)), Long.class))
                .isEqualTo(440);

        List<TrackPoint> result = store.query(7L, endOfNov.minusSeconds(60), endOfNov.plusSeconds(3600), 10_000);
        assertThat(result).hasSize(450);
        assertThat(result).isSortedAccordingTo((a, b) -> a.gpsTime().compareTo(b.gpsTime()));
        TrackPoint first = result.getFirst();
        assertThat(first.gpsTime()).isEqualTo(endOfNov);
        assertThat(first.receivedAt()).isEqualTo(endOfNov.plusSeconds(1));
        assertThat(first.mileage()).isEqualTo(1000.0);
        assertThat(result.get(1).mileage()).isNull();
        assertThat(first.alarmFlags()).isEqualTo(2L);
        assertThat(first.statusFlags()).isEqualTo(3L);
        assertThat(first.accOn()).isTrue();
        assertThat(result.getLast().replay()).isTrue();

        // limit 跨表也生效
        assertThat(store.query(7L, endOfNov, endOfNov.plusSeconds(3600), 20)).hasSize(20);
        // 其他车辆、范围外
        assertThat(store.query(8L, endOfNov.minusSeconds(1), endOfNov.plusSeconds(1), 100)).hasSize(1);
        assertThat(store.query(7L, Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-31T00:00:00Z"), 100))
                .isEmpty();
    }

    @Test
    void duplicatePointsAreIgnored() {
        Instant t = Instant.parse("2026-12-03T08:00:00Z");
        store.append(List.of(point(1L, t, 116, null, false), point(1L, t.plusSeconds(10), 116.1, null, false)));
        // 终端重发同一时间的点（补传重复）：不报错、不重复
        store.append(List.of(point(1L, t, 116, null, true), point(1L, t.plusSeconds(20), 116.2, null, false)));

        assertThat(store.query(1L, t.minusSeconds(1), t.plusSeconds(60), 100))
                .extracting(TrackPoint::lng).containsExactly(116.0, 116.1, 116.2);
    }

    @Test
    void purgeDropsOldMonths() {
        store.append(List.of(point(1L, Instant.parse("2026-09-15T00:00:00Z"), 116, null, false),
                point(1L, Instant.parse("2026-10-15T00:00:00Z"), 116, null, false),
                point(1L, Instant.parse("2026-12-15T00:00:00Z"), 116, null, false)));

        int dropped = store.purgeBefore(YearMonth.of(2026, 11));

        assertThat(dropped).isEqualTo(2);
        assertThat(store.query(1L, Instant.parse("2026-09-01T00:00:00Z"), Instant.parse("2026-12-31T00:00:00Z"), 100))
                .hasSize(1);
    }
}
