package io.github.xiaowuiot.vehicle.platform.track;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    @Test
    void extrasAreStoredInTheSameRow() {
        Instant t = Instant.parse("2026-12-15T08:00:00Z");
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("0x25", 3L);
        values.put("temperature", 21.5);
        values.put("door", null);
        TrackPoint p = new TrackPoint(1L, "13800000001", t, t, 116, 39.9, 50, 36.5, 180, 1000.0, 0, 0b11, false,
                new PointExtras(52.5, 40.0, 27, 12, values));
        store.append(List.of(p, point(1L, t.plusSeconds(10), 116.1, null, false)));

        List<TrackPoint> result = store.query(1L, t.minusSeconds(1), t.plusSeconds(60), 100);
        PointExtras x = result.getFirst().extras();
        assertThat(x.fuel()).isEqualTo(52.5);
        assertThat(x.recorderSpeed()).isEqualTo(40.0);
        assertThat(x.signal()).isEqualTo(27);
        assertThat(x.satellites()).isEqualTo(12);
        assertThat(x.values()).containsEntry("0x25", 3).containsEntry("temperature", 21.5).containsKey("door");
        // 没有附加信息的点
        assertThat(result.get(1).extras()).isSameAs(PointExtras.NONE);
        assertThat(TrackService.extraKeys(result)).containsExactly("0x25", "temperature", "door");
    }

    @Test
    void oldTablesGetExtraColumnsOnWriteAndStayReadableBefore() {
        // 以前建的月表：没有附加信息列
        String old = JdbcTrackStore.tableOf(YearMonth.of(2026, 10));
        String older = JdbcTrackStore.tableOf(YearMonth.of(2026, 9));
        for (String table : List.of(old, older)) {
            jdbc.execute("CREATE TABLE " + table + " (vehicle_id BIGINT NOT NULL, gps_time TIMESTAMP(3) NOT NULL, "
                    + "terminal_id VARCHAR(32) NOT NULL, received_at TIMESTAMP(3) NOT NULL, lng DOUBLE NOT NULL, "
                    + "lat DOUBLE NOT NULL, altitude INT, speed DOUBLE, direction SMALLINT, mileage DOUBLE, "
                    + "alarm_flags BIGINT, status_flags BIGINT, replay BOOLEAN NOT NULL DEFAULT FALSE, "
                    + "PRIMARY KEY (vehicle_id, gps_time))");
            jdbc.update("INSERT INTO " + table + " VALUES (1, ?, '13800000001', ?, 116, 39.9, 0, 10, 0, NULL, 0, 3, FALSE)",
                    table.equals(old) ? "2026-10-15 00:00:00" : "2026-09-15 00:00:00",
                    table.equals(old) ? "2026-10-15 00:00:00" : "2026-09-15 00:00:00");
        }
        // 只读的老表：查询照常，附加信息为空
        Instant from = Instant.parse("2026-09-01T00:00:00Z");
        Instant to = Instant.parse("2026-10-31T00:00:00Z");
        assertThat(store.query(1L, from, to, 100)).hasSize(2).allSatisfy(p -> assertThat(p.extras()).isSameAs(PointExtras.NONE));

        // 往老表补传一个带附加信息的点：先补列再写
        Instant t = Instant.parse("2026-10-20T00:00:00Z");
        store.append(List.of(new TrackPoint(1L, "13800000001", t, t, 116.1, 39.9, 0, 10, 0, null, 0, 3, true,
                new PointExtras(30.0, null, null, 8, Map.of()))));
        List<TrackPoint> all = store.query(1L, from, to, 100);
        assertThat(all).hasSize(3);
        assertThat(all.getLast().extras().fuel()).isEqualTo(30.0);
        assertThat(all.getLast().extras().satellites()).isEqualTo(8);
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE LOWER(table_name) = ?",
                String.class, older)).doesNotContain("extras");
    }

    @Test
    void oversizedExtrasAreDropped() {
        Map<String, Object> big = Map.of("blob", "x".repeat(JdbcTrackStore.MAX_EXTRAS_JSON));
        assertThat(JdbcTrackStore.extrasJson(new PointExtras(null, null, null, null, big))).isNull();
        assertThat(JdbcTrackStore.extrasJson(new PointExtras(null, null, null, null, Map.of("a", 1))))
                .isEqualTo("{\"a\":1}");
    }
}
