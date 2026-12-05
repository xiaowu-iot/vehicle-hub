package io.github.xiaowuiot.vehicle.media;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.media.play.MediaUrls;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 媒体模块可替换的默认实现。自动配置在应用自己的 Bean 之后处理，定义同类型 Bean 即可覆盖。
 */
@AutoConfiguration
@ConditionalOnHubRole(HubRole.MEDIA)
@EnableConfigurationProperties(MediaProperties.class)
public class MediaAutoConfiguration {

    /** 播放地址：默认按 {@code vh.media.play-base-url} 拼，空则是同源相对路径。 */
    @Bean
    @ConditionalOnMissingBean
    MediaUrls mediaUrls(MediaProperties props) {
        return MediaUrls.of(props.getPlayBaseUrl());
    }
}
