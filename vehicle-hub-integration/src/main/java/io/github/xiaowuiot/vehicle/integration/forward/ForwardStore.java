package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 转发链路要读写的持久数据：上游分配的鉴权码、终端注册信息。抽成接口，链路的测试不用起数据库。
 * 方法会查库，链路只在虚拟线程里调用。
 */
public interface ForwardStore {

    Optional<String> authCode(long targetId, String terminalId);

    void saveAuthCode(long targetId, String terminalId, String authCode);

    void clearAuthCode(long targetId, String terminalId);

    Optional<TerminalProfiles.Profile> profile(String terminalId);

    @Component
    @ConditionalOnHubRole(HubRole.INTEGRATION)
    @RequiredArgsConstructor
    class Jpa implements ForwardStore {

        private final ForwardAuthCodeRepository codes;
        private final TerminalProfiles profiles;

        @Override
        public Optional<String> authCode(long targetId, String terminalId) {
            return codes.findByTargetIdAndTerminalId(targetId, terminalId).map(ForwardAuthCode::getAuthCode);
        }

        @Override
        public void saveAuthCode(long targetId, String terminalId, String authCode) {
            ForwardAuthCode c = codes.findByTargetIdAndTerminalId(targetId, terminalId).orElseGet(ForwardAuthCode::new);
            c.setTargetId(targetId);
            c.setTerminalId(terminalId);
            c.setAuthCode(authCode);
            try {
                codes.save(c);
            } catch (DataIntegrityViolationException e) {
                // 极少见的并发注册：再按更新写一次
                codes.findByTargetIdAndTerminalId(targetId, terminalId).ifPresent(existing -> {
                    existing.setAuthCode(authCode);
                    codes.save(existing);
                });
            }
        }

        @Override
        public void clearAuthCode(long targetId, String terminalId) {
            codes.deleteCode(targetId, terminalId);
        }

        @Override
        public Optional<TerminalProfiles.Profile> profile(String terminalId) {
            return profiles.find(terminalId);
        }
    }
}
