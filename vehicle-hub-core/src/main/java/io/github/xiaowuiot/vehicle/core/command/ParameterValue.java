package io.github.xiaowuiot.vehicle.core.command;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 终端参数（0x8103 设置、0x0104 查询应答）里不是简单数字、字符串的值。
 * <ul>
 *   <li>{@link Bytes}：没有登记结构的原始字节，设置时原样下发；</li>
 *   <li>{@link Structured}：标准里定义了字节结构的参数（JT/T 1078 表 2 的音视频参数等），由接入模块按标准编解码。</li>
 * </ul>
 * {@link DeviceCommand.SetParameters} 的值可以是数字、字符串或本接口的实现，终端应答 0x0104 解出来的值也是这几种，
 * 读出来的值改完可以原样写回去。都是不可变的 record，可以放进事件里共享。
 */
public sealed interface ParameterValue {

    /** BYTE 的取值范围。 */
    int MAX_BYTE = 0xFF;
    /** WORD 的取值范围。 */
    int MAX_WORD = 0xFFFF;
    /** DWORD 的取值范围。 */
    long MAX_DWORD = 0xFFFF_FFFFL;

    /**
     * 原始字节，JSON 里写成 {@code {"hex": "0A0B"}}。
     *
     * @param hex 大写十六进制，可以带空格
     */
    record Bytes(String hex) implements ParameterValue {
        private static final HexFormat HEX = HexFormat.of().withUpperCase();

        public Bytes {
            hex = Objects.requireNonNull(hex, "hex").replace(" ", "").toUpperCase(Locale.ROOT);
            if (hex.length() % 2 != 0 || !hex.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
                throw new IllegalArgumentException(Messages.get("core.param.hexInvalid", hex));
            }
            if (hex.length() / 2 > MAX_BYTE) {
                throw new IllegalArgumentException(Messages.get("core.param.tooLong"));
            }
        }

        public static Bytes of(byte[] bytes) {
            return new Bytes(HEX.formatHex(bytes));
        }

        public byte[] toBytes() {
            return HEX.parseHex(hex);
        }
    }

    /** 标准里定义了字节结构的参数：每种结构对应一个固定的参数 ID。 */
    sealed interface Structured extends ParameterValue {

        /** 0x0075 音视频参数 */
        long AV_PARAMETERS = 0x0075;
        /** 0x0076 音视频通道列表 */
        long CHANNEL_LIST = 0x0076;
        /** 0x0077 单独视频通道参数 */
        long CHANNEL_VIDEO = 0x0077;
        /** 0x0079 特殊报警录像参数 */
        long ALARM_RECORDING = 0x0079;
        /** 0x007B 图像分析报警参数 */
        long IMAGE_ANALYSIS = 0x007B;
        /** 0x007C 终端休眠唤醒模式 */
        long SLEEP_WAKEUP = 0x007C;

        Map<Long, Class<? extends Structured>> TYPES = Map.of(
                AV_PARAMETERS, AvParameters.class,
                CHANNEL_LIST, ChannelList.class,
                CHANNEL_VIDEO, ChannelVideoParameters.class,
                ALARM_RECORDING, AlarmRecording.class,
                IMAGE_ANALYSIS, ImageAnalysis.class,
                SLEEP_WAKEUP, SleepWakeup.class);

        /** 这个结构对应的参数 ID。 */
        long id();

        /** 参数 ID → 结构类型；不是结构化参数时为空。 */
        static Optional<Class<? extends Structured>> typeOf(long id) {
            return Optional.ofNullable(TYPES.get(id));
        }
    }

    // ======================= JT/T 1078 表 2 =======================

    /**
     * 一路码流的编码设置：0x0075、0x0077 里实时流、存储流各一组。
     *
     * @param encodingMode     编码模式：0 CBR 固定码率 1 VBR 可变码率 2 ABR 平均码率，100~127 自定义
     * @param resolution       分辨率：0 QCIF 1 CIF 2 WCIF 3 D1 4 WD1 5 720P 6 1080P，100~127 自定义
     * @param keyFrameInterval 关键帧间隔（帧），1~1000
     * @param frameRate        目标帧率（帧/秒），1~120
     * @param bitrate          目标码率（kbps）
     */
    record StreamSettings(int encodingMode, int resolution, int keyFrameInterval, int frameRate, long bitrate) {
        public StreamSettings {
            check("encodingMode", encodingMode, MAX_BYTE);
            check("resolution", resolution, MAX_BYTE);
            check("keyFrameInterval", keyFrameInterval, MAX_WORD);
            check("frameRate", frameRate, MAX_BYTE);
            check("bitrate", bitrate, MAX_DWORD);
        }
    }

    /**
     * 0x0075 音视频参数（21 字节）。
     *
     * @param osd         OSD 字幕叠加：bit0 日期时间 bit1 车牌号 bit2 逻辑通道号 bit3 经纬度 bit4 行驶记录速度
     *                    bit5 卫星定位速度 bit6 连续驾驶时间，bit11~15 自定义
     * @param audioOutput 是否启用音频输出
     */
    record AvParameters(StreamSettings live, StreamSettings storage, int osd, boolean audioOutput)
            implements Structured {
        public AvParameters {
            Objects.requireNonNull(live, "live");
            Objects.requireNonNull(storage, "storage");
            check("osd", osd, MAX_WORD);
        }

        @Override
        public long id() {
            return AV_PARAMETERS;
        }
    }

