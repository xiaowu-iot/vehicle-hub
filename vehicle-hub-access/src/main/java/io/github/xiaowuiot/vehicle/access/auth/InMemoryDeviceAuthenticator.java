package io.github.xiaowuiot.vehicle.access.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.vehicle.core.device.DeviceAuthenticator;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * 兜底鉴权：没有平台模块（只跑接入角色、或本地调试）时使用。所有终端都允许注册，鉴权码只存在内存里。
 * <p>
 * 进程重启后鉴权码就没了，而很多终端鉴权失败后只会反复重试鉴权、不会重新注册，全部掉线。
 * 所以这里对「不认识的鉴权码」放行并记下来；认识的终端才校验鉴权码是否一致。生产环境应由平台模块提供持久化的实现。
 */
@Slf4j
public class InMemoryDeviceAuthenticator implements DeviceAuthenticator {

    private static final char[] CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final SecureRandom random = new SecureRandom();
    private final Cache<String, String> authCodes = Caffeine.newBuilder().maximumSize(200_000).build();

    public InMemoryDeviceAuthenticator() {
        log.warn("没有平台提供的终端鉴权（DeviceAuthenticator），使用内存兜底实现：任何终端都能注册，鉴权码不持久化");
    }

    @Override
    public RegistrationResult register(Registration registration) {
        // 同一台终端重复注册（比如丢了鉴权码）给同一个鉴权码
        return RegistrationResult.success(authCodes.get(registration.terminalId(), k -> newCode()));
    }

    @Override
    public boolean authenticate(String terminalId, String authCode, String imei, String softwareVersion) {
        if (authCode == null || authCode.isBlank()) {
            return false;
        }
        String known = authCodes.asMap().putIfAbsent(terminalId, authCode);
        // 定长比较：鉴权端口对外开放，逐字节比较的耗时差能被用来猜鉴权码
        return known == null || MessageDigest.isEqual(known.getBytes(StandardCharsets.UTF_8),
                authCode.getBytes(StandardCharsets.UTF_8));
    }

    private String newCode() {
        char[] c = new char[12];
        for (int i = 0; i < c.length; i++) {
            c[i] = CHARS[random.nextInt(CHARS.length)];
        }
        return new String(c);
    }
}
