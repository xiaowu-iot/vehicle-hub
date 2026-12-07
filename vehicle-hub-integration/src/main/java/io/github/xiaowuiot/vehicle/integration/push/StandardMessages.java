package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.AlarmClosed;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.AlarmHandled;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.AlarmRaised;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.GbDeviceReported;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.AttachmentReceived;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.CommandReplied;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceConnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DeviceDisconnected;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.DriverReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.EnergyReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.LocationReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.MediaReceived;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.PassThroughReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.RawFrameReceived;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.RecorderReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.SafetyAlarmReported;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.Position;

import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 标准推送报文：
 * <pre>
 * {
 *   "id": "消息 ID（字符串，重发时不变，接收方据此幂等）",
 *   "type": "事件类型编码，如 location、alarm.raised",
 *   "occurredAt": "2026-12-04T08:30:05.123Z",
 *   "device": {"terminalId", "vehicleId", "plateNo", "plateColor", "vin", "orgId"},
 *   "data": { 每种事件不同，见下 }
 * }
 * </pre>
 * 约定：时间一律 ISO-8601 UTC；64 位 ID（vehicleId、orgId、alarmId）输出成字符串，避免 JavaScript 丢精度；
 * 坐标 WGS84；值为空的字段不输出。每种事件 data 的字段见各 {@code xxx()} 方法和 {@code docs/push.md}。
 */
public final class StandardMessages {

    private StandardMessages() {
    }

