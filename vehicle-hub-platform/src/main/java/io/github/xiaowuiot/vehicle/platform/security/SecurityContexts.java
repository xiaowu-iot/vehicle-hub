package io.github.xiaowuiot.vehicle.platform.security;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

/**
 * 取当前登录用户。
 */
public final class SecurityContexts {

    private SecurityContexts() {
    }

    public static Optional<AuthPrincipal> principal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthPrincipal p ? Optional.of(p) : Optional.empty();
    }

    public static AuthPrincipal requirePrincipal() {
        return principal().orElseThrow(() -> new BizException(CommonError.UNAUTHORIZED));
    }

    /** 审计、指令记录里的操作人，后台任务为 {@code system}。 */
    public static String operatorName() {
        return principal().map(AuthPrincipal::username).orElse("system");
    }
}
