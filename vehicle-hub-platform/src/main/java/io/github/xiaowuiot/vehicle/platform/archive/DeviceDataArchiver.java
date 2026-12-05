package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.model.DriverIdentity;
import io.github.xiaowuiot.vehicle.core.model.Position;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.platform.driver.Driver;
import io.github.xiaowuiot.vehicle.platform.driver.DriverRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 把终端上来的多媒体、报警附件、主动安全报警、新能源数据、插拔卡记录存表。
 * 批量订阅，一批一个事务；文件本身由接入模块存进 FileStore，这里只存索引。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class DeviceDataArchiver implements SmartLifecycle {

    private static final int MAX_JSON = 60_000;

    private final EventBus bus;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final MediaFileRepository media;
    private final AttachmentFileRepository attachments;
    private final SafetyAlarmRecordRepository safetyAlarms;
    private final EnergyRecordRepository energy;
    private final DriverEventRepository driverEvents;
    private final DriverRepository drivers;
    private volatile EventBus.Subscription subscription;

    public DeviceDataArchiver(EventBus bus, TransactionTemplate tx, JsonMapper json, MediaFileRepository media,
                              AttachmentFileRepository attachments, SafetyAlarmRecordRepository safetyAlarms,
                              EnergyRecordRepository energy, DriverEventRepository driverEvents,
                              DriverRepository drivers) {
        this.bus = bus;
        this.tx = tx;
        this.json = json;
        this.media = media;
        this.attachments = attachments;
        this.safetyAlarms = safetyAlarms;
        this.energy = energy;
        this.driverEvents = driverEvents;
        this.drivers = drivers;
    }

    void onBatch(List<HubEvent> events) {
        List<MediaFile> mediaRows = new ArrayList<>();
        List<AttachmentFile> attachmentRows = new ArrayList<>();
        List<SafetyAlarmRecord> alarmRows = new ArrayList<>();
        List<EnergyRecord> energyRows = new ArrayList<>();
        List<DriverEvent> driverRows = new ArrayList<>();
        for (HubEvent e : events) {
            switch (e) {
                case HubEvent.MediaReceived m -> mediaRows.add(media(m));
                case HubEvent.AttachmentReceived a -> attachmentRows.add(attachment(a));
                case HubEvent.SafetyAlarmReported s -> alarmRows.add(safetyAlarm(s));
                case HubEvent.EnergyReported en -> energyRows.add(energy(en));
                case HubEvent.DriverReported d -> driverRows.add(driver(d));
                default -> {
                }
            }
        }
        tx.executeWithoutResult(status -> {
            saveAll(mediaRows, media::saveAll);
            saveAll(attachmentRows, attachments::saveAll);
            saveAll(alarmRows, safetyAlarms::saveAll);
            saveAll(energyRows, energy::saveAll);
            if (!driverRows.isEmpty()) {
                // 插拔卡不频繁，逐条按资格证号对到档案
                driverRows.forEach(r -> {
                    if (r.getCertificateNo() != null) {
                        drivers.findByCertificateNo(r.getCertificateNo()).map(Driver::getId).ifPresent(r::setDriverId);
                    }
                });
                driverEvents.saveAll(driverRows);
            }
        });
    }

    private static <T> void saveAll(List<T> rows, Consumer<List<T>> saver) {
        if (!rows.isEmpty()) {
            saver.accept(rows);
        }
    }

    private static MediaFile media(HubEvent.MediaReceived m) {
        MediaFile f = new MediaFile();
        fill(m.device(), f::setTerminalId, f::setVehicleId, f::setOrgId);
        f.setMediaId(m.mediaId());
        f.setMediaType(m.mediaType());
        f.setFormat(m.format());
        f.setEventCode(m.eventCode());
        f.setChannel(m.channel());
        f.setFileKey(m.fileKey());
        Position p = m.position();
        if (p != null) {
            f.setLng(p.lng());
            f.setLat(p.lat());
        }
        f.setOccurredAt(m.occurredAt());
        return f;
    }

    private static AttachmentFile attachment(HubEvent.AttachmentReceived a) {
        AttachmentFile f = new AttachmentFile();
        fill(a.device(), f::setTerminalId, f::setVehicleId, f::setOrgId);
        f.setAlarmKey(a.alarmKey());
        f.setAlarmNo(a.alarmNo());
        f.setFileName(a.fileName());
        f.setFileKey(a.fileKey());
        f.setSize(a.size());
        f.setOccurredAt(a.occurredAt());
        return f;
    }

    private SafetyAlarmRecord safetyAlarm(HubEvent.SafetyAlarmReported s) {
        SafetyAlarm a = s.alarm();
        SafetyAlarmRecord r = new SafetyAlarmRecord();
        fill(s.device(), r::setTerminalId, r::setVehicleId, r::setOrgId);
        r.setCategory(a.category());
        r.setTypeCode(a.typeCode());
        r.setTypeName(a.typeName());
        r.setLevel(a.level());
        r.setStatus(a.status());
        r.setAlarmId(a.alarmId());
        r.setAlarmKey(a.alarmKey());
        r.setAttachmentCount(a.attachmentCount());
        r.setDialect(a.dialect());
        Position p = s.position();
        if (p != null) {
            r.setLng(p.lng());
            r.setLat(p.lat());
            r.setSpeed(p.speed());
        }
        r.setDetails(toJson(a.details()));
        r.setOccurredAt(a.occurredAt() != null ? a.occurredAt() : s.occurredAt());
        return r;
    }

    private EnergyRecord energy(HubEvent.EnergyReported e) {
        EnergyRecord r = new EnergyRecord();
        fill(e.device(), r::setTerminalId, r::setVehicleId, r::setOrgId);
        r.setProtocol(e.protocol());
        r.setVin(e.vin());
        r.setCommand(e.command());
        r.setData(toJson(e.data()));
        r.setCollectedAt(e.collectedAt());
        r.setOccurredAt(e.occurredAt());
        return r;
    }

    private static DriverEvent driver(HubEvent.DriverReported d) {
        DriverIdentity id = d.driver();
        DriverEvent r = new DriverEvent();
        fill(d.device(), r::setTerminalId, r::setVehicleId, r::setOrgId);
        r.setCardState(id.state());
        r.setReadResult(id.readResult());
        r.setDriverName(id.name());
        r.setCertificateNo(id.certificateNo() == null || id.certificateNo().isBlank() ? null : id.certificateNo().trim());
        r.setIssuer(id.issuer());
        r.setValidUntil(id.validUntil());
        r.setIdCardNo(id.idCardNo());
        r.setEventTime(id.time());
        r.setOccurredAt(d.occurredAt());
        return r;
    }

    private static void fill(DeviceRef d, Consumer<String> terminal, Consumer<Long> vehicle, Consumer<Long> org) {
        terminal.accept(d.terminalId());
        vehicle.accept(d.vehicleId());
        org.accept(d.orgId());
    }

    private String toJson(Map<String, Object> data) {
        if (data == null || data.isEmpty()) {
            return null;
        }
        try {
            String s = json.writeValueAsString(data);
            return s.length() > MAX_JSON ? null : s;
        } catch (JacksonException e) {
            log.debug("数据序列化失败：{}", e.getOriginalMessage());
            return null;
        }
    }

    @Override
    public void start() {
        subscription = bus.subscribeBatch(new EventBus.Spec("platform-archive",
                EnumSet.of(EventType.MEDIA, EventType.ATTACHMENT, EventType.SAFETY_ALARM, EventType.ENERGY,
                        EventType.DRIVER), 50_000, EventBus.Overflow.DROP_NEWEST, 1, 200), this::onBatch);
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close(Duration.ofSeconds(10));
        }
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }

    @Override
    public int getPhase() {
        return 0;
    }
}
