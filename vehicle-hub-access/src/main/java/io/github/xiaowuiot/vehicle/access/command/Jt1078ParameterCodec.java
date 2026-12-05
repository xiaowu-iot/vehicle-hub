package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.vehicle.core.command.ParameterValue.AlarmRecording;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.AvParameters;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.Channel;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ChannelList;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ChannelVideo;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ChannelVideoParameters;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.ImageAnalysis;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.SleepWakeup;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.StreamSettings;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.Structured;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue.WakePeriod;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * JT/T 1078 表 2 里有字节结构的终端参数 ↔ 参数值字节（多字节整数大端）。
 * <pre>
 * 0x0075 音视频参数（21 字节）：实时流 编码模式 BYTE | 分辨率 BYTE | 关键帧间隔 WORD | 目标帧率 BYTE | 目标码率 DWORD
 *                              存储流 同上 9 字节 | OSD 字幕叠加 WORD | 启用音频输出 BYTE
 * 0x0076 音视频通道列表：音视频通道数 BYTE | 音频通道数 BYTE | 视频通道数 BYTE |
 *                       对照表 [物理通道号 BYTE | 逻辑通道号 BYTE | 通道类型 BYTE | 是否连接云台 BYTE] × 通道总数
 * 0x0077 单独视频通道参数：通道数 BYTE | [逻辑通道号 BYTE | 实时流 9 字节 | 存储流 9 字节 | OSD WORD] × 通道数
 * 0x0079 特殊报警录像参数：存储阈值 BYTE | 持续时间 BYTE | 起始时间 BYTE
 * 0x007B 图像分析报警参数：核载人数 BYTE | 疲劳程度阈值 BYTE
 * 0x007C 休眠唤醒模式：唤醒模式 BYTE | 唤醒条件 BYTE | 定时唤醒日 BYTE |
 *                     时间段启用标志 BYTE（bit0~3）| [唤醒时间 BCD[2] | 关闭时间 BCD[2]] × 4
 * </pre>
 * 协议库没有登记这几个参数的结构：不登记的参数按长度解析，1、2、4 字节的会被解成数字
 * （0x007B 固定 2 字节、0x0077 没有通道时只有 1 字节），这里按参数的固定宽度还原成字节再解析。
 */
final class Jt1078ParameterCodec {

    /** 0x0075 / 0x0077 里一路码流设置的长度。 */
    private static final int STREAM_BYTES = 9;
    private static final int CHANNEL_VIDEO_BYTES = 1 + STREAM_BYTES * 2 + 2;

    private Jt1078ParameterCodec() {
    }

    static byte[] encode(Structured value) {
        return switch (value) {
            case AvParameters a -> {
                ByteBuffer b = ByteBuffer.allocate(STREAM_BYTES * 2 + 3);
                putStream(b, a.live());
                putStream(b, a.storage());
                b.putShort((short) a.osd()).put((byte) (a.audioOutput() ? 1 : 0));
                yield b.array();
            }
            case ChannelList l -> {
                // 标准要求对照表按音视频、音频、视频的顺序排列，和前面三个个数对应
                List<Channel> ordered = l.channels().stream().sorted(Comparator.comparingInt(Channel::type)).toList();
                ByteBuffer b = ByteBuffer.allocate(3 + ordered.size() * 4);
                b.put((byte) l.count(Channel.AUDIO_VIDEO)).put((byte) l.count(Channel.AUDIO))
                        .put((byte) l.count(Channel.VIDEO));
                for (Channel c : ordered) {
                    b.put((byte) c.physical()).put((byte) c.logical()).put((byte) c.type()).put((byte) (c.ptz() ? 1 : 0));
                }
                yield b.array();
            }
            case ChannelVideoParameters p -> {
                ByteBuffer b = ByteBuffer.allocate(1 + p.channels().size() * CHANNEL_VIDEO_BYTES);
                b.put((byte) p.channels().size());
                for (ChannelVideo c : p.channels()) {
                    b.put((byte) c.channel());
                    putStream(b, c.live());
                    putStream(b, c.storage());
                    b.putShort((short) c.osd());
                }
                yield b.array();
            }
            case AlarmRecording r -> new byte[]{(byte) r.storageThreshold(), (byte) r.duration(), (byte) r.startOffset()};
            case ImageAnalysis i -> new byte[]{(byte) i.passengerLimit(), (byte) i.fatigueThreshold()};
            case SleepWakeup s -> {
                ByteBuffer b = ByteBuffer.allocate(4 + SleepWakeup.PERIODS * 4);
                b.put((byte) s.modes()).put((byte) s.conditions()).put((byte) s.days());
                int flags = 0;
                for (int i = 0; i < s.periods().size(); i++) {
                    flags |= s.periods().get(i).enabled() ? 1 << i : 0;
                }
                b.put((byte) flags);
                for (int i = 0; i < SleepWakeup.PERIODS; i++) {
                    WakePeriod p = i < s.periods().size() ? s.periods().get(i) : WakePeriod.disabled();
                    putBcdTime(b, p.start());
                    putBcdTime(b, p.end());
                }
                yield b.array();
            }
        };
    }

