package io.github.xiaowuiot.vehicle.core.event;

import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * 总线上流动的全部事件。封闭层次：下游用 {@code switch} 模式匹配处理，新增事件时编译器会指出所有要补的地方。
 * <ul>
 *   <li>{@link DeviceEvent}：接入层从终端收到的数据</li>
 *   <li>{@link PlatformEvent}：平台判断产生的事件（报警等）</li>
 * </ul>
 * 事件是不可变的，可以在多个订阅者之间共享，不要往里放可变对象。
 */
public sealed interface HubEvent {

    EventType type();

    Instant occurredAt();

    DeviceRef device();

    // ======================= 终端事件 =======================

    sealed interface DeviceEvent extends HubEvent {
    }

    record DeviceConnected(DeviceRef device, DeviceSession session, Instant occurredAt) implements DeviceEvent {
        public EventType type() {
            return EventType.DEVICE_ONLINE;
        }
    }

    /**
     * @param reason 断开原因：心跳超时、终端断开、被新连接顶替、平台主动断开……
     */
    record DeviceDisconnected(DeviceRef device, Protocol protocol, String reason, Instant occurredAt)
            implements DeviceEvent {
        public EventType type() {
            return EventType.DEVICE_OFFLINE;
        }
    }

    /**
     * @param replay true 表示盲区补传（0x0704 类型 1），不参与实时报警判断，只入轨迹
     */
    record LocationReported(DeviceRef device, Position position, boolean replay, Instant occurredAt)
            implements DeviceEvent {
        public LocationReported {
            Objects.requireNonNull(position, "position");
        }

        public EventType type() {
            return EventType.LOCATION;
        }
    }

    record SafetyAlarmReported(DeviceRef device, SafetyAlarm alarm, Position position, Instant occurredAt)
            implements DeviceEvent {
        public EventType type() {
            return EventType.SAFETY_ALARM;
        }
    }

    /**
     * 报警附件收齐了一个文件。
     *
     * @param alarmKey 报警标识号十六进制
     * @param fileKey  文件在 {@code FileStore} 里的键
     */
    record AttachmentReceived(DeviceRef device, String alarmKey, String alarmNo, String fileName, String fileKey,
                              long size, Instant occurredAt) implements DeviceEvent {
        public EventType type() {
            return EventType.ATTACHMENT;
        }
    }

    /**
     * 0x0801 多媒体数据上传。
     *
     * @param mediaType 0 图像 1 音频 2 视频
     * @param format    0 JPEG 1 TIF 2 MP3 3 WAV 4 WMV
     * @param eventCode 0 平台下发 1 定时 2 抢劫报警 3 碰撞侧翻 4 开门 5 关门……
     */
    record MediaReceived(DeviceRef device, long mediaId, int mediaType, int format, int eventCode, int channel,
                         String fileKey, Position position, Instant occurredAt) implements DeviceEvent {
        public EventType type() {
            return EventType.MEDIA;
        }
    }

    /**
     * 0x0900 透传，或附加信息里的自定义项被传感器模板解析后的结果。
     *
     * @param passThroughType 透传类型
     * @param values          解析后的值（按传感器模板）；没有模板时为空
     * @param payloadHex      原始数据十六进制
     */
    record PassThroughReported(DeviceRef device, int passThroughType, Map<String, Object> values, String payloadHex,
                               Instant occurredAt) implements DeviceEvent {
        public PassThroughReported {
            values = values == null ? Map.of() : Map.copyOf(values);
        }

        public EventType type() {
            return EventType.PASS_THROUGH;
        }
    }

    record DriverReported(DeviceRef device, DriverIdentity driver, Instant occurredAt) implements DeviceEvent {
        public EventType type() {
            return EventType.DRIVER;
        }
    }

    /** GB/T 19056 行驶记录仪数据块（经 0x0700 上传）。 */
    record RecorderReported(DeviceRef device, int command, Map<String, Object> data, Instant occurredAt)
            implements DeviceEvent {
        public RecorderReported {
            data = data == null ? Map.of() : Map.copyOf(data);
        }

        public EventType type() {
            return EventType.RECORDER;
        }
    }

