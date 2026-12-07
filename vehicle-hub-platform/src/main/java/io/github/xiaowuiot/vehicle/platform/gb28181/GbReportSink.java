package io.github.xiaowuiot.vehicle.platform.gb28181;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.gb28181.GbChannelInfo;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.device.DeviceStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 接入角色发来的国标上报 → 国标设备、通道表：
 * <ul>
 *   <li>注册：设备不在表里（自动接入放进来的）就建档，挂到自动建档的默认组织；记下传输方式、版本、地址；</li>
 *   <li>上下线：记最近上线、下线时间（在线状态本身看会话登记表）；</li>
 *   <li>目录：按（设备，通道编码）更新通道；收齐的目录里没有的通道删掉（绑了车的保留并标成不在线）；
 *       行政区划、业务分组、虚拟组织这些目录节点不是摄像机，不进通道表；</li>
 *   <li>设备信息：厂商、型号、固件，设备没起名字时用它报的名字。</li>
 * </ul>
 * 总线消费线程是虚拟线程，这里直接写库；按设备分区，同一设备的上报按顺序处理。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class GbReportSink implements SmartLifecycle {

    /** 目录节点的类型码（不是摄像机）：中心信令控制服务器、业务分组、虚拟组织 */
    private static final Set<String> DIRECTORY_TYPES = Set.of("200", "215", "216");

    private final EventBus bus;
    private final GbDeviceRepository devices;
    private final GbChannelRepository channels;
    private final GbDeviceService service;
    private final TransactionTemplate tx;
    private final PlatformProperties props;
    private volatile EventBus.Subscription subscription;

    public GbReportSink(EventBus bus, GbDeviceRepository devices, GbChannelRepository channels,
                        GbDeviceService service, TransactionTemplate tx, PlatformProperties props) {
        this.bus = bus;
        this.devices = devices;
        this.channels = channels;
        this.service = service;
        this.tx = tx;
        this.props = props;
    }

    void onEvent(HubEvent event) {
        switch (event) {
            case HubEvent.GbDeviceReported r -> onReport(r.device().terminalId(), r.report(), r.occurredAt());
            case HubEvent.DeviceConnected c when c.session().protocol() == Protocol.GB28181 ->
                    tx.executeWithoutResult(s -> devices.findByDeviceId(c.device().terminalId())
                            .ifPresent(d -> d.setLastOnlineAt(c.occurredAt())));
            case HubEvent.DeviceDisconnected d when d.protocol() == Protocol.GB28181 ->
                    tx.executeWithoutResult(s -> devices.findByDeviceId(d.device().terminalId())
                            .ifPresent(x -> x.setLastOfflineAt(d.occurredAt())));
            default -> {
                // 别的协议的上下线
            }
        }
    }

    private void onReport(String deviceId, GbReport report, Instant at) {
        switch (report) {
            case GbReport.Registered r -> registered(deviceId, r, at);
            case GbReport.CatalogReceived c -> catalog(deviceId, c);
            case GbReport.DeviceInfoReceived i -> tx.executeWithoutResult(s -> devices.findByDeviceId(deviceId)
                    .ifPresent(d -> {
                        d.setManufacturer(cut(i.manufacturer(), 64));
                        d.setModel(cut(i.model(), 64));
                        d.setFirmware(cut(i.firmware(), 64));
                        if (d.getName() == null && i.name() != null && !i.name().isBlank()) {
                            d.setName(cut(i.name(), 128));
                        }
                    }));
            case GbReport.InviteEnded e -> {
                // 点播结束由媒体处理
            }
        }
    }

    void registered(String deviceId, GbReport.Registered r, Instant at) {
        boolean created = Boolean.TRUE.equals(tx.execute(s -> {
            GbDevice d = devices.findByDeviceId(deviceId).orElse(null);
            boolean fresh = d == null;
            if (fresh) {
                d = new GbDevice();
                d.setDeviceId(deviceId);
                d.setStatus(DeviceStatus.ACTIVE);
                d.setOrgId(props.getRegistration().getDefaultOrgId());
            }
            d.setTransport(r.transport());
            d.setGbVersion(r.version());
            d.setRemoteAddress(cut(r.remoteAddress(), 64));
            d.setUserAgent(cut(r.userAgent(), 128));
            if (r.first() || d.getRegisteredAt() == null) {
                d.setRegisteredAt(at);
                d.setLastOnlineAt(at);
            }
            devices.save(d);
            return fresh;
        }));
        if (created) {
            log.info("国标设备 {} 自动登记（{}，{}）", deviceId, r.remoteAddress(), r.userAgent());
            service.changed(deviceId, List.of());
        }
    }

    void catalog(String deviceId, GbReport.CatalogReceived c) {
        List<GbChannelInfo> cameras = c.channels().stream().filter(GbReportSink::isCamera).toList();
        boolean complete = c.channels().size() >= c.sumNum();
        Set<Long> touchedVehicles = new HashSet<>();
        tx.executeWithoutResult(s -> {
            GbDevice d = devices.findByDeviceId(deviceId).orElse(null);
            if (d == null) {
                return;
            }
            Map<String, GbChannel> existing = channels.findByDeviceIdOrderByChannelId(deviceId).stream()
                    .collect(Collectors.toMap(GbChannel::getChannelId, Function.identity(), (a, b) -> a));
            List<GbChannel> save = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (GbChannelInfo i : cameras) {
                if (!seen.add(i.channelId())) {
                    continue;
                }
                GbChannel ch = existing.get(i.channelId());
                if (ch == null) {
                    ch = new GbChannel();
                    ch.setDeviceId(deviceId);
                    ch.setChannelId(i.channelId());
                }
                ch.setName(cut(i.name(), 128));
                ch.setManufacturer(cut(i.manufacturer(), 64));
                ch.setModel(cut(i.model(), 64));
                ch.setParentId(cut(i.parentId(), 32));
                ch.setCivilCode(cut(i.civilCode(), 32));
                ch.setAddress(cut(i.address(), 255));
                ch.setStatusOn(i.online());
                ch.setPtzType(i.ptzType());
                ch.setLongitude(i.longitude());
                ch.setLatitude(i.latitude());
                ch.setTypeCode(i.typeCode());
                ch.setExtra(GbJson.write(i.fields()));
                save.add(ch);
            }
            channels.saveAll(save);
            if (complete) {
                for (GbChannel old : existing.values()) {
                    if (seen.contains(old.getChannelId())) {
                        continue;
                    }
                    if (old.getVehicleId() == null) {
                        channels.delete(old);
                    } else {
                        // 绑了车的不删：设备可能只是这次目录没报全，删了绑定就丢了
                        old.setStatusOn(false);
                        touchedVehicles.add(old.getVehicleId());
                    }
                }
            }
            d.setChannelCount((int) channels.countByDeviceId(deviceId));
            save.stream().map(GbChannel::getVehicleId).filter(java.util.Objects::nonNull).forEach(touchedVehicles::add);
        });
        service.changed(deviceId, touchedVehicles);
        log.info("国标设备 {} 目录同步：{} 个通道（目录共 {} 项{}）", deviceId, cameras.size(), c.sumNum(),
                complete ? "" : "，没有收齐");
    }

    /** 摄像机通道：20 位编码，且不是目录节点 */
    static boolean isCamera(GbChannelInfo i) {
        return i.channelId() != null && i.channelId().length() == 20 && !DIRECTORY_TYPES.contains(i.typeCode());
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    @Override
    public void start() {
        subscription = bus.subscribe(EventBus.Spec.of("platform-gb28181", EventType.GB28181, EventType.DEVICE_ONLINE,
                EventType.DEVICE_OFFLINE).partitions(2), e -> {
            try {
                onEvent(e);
            } catch (RuntimeException ex) {
                log.warn("国标上报入库失败 {}：{}", e.device().terminalId(), ex.toString());
            }
        });
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close(Duration.ofSeconds(5));
        }
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }
}
