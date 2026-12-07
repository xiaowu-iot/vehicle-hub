package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.DeviceSession;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import io.github.xiaowuiot.vehicle.core.model.AlarmInfo;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;

import java.time.Instant;
import java.util.Map;

/**
 * 每种事件一条样例，给订阅「预览」和接收方联调用。数据是虚构的。
 */
public final class SampleEvents {

    public static final DeviceRef DEVICE = new DeviceRef("13800138000", 1_000_001L, 2_000_001L, "粤B12345", 2,
            "LSVAM4187C2184847", 3_000_001L);

    private SampleEvents() {
    }

    public static HubEvent of(EventType type, Instant now) {
        Position position = Position.builder().lng(114.057865).lat(22.543096).altitude(30).speed(62.5).direction(90)
                .gpsTime(now.minusSeconds(1)).alarmFlags(0).statusFlags(0b11).mileage(12_345.6).fuel(80.5)
                .signal(25).satellites(12).extras(Map.of()).build();
        AlarmInfo alarm = new AlarmInfo(4_000_001L, DEVICE, AlarmInfo.Source.PLATFORM, "PLATFORM_OVERSPEED", Messages.get("sample.alarm.typeName"), 3,
                position, now.minusSeconds(30), null, Messages.get("sample.alarm.detail"));
        return switch (type) {
            case DEVICE_ONLINE -> new HubEvent.DeviceConnected(DEVICE, new DeviceSession(DEVICE.terminalId(),
                    Protocol.JT808, "2019", "node-0", "10.0.0.8:52100", now, now), now);
            case DEVICE_OFFLINE -> new HubEvent.DeviceDisconnected(DEVICE, Protocol.JT808, Messages.get("sample.offlineReason"), now);
            case LOCATION -> new HubEvent.LocationReported(DEVICE, position, false, now);
            case SAFETY_ALARM -> new HubEvent.SafetyAlarmReported(DEVICE, new SafetyAlarm(SafetyAlarm.Category.ADAS, 0x01,
                    Messages.get("sample.safety.name"), 2, 1, 15, "3133383030313338303030000000000000000000", 2, "SU", now,
                    Map.of("frontSpeed", 40, "frontDistance", 12)), position, now);
            case ATTACHMENT -> new HubEvent.AttachmentReceived(DEVICE, "3133383030313338303030000000000000000000",
                    "A20261204000001", "00_64_6401_0_alarm.jpg", "attachment/20261204/sample.jpg", 52_133, now);
            case MEDIA -> new HubEvent.MediaReceived(DEVICE, 101, 0, 0, 0, 1, "media/20261204/sample.jpg", position, now);
            case PASS_THROUGH -> new HubEvent.PassThroughReported(DEVICE, 0xF1, Map.of("temperature", 4.5),
                    "F10045", now);
            case DRIVER -> new HubEvent.DriverReported(DEVICE, new DriverIdentity(1, now, 0, Messages.get("sample.driver.name"),
                    "440300000000000001", Messages.get("sample.driver.issuer"), "20301231", null), now);
            case RECORDER -> new HubEvent.RecorderReported(DEVICE, 0x02, Map.of("mileage", 12_345.6), now);
            case ENERGY -> new HubEvent.EnergyReported(DEVICE, Protocol.GB32960, DEVICE.vin(), 0x02,
                    Map.of("vehicle", Map.of("soc", 76, "speed", 62.5)), now.minusSeconds(1), now);
            case GB28181 -> new HubEvent.GbDeviceReported(new DeviceRef("34020000001320000001", null,
                    DEVICE.vehicleId(), DEVICE.plateNo(), DEVICE.plateColor(), DEVICE.vin(), DEVICE.orgId()),
                    new GbReport.DeviceInfoReceived("PTZ Camera", "Hikvision", "DS-2DE", "V5.7.0", 1), now);
            case COMMAND_REPLY -> new HubEvent.CommandReplied(DEVICE, new CommandReply(DEVICE.terminalId(), 0x8300,
                    0x0001, CommandReply.Status.SUCCESS, null, now), now);
            case RAW_FRAME -> new HubEvent.RawFrameReceived(DEVICE, Protocol.JT808, 0x0002,
                    new byte[]{0x7E, 0x00, 0x02, 0x00, 0x00, 0x7E}, now);
            case ALARM_RAISED -> new HubEvent.AlarmRaised(alarm, now);
            case ALARM_CLOSED -> new HubEvent.AlarmClosed(new AlarmInfo(alarm.alarmId(), DEVICE, alarm.source(),
                    alarm.type(), alarm.typeName(), alarm.level(), position, alarm.startedAt(), now, alarm.detail()), now);
            case ALARM_HANDLED -> new HubEvent.AlarmHandled(alarm, "RESOLVED", Messages.get("sample.handled.remark"), "admin", now);
        };
    }
}
