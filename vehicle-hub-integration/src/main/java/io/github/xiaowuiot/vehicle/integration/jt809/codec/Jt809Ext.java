package io.github.xiaowuiot.vehicle.integration.jt809.codec;

import io.github.xiaowuiot.protocol.codec.util.ByteBufUtils;
import io.github.xiaowuiot.protocol.jt809.body.ExgMsg;
import io.github.xiaowuiot.protocol.jt809.body.LinkBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleBodies;
import io.github.xiaowuiot.protocol.jt809.body.VehicleMsg;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;

import java.time.Instant;
import java.util.function.Function;

import static io.github.xiaowuiot.protocol.codec.util.ByteBufUtils.GBK;

/**
 * 协议库 {@code protocol-jt809} 还没有的消息和子业务，在模块里自己编解码（协议库的解码器遇到不认识的会保留原始字节）。
 * <p>
 * <b>依据：</b>JT/T 809-2011 第 4.5 节（链路管理）和第 5 章（业务数据体），按 2011 版整理。
 * 原文还没到手，字段顺序和长度凭对标准的记忆整理，标了「待核对原文」；对接具体上级平台前以对方的对接文档为准。
 * 2019 版对部分应答增加了「对应请求的业务类型 + 报文序号」，这里没有实现（待核对原文）。
 * <p>
 * 时间字段（UTC TIME）一律是 8 字节、从 1970-01-01 00:00:00 UTC 起的秒数，和协议库里报警、督办的时间一致。
 */
public final class Jt809Ext {

    private Jt809Ext() {
    }

    // ======================= 消息 ID（业务数据类型） =======================

    /** 主链路断开通知（下级经从链路发）。数据体：错误代码 BYTE（0 主链路断开 1 其他）。待核对原文 */
    public static final int UP_DISCONNECT_INFORM = 0x1007;
    /** 下级平台主动关闭主从链路通知。数据体：关闭原因 BYTE（0 网关重启 1 其他）。待核对原文 */
    public static final int UP_CLOSELINK_INFORM = 0x1008;
    /** 从链路注销请求。数据体：校验码 UINT32 */
    public static final int DOWN_DISCONNECT_REQ = 0x9003;
    /** 从链路注销应答，无数据体 */
    public static final int DOWN_DISCONNECT_RSP = 0x9004;
    /** 从链路断开通知（上级经主链路发）。数据体：错误代码 BYTE（0 连不上下级指定的地址 1 连接断开 2 其他）。待核对原文 */
    public static final int DOWN_DISCONNECT_INFORM = 0x9007;
    /** 上级平台主动关闭链路通知。数据体：关闭原因 BYTE（0 网关重启 1 其他）。待核对原文 */
    public static final int DOWN_CLOSELINK_INFORM = 0x9008;
    /** 从链路动态信息交换，车辆信封，子业务见 0x92xx */
    public static final int DOWN_EXG_MSG = 0x9200;

    // ======================= 子业务：动态信息交换 0x1200 / 0x9200 =======================

    /** 启动车辆定位信息交换应答（2011 版无数据体，待核对原文） */
    public static final int EXG_RETURN_STARTUP_ACK = 0x1205;
    /** 结束车辆定位信息交换应答（2011 版无数据体，待核对原文） */
    public static final int EXG_RETURN_END_ACK = 0x1206;
    /** 申请交换指定车辆定位信息请求：开始时间 UTC | 结束时间 UTC */
    public static final int EXG_APPLY_MONITOR_STARTUP = 0x1207;
    /** 取消交换指定车辆定位信息请求，无数据体 */
    public static final int EXG_APPLY_MONITOR_END = 0x1208;
    /** 补发车辆定位信息请求：开始时间 UTC | 结束时间 UTC */
    public static final int EXG_APPLY_HISTORY = 0x1209;
    /** 上报驾驶员身份识别信息应答：姓名 [16] | 身份证号 [20] | 从业资格证号 [40] | 发证机构 [200] */
    public static final int EXG_REPORT_DRIVER_INFO_ACK = 0x120A;
    /** 上报车辆电子运单应答：运单长度 UINT32 | 运单内容 */
    public static final int EXG_TAKE_WAYBILL_ACK = 0x120B;