    /**
     * @param raw 协议库解出的参数值：字节数组，或长度为 1、2、4 时的数字
     * @throws IllegalArgumentException 不是结构化参数，或长度、取值和标准对不上
     */
    static Structured decode(long id, Object raw) {
        byte[] bytes = bytes(id, raw);
        ByteBuffer b = ByteBuffer.wrap(bytes);
        try {
            return switch ((int) id) {
                case (int) Structured.AV_PARAMETERS -> new AvParameters(stream(b), stream(b), b.getShort() & 0xFFFF,
                        b.get() == 1);
                case (int) Structured.CHANNEL_LIST -> {
                    int total = u8(b) + u8(b) + u8(b);
                    List<Channel> channels = new ArrayList<>(total);
                    for (int i = 0; i < total && b.remaining() >= 4; i++) {
                        channels.add(new Channel(u8(b), u8(b), u8(b), u8(b) == 1));
                    }
                    yield new ChannelList(channels);
                }
                case (int) Structured.CHANNEL_VIDEO -> {
                    int count = u8(b);
                    List<ChannelVideo> channels = new ArrayList<>(count);
                    for (int i = 0; i < count && b.remaining() >= CHANNEL_VIDEO_BYTES; i++) {
                        channels.add(new ChannelVideo(u8(b), stream(b), stream(b), b.getShort() & 0xFFFF));
                    }
                    yield new ChannelVideoParameters(channels);
                }
                case (int) Structured.ALARM_RECORDING -> new AlarmRecording(u8(b), u8(b), u8(b));
                case (int) Structured.IMAGE_ANALYSIS -> new ImageAnalysis(u8(b), u8(b));
                case (int) Structured.SLEEP_WAKEUP -> {
                    int modes = u8(b);
                    int conditions = u8(b);
                    int days = u8(b);
                    int flags = u8(b);
                    List<WakePeriod> periods = new ArrayList<>(SleepWakeup.PERIODS);
                    for (int i = 0; i < SleepWakeup.PERIODS; i++) {
                        periods.add(new WakePeriod((flags & 1 << i) != 0, bcdTime(b), bcdTime(b)));
                    }
                    yield new SleepWakeup(modes, conditions, days, periods);
                }
                default -> throw new IllegalArgumentException(Messages.get("access.param.notStructured", hex(id)));
            };
        } catch (BufferUnderflowException e) {
            throw new IllegalArgumentException(Messages.get("access.param.tooShort", hex(id), String.valueOf(bytes.length)), e);
        }
    }

    /** 协议库按长度把 1、2 字节的值解成了数字：按参数的固定宽度还原。 */
    private static byte[] bytes(long id, Object raw) {
        return switch (raw) {
            case byte[] b -> b;
            case Number n -> {
                int width = id == Structured.IMAGE_ANALYSIS ? 2 : id == Structured.CHANNEL_VIDEO ? 1 : 4;
                long v = n.longValue();
                byte[] b = new byte[width];
                for (int i = width - 1; i >= 0; i--) {
                    b[i] = (byte) v;
                    v >>>= 8;
                }
                yield b;
            }
            default -> throw new IllegalArgumentException(Messages.get("access.param.badType", hex(id),
                    raw == null ? "null" : raw.getClass().getSimpleName()));
        };
    }

    private static void putStream(ByteBuffer b, StreamSettings s) {
        b.put((byte) s.encodingMode()).put((byte) s.resolution()).putShort((short) s.keyFrameInterval())
                .put((byte) s.frameRate()).putInt((int) s.bitrate());
    }

    private static StreamSettings stream(ByteBuffer b) {
        return new StreamSettings(u8(b), u8(b), b.getShort() & 0xFFFF, u8(b), b.getInt() & 0xFFFF_FFFFL);
    }

    private static int u8(ByteBuffer b) {
        return b.get() & 0xFF;
    }

    /** HH:mm → BCD[2]。 */
    private static void putBcdTime(ByteBuffer b, String time) {
        b.put(bcd(Integer.parseInt(time, 0, 2, 10))).put(bcd(Integer.parseInt(time, 3, 5, 10)));
    }

    private static String bcdTime(ByteBuffer b) {
        return "%02d:%02d".formatted(fromBcd(b.get()), fromBcd(b.get()));
    }

    private static byte bcd(int v) {
        return (byte) (v / 10 << 4 | v % 10);
    }

    private static String hex(long id) {
        return "0x%04X".formatted(id);
    }

    private static int fromBcd(byte v) {
        int hi = (v & 0xF0) >>> 4;
        int lo = v & 0x0F;
        if (hi > 9 || lo > 9) {
            throw new IllegalArgumentException(Messages.get("access.param.notBcd", "%02X".formatted(v)));
        }
        return hi * 10 + lo;
    }
}
