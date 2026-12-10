package io.github.xiaowuiot.vehicle.core.command;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 与协议无关的终端指令。平台、AI、809 都用它下发，由接入模块翻译成具体协议的消息（808 / 1078 / 主动安全）。
 * <p>
 * 新增指令：在这里加一个 record 并加进 permits，编译器会在接入模块的 {@code switch} 里提示补上翻译。
 * 协议特有、不值得抽象的指令用 {@link Raw}。
 */
public sealed interface DeviceCommand {

    /** 日志、审计、指令记录里显示的名字。 */
    String displayName();

    // ---------------- 808 通用 ----------------

    /** 0x8201 位置信息查询。 */
    record QueryLocation() implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.queryLocation");
        }
    }

    /**
     * 0x8202 临时位置跟踪。
     *
     * @param intervalSeconds 上报间隔，0 表示停止跟踪
     * @param validSeconds    有效期
     */
    record TrackLocation(int intervalSeconds, int validSeconds) implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.trackLocation");
        }
    }

    /**
     * 0x8300 文本信息下发。
     *
     * @param flags 标志位：bit0 紧急、bit2 终端显示、bit3 TTS 播读、bit5 广告屏（2019 版另有 bit 定义，以标准为准）
     * @param type  2019 版文本类型：1 通知 2 服务
     */
    record SendText(int flags, int type, String text) implements DeviceCommand {
        public static final int EMERGENCY = 1;
        public static final int DISPLAY = 1 << 2;
        public static final int TTS = 1 << 3;

        public SendText {
            Objects.requireNonNull(text, "text");
        }

        public static SendText ttsAndDisplay(String text) {
            return new SendText(DISPLAY | TTS, 1, text);
        }

        public String displayName() {
            return Messages.get("core.command.sendText");
        }
    }

    /** 0x8104 / 0x8106 查询终端参数，ids 为空表示查询全部。 */
    record QueryParameters(List<Long> ids) implements DeviceCommand {
        public QueryParameters {
            ids = ids == null ? List.of() : List.copyOf(ids);
        }

        public String displayName() {
            return Messages.get("core.command.queryParameters");
        }
    }

    /** 0x8103 设置终端参数，键为参数 ID，值为数字、字符串或 {@link ParameterValue}（原始字节、1078 音视频参数等结构）。 */
    record SetParameters(Map<Long, Object> parameters) implements DeviceCommand {
        public SetParameters {
            parameters = Map.copyOf(parameters);
        }

        public String displayName() {
            return Messages.get("core.command.setParameters");
        }
    }

    /** 0x8107 查询终端属性。 */
    record QueryAttributes() implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.queryAttributes");
        }
    }

    /**
     * 0x8105 终端控制。
     *
     * @param command   命令字：1 无线升级 2 连接指定服务器 3 关机 4 复位 5 恢复出厂 6 关闭数据通信 7 关闭所有无线通信
     * @param arguments 命令参数，分号分隔，按标准
     */
    record ControlTerminal(int command, String arguments) implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.controlTerminal");
        }
    }

    /** 0x8500 车辆控制：车门加锁 / 解锁（2011 / 2013 与 2019 版取值相反，由接入模块按终端版本处理）。 */
    record ControlVehicle(boolean lockDoor) implements DeviceCommand {
        public String displayName() {
            return lockDoor ? Messages.get("core.command.lockDoor") : Messages.get("core.command.unlockDoor");
        }
    }

    /** 0x8400 电话回拨：monitor 为 true 是监听，否则普通通话。 */
    record CallBack(boolean monitor, String phone) implements DeviceCommand {
        public String displayName() {
            return monitor ? Messages.get("core.command.monitor") : Messages.get("core.command.callBack");
        }
    }

    /** 0x8203 人工确认报警。 */
    record ConfirmAlarm(int alarmSerialNo, long alarmTypes) implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.confirmAlarm");
        }
    }

    /**
     * 0x8801 摄像头立即拍摄。
     *
     * @param channel    通道
     * @param count      张数，0 表示停止，0xFFFF 表示录像
     * @param interval   间隔秒数
     * @param save       true 保存在终端，false 实时上传
     * @param resolution 分辨率编号，按标准
     * @param quality    图像质量 1~10，1 最好
     */
    record TakePhoto(int channel, int count, int interval, boolean save, int resolution, int quality)
            implements DeviceCommand {
        public static TakePhoto once(int channel) {
            return new TakePhoto(channel, 1, 0, false, 1, 5);
        }

        public String displayName() {
            return Messages.get("core.command.capture");
        }
    }

    /** 0x8700 行驶记录仪数据采集（GB/T 19056 命令字）。 */
    record CollectRecorder(int command, byte[] payload) implements DeviceCommand {
        public CollectRecorder {
            payload = payload == null ? new byte[0] : payload.clone();
        }

        public String displayName() {
            return Messages.get("core.command.recorderCollect");
        }
    }

    /**
     * 0x8108 下发升级包。
     *
     * @param type    0 终端 12 IC 卡读卡器 52 北斗模块
     * @param makerId 制造商 ID
     * @param version 版本号
     */
    record Upgrade(int type, String makerId, String version, byte[] firmware) implements DeviceCommand {
        public Upgrade {
            firmware = firmware.clone();
        }

        public String displayName() {
            return Messages.get("core.command.upgrade");
        }
    }

    /** 0x8600~0x8607 设置 / 删除区域和路线，区域定义见 {@link Area}。 */
    record SetAreas(Area.Kind kind, int action, List<Area> areas) implements DeviceCommand {
        public SetAreas {
            areas = List.copyOf(areas);
        }

        public String displayName() {
            return Messages.get("core.command.setArea");
        }
    }

    record DeleteAreas(Area.Kind kind, List<Long> areaIds) implements DeviceCommand {
        public DeleteAreas {
            areaIds = List.copyOf(areaIds);
        }

        public String displayName() {
            return Messages.get("core.command.deleteArea");
        }
    }

    // ---------------- 1078 音视频 ----------------

    /** 0x9003 查询终端音视频属性，终端以 0x1003 应答。 */
    record QueryAvAttributes() implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.queryAvAttributes");
        }
    }

    /**
     * 0x9101 实时音视频传输请求。
     *
     * @param host       媒体服务地址（终端能访问到的）
     * @param tcpPort    TCP 端口
     * @param udpPort    UDP 端口，不用填 0
     * @param channel    逻辑通道号
     * @param dataType   0 音视频 1 视频 2 双向对讲 3 监听 4 中心广播 5 透传
     * @param streamType 0 主码流 1 子码流
     */
    record StartLive(String host, int tcpPort, int udpPort, int channel, int dataType, int streamType)
            implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.liveVideo");
        }
    }

    /**
     * 0x9102 音视频实时传输控制。
     *
     * @param command    0 关闭 1 切换码流 2 暂停 3 恢复 4 关闭对讲
     * @param closeType  关闭时：0 关闭音视频 1 只关音频 2 只关视频
     * @param streamType 切换码流时：0 主码流 1 子码流
     */
    record ControlLive(int channel, int command, int closeType, int streamType) implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.liveVideoControl");
        }
    }

    /**
     * 0x9205 查询音视频资源列表。时间为终端本地时间（北京时间）字符串 yyMMddHHmmss，全 0 表示不限。
     */
    record QueryRecordings(int channel, String startTime, String endTime, long alarmFlags, int mediaType,
                           int streamType, int storageType) implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.queryRecordings");
        }
    }

    /**
     * 0x9201 远程录像回放请求。
     *
     * @param playMode 0 正常 1 快进 2 关键帧快退 3 关键帧播放 4 单帧上传
     * @param speed    快进快退倍数：0 无效 1 1 倍 2 2 倍 3 4 倍 4 8 倍 5 16 倍
     */
    record StartPlayback(String host, int tcpPort, int udpPort, int channel, int mediaType, int streamType,
                         int storageType, int playMode, int speed, String startTime, String endTime)
            implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.playback");
        }
    }

    /**
     * 0x9202 回放控制。
     *
     * @param command 0 开始 1 暂停 2 结束 3 快进 4 关键帧快退 5 拖动 6 关键帧播放
     */
    record ControlPlayback(int channel, int command, int speed, String seekTime) implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.playbackControl");
        }
    }

    /**
     * 云台控制（0x9301~0x9306），接入模块按动作翻译成对应的消息：
     * <ul>
     *   <li>方向、{@link PtzAction#STOP}：0x9301 云台旋转（停止是方向 0）</li>
     *   <li>聚焦：0x9302 调整焦距；光圈：0x9303；变倍：0x9306</li>
     *   <li>雨刷：0x9304；红外补光：0x9305</li>
     * </ul>
     * 1078 的焦距、光圈、变倍没有「停止」值，按住时发动作、松开时发 0x9301 停止（多数终端停止全部云台动作）。
     *
     * @param channel 逻辑通道号
     * @param speed   云台旋转速度 0~255，只对方向有效
     */
    record ControlPtz(int channel, PtzAction action, int speed) implements DeviceCommand {

        public ControlPtz {
            Objects.requireNonNull(action, "action");
            speed = Math.clamp(speed, 0, 255);
        }

        public String displayName() {
            return Messages.get("core.command.ptz");
        }
    }

    /** 1078 云台动作。名字和国标云台的动作一致，页面共用一套文案。 */
    enum PtzAction {
        UP, DOWN, LEFT, RIGHT, STOP,
        FOCUS_FAR, FOCUS_NEAR, IRIS_OPEN, IRIS_CLOSE, ZOOM_IN, ZOOM_OUT,
        WIPER_ON, WIPER_OFF, INFRARED_ON, INFRARED_OFF
    }

    // ---------------- 主动安全 ----------------

    /**
     * 0x9208 报警附件上传指令。
     *
     * @param alarmKey 报警标识号的十六进制（终端上报的原样），接入模块据此还原方言
     * @param alarmNo  平台分配的报警编号（32 字节以内）
     */
    record UploadAttachments(String host, int tcpPort, int udpPort, String alarmKey, String alarmNo)
            implements DeviceCommand {
        public String displayName() {
            return Messages.get("core.command.uploadAttachments");
        }
    }

    // ---------------- 兜底 ----------------

    /**
     * 协议特有指令：消息 ID + 协议库里的消息体对象，接入模块原样下发。
     */
    record Raw(int messageId, Object body, String label) implements DeviceCommand {
        public String displayName() {
            return label != null ? label : "0x%04X".formatted(messageId);
        }
    }
}
