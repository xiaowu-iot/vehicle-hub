package io.github.xiaowuiot.vehicle.access.jt808;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.body.Auth;
import io.github.xiaowuiot.protocol.jt808.body.Register;
import io.github.xiaowuiot.protocol.jt808.server.Jt808AuthService;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator.Registration;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator.RegistrationResult;
import lombok.extern.slf4j.Slf4j;

import java.util.Objects;

/**
 * 协议库的 {@link Jt808AuthService} → core 的 {@link DeviceAuthenticator}（平台实现）。
 * <p>
 * 在 IO 线程里同步调用，实现方必须带缓存（大量终端同时重连时每台都会走一遍）。
 * 实现方抛异常（比如数据库暂时不可用）时不回结果，连接按异常关闭，终端稍后重连再试；
 * 不能回「失败」，很多终端收到注册失败会停止重试。
 */
@Slf4j
public class Jt808AuthAdapter implements Jt808AuthService {

    /**
     * 注册时终端的地址。协议库的接口里没有连接对象，由 {@link Jt808MessageTap} 在同一线程、同一调用栈里设置，
     * 处理完立即清除。
     */
    private static final ThreadLocal<String> REMOTE_ADDRESS = new ThreadLocal<>();

    private final DeviceAuthenticator authenticator;

    /**
     * 注册时认出的版本：2011 和 2013 的消息头一样，终端重连后直接鉴权时只能靠它认出 2011 版。
     * core 的鉴权接口没有版本，进程重启后由下一次注册重新获得。
     */
    private final Cache<String, Jt808Version> versions = Caffeine.newBuilder().maximumSize(500_000).build();

    public Jt808AuthAdapter(DeviceAuthenticator authenticator) {
        this.authenticator = authenticator;
    }

    static void withRemoteAddress(String address, Runnable action) {
        REMOTE_ADDRESS.set(address);
        try {
            action.run();
        } finally {
            REMOTE_ADDRESS.remove();
        }
    }

    @Override
    public RegisterResult register(Jt808Header header, Register register) {
        String terminalId = header.deviceId();
        versions.put(terminalId, header.getVersion());
        Registration registration = new Registration(terminalId, String.valueOf(header.getVersion().year()),
                register.getProvince(), register.getCity(), register.getMakerId(), register.getModel(),
                register.getTerminalId(), register.getPlateColor(), register.getPlate(), REMOTE_ADDRESS.get());
        RegistrationResult result;
        try {
            result = authenticator.register(registration);
        } catch (RuntimeException e) {
            log.warn("终端 {} 注册处理出错，断开连接等终端重试", terminalId, e);
            throw e;
        }
        return result.ok() ? RegisterResult.success(Objects.requireNonNullElse(result.authCode(), ""))
                : RegisterResult.fail(result.result());
    }

    @Override
    public boolean authenticate(Jt808Header header, Auth auth) {
        try {
            return authenticator.authenticate(header.deviceId(), auth.getAuthCode(), auth.getImei(),
                    auth.getSoftwareVersion());
        } catch (RuntimeException e) {
            log.warn("终端 {} 鉴权处理出错，断开连接等终端重试", header.deviceId(), e);
            throw e;
        }
    }

    @Override
    public Jt808Version registeredVersion(String deviceId) {
        return versions.getIfPresent(deviceId);
    }
}
