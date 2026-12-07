package io.github.xiaowuiot.vehicle.core.gb28181;

import java.util.Map;

/**
 * 设备目录里的一个通道（或行政区划、业务分组、虚拟组织等目录节点）。
 *
 * @param channelId 20 位通道编码（行政区划为 2~8 位）
 * @param online    目录里的状态 ON / ONLINE
 * @param ptzType   摄像机结构类型：1 球机 2 半球 3 固定枪机 4 遥控枪机，没报为空
 * @param typeCode  编码第 11~13 位的类型码
 * @param parental  是否有子节点
 * @param fields    目录项的全部原始字段（两版标准字段有增减，平台不认识的也保留）
 */
public record GbChannelInfo(String channelId, String name, String manufacturer, String model, String parentId,
                            String civilCode, String address, boolean online, Integer ptzType, Double longitude,
                            Double latitude, String typeCode, boolean parental, Map<String, String> fields) {

    public GbChannelInfo {
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }
}