    /**
     * GB/T 32960 / HJ 1239 / HJ 1322 数据。
     *
     * @param command     命令单元：0x01 登入 0x02 实时 0x03 补发 0x04 登出 ……
     * @param data        按信息类型解析后的数据（整车、电机、极值、报警、OBD、数据流……）
     * @param collectedAt 数据采集时间（HJ 1239 / HJ 1322 取各信息体里最新的采集时间）
     */
    record EnergyReported(DeviceRef device, Protocol protocol, String vin, int command, Map<String, Object> data,
                          Instant collectedAt, Instant occurredAt) implements DeviceEvent {
        /** 补发 / 补传信息的命令单元，三个标准都是 0x03 */
        public static final int REISSUE = 0x03;

        public EnergyReported {
            data = data == null ? Map.of() : Map.copyOf(data);
        }

        /** 补发的历史数据：不更新最新状态、不参与实时报警 */
        public boolean reissue() {
            return command == REISSUE;
        }

        public EventType type() {
            return EventType.ENERGY;
        }
    }

    /**
     * GB/T 28181 设备上报（注册、目录、设备信息、挂断点播）。位置走 {@link LocationReported}，上下线走
     * {@link DeviceConnected} / {@link DeviceDisconnected}，和别的协议一样。
     *
     * @param device 终端号为 20 位国标设备编码
     */
    record GbDeviceReported(DeviceRef device, GbReport report, Instant occurredAt) implements DeviceEvent {
        public GbDeviceReported {
            Objects.requireNonNull(report, "report");
        }

        public EventType type() {
            return EventType.GB28181;
        }
    }

    record CommandReplied(DeviceRef device, CommandReply reply, Instant occurredAt) implements DeviceEvent {
        public EventType type() {
            return EventType.COMMAND_REPLY;
        }
    }

    /**
     * 原始报文（已切帧、未反转义的完整帧）。只有存在订阅者时接入层才会发布（808 转发、报文监视），
     * 用 {@link EventBus#hasSubscribers(EventType)} 判断，避免无谓的拷贝。
     */
    record RawFrameReceived(DeviceRef device, Protocol protocol, int messageId, byte[] frame, Instant occurredAt)
            implements DeviceEvent {
        public RawFrameReceived {
            Objects.requireNonNull(frame, "frame");
        }

        public EventType type() {
            return EventType.RAW_FRAME;
        }

        @Override
        public boolean equals(Object o) {
            return this == o || o instanceof RawFrameReceived r && messageId == r.messageId
                    && device.equals(r.device) && protocol == r.protocol && java.util.Arrays.equals(frame, r.frame)
                    && occurredAt.equals(r.occurredAt);
        }

        @Override
        public int hashCode() {
            return Objects.hash(device, protocol, messageId, java.util.Arrays.hashCode(frame), occurredAt);
        }

        @Override
        public String toString() {
            return "RawFrameReceived[" + device.terminalId() + ", " + protocol + ", 0x"
                    + Integer.toHexString(messageId) + ", " + frame.length + " bytes]";
        }
    }

    // ======================= 平台事件 =======================

    sealed interface PlatformEvent extends HubEvent {
        AlarmInfo alarm();

        default DeviceRef device() {
            return alarm().device();
        }
    }

    record AlarmRaised(AlarmInfo alarm, Instant occurredAt) implements PlatformEvent {
        public EventType type() {
            return EventType.ALARM_RAISED;
        }
    }

    record AlarmClosed(AlarmInfo alarm, Instant occurredAt) implements PlatformEvent {
        public EventType type() {
            return EventType.ALARM_CLOSED;
        }
    }

    /**
     * @param result   处理结果：CONFIRMED 确认 / FALSE_ALARM 误报 / IGNORED 忽略 / RESOLVED 已处理
     * @param operator 处理人（AI 自动归档时为 {@code ai}）
     */
    record AlarmHandled(AlarmInfo alarm, String result, String remark, String operator, Instant occurredAt)
            implements PlatformEvent {
        public EventType type() {
            return EventType.ALARM_HANDLED;
        }
    }
}
