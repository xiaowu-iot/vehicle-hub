package io.github.xiaowuiot.vehicle.platform.track;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;

/**
 * 轨迹存储。默认 {@link JdbcTrackStore}（关系库按月分表）；量大时可以换成时序库实现，注册一个同类型的 Bean 即可。
 */
public interface TrackStore {

    /** 批量追加。同一辆车同一定位时间的重复点（终端重发、补传重复）被忽略。 */
    void append(List<TrackPoint> points);

    /** 一辆车在时间范围内的点，按定位时间升序，最多 limit 个。 */
    List<TrackPoint> query(long vehicleId, Instant from, Instant to, int limit);

    /**
     * 删除早于某个月的数据（按月分表的实现直接删表）。
     *
     * @return 删除的分区数
     */
    int purgeBefore(YearMonth keepFrom);
}
