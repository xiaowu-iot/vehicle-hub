package io.github.xiaowuiot.vehicle.integration.forward;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.body.Register;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.netty.buffer.Unpooled;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * 终端注册信息（制造商、型号、终端 ID、车牌）：从经过的 0x0100 报文里记下来，代替终端向上游注册、
 * 809 上传车辆注册信息时用。带缓存，注册信息没变时不写库。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class TerminalProfiles {

    /**
     * @param protocolVersion 2011 / 2013 / 2019
     */
    public record Profile(String terminalId, int protocolVersion, int provinceId, int cityId, String makerId,
                          String model, String deviceNo, int plateColor, String plateNo) {
    }

    private final TerminalProfileRepository repository;
    private final IntegrationTasks tasks;
    private final Cache<String, Optional<Profile>> cache = Caffeine.newBuilder()
            .maximumSize(200_000).expireAfterAccess(Duration.ofHours(6)).build();

    /** 查注册信息（会查库，不要在 IO 线程里调）。 */
    public Optional<Profile> find(String terminalId) {
        return cache.get(terminalId, id -> repository.findByTerminalId(id).map(TerminalProfiles::toProfile));
    }

    /** 收到终端的 0x0100 原始帧（反转义后的 消息头+消息体+校验码）：信息有变化才异步写库。 */
    public void observe(String terminalId, byte[] raw) {
        Profile p;
        try {
            var buf = Unpooled.wrappedBuffer(raw, 0, raw.length - 1);
            Jt808Header header = Jt808Header.read(buf);
            Register r = Register.decode(buf, header);
            p = new Profile(terminalId, header.getVersion().year(), r.getProvince(), r.getCity(), r.getMakerId(),
                    r.getModel(), r.getTerminalId(), r.getPlateColor(), r.getPlate());
        } catch (RuntimeException e) {
            log.debug("终端 {} 的注册报文解析失败：{}", terminalId, e.toString());
            return;
        }
        Optional<Profile> cached = cache.getIfPresent(terminalId);
        if (cached != null && cached.isPresent() && cached.get().equals(p)) {
            return;
        }
        cache.put(terminalId, Optional.of(p));
        tasks.run("保存终端 " + terminalId + " 注册信息", () -> save(p));
    }

    private void save(Profile p) {
        TerminalProfile e = repository.findByTerminalId(p.terminalId()).orElseGet(TerminalProfile::new);
        if (e.getId() != null && Objects.equals(toProfile(e), p)) {
            return;
        }
        e.setTerminalId(p.terminalId());
        e.setProtocolVersion(p.protocolVersion());
        e.setProvinceId(p.provinceId());
        e.setCityId(p.cityId());
        e.setMakerId(p.makerId());
        e.setModel(p.model());
        e.setDeviceNo(p.deviceNo());
        e.setPlateColor(p.plateColor());
        e.setPlateNo(p.plateNo());
        try {
            repository.save(e);
        } catch (DataIntegrityViolationException ex) {
            // 同一台终端的两次注册并发写：后一次忽略即可
            log.debug("终端 {} 注册信息并发写入，忽略", p.terminalId());
        }
    }

    private static Profile toProfile(TerminalProfile e) {
        return new Profile(e.getTerminalId(), e.getProtocolVersion(), e.getProvinceId(), e.getCityId(), e.getMakerId(),
                e.getModel(), e.getDeviceNo(), e.getPlateColor(), e.getPlateNo());
    }
}
