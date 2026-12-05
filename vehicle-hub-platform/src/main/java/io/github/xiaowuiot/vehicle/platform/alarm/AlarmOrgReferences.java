package io.github.xiaowuiot.vehicle.platform.alarm;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.fence.FenceRepository;
import io.github.xiaowuiot.vehicle.platform.notify.NotifyConfigService;
import io.github.xiaowuiot.vehicle.platform.org.OrgReferenceCheck;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.function.LongPredicate;

/**
 * 报警规则、围栏、通知配置对组织的引用：删除组织前检查。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnHubRole(HubRole.PLATFORM)
class AlarmOrgReferences {

    @Bean
    OrgReferenceCheck alarmRuleOrgReference(RuleService rules) {
        return check("platform.orgRef.alarmRule", rules::referencesOrg);
    }

    @Bean
    OrgReferenceCheck notifyOrgReference(NotifyConfigService notify) {
        return check("platform.orgRef.notify", notify::referencesOrg);
    }

    @Bean
    OrgReferenceCheck fenceOrgReference(FenceRepository fences) {
        return check("platform.orgRef.fence", fences::existsByOwnerOrgId);
    }

    static OrgReferenceCheck check(String label, LongPredicate referenced) {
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