    /** 交换车辆定位信息（其他平台的车经上级转来）：GNSS_DATA */
    public static final int EXG_CAR_LOCATION = 0x9202;
    /** 车辆定位信息交换补发：个数 BYTE | GNSS_DATA × 个数 */
    public static final int EXG_HISTORY_ARCOSSAREA = 0x9203;
    /** 交换车辆静态信息：键:=值; 文本 */
    public static final int EXG_CAR_INFO = 0x9204;
    /** 启动车辆定位信息交换请求：原因 BYTE（0 进入指定区域 1 人工指定 2 应急 3 其他） */
    public static final int EXG_RETURN_STARTUP = 0x9205;
    /** 结束车辆定位信息交换请求：原因 BYTE（0 离开指定区域 1 人工停止 2 应急结束 3 其他） */
    public static final int EXG_RETURN_END = 0x9206;
    /** 申请交换指定车辆定位信息应答：结果 BYTE */
    public static final int EXG_APPLY_MONITOR_STARTUP_ACK = 0x9207;
    /** 取消交换指定车辆定位信息应答：结果 BYTE */
    public static final int EXG_APPLY_MONITOR_END_ACK = 0x9208;
    /** 补发车辆定位信息应答：结果 BYTE */
    public static final int EXG_APPLY_HISTORY_ACK = 0x9209;
    /** 上报驾驶员身份识别信息请求，无数据体 */
    public static final int EXG_REPORT_DRIVER_INFO = 0x920A;
    /** 上报车辆电子运单请求，无数据体 */
    public static final int EXG_TAKE_WAYBILL = 0x920B;

    // ======================= 子业务：报警 0x1400 / 0x9400 =======================

    /** 主动上报报警处理结果信息：信息 ID UINT32 | 处理结果 BYTE（同 0x1401） */
    public static final int WARN_ADPT_TODO_INFO = 0x1403;
    /** 报警预警：报警来源 BYTE | 报警类型 UINT16 | 报警时间 UTC | 内容长度 UINT32 | 内容。待核对原文 */
    public static final int WARN_INFORM_TIPS = 0x9402;
    /** 实时交换报警信息：同 0x9402。待核对原文 */
    public static final int WARN_EXG_INFORM = 0x9403;

    // ======================= 子业务：车辆监管 0x1500 / 0x9500 =======================

    /** 车辆单向监听应答：结果 BYTE（0 成功 1 失败） */
    public static final int CTRL_MONITOR_ACK = 0x1501;
    /** 下发车辆报文应答：报文 ID UINT32 | 结果 BYTE（0 成功 1 失败） */
    public static final int CTRL_TEXT_ACK = 0x1503;
    /** 上报车辆行驶记录应答：命令字 BYTE | 数据长度 UINT32 | 数据（GB/T 19056） */
    public static final int CTRL_TRAVEL_ACK = 0x1504;
    /** 车辆应急接入监管平台应答：结果 BYTE（0 成功 1 失败） */
    public static final int CTRL_EMERGENCY_ACK = 0x1505;
    /** 车辆单向监听请求：回拨电话 [20] */
    public static final int CTRL_MONITOR_REQ = 0x9501;
    /** 下发车辆报文请求：报文 ID UINT32 | 优先级 BYTE（0 紧急 1 一般） | 长度 UINT32 | 内容 */
    public static final int CTRL_TEXT_REQ = 0x9503;
    /** 上报车辆行驶记录请求：命令字 BYTE（GB/T 19056） */
    public static final int CTRL_TRAVEL_REQ = 0x9504;
    /** 车辆应急接入监管平台请求，字段见 {@link Emergency}。待核对原文 */
    public static final int CTRL_EMERGENCY_REQ = 0x9505;

    // ======================= 数据体 =======================

    /** 只有一个 BYTE 的数据体：原因、结果、错误代码。链路消息和子业务通用。 */
    public record Code(int code) implements LinkBodies.Body, VehicleMsg.Data {
        public static Code decode(ByteBuf b) {
            return new Code(b.isReadable() ? b.readUnsignedByte() : -1);
        }

        @Override
        public void encode(ByteBuf out) {
            out.writeByte(code);
        }
    }

    /** 时间段：0x1207、0x1209。 */
    public record TimeRange(Instant start, Instant end) implements VehicleMsg.Data {
        public static TimeRange decode(ByteBuf b) {
            return new TimeRange(Instant.ofEpochSecond(b.readLong()), Instant.ofEpochSecond(b.readLong()));
        }

        @Override
        public void encode(ByteBuf out) {
            out.writeLong(start.getEpochSecond());
            out.writeLong(end.getEpochSecond());
        }
    }

    /** 0x120A 驾驶员身份识别信息。 */
    public record DriverInfo(String name, String idNo, String licence, String orgName) implements VehicleMsg.Data {
        public static DriverInfo decode(ByteBuf b) {
            return new DriverInfo(ByteBufUtils.readString(b, 16, GBK), ByteBufUtils.readString(b, 20, GBK),
                    ByteBufUtils.readString(b, 40, GBK), ByteBufUtils.readString(b, 200, GBK));
        }

