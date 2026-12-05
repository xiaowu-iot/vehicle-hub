package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Bodies;
import io.github.xiaowuiot.protocol.jt808.Jt808Message;
import io.github.xiaowuiot.protocol.jt808.body.DriverInfo;
import io.github.xiaowuiot.protocol.jt808.body.GeneralResponse;
import io.github.xiaowuiot.protocol.jt808.body.InfoBodies;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.protocol.jt808.body.LocationQueryResponse;
import io.github.xiaowuiot.protocol.jt808.body.Multimedia;
import io.github.xiaowuiot.protocol.jt808.body.Recorder;
import io.github.xiaowuiot.protocol.jt808.body.TerminalAttributes;
import io.github.xiaowuiot.protocol.jt808.body.TerminalParams;
import io.github.xiaowuiot.vehicle.access.jt808.LocationTranslator;
import io.github.xiaowuiot.vehicle.access.jt808.RecorderData;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.CommandReply.Status;
import io.github.xiaowuiot.vehicle.core.command.ParameterValue;
import io.github.xiaowuiot.vehicle.core.model.Position;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 终端应答 → 与协议无关的 {@link CommandReply}。
 * <ul>
 *   <li>通用应答 0x0001：按结果码，没有内容；</li>
 *   <li>0x0201 位置查询应答、0x0500 车辆控制应答：{@code Position}；</li>
 *   <li>0x0104 参数：{@code Map<Long, Object>}（参数 ID → 数字、字符串或 {@link ParameterValue}：1078 音视频参数解成结构，
 *       其余字节数组为 {@link ParameterValue.Bytes}），可以原样放回 {@code SetParameters} 写回终端；</li>
 *   <li>0x0107 属性、0x1003 音视频属性：{@code Map<String, Object>}；</li>
 *   <li>0x1205 资源列表：{@code List<Map<String, Object>>}，时间与 {@code QueryRecordings} 的入参同格式 yyMMddHHmmss；</li>
 *   <li>0x0805 拍照应答：结果码 + 多媒体 ID 列表。</li>
 * </ul>
 */
@Slf4j
public class Jt808ReplyTranslator {

    private static final DateTimeFormatter TERMINAL_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss");

    private final LocationTranslator locations;

    public Jt808ReplyTranslator(LocationTranslator locations) {
        this.locations = locations;
    }

    public CommandReply translate(String terminalId, int requestMessageId, Jt808Message reply, Instant repliedAt) {
        Object body = reply.getBody();
        int replyId = reply.getMsgId();
        return switch (body) {
            case GeneralResponse g -> new CommandReply(terminalId, requestMessageId, replyId,
                    Status.of808(g.getResult()), null, repliedAt);
            // 应答里的位置可能缺失（消息体被截断、厂家只回流水号）：终端确实应答了，按成功、无内容处理，
            // 不能因为空指针让调用方拿到「内部错误」
            case LocationQueryResponse l -> success(terminalId, requestMessageId, replyId,
                    position(l.getLocation(), repliedAt), repliedAt);
            case InfoBodies.VehicleControlResponse v -> success(terminalId, requestMessageId, replyId,
                    position(v.location, repliedAt), repliedAt);
            case TerminalParams p -> success(terminalId, requestMessageId, replyId, parameters(p), repliedAt);
            case TerminalAttributes a -> success(terminalId, requestMessageId, replyId, attributes(a), repliedAt);
            case Jt1078Bodies.AvAttributes a -> success(terminalId, requestMessageId, replyId, avAttributes(a), repliedAt);
            case Jt1078Bodies.ResourceList r -> success(terminalId, requestMessageId, replyId,
                    r.getItems().stream().map(Jt808ReplyTranslator::resource).toList(), repliedAt);
            case Multimedia.CameraResponse c -> new CommandReply(terminalId, requestMessageId, replyId,
                    cameraStatus(c.getResult()), Map.of("mediaIds", List.copyOf(c.getMediaIds())), repliedAt);
            case Recorder.Upload r -> success(terminalId, requestMessageId, replyId, RecorderData.parse(r.block), repliedAt);
            case DriverInfo d -> success(terminalId, requestMessageId, replyId, Values.immutableMap(driver(d)), repliedAt);
            case null -> success(terminalId, requestMessageId, replyId, null, repliedAt);
            default -> success(terminalId, requestMessageId, replyId, Values.immutable(body), repliedAt);
        };
    }

