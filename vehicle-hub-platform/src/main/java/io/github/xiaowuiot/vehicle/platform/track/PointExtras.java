package io.github.xiaowuiot.vehicle.platform.track;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 轨迹点上的附加信息（0x0200 位置附加信息里，轨迹字段以外的部分），和轨迹点存在同一行、同一条时间轴上。
 *
 * @param fuel          油量，L
 * @param recorderSpeed 行驶记录仪速度，km/h
 * @param signal        无线通信网络信号强度
 * @param satellites    GNSS 定位卫星数
 * @param values        其余附加信息：键为附加信息 ID 的十六进制（如 {@code 0x25}）或解析后的名字，值为解析结果
 */
public record PointExtras(Double fuel, Double recorderSpeed, Integer signal, Integer satellites,
                          Map<String, Object> values) {

    public static final PointExtras NONE = new PointExtras(null, null, null, null, Map.of());

    public PointExtras {
        // 保留终端上报的顺序；解析结果里可能有空值，不能用 Map.copyOf
        values = values == null || values.isEmpty() ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    public boolean empty() {
        return fuel == null && recorderSpeed == null && signal == null && satellites == null && values.isEmpty();
    }
}
