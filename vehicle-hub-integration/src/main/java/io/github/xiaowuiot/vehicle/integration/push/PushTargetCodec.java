package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * 推送配置在实体（存库的 JSON 文本、加密的秘密字段）和领域对象之间的转换，集中在一处，
 * 免得加解密、JSON 读写散落在服务和运行时里。
 */
@Component
@ConditionalOnHubRole(HubRole.INTEGRATION)
@RequiredArgsConstructor
public class PushTargetCodec {

    private static final TypeReference<List<FilterCondition>> FILTERS = new TypeReference<>() {
    };

    private final JsonMapper json;
    private final SecretCipher cipher;
    /** 业务时区：模板没指定时区时，按它格式化时间。 */
    private final ZoneId zone;

    /** 存库：秘密字段加密。 */
    public String write(PushTargetConfig config) {
        return json.writeValueAsString(config.mapSecrets(cipher::encrypt));
    }

    /** 读库：秘密字段解密成明文，只给投递器用。 */
    public PushTargetConfig read(PushTarget target) {
        return readStored(target.getConfig()).mapSecrets(cipher::decrypt);
    }

    /** 读库但不解密，再打码：给接口返回。 */
    public PushTargetConfig masked(PushTarget target) {
        return readStored(target.getConfig()).mapSecrets(SecretCipher::mask);
    }

    private PushTargetConfig readStored(String text) {
        try {
            return json.readValue(text, PushTargetConfig.class);
        } catch (JacksonException e) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "push.target.corrupt", String.valueOf(e.getOriginalMessage()));
        }
    }

    public String writeFilters(List<FilterCondition> filters) {
        return filters == null || filters.isEmpty() ? null : json.writeValueAsString(filters);
    }

    public List<FilterCondition> readFilters(String text) {
        return text == null || text.isBlank() ? List.of() : json.readValue(text, FILTERS);
    }

    public String writeTemplate(PushTemplate template) {
        return template == null || template.isStandard() ? null : json.writeValueAsString(template);
    }

    public PushTemplate readTemplate(String text) {
        return text == null || text.isBlank() ? new PushTemplate(List.of()) : json.readValue(text, PushTemplate.class);
    }

    /** 编译模板：时间按业务时区格式化（模板自己指定了时区的除外）。 */
    public UnaryOperator<Map<String, Object>> compileTemplate(PushTemplate template) {
        return template == null ? UnaryOperator.identity() : template.compile(zone);
    }

    public static Set<EventType> parseTypes(String codes) {
        if (codes == null || codes.isBlank()) {
            return Set.of();
        }
        Set<EventType> set = EnumSet.noneOf(EventType.class);
        Arrays.stream(codes.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(EventType::ofCode).forEach(set::add);
        return set;
    }

    public static String formatTypes(Set<EventType> types) {
        return types.stream().sorted().map(EventType::code).collect(Collectors.joining(","));
    }

    public SubscriptionIndex.Compiled compile(PushSubscription s) {
        return new SubscriptionIndex.Compiled(s.getId(), s.getName(), s.getTargetId(), parseTypes(s.getEventTypes()),
                scope(s), SubscriptionIndex.allOf(readFilters(s.getFilters())), compileTemplate(readTemplate(s.getTemplate())));
    }

    public static VehicleScope scope(PushSubscription s) {
        return VehicleScope.of(s.getScopeType(), s.getScopeIds(), s.isIncludeUnregistered());
    }

    public JsonMapper json() {
        return json;
    }
}
