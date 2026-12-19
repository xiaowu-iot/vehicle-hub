package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.setting.SettingService;
import io.github.xiaowuiot.vehicle.platform.vehicle.Vehicle;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Objects;

/**
 * 808 注册鉴权（core {@link DeviceAuthenticator} 的实现）。
 * <p>
 * 接入层可能在 IO 线程里调用，所以这里只读缓存、改缓存，写库全部交给 {@link DeviceLedgerWriter} 在后台做：
 * 终端收到注册应答后马上就会发鉴权，不能等库写完。
 * <ul>
 *   <li>已建档：停用的拒绝；有鉴权码的默认回「终端已被注册」（知道终端号就能拿到鉴权码会被冒充），
 *       只有刚注册还没鉴权成功的（注册应答丢了）在窗口期内返回原鉴权码</li>
 *   <li>未建档：按注册策略 AUTO（自动建终端，带车牌时一并建车辆）/ REVIEW（进待审核）/ REJECT</li>
 *   <li>手工录入、从没注册过的终端第一次鉴权时，直接认它带来的鉴权码（很多终端出厂就写好了）</li>
 * </ul>
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class PlatformDeviceAuthenticator implements DeviceAuthenticator {

    private static final char[] CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final CachedDeviceDirectory directory;
    private final DeviceLedgerWriter writer;
    private final SettingService settings;
    private final PlatformProperties props;
    private final TerminalRepository terminals;
    private final VehicleRepository vehicles;
    private final TerminalModelRepository models;
    private final PendingRegistrationRepository pendings;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    /** 待审核表满时上次打日志的时间 */
    private final java.util.concurrent.atomic.AtomicLong pendingFullLoggedAt = new java.util.concurrent.atomic.AtomicLong();
    /** 注册成功、还没鉴权通过的终端 */
    private final Cache<String, String> recentlyIssued;

    public PlatformDeviceAuthenticator(CachedDeviceDirectory directory, DeviceLedgerWriter writer,
                                       SettingService settings, PlatformProperties props,
                                       TerminalRepository terminals, VehicleRepository vehicles,
                                       TerminalModelRepository models, PendingRegistrationRepository pendings,
                                       ApplicationEventPublisher events, Clock clock) {
        this.directory = directory;
        this.writer = writer;
        this.settings = settings;
        this.props = props;
        this.terminals = terminals;
        this.vehicles = vehicles;
        this.models = models;
        this.pendings = pendings;
        this.events = events;
        this.clock = clock;
        this.recentlyIssued = Caffeine.newBuilder().maximumSize(100_000)
                .expireAfterWrite(props.getRegistration().getReRegisterWindow()).build();
    }

    @Override
    public RegistrationResult register(Registration r) {
        String tid = r.terminalId();
        DeviceEntry entry = directory.entry(tid);
        if (entry.registered()) {
            return registerKnown(entry, r);
        }
        return switch (settings.registrationPolicy()) {
            case REJECT -> {
                log.info("终端 {} 未登记，注册策略为拒绝（车牌 {}，来自 {}）", tid, r.plateNo(), r.remoteAddress());
                yield RegistrationResult.fail(RegistrationResult.NO_TERMINAL);
            }
            case REVIEW -> {
                writer.submit("记录待审核注册 " + tid, () -> savePending(r));
                log.info("终端 {} 未登记，已进入待审核列表（车牌 {}）", tid, r.plateNo());
                yield RegistrationResult.fail(RegistrationResult.NO_TERMINAL);
            }
            case AUTO -> registerNew(r);
        };
    }

    private RegistrationResult registerKnown(DeviceEntry entry, Registration r) {
        String tid = r.terminalId();
        if (!entry.enabled()) {
            log.info("终端 {} 已停用，拒绝注册", tid);
            return RegistrationResult.fail(RegistrationResult.NO_TERMINAL);
        }
        String code = entry.authCode();
        if (code != null) {
            boolean reveal = props.getRegistration().isRevealExistingAuthCode()
                    || code.equals(recentlyIssued.getIfPresent(tid));
            if (!reveal) {
                log.warn("终端 {} 已注册过，拒绝重复注册（来自 {}）；如需重新注册请在台账里重置鉴权码", tid, r.remoteAddress());
                return RegistrationResult.fail(RegistrationResult.TERMINAL_REGISTERED);
            }
        } else {
            code = newAuthCode();
        }
        String issued = code;
        recentlyIssued.put(tid, issued);
        directory.update(tid, e -> e.withAuth(issued, r.protocolVersion()));
        writer.submit("保存注册信息 " + tid, () -> saveRegistration(r, issued, null));
        return RegistrationResult.success(issued);
    }

    private RegistrationResult registerNew(Registration r) {
        String tid = r.terminalId();
        String code = newAuthCode();
        long deviceId = Ids.next();
        long orgId = props.getRegistration().getDefaultOrgId();
        // 先放一个临时条目，鉴权马上就能通过；车辆在后台建好后条目会被刷新
        directory.put(new DeviceEntry(new DeviceRef(tid, deviceId, null, null, null, null, orgId),
                DeviceStatus.ACTIVE, code, r.protocolVersion(), null, null, null));
        recentlyIssued.put(tid, code);
        writer.submit("自动建档 " + tid, () -> saveRegistration(r, code, deviceId));
        log.info("终端 {} 自动建档（车牌 {}，型号 {} {}）", tid, r.plateNo(), r.makerId(), r.model());
        return RegistrationResult.success(code);
    }

    @Override
    public boolean authenticate(String terminalId, String authCode, String imei, String softwareVersion) {
        DeviceEntry entry = directory.entry(terminalId);
        if (!entry.registered() || !entry.enabled() || authCode == null || authCode.isEmpty()) {
            return false;
        }
        if (entry.authCode() == null) {
            directory.update(terminalId, e -> e.withAuth(authCode, null));
            writer.submit("保存鉴权码 " + terminalId, () -> terminals.findByTerminalId(terminalId)
                    .ifPresent(t -> t.setAuthCode(authCode)));
        } else if (!MessageDigest.isEqual(entry.authCode().getBytes(StandardCharsets.UTF_8),
                authCode.getBytes(StandardCharsets.UTF_8))) {
            log.info("终端 {} 鉴权码不正确", terminalId);
            return false;
        }
        recentlyIssued.invalidate(terminalId);
        if (changed(imei, entry.imei()) || changed(softwareVersion, entry.firmwareVersion())) {
            directory.update(terminalId, e -> e.withFirmware(
                    blankToNull(imei) != null ? imei : e.imei(),
                    blankToNull(softwareVersion) != null ? softwareVersion : e.firmwareVersion()));
            writer.submit("更新终端固件信息 " + terminalId, () -> terminals.findByTerminalId(terminalId).ifPresent(t -> {
                if (blankToNull(imei) != null) {
                    t.setImei(imei);
                }
                if (blankToNull(softwareVersion) != null) {
                    t.setFirmwareVersion(softwareVersion);
                }
            }));
        }
        return true;
    }

    // ---------------- 后台写库（在 DeviceLedgerWriter 的事务里执行） ----------------

    /**
     * @param newDeviceId 自动建档时预先分配的终端 ID；已建档时为空
     */
    void saveRegistration(Registration r, String code, Long newDeviceId) {
        String tid = r.terminalId();
        Terminal t = terminals.findByTerminalId(tid).orElse(null);
        boolean created = t == null;
        if (created) {
            if (newDeviceId == null) {
                return;
            }
            t = new Terminal();
            t.setId(newDeviceId);
            t.setTerminalId(tid);
            t.setProtocol(Protocol.JT808);
            t.setStatus(DeviceStatus.ACTIVE);
            t.setOrgId(props.getRegistration().getDefaultOrgId());
            t.setRemark(Messages.get("platform.device.autoCreated"));
        }
        t.setAuthCode(code);
        t.setProtocolVersion(r.protocolVersion());
        t.setMakerId(blankToNull(r.makerId()));
        t.setDeviceNo(blankToNull(r.deviceNo()));
        t.setRegisteredAt(clock.instant());
        if (t.getModelId() == null && r.makerId() != null && r.model() != null) {
            Terminal target = t;
            models.findByMakerAndModel(r.makerId().trim(), r.model().trim()).ifPresent(m -> target.setModelId(m.getId()));
        }
        var changed = DirectoryChanged.builder().terminal(tid);
        if (created) {
            bindVehicleFromRegistration(t, r, changed);
        }
        terminals.save(t);
        events.publishEvent(changed.build());
    }

    /**
     * 注册信息带了车牌（车牌颜色为 0 时是 VIN）就找到或建一辆车并绑定。
     * <p>
     * 车牌只是终端自己报的，不能当身份凭证：车上已经有终端时不自动绑，否则谁都能报一个已有车牌，
     * 把一台陌生终端挂到别人的车上、往这辆车里灌数据。这种情况只建终端，由管理员在台账里确认后再绑定。
     * 台账里预先建好、还没装终端的车照常自动绑定。
     */
    private void bindVehicleFromRegistration(Terminal t, Registration r, DirectoryChanged.Builder changed) {
        String plate = Vehicle.normalizePlate(r.plateNo());
        if (plate == null) {
            return;
        }
        boolean byVin = r.plateColor() == 0;
        Vehicle v = (byVin ? vehicles.findByVin(plate) : vehicles.findByPlateNoAndPlateColor(plate, r.plateColor()))
                .orElse(null);
        if (v != null && !terminals.findByVehicleId(v.getId()).isEmpty()) {
            log.warn("终端 {} 注册时报的车牌 {} 已有终端在用，只建终端、不自动绑定，请在台账里确认后手动绑定（来自 {}）",
                    t.getTerminalId(), plate, r.remoteAddress());
            return;
        }
        if (v == null) {
            v = new Vehicle();
            v.setPlateNo(plate);
            v.setPlateColor(byVin ? 9 : r.plateColor());
            v.setVin(byVin ? plate : null);
            v.setOrgId(t.getOrgId());
            v.setRemark(Messages.get("platform.device.autoCreated"));
            v = vehicles.save(v);
        }
        t.setVehicleId(v.getId());
        t.setPrimaryTerminal(true);
        changed.vehicle(v.getId()).plate(v.getPlateNo(), v.getPlateColor()).vin(v.getVin());
    }

    void savePending(Registration r) {
        java.util.Optional<PendingRegistration> existing = pendings.findByTerminalId(r.terminalId());
        int max = props.getRegistration().getMaxPending();
        if (existing.isEmpty() && max > 0 && pendings.count() >= max) {
            // 被灌的时候每秒可能上千次，日志每分钟最多一条，免得把日志写爆
            long now = clock.millis();
            long last = pendingFullLoggedAt.get();
            if (now - last >= 60_000 && pendingFullLoggedAt.compareAndSet(last, now)) {
                log.warn("待审核注册已到上限 {} 条，新的未登记终端不再记录（例如 {}，来自 {}）；审核或删除一些后恢复",
                        max, r.terminalId(), r.remoteAddress());
            }
            return;
        }
        PendingRegistration p = existing.orElseGet(() -> {
            PendingRegistration n = new PendingRegistration();
            n.setTerminalId(r.terminalId());
            n.setAttempts(0);
            return n;
        });
        p.setAttempts(p.getAttempts() + 1);
        p.setLastAttemptAt(clock.instant());
        p.setProtocolVersion(r.protocolVersion());
        p.setProvinceId(r.provinceId());
        p.setCityId(r.cityId());
        p.setMakerId(blankToNull(r.makerId()));
        p.setModel(blankToNull(r.model()));
        p.setDeviceNo(blankToNull(r.deviceNo()));
        p.setPlateColor(r.plateColor());
        p.setPlateNo(Vehicle.normalizePlate(r.plateNo()));
        p.setRemoteAddress(r.remoteAddress());
        pendings.save(p);
    }

    String newAuthCode() {
        char[] c = new char[12];
        for (int i = 0; i < c.length; i++) {
            c[i] = CODE_CHARS[random.nextInt(CODE_CHARS.length)];
        }
        return new String(c);
    }

    private static boolean changed(String reported, String current) {
        String r = blankToNull(reported);
        return r != null && !Objects.equals(r, current);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