        @Override
        public void encode(ByteBuf out) {
            ByteBufUtils.writeString(out, nz(name), 16, GBK);
            ByteBufUtils.writeString(out, nz(idNo), 20, GBK);
            ByteBufUtils.writeString(out, nz(licence), 40, GBK);
            ByteBufUtils.writeString(out, nz(orgName), 200, GBK);
        }
    }

    /** 长度 UINT32 + GBK 文本：0x120B 电子运单。 */
    public record LengthText(String text) implements VehicleMsg.Data {
        public static LengthText decode(ByteBuf b) {
            int len = (int) b.readUnsignedInt();
            return new LengthText(ByteBufUtils.readString(b, len, GBK));
        }

        @Override
        public void encode(ByteBuf out) {
            byte[] bytes = nz(text).getBytes(GBK);
            out.writeInt(bytes.length);
            out.writeBytes(bytes);
        }
    }

    /** 0x9402 报警预警 / 0x9403 实时交换报警信息。 */
    public record WarnTips(int source, int warnType, Instant time, String content) implements VehicleMsg.Data {
        public static WarnTips decode(ByteBuf b) {
            int src = b.readUnsignedByte();
            int type = b.readUnsignedShort();
            Instant t = Instant.ofEpochSecond(b.readLong());
            int len = (int) b.readUnsignedInt();
            return new WarnTips(src, type, t, ByteBufUtils.readString(b, Math.min(len, b.readableBytes()), GBK));
        }

        @Override
        public void encode(ByteBuf out) {
            out.writeByte(source);
            out.writeShort(warnType);
            out.writeLong(time.getEpochSecond());
            byte[] bytes = nz(content).getBytes(GBK);
            out.writeInt(bytes.length);
            out.writeBytes(bytes);
        }
    }

    /** 0x1403 主动上报报警处理结果。 */
    public record WarnTodoResult(long infoId, int result) implements VehicleMsg.Data {
        public static WarnTodoResult decode(ByteBuf b) {
            return new WarnTodoResult(b.readUnsignedInt(), b.readUnsignedByte());
        }

        @Override
        public void encode(ByteBuf out) {
            out.writeInt((int) infoId);
            out.writeByte(result);
        }
    }

    /** 0x9501 车辆单向监听请求。 */
    public record MonitorReq(String tel) implements VehicleMsg.Data {
        public static MonitorReq decode(ByteBuf b) {
            return new MonitorReq(ByteBufUtils.readString(b, 20, GBK));
        }

        @Override
        public void encode(ByteBuf out) {
            ByteBufUtils.writeString(out, nz(tel), 20, GBK);
        }
    }

    /** 0x9503 下发车辆报文请求。 */
    public record TextReq(long msgId, int priority, String content) implements VehicleMsg.Data {
        public static TextReq decode(ByteBuf b) {
            long id = b.readUnsignedInt();
            int priority = b.readUnsignedByte();
            int len = (int) b.readUnsignedInt();
            return new TextReq(id, priority, ByteBufUtils.readString(b, Math.min(len, b.readableBytes()), GBK));
        }

        @Override
        public void encode(ByteBuf out) {
            out.writeInt((int) msgId);
            out.writeByte(priority);
            byte[] bytes = nz(content).getBytes(GBK);
            out.writeInt(bytes.length);
            out.writeBytes(bytes);
        }
    }

    /** 0x1503 下发车辆报文应答。 */
    public record TextAck(long msgId, int result) implements VehicleMsg.Data {
        public static TextAck decode(ByteBuf b) {
            return new TextAck(b.readUnsignedInt(), b.readUnsignedByte());
        }

        @Override
        public void encode(ByteBuf out) {
            out.writeInt((int) msgId);
            out.writeByte(result);
        }
    }

    /** 0x1504 上报车辆行驶记录应答。 */
    public record TravelAck(int command, byte[] data) implements VehicleMsg.Data {
        public TravelAck {
            data = data == null ? new byte[0] : data.clone();
        }

        public static TravelAck decode(ByteBuf b) {
            int cmd = b.readUnsignedByte();
            int len = (int) b.readUnsignedInt();
            return new TravelAck(cmd, ByteBufUtil.getBytes(b.readSlice(Math.min(len, b.readableBytes()))));
        }

        @Override
        public void encode(ByteBuf out) {
            out.writeByte(command);
            out.writeInt(data.length);
            out.writeBytes(data);
        }
    }

