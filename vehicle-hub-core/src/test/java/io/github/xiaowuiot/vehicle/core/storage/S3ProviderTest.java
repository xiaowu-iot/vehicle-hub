package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 各服务商的 endpoint、region、访问风格默认值，以及手动覆盖。 */
class S3ProviderTest {

    private static HubProperties.S3 cfg(S3Provider provider, String region) {
        var c = new HubProperties.S3();
        c.setProvider(provider);
        c.setRegion(region);
        c.setBucket("vh-files");
        return c;
    }

    @Test
    void awsResolvesEndpointFromRegionWithVirtualHostStyle() {
        var r = S3Provider.resolve(cfg(S3Provider.AWS, "ap-east-1"));
        assertThat(r.endpoint()).isNull();
        assertThat(r.publicEndpoint()).isNull();
        assertThat(r.region()).isEqualTo("ap-east-1");
        assertThat(r.pathStyle()).isFalse();

        assertThat(S3Provider.resolve(cfg(S3Provider.AWS, null)).region()).isEqualTo("us-east-1");
    }

    @Test
    void minioNeedsEndpointAndUsesPathStyle() {
        var c = cfg(S3Provider.MINIO, null);
        assertThatThrownBy(() -> S3Provider.resolve(c)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("vh.storage.s3.endpoint").hasMessageContaining("minio");

        c.setEndpoint("http://127.0.0.1:9000");
        var r = S3Provider.resolve(c);
        assertThat(r.endpoint()).isEqualTo(URI.create("http://127.0.0.1:9000"));
        assertThat(r.region()).isEqualTo("us-east-1");
        assertThat(r.pathStyle()).isTrue();
    }

    @Test
    void aliyunBuildsOssEndpointFromRegion() {
        var r = S3Provider.resolve(cfg(S3Provider.ALIYUN, "cn-shenzhen"));
        assertThat(r.endpoint()).isEqualTo(URI.create("https://oss-cn-shenzhen.aliyuncs.com"));
        assertThat(r.region()).isEqualTo("cn-shenzhen");
        assertThat(r.pathStyle()).isFalse();

        // 控制台上的写法带 oss- 前缀，也认
        var prefixed = S3Provider.resolve(cfg(S3Provider.ALIYUN, "oss-cn-hangzhou"));
        assertThat(prefixed.endpoint()).isEqualTo(URI.create("https://oss-cn-hangzhou.aliyuncs.com"));
        assertThat(prefixed.region()).isEqualTo("cn-hangzhou");
    }

    @Test
    void tencentBuildsCosEndpointFromRegion() {
        var r = S3Provider.resolve(cfg(S3Provider.TENCENT, "ap-guangzhou"));
        assertThat(r.endpoint()).isEqualTo(URI.create("https://cos.ap-guangzhou.myqcloud.com"));
        assertThat(r.region()).isEqualTo("ap-guangzhou");
        assertThat(r.pathStyle()).isFalse();
    }

    @Test
    void cloudProvidersNeedRegion() {
        assertThatThrownBy(() -> S3Provider.resolve(cfg(S3Provider.ALIYUN, " ")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("vh.storage.s3.region");
        assertThatThrownBy(() -> S3Provider.resolve(cfg(S3Provider.TENCENT, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("tencent");
        // region 会拼进地址，不能带别的字符
        assertThatThrownBy(() -> S3Provider.resolve(cfg(S3Provider.ALIYUN, "cn-shenzhen.evil.com/x")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void customUsesWhatIsConfigured() {
        var c = cfg(S3Provider.CUSTOM, null);
        c.setEndpoint("https://obs.cn-south-1.myhuaweicloud.com");
        var r = S3Provider.resolve(c);
        assertThat(r.endpoint()).isEqualTo(URI.create("https://obs.cn-south-1.myhuaweicloud.com"));
        assertThat(r.region()).isEqualTo("us-east-1");
        assertThat(r.pathStyle()).isFalse();

        var none = new HubProperties.S3();
        assertThat(none.getProvider()).isEqualTo(S3Provider.CUSTOM);
        assertThatThrownBy(() -> S3Provider.resolve(none)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("custom");
    }

    @Test
    void explicitSettingsOverrideProviderDefaults() {
        var aliyun = cfg(S3Provider.ALIYUN, "cn-shenzhen");
        aliyun.setEndpoint("https://oss-cn-shenzhen-internal.aliyuncs.com");
        aliyun.setPublicEndpoint("https://oss-cn-shenzhen.aliyuncs.com");
        var r = S3Provider.resolve(aliyun);
        assertThat(r.endpoint()).isEqualTo(URI.create("https://oss-cn-shenzhen-internal.aliyuncs.com"));
        assertThat(r.publicEndpoint()).isEqualTo(URI.create("https://oss-cn-shenzhen.aliyuncs.com"));

        var minio = cfg(S3Provider.MINIO, null);
        minio.setEndpoint("https://minio.example.com");
        minio.setPathStyle(false);
        assertThat(S3Provider.resolve(minio).pathStyle()).isFalse();

        var tencent = cfg(S3Provider.TENCENT, "ap-shanghai");
        tencent.setPathStyle(true);
        assertThat(S3Provider.resolve(tencent).pathStyle()).isTrue();
        assertThat(S3Provider.resolve(tencent).publicEndpoint()).isEqualTo(URI.create("https://cos.ap-shanghai.myqcloud.com"));
    }
}
