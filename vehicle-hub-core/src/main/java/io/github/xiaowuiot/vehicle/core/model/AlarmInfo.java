package io.github.xiaowuiot.vehicle.core.model;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;

import java.time.Instant;

/**
 * 平台报警记录的对外视图（推送、Agent、809 上报都用它）。
 *
 * @param alarmId   平台报警 ID
 * @param device    终端与车辆
 * @param source    来源
 * @param type      报警类型编码，如 {@code TERMINAL_EMERGENCY}、{@code PLATFORM_OVERSPEED}、{@code ADAS_FCW}
 * @param typeName  报警类型名称
 * @param level     级别：1 提示 2 一般 3 严重 4 紧急
 * @param position  报警时位置
 * @param startedAt 开始时间
 * @param endedAt   结束时间，未结束为空
 * @param detail    描述
 */
public record AlarmInfo(long alarmId, DeviceRef device, Source source, String type, String typeName, int level,
                        Position position, Instant startedAt, Instant endedAt, String detail) {

    public enum Source {
        /** 终端报警位 */
        TERMINAL,
        /** 平台规则（超速、疲劳、离线、围栏……） */
        PLATFORM,
        /** 主动安全 */
        ACTIVE_SAFETY,
        /** 新能源 / 排放数据里的报警 */
        ENERGY,
        /** 809 上级平台下发 */
        UPPER_PLATFORM
    }

    public boolean closed() {
        return endedAt != null;
    }
}
