package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.protocol.codec.inspect.ProtocolInspectors;
import io.github.xiaowuiot.vehicle.ai.model.ChatClient;
import io.github.xiaowuiot.vehicle.ai.model.HttpChatClient;
import io.github.xiaowuiot.vehicle.ai.setting.AiSecrets;
import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.platform.common.OutboundAddressPolicy;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI 模块的兜底 Bean，应用（或测试）提供同类型 Bean 时让位：
 * <ul>
 *   <li>{@link ChatClient}：默认用 JDK HttpClient 直连模型接口，可以换成走公司网关的实现</li>
 *   <li>{@link ProtocolInspectors}：classpath 上登记过的全部协议解析器</li>
 *   <li>{@link AiSecrets}：模型 key 加密用的本地密钥，可以换成接 KMS 的实现</li>
 * </ul>
 */
@AutoConfiguration
@ConditionalOnHubRole(HubRole.PLATFORM)
@EnableConfigurationProperties({AiProperties.class, HubProperties.class})
public class AiAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(ChatClient.class)
    HttpChatClient httpChatClient(AiProperties props, JsonMapper json) {
        return new HttpChatClient(props.getModel(), new OutboundAddressPolicy(props.getOutbound()), json);
    }

    @Bean
    @ConditionalOnMissingBean
    ProtocolInspectors protocolInspectors() {
        return ProtocolInspectors.load();
    }

    /** 和互联模块的密钥文件分开：两边各自轮换，互不影响。 */
    @Bean
    @ConditionalOnMissingBean
    AiSecrets aiSecrets(HubProperties hub) {
        return AiSecrets.localKey(hub.getDataDir().resolve("keys").resolve("ai.key"));
    }
}