    /**
     * 音视频通道对照表的一项。
     *
     * @param physical 物理通道号（从 1 开始）
     * @param logical  逻辑通道号（按 JT/T 1076 表 2）
     * @param type     通道类型：0 音视频 1 音频 2 视频
     * @param ptz      是否连接云台（类型为 0、2 时有效）
     */
    record Channel(int physical, int logical, int type, boolean ptz) {
        public static final int AUDIO_VIDEO = 0;
        public static final int AUDIO = 1;
        public static final int VIDEO = 2;

        public Channel {
            check("physical", physical, MAX_BYTE);
            check("logical", logical, MAX_BYTE);
            if (type < AUDIO_VIDEO || type > VIDEO) {
                throw new IllegalArgumentException(Messages.get("core.param.channelType", type));
            }
        }
    }

    /** 0x0076 音视频通道列表。三类通道的个数按 {@link Channel#type()} 统计，编码时按音视频、音频、视频的顺序排列。 */
    record ChannelList(List<Channel> channels) implements Structured {
        public ChannelList {
            channels = List.copyOf(channels);
            // 参数值最长 255 字节：3 字节个数 + 每项 4 字节
            if (channels.size() > (MAX_BYTE - 3) / 4) {
                throw new IllegalArgumentException(Messages.get("core.param.tooManyChannels", channels.size()));
            }
        }

        public long count(int type) {
            return channels.stream().filter(c -> c.type() == type).count();
        }

        @Override
        public long id() {
            return CHANNEL_LIST;
        }
    }

    /**
     * 0x0077 里一个通道的单独视频参数（21 字节）。
     *
     * @param channel 逻辑通道号
     * @param osd     OSD 字幕叠加，位定义同 {@link AvParameters#osd()}
     */
    record ChannelVideo(int channel, StreamSettings live, StreamSettings storage, int osd) {
        public ChannelVideo {
            check("channel", channel, MAX_BYTE);
            Objects.requireNonNull(live, "live");
            Objects.requireNonNull(storage, "storage");
            check("osd", osd, MAX_WORD);
        }
    }

    /** 0x0077 单独视频通道参数：只列需要单独设置的通道，没列的按 0x0075。 */
    record ChannelVideoParameters(List<ChannelVideo> channels) implements Structured {
        public ChannelVideoParameters {
            channels = List.copyOf(channels);
            // 1 字节个数 + 每项 21 字节
            if (channels.size() > (MAX_BYTE - 1) / 21) {
                throw new IllegalArgumentException(Messages.get("core.param.tooManyChannels", channels.size()));
            }
        }

        @Override
        public long id() {
            return CHANNEL_VIDEO;
        }
    }

    /**
     * 0x0079 特殊报警录像参数。
     *
     * @param storageThreshold 特殊报警录像占主存储器的阈值（%），1~99
     * @param duration         特殊报警录像持续时间（分钟）
     * @param startOffset      特殊报警标识起始时间：报警发生前多少分钟的录像标为报警录像
     */
    record AlarmRecording(int storageThreshold, int duration, int startOffset) implements Structured {
        public AlarmRecording {
            check("storageThreshold", storageThreshold, MAX_BYTE);
            check("duration", duration, MAX_BYTE);
            check("startOffset", startOffset, MAX_BYTE);
        }

        @Override
        public long id() {
            return ALARM_RECORDING;
        }
    }

    /**
     * 0x007B 图像分析报警参数。
     *
     * @param passengerLimit   车辆核载人数（客车超员报警用）
     * @param fatigueThreshold 疲劳程度阈值（异常驾驶行为报警用）
     */
    record ImageAnalysis(int passengerLimit, int fatigueThreshold) implements Structured {
        public ImageAnalysis {
            check("passengerLimit", passengerLimit, MAX_BYTE);
            check("fatigueThreshold", fatigueThreshold, MAX_BYTE);
        }

        @Override
        public long id() {
            return IMAGE_ANALYSIS;
        }
    }

    /**
     * 每天定时唤醒的一个时间段。
     *
     * @param start 唤醒时间 HH:mm
     * @param end   关闭时间 HH:mm
     */
    record WakePeriod(boolean enabled, String start, String end) {
        private static final Pattern TIME = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");

        public WakePeriod {
            if (!TIME.matcher(Objects.requireNonNull(start, "start")).matches()
                    || !TIME.matcher(Objects.requireNonNull(end, "end")).matches()) {
                throw new IllegalArgumentException(Messages.get("core.param.timeFormat", start, end));
            }
        }

        public static WakePeriod disabled() {
            return new WakePeriod(false, "00:00", "00:00");
        }
    }

    /**
     * 0x007C 终端休眠唤醒模式。
     *
     * @param modes      唤醒模式：bit0 条件唤醒 bit1 定时唤醒 bit2 手动唤醒
     * @param conditions 唤醒条件（条件唤醒时有效）：bit0 紧急报警 bit1 碰撞侧翻报警 bit2 车辆开门
     * @param days       定时唤醒日（定时唤醒时有效）：bit0 周一 …… bit6 周日
     * @param periods    每天的定时唤醒时间段，最多 4 个
     */
    record SleepWakeup(int modes, int conditions, int days, List<WakePeriod> periods) implements Structured {
        public static final int PERIODS = 4;

        public SleepWakeup {
            check("modes", modes, MAX_BYTE);
            check("conditions", conditions, MAX_BYTE);
            check("days", days, MAX_BYTE);
            periods = List.copyOf(periods);
            if (periods.size() > PERIODS) {
                throw new IllegalArgumentException(Messages.get("core.param.wakePeriods"));
            }
        }

        @Override
        public long id() {
            return SLEEP_WAKEUP;
        }
    }

    private static void check(String name, long value, long max) {
        if (value < 0 || value > max) {
            throw new IllegalArgumentException(Messages.get("core.param.outOfRange", name, String.valueOf(max), String.valueOf(value)));
        }
    }
}