    /** 渲染标准报文（不含 id）。过滤条件在它上面求值，每个订阅再按模板加上自己的 id。 */
    public static Map<String, Object> render(HubEvent event) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", event.type().code());
        root.put("occurredAt", time(event.occurredAt()));
        root.put("device", device(event.device()));
        root.put("data", data(event));
        return root;
    }

    /** 加上消息 ID，id 放在第一个字段。 */
    public static Map<String, Object> withId(Map<String, Object> standard, long id) {
        Map<String, Object> m = new LinkedHashMap<>(standard.size() + 1);
        m.put("id", String.valueOf(id));
        m.putAll(standard);
        return m;
    }

    public static Map<String, Object> device(DeviceRef d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("terminalId", d.terminalId());
        putId(m, "vehicleId", d.vehicleId());
        putIfPresent(m, "plateNo", d.plateNo());
        putIfPresent(m, "plateColor", d.plateColor());
        putIfPresent(m, "vin", d.vin());
        putId(m, "orgId", d.orgId());
        return m;
    }

    static Map<String, Object> data(HubEvent event) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (event) {
            // {protocol, protocolVersion, remoteAddress, nodeId, connectedAt}
            case DeviceConnected e -> {
                putIfPresent(m, "protocol", e.session() == null ? null : e.session().protocol());
                if (e.session() != null) {
                    putIfPresent(m, "protocolVersion", e.session().protocolVersion());
                    putIfPresent(m, "remoteAddress", e.session().remoteAddress());
                    putIfPresent(m, "nodeId", e.session().nodeId());
                    putIfPresent(m, "connectedAt", time(e.session().connectedAt()));
                }
            }
            // {protocol, reason}
            case DeviceDisconnected e -> {
                putIfPresent(m, "protocol", e.protocol());
                putIfPresent(m, "reason", e.reason());
            }
            // 位置字段平铺在 data 下 + {replay}
            case LocationReported e -> {
                m.putAll(position(e.position()));
                m.put("replay", e.replay());
            }
            // {category, typeCode, typeName, level, status, alarmId, alarmKey, attachmentCount, dialect, alarmTime, details, position}
            case SafetyAlarmReported e -> {
                var a = e.alarm();
                m.put("category", a.category());
                m.put("typeCode", a.typeCode());
                putIfPresent(m, "typeName", a.typeName());
                m.put("level", a.level());
                m.put("status", a.status());
                m.put("alarmId", a.alarmId());
                putIfPresent(m, "alarmKey", a.alarmKey());
                m.put("attachmentCount", a.attachmentCount());
                putIfPresent(m, "dialect", a.dialect());
                putIfPresent(m, "alarmTime", time(a.occurredAt()));
                if (!a.details().isEmpty()) {
                    m.put("details", a.details());
                }
                putIfPresent(m, "position", e.position() == null ? null : position(e.position()));
            }
            // {alarmKey, alarmNo, fileName, fileKey, size}
            case AttachmentReceived e -> {
                putIfPresent(m, "alarmKey", e.alarmKey());
                putIfPresent(m, "alarmNo", e.alarmNo());
                putIfPresent(m, "fileName", e.fileName());
                putIfPresent(m, "fileKey", e.fileKey());
                m.put("size", e.size());
            }
            // {mediaId, mediaType, format, eventCode, channel, fileKey, position}
            case MediaReceived e -> {
                m.put("mediaId", e.mediaId());
                m.put("mediaType", e.mediaType());
                m.put("format", e.format());
                m.put("eventCode", e.eventCode());
                m.put("channel", e.channel());
                putIfPresent(m, "fileKey", e.fileKey());
                putIfPresent(m, "position", e.position() == null ? null : position(e.position()));
            }
            // {passThroughType, values, payloadHex}
            case PassThroughReported e -> {
                m.put("passThroughType", e.passThroughType());
                if (!e.values().isEmpty()) {
                    m.put("values", e.values());
                }
                putIfPresent(m, "payloadHex", e.payloadHex());
            }
            // {state, time, readResult, name, certificateNo, issuer, validUntil, idCardNo}
            case DriverReported e -> {
                var d = e.driver();
                m.put("state", d.state());
                putIfPresent(m, "time", time(d.time()));
                m.put("readResult", d.readResult());
                putIfPresent(m, "name", d.name());
                putIfPresent(m, "certificateNo", d.certificateNo());
                putIfPresent(m, "issuer", d.issuer());
                putIfPresent(m, "validUntil", d.validUntil());
                putIfPresent(m, "idCardNo", d.idCardNo());
            }
            // {command, data}
            case RecorderReported e -> {
                m.put("command", e.command());
                m.put("data", e.data());
            }
            // {protocol, vin, command, collectedAt, data}
            case EnergyReported e -> {
                putIfPresent(m, "protocol", e.protocol());
                putIfPresent(m, "vin", e.vin());
                m.put("command", e.command());
                putIfPresent(m, "collectedAt", time(e.collectedAt()));
                m.put("data", e.data());
            }
            // {requestMessageId, replyMessageId, status, success, body, repliedAt}
            case CommandReplied e -> {
                var r = e.reply();
                m.put("requestMessageId", r.requestMessageId());
                m.put("replyMessageId", r.replyMessageId());
                m.put("status", r.status());
                m.put("success", r.success());
                putIfPresent(m, "body", r.body());
                putIfPresent(m, "repliedAt", time(r.repliedAt()));
            }
            // 国标设备上报：{report: registered / catalog / deviceInfo / inviteEnded, 各自的字段}
            case GbDeviceReported e -> m.putAll(gb(e.report()));
            // {protocol, messageId, frameHex}
            case RawFrameReceived e -> {
                m.put("protocol", e.protocol());
                m.put("messageId", e.messageId());
                m.put("frameHex", HexFormat.of().withUpperCase().formatHex(e.frame()));
            }
            // 报警：{alarmId, source, alarmType, typeName, level, startedAt, endedAt, detail, position}
            case AlarmRaised e -> m.putAll(alarm(e.alarm()));
            case AlarmClosed e -> m.putAll(alarm(e.alarm()));
            // 报警处理：报警字段 + {result, remark, operator}
            case AlarmHandled e -> {
                m.putAll(alarm(e.alarm()));
                putIfPresent(m, "result", e.result());
                putIfPresent(m, "remark", e.remark());
                putIfPresent(m, "operator", e.operator());
            }
        }
        return m;
    }

    static Map<String, Object> gb(GbReport report) {
        Map<String, Object> m = new LinkedHashMap<>();
        switch (report) {
            case GbReport.Registered r -> {
                m.put("report", "registered");
                m.put("first", r.first());
                putIfPresent(m, "remoteAddress", r.remoteAddress());
                putIfPresent(m, "transport", r.transport());
                putIfPresent(m, "version", r.version());
                putIfPresent(m, "userAgent", r.userAgent());
                m.put("expires", r.expires());
            }
            case GbReport.CatalogReceived c -> {
                m.put("report", "catalog");
                m.put("sumNum", c.sumNum());
                m.put("channels", c.channels().stream().map(ch -> {
                    Map<String, Object> x = new LinkedHashMap<>();
                    x.put("channelId", ch.channelId());
                    putIfPresent(x, "name", ch.name());
                    putIfPresent(x, "manufacturer", ch.manufacturer());
                    putIfPresent(x, "model", ch.model());
                    x.put("online", ch.online());
                    putIfPresent(x, "ptzType", ch.ptzType());
                    putIfPresent(x, "longitude", ch.longitude());
                    putIfPresent(x, "latitude", ch.latitude());
                    return x;
                }).toList());
            }
            case GbReport.DeviceInfoReceived i -> {
                m.put("report", "deviceInfo");
                putIfPresent(m, "name", i.name());
                putIfPresent(m, "manufacturer", i.manufacturer());
                putIfPresent(m, "model", i.model());
                putIfPresent(m, "firmware", i.firmware());
                putIfPresent(m, "channels", i.channels());
            }
            case GbReport.InviteEnded e -> {
                m.put("report", "inviteEnded");
                putIfPresent(m, "channelId", e.channelId());
            }
        }
        return m;
    }

    /**
     * 位置：{lng, lat, altitude, speed, direction, gpsTime, located, accOn, alarmFlags, statusFlags,
     * mileage, fuel, recorderSpeed, signal, satellites, extras}
     */
    public static Map<String, Object> position(Position p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lng", p.lng());
        m.put("lat", p.lat());
        m.put("altitude", p.altitude());
        m.put("speed", p.speed());
        m.put("direction", p.direction());
        putIfPresent(m, "gpsTime", time(p.gpsTime()));
        m.put("located", p.located());
        m.put("accOn", p.accOn());
        m.put("alarmFlags", p.alarmFlags());
        m.put("statusFlags", p.statusFlags());
        putIfPresent(m, "mileage", p.mileage());
        putIfPresent(m, "fuel", p.fuel());
        putIfPresent(m, "recorderSpeed", p.recorderSpeed());
        putIfPresent(m, "signal", p.signal());
        putIfPresent(m, "satellites", p.satellites());
        if (!p.extras().isEmpty()) {
            m.put("extras", p.extras());
        }
        return m;
    }

    static Map<String, Object> alarm(AlarmInfo a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("alarmId", String.valueOf(a.alarmId()));
        putIfPresent(m, "source", a.source());
        putIfPresent(m, "alarmType", a.type());
        putIfPresent(m, "typeName", a.typeName());
        m.put("level", a.level());
        putIfPresent(m, "startedAt", time(a.startedAt()));
        putIfPresent(m, "endedAt", time(a.endedAt()));
        putIfPresent(m, "detail", a.detail());
        putIfPresent(m, "position", a.position() == null ? null : position(a.position()));
        return m;
    }

    private static String time(Instant t) {
        return t == null ? null : t.toString();
    }

    private static void putId(Map<String, Object> m, String key, Long id) {
        if (id != null) {
            m.put(key, String.valueOf(id));
        }
    }

    private static void putIfPresent(Map<String, Object> m, String key, Object value) {
        if (value != null) {
            m.put(key, value instanceof Enum<?> e ? e.name() : value);
        }
    }
}
