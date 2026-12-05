package io.github.xiaowuiot.vehicle.platform.security;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import io.github.xiaowuiot.vehicle.platform.user.Role;
import io.github.xiaowuiot.vehicle.platform.user.User;
import io.github.xiaowuiot.vehicle.platform.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.HashSet;
import java.util.Set;

/**
 * 首次启动（用户表为空）时建超级管理员 admin。没配置初始密码就随机生成，只在启动日志里打印这一次。
 */
@Slf4j
@Component
@Order(0)
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AdminBootstrap implements ApplicationRunner {

    static final String ADMIN = "admin";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final PlatformProperties props;
    private final Clock clock;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.count() > 0) {
            return;
        }
        String configured = props.getSecurity().getBootstrapAdminPassword();
        boolean generated = configured == null || configured.isBlank();
        String password = generated ? PasswordPolicy.random(16) : configured;
        User admin = new User();
        admin.setUsername(ADMIN);
        admin.setDisplayName("超级管理员");
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setPasswordChangedAt(clock.instant());
        admin.setOrgId(props.getRegistration().getDefaultOrgId());
        admin.setSuperAdmin(true);
        admin.setRoleIds(new HashSet<>(Set.of(Role.ADMIN_ID)));
        users.save(admin);
        if (generated) {
            log.warn("""

                    ================================================================
                      已创建超级管理员  用户名：{}  初始密码：{}
                      密码只显示这一次，请登录后立即修改。
                    ================================================================""", ADMIN, password);
        } else {
            log.info("已创建超级管理员 {}（密码来自 vh.platform.security.bootstrap-admin-password）", ADMIN);
        }
    }
}
