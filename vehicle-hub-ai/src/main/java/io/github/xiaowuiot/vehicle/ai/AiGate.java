package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * AI 总开关。拦截 {@code /api/v1/ai/**}（状态接口除外）：关闭时统一返回「未启用」，
 * 不需要每个接口自己判断；后台任务（复核、日报、巡检）也通过它判断要不要干活。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class AiGate implements HandlerInterceptor {

    private final AiProperties props;

    public boolean enabled() {
        return props.isEnabled();
    }

    public void requireEnabled() {
        if (!props.isEnabled()) {
            throw BizException.i18n(AiError.DISABLED, "ai.disabled");
        }
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        requireEnabled();
        return true;
    }
}
