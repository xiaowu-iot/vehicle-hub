package io.github.xiaowuiot.vehicle.platform.security;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.platform.common.DataScope;
import io.github.xiaowuiot.vehicle.platform.device.CachedDeviceDirectory;
import io.github.xiaowuiot.vehicle.platform.device.DirectoryChanged;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import io.github.xiaowuiot.vehicle.platform.web.ClientInfo;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * 数据权限（core {@link AccessGuard} 的实现），给媒体、互联、AI 模块用：非超级管理员只能访问自己组织及下级组织的车辆。
 * 后台调用（不在 Web 请求里、也没有登录用户）不受限，约定同 {@link DataScopeResolver}。
 */
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
public class PlatformAccessGuard implements AccessGuard {

    private final DataScopeResolver scopes;
    private final CachedDeviceDirectory directory;
    private final VehicleRepository vehicles;
    /** 车辆 → 组织。视频、轨迹等接口每次都要查，短时缓存；台账变更时精确失效 */
    private final LoadingCache<Long, Optional<Long>> vehicleOrgs;

    public PlatformAccessGuard(DataScopeResolver scopes, CachedDeviceDirectory directory, VehicleRepository vehicles) {
        this.scopes = scopes;
        this.directory = directory;
        this.vehicles = vehicles;
        this.vehicleOrgs = Caffeine.newBuilder().maximumSize(100_000).expireAfterWrite(Duration.ofMinutes(5))
                .build(this.vehicles::findOrgId);
    }

    @Override
    public Optional<CurrentUser> currentUser() {
        return SecurityContexts.principal().map(AuthPrincipal::toCurrentUser);
    }

    @Override
    public void checkTerminal(String terminalId) {
        DataScope scope = scopes.current();
        if (!scope.unrestricted() && !scope.allows(directory.resolve(terminalId).orgId())) {
            throw new BizException(CommonError.FORBIDDEN, Messages.get("platform.scope.noTerminal"));
        }
    }

    @Override
    public void checkVehicle(long vehicleId) {
        DataScope scope = scopes.current();
        if (scope.unrestricted()) {
            return;
        }
        Long orgId = vehicleOrgs.get(vehicleId).orElseThrow(() -> BizException.notFound(Messages.get("platform.entity.vehicle")));
        if (!scope.allows(orgId)) {
            throw new BizException(CommonError.FORBIDDEN, Messages.get("platform.scope.noVehicle"));
        }
    }

    @Override
    public boolean hasPermission(String permission) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthPrincipal)) {
            return ClientInfo.currentRequest().isEmpty();
        }
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch(permission::equals);
    }

    @Override
    public Predicate<Long> orgFilter() {
        DataScope scope = scopes.current();
        return scope::allows;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onDirectoryChanged(DirectoryChanged e) {
        vehicleOrgs.invalidateAll(e.vehicleIds());
    }
}
