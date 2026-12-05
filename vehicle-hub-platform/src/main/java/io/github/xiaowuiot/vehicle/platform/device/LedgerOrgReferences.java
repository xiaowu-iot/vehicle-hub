package io.github.xiaowuiot.vehicle.platform.device;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.driver.DriverRepository;
import io.github.xiaowuiot.vehicle.platform.org.OrgReferenceCheck;
import io.github.xiaowuiot.vehicle.platform.user.UserRepository;
import io.github.xiaowuiot.vehicle.platform.vehicle.VehicleRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.function.LongPredicate;

/**
 * 台账数据对组织的引用：删除组织前逐个检查。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.PLATFORM)
class LedgerOrgReferences {

    @Bean
    OrgReferenceCheck userOrgReference(UserRepository users) {
        return check("platform.orgRef.user", users::existsByOrgId);
    }

    @Bean
    OrgReferenceCheck vehicleOrgReference(VehicleRepository vehicles) {
        return check("platform.orgRef.vehicle", vehicles::existsByOrgId);
    }

    @Bean
    OrgReferenceCheck terminalOrgReference(TerminalRepository terminals) {
        return check("platform.orgRef.terminal", terminals::existsByOrgId);
    }

    @Bean
    OrgReferenceCheck simOrgReference(SimCardRepository sims) {
        return check("platform.orgRef.sim", sims::existsByOrgId);
    }

    @Bean
    OrgReferenceCheck driverOrgReference(DriverRepository drivers) {
        return check("platform.orgRef.driver", drivers::existsByOrgId);
    }

    private static OrgReferenceCheck check(String label, LongPredicate referenced) {
        return new OrgReferenceCheck() {
            @Override
            public String label() {
                return Messages.get(label);
            }

            @Override
            public boolean referenced(long orgId) {
                return referenced.test(orgId);
            }
        };
    }
}