    private Position position(Location location, Instant repliedAt) {
        return location == null ? null : locations.toPosition(location, repliedAt);
    }

    private static CommandReply success(String terminalId, int request, int reply, Object body, Instant at) {
        return new CommandReply(terminalId, request, reply, Status.SUCCESS, body, at);
    }

    /** 0x0805 结果：0 成功 1 失败 2 通道不支持。 */
    private static Status cameraStatus(int result) {
        return switch (result) {
            case Multimedia.CameraResponse.SUCCESS -> Status.SUCCESS;
            case Multimedia.CameraResponse.CHANNEL_UNSUPPORTED -> Status.UNSUPPORTED;
            default -> Status.FAILURE;
        };
    }

    private static Map<Long, Object> parameters(TerminalParams p) {
        Map<Long, Object> map = new TreeMap<>();
        p.getParams().forEach((id, value) -> {
            Object v = parameter(id, value);
            if (v != null) {
                map.put(id, v);
            }
        });
        return Collections.unmodifiableMap(map);
    }

    /** 1078 的结构化参数解成结构；厂家填得不规范、解不了时退回原始字节，不影响其他参数。 */
    static Object parameter(long id, Object value) {
        if (value != null && ParameterValue.Structured.typeOf(id).isPresent()) {
            try {
                return Jt1078ParameterCodec.decode(id, value);
            } catch (IllegalArgumentException e) {
                log.debug("参数 0x{} 不符合标准结构，按原始字节返回：{}", Long.toHexString(id), e.getMessage());
            }
        }
        return value instanceof byte[] bytes ? ParameterValue.Bytes.of(bytes) : Values.immutable(value);
    }

    private static Map<String, Object> avAttributes(Jt1078Bodies.AvAttributes a) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("audioCodec", a.audioCodec);
        map.put("audioChannels", a.audioChannels);
        map.put("sampleRate", a.sampleRate);
        map.put("sampleBits", a.sampleBits);
        map.put("audioFrameLength", a.audioFrameLength);
        map.put("audioOutput", a.audioOutput);
        map.put("videoCodec", a.videoCodec);
        map.put("maxAudioChannels", a.maxAudioChannels);
        map.put("maxVideoChannels", a.maxVideoChannels);
        return Collections.unmodifiableMap(map);
    }

    private static Map<String, Object> attributes(TerminalAttributes a) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("terminalType", a.getTerminalType());
        map.put("makerId", a.getMakerId());
        map.put("model", a.getModel());
        map.put("terminalId", a.getTerminalId());
        map.put("iccid", a.getIccid());
        map.put("hardwareVersion", a.getHardwareVersion());
        map.put("firmwareVersion", a.getFirmwareVersion());
        map.put("gnssAttributes", a.getGnssAttr());
        map.put("commAttributes", a.getCommAttr());
        return Values.immutableMap(map);
    }

    private static Map<String, Object> resource(Jt1078Bodies.Resource r) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("channel", r.getChannel());
        map.put("startTime", format(r.getStart()));
        map.put("endTime", format(r.getEnd()));
        map.put("alarmFlags", r.getAlarm());
        map.put("mediaType", r.getAvType());
        map.put("streamType", r.getStreamType());
        map.put("storageType", r.getStorageType());
        map.put("size", r.getSize());
        return Values.immutableMap(map);
    }

    private static Map<String, Object> driver(DriverInfo d) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("state", d.getStatus());
        map.put("time", d.getTime());
        map.put("readResult", d.getReadResult());
        map.put("name", d.getName());
        map.put("certificateNo", d.getCertNo());
        map.put("issuer", d.getAuthority());
        map.put("validUntil", d.getValidUntil());
        map.put("idCardNo", d.getIdCard());
        return map;
    }

    private static String format(LocalDateTime t) {
        return t == null ? "000000000000" : t.format(TERMINAL_TIME);
    }
}
