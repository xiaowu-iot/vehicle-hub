package io.github.xiaowuiot.vehicle.integration.support;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 配置车辆范围时的数据权限检查：普通管理员只能把自己看得到的车往外推，不能借推送把别的组织的数据转走。
 */
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class ScopeGuard {

    private final AccessGuard guard;

    public void check(VehicleScope scope) {
        var user = guard.currentUser();
        if (user.isEmpty() || user.get().superAdmin()) {
            return;
        }
        switch (scope.type()) {
            case ALL -> throw BizException.i18n(IntegrationError.SCOPE_FORBIDDEN, "scope.adminOnly");
            case ORG -> {
                var visible = guard.orgFilter();
                for (Long org : scope.ids()) {
                    if (!visible.test(org)) {
                        throw BizException.of(IntegrationError.SCOPE_FORBIDDEN, Messages.get("scope.noOrgPermission"), org);
                    }
                }
            }
            case VEHICLE -> scope.ids().forEach(guard::checkVehicle);
        }
    }

    /** 运行状态列表里按当前用户过滤（超级管理员、后台任务不过滤）。 */
    public boolean visible(DeviceRef device) {
        var user = guard.currentUser();
        if (user.isEmpty() || user.get().superAdmin()) {
            return true;
        }
        return device.orgId() != null && guard.orgFilter().test(device.orgId());
    }

    /** 按终端号操作单条链路前检查数据权限，没有权限抛 {@code BizException(FORBIDDEN)}。 */
    public void checkTerminal(String terminalId) {
        guard.checkTerminal(terminalId);
    }
}
