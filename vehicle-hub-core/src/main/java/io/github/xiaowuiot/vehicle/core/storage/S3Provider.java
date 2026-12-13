package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.net.URI;

/**
 * 常见对象存储服务商的默认值。选好服务商后一般只要填 region、bucket 和密钥，endpoint、访问风格按这里推出来，
 * 也都能手动覆盖。
 * <p>
 * 签名方式：四家都用 AWS 签名 V4（请求头签名和预签名地址的 {@code X-Amz-*} 查询参数），阿里云 OSS、腾讯云 COS
 * 的 S3 兼容接口都支持。
 */
public enum S3Provider {

    /** AWS S3：endpoint 按 region 由 SDK 推出（s3.{region}.amazonaws.com），虚拟主机风格 */
    AWS("us-east-1", false),
    /** MinIO：endpoint 必须自己填（如 http://127.0.0.1:9000），路径风格；region 随便填 */
    MINIO("us-east-1", true),
    /** 阿里云 OSS：endpoint 默认 https://oss-{region}.aliyuncs.com，region 如 cn-shenzhen，只支持虚拟主机风格 */
    ALIYUN(null, false),
    /** 腾讯云 COS：endpoint 默认 https://cos.{region}.myqcloud.com，region 如 ap-guangzhou，只支持虚拟主机风格 */
    TENCENT(null, false),
    /** 其他 S3 兼容服务（华为云 OBS、Ceph、七牛等）：endpoint 必填，访问风格默认虚拟主机风格 */
    CUSTOM("us-east-1", false);

    private final String defaultRegion;
    private final boolean defaultPathStyle;

    S3Provider(String defaultRegion, boolean defaultPathStyle) {
        this.defaultRegion = defaultRegion;
        this.defaultPathStyle = defaultPathStyle;
    }

    /** 按服务商补全后的连接参数。{@code endpoint} 为空表示交给 SDK 按 region 推（只有 AWS 会这样）。 */
    public record Resolved(S3Provider provider, URI endpoint, URI publicEndpoint, String region, boolean pathStyle) {
    }

    public static Resolved resolve(HubProperties.S3 cfg) {
        S3Provider provider = cfg.getProvider() == null ? CUSTOM : cfg.getProvider();
        String region = provider.region(cfg.getRegion());
        String endpoint = blank(cfg.getEndpoint()) ? provider.endpointFor(region) : cfg.getEndpoint().trim();
        if (endpoint == null && provider != AWS) {
            throw new IllegalArgumentException(Messages.get("core.file.s3EndpointMissing", provider.key()));
        }
        URI endpointUri = endpoint == null ? null : URI.create(endpoint);
        URI publicUri = blank(cfg.getPublicEndpoint()) ? endpointUri : URI.create(cfg.getPublicEndpoint().trim());
        boolean pathStyle = cfg.getPathStyle() != null ? cfg.getPathStyle() : provider.defaultPathStyle;
        return new Resolved(provider, endpointUri, publicUri, region, pathStyle);
    }

    /** 配置里的写法（小写），用在提示信息里 */
    public String key() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    private String region(String configured) {
        String r = blank(configured) ? defaultRegion : configured.trim();
        if (r == null) {
            throw new IllegalArgumentException(Messages.get("core.file.s3RegionMissing", key()));
        }
        // 阿里云控制台显示的是 oss-cn-shenzhen 这种带前缀的写法，签名要的是 cn-shenzhen
        if (this == ALIYUN && r.startsWith("oss-")) {
            r = r.substring(4);
        }
        // region 会拼进 endpoint，只允许字母、数字、横线
        if (!r.matches("[A-Za-z0-9-]{1,64}")) {
            throw new IllegalArgumentException(Messages.get("core.file.s3RegionInvalid", configured));
        }
        return r;
    }

    private String endpointFor(String region) {
        return switch (this) {
            case ALIYUN -> "https://oss-" + region + ".aliyuncs.com";
            case TENCENT -> "https://cos." + region + ".myqcloud.com";
            case AWS, MINIO, CUSTOM -> null;
        };
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
