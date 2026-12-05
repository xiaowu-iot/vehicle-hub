package io.github.xiaowuiot.vehicle.ai.assist.report;

import java.util.List;

/**
 * 日报的数字，全部由平台统计。模型只负责把它写成文字，不允许改动或推算。
 *
 * @param scope               统计范围：全平台 / 当前用户可见范围
 * @param vehicleTotal        车辆总数（当前）
 * @param onlineNow           生成时在线车辆数
 * @param terminalsOnlineDay  当天有上线记录的终端数
 * @param offlineEvents       当天下线次数
 * @param frequentOffline     当天下线次数最多的终端
 * @param safetyAlarmTotal    当天主动安全报警数
 * @param safetyByCategory    按类别
 * @param safetyByType        按类型（前 10）
 * @param safetyTopVehicles   报警最多的车辆（前 5）
 * @param platformAlarmTotal  当天平台报警数（超速、疲劳、离线、围栏……）
 * @param platformAlarmHandled 当天处理的平台报警数
 * @param platformByType      平台报警按类型（前 10）
 * @param review              AI 复核统计
 */
public record ReportFacts(String day, String zone, String scope, int vehicleTotal, int onlineNow, long terminalsOnlineDay,
                          long offlineEvents, List<Count> frequentOffline, long safetyAlarmTotal,
                          List<Count> safetyByCategory, List<Count> safetyByType, List<Count> safetyTopVehicles,
                          long platformAlarmTotal, long platformAlarmHandled, List<Count> platformByType,
                          ReviewStats review) {

    public record Count(String name, long count) {
    }

    /**
     * @param falseAlarmRate 误报占已复核的百分比，保留 1 位小数
     */
    public record ReviewStats(long reviewed, long real, long falseAlarm, long uncertain, long autoMarked,
                              double falseAlarmRate) {
    }
}
