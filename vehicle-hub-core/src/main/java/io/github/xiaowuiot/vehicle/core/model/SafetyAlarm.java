package io.github.xiaowuiot.vehicle.core.model;

import java.time.Instant;
import java.util.Map;

/**
 * 主动安全报警（ADAS / DSM / 胎压 / 盲区），与地方标准无关的统一形式。
 *
 * @param category        类别
 * @param typeCode        报警 / 事件类型编号（按标准，如 ADAS 0x01 前向碰撞）
 * @param typeName        类型名称
 * @param level           报警级别：1 一级 2 二级，没有为 0
 * @param status          标志状态：0 不可用 1 开始 2 结束
 * @param alarmId         报警 ID（终端按类别递增）
 * @param alarmKey        报警标识号的十六进制，平台下发 0x9208 时原样带回
 * @param attachmentCount 附件数量
 * @param dialect         地方标准（如 SU 苏标、GD 粤标），由接入模块识别
 * @param occurredAt      报警时间
 * @param details         类型相关的细节（前车车速、车道偏离类型、疲劳程度、胎压明细……）
 */
public record SafetyAlarm(Category category, int typeCode, String typeName, int level, int status, long alarmId,
                          String alarmKey, int attachmentCount, String dialect, Instant occurredAt,
                          Map<String, Object> details) {

    public SafetyAlarm {
        details = details == null ? Map.of() : Map.copyOf(details);
    }

    public enum Category {
        /** 高级驾驶辅助 */
        ADAS,
        /** 驾驶员状态监测 */
        DSM,
        /** 胎压监测 */
        TPMS,
        /** 盲区监测 */
        BSD
    }
}