    /**
     * 0x9505 车辆应急接入监管平台请求。
     * <pre>
     * 监管平台鉴权码 [10] | 拨号点名称 [20] | 拨号用户名 [49] | 拨号密码 [22] | 服务器 IP [32] | TCP 端口 UINT16
     * | UDP 端口 UINT16 | 结束时间 UTC
     * </pre>
     * 待核对原文。
     */
    public record Emergency(String authCode, String apn, String username, String password, String serverIp, int tcpPort,
                            int udpPort, Instant endTime) implements VehicleMsg.Data {
        public static Emergency decode(ByteBuf b) {
            return new Emergency(ByteBufUtils.readString(b, 10, GBK), ByteBufUtils.readString(b, 20, GBK),
                    ByteBufUtils.readString(b, 49, GBK), ByteBufUtils.readString(b, 22, GBK),
                    ByteBufUtils.readString(b, 32, GBK), b.readUnsignedShort(), b.readUnsignedShort(),
                    Instant.ofEpochSecond(b.readLong()));
        }

        @Override
        public void encode(ByteBuf out) {
            ByteBufUtils.writeString(out, nz(authCode), 10, GBK);
            ByteBufUtils.writeString(out, nz(apn), 20, GBK);
            ByteBufUtils.writeString(out, nz(username), 49, GBK);
            ByteBufUtils.writeString(out, nz(password), 22, GBK);
            ByteBufUtils.writeString(out, nz(serverIp), 32, GBK);
            out.writeShort(tcpPort);
            out.writeShort(udpPort);
            out.writeLong(endTime.getEpochSecond());
        }
    }

    // ======================= 解码入口 =======================

    /**
     * 协议库把不认识的子业务数据体留成 byte[]：这里按子业务类型补解析。认识的返回解析结果，否则原样返回。
     */
    public static Object decodeSub(int subType, Object data) {
        if (!(data instanceof byte[] bytes)) {
            return data;
        }
        Function<ByteBuf, Object> decoder = switch (subType) {
            case EXG_RETURN_STARTUP, EXG_RETURN_END, EXG_APPLY_MONITOR_STARTUP_ACK, EXG_APPLY_MONITOR_END_ACK,
                 EXG_APPLY_HISTORY_ACK, CTRL_MONITOR_ACK, CTRL_EMERGENCY_ACK -> Code::decode;
            case EXG_APPLY_MONITOR_STARTUP, EXG_APPLY_HISTORY -> TimeRange::decode;
            case EXG_REPORT_DRIVER_INFO_ACK -> DriverInfo::decode;
            case EXG_TAKE_WAYBILL_ACK -> LengthText::decode;
            case EXG_CAR_LOCATION -> ExgMsg.GnssData::decode;
            case EXG_HISTORY_ARCOSSAREA -> VehicleBodies.HistoryLocations::decode;
            case EXG_CAR_INFO -> VehicleBodies.StaticInfo::decode;
            case WARN_ADPT_TODO_INFO -> WarnTodoResult::decode;
            case WARN_INFORM_TIPS, WARN_EXG_INFORM -> WarnTips::decode;
            case CTRL_MONITOR_REQ -> MonitorReq::decode;
            case CTRL_TEXT_REQ -> TextReq::decode;
            case CTRL_TEXT_ACK -> TextAck::decode;
            case CTRL_TRAVEL_REQ -> Code::decode;
            case CTRL_TRAVEL_ACK -> TravelAck::decode;
            case CTRL_EMERGENCY_REQ -> Emergency::decode;
            default -> null;
        };
        if (bytes.length == 0) {
            return null;
        }
        if (decoder == null) {
            return bytes;
        }
        try {
            return decoder.apply(Unpooled.wrappedBuffer(bytes));
        } catch (RuntimeException e) {
            // 字段和对方实现对不上：保留原始字节，交给上层记录
            return bytes;
        }
    }

    /** 0x9200 的数据体协议库不解析（原始字节），按车辆信封解出来，子业务再补解析。 */
    public static VehicleMsg decodeVehicle(byte[] body) {
        VehicleMsg m = VehicleMsg.decode(Unpooled.wrappedBuffer(body));
        return new VehicleMsg(m.getPlate(), m.getPlateColor(), m.getSubType(), decodeSub(m.getSubType(), m.getData()));
    }

    /** 车辆信封里的子业务数据体补解析（0x9400 / 0x9500 下协议库不认识的子业务）。 */
    public static VehicleMsg complete(VehicleMsg m) {
        Object data = m.getData();
        Object decoded = decodeSub(m.getSubType(), data);
        return decoded == data ? m : new VehicleMsg(m.getPlate(), m.getPlateColor(), m.getSubType(), decoded);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
