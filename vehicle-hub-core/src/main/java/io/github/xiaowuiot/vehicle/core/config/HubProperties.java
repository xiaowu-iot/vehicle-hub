package io.github.xiaowuiot.vehicle.core.config;

import io.github.xiaowuiot.vehicle.core.storage.S3Provider;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import org.springframework.util.unit.DataSize;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 全局配置 {@code vh.*}。各模块自己的配置在 {@code vh.access.*}、{@code vh.media.*} 等前缀下。
 */
@Data
@ConfigurationProperties(prefix = "vh")
public class HubProperties {

    /** 启用的角色，空表示全部（单机模式）。 */
    private List<HubRole> roles = new ArrayList<>();

    /** 节点号 0~1023，集群部署时每个进程不同，用于生成 ID。 */
    private int nodeId = 0;

    /** 数据目录：H2 数据库、本地文件、密钥。 */
    private Path dataDir = Path.of("data");

    /** 终端和外部平台能访问到的本机地址（主动安全附件、1078 推流地址会下发给终端）。 */
    private String publicHost = "127.0.0.1";

    /** 业务时区：报表按天统计、页面展示按它。终端报文里的时间按协议时区解析，见 {@link #protocolZone}。 */
    private String zone = "Asia/Shanghai";

    /** 协议时区：808 / 1078 / 809 / 32960 报文里的时间按标准是北京时间，一般不用改。 */
    private String protocolZone = "Asia/Shanghai";

    /**
     * 平台默认语言：不在 HTTP 请求里产生的文案（通知、导出、定时报告）用它；请求里按浏览器 / 前端发来的
     * Accept-Language。目前内置 zh-CN、en。
     */
    private String locale = "zh-CN";

    private Storage storage = new Storage();

    @Data
    public static class Storage {
        /** local（本地目录，默认）或 s3（S3 兼容的对象存储：AWS S3、MinIO、阿里云 OSS、腾讯云 COS 等） */
        private String type = "local";
        /** 本地存储目录，默认 {dataDir}/files */
        private Path localDir;
        /**
         * 本地存储所在磁盘至少留这么多空间：写入后剩余空间会低于它时拒绝写入（附件让终端稍后重传），
         * 防止附件、多媒体把磁盘写满、拖垮同一块盘上的数据库和其他服务。0 表示不检查
         */
        private DataSize minFreeSpace = DataSize.ofGigabytes(1);
        /** 下载链接的有效期：对象存储时浏览器拿到的是预签名地址，过期后要重新获取 */
        private Duration presignTtl = Duration.ofMinutes(10);
        private S3 s3 = new S3();
    }

    @Data
    public static class S3 {
        /**
         * 服务商：aws / minio / aliyun / tencent / custom（其他 S3 兼容服务）。按它补 endpoint 和访问风格的默认值，
         * 一般只要再填 region、bucket 和密钥
         */
        private S3Provider provider = S3Provider.CUSTOM;
        /**
         * 服务地址，填了就以它为准。不填时：aws 按 region 推，aliyun 用 https://oss-{region}.aliyuncs.com，
         * tencent 用 https://cos.{region}.myqcloud.com；minio、custom 必填，如 http://127.0.0.1:9000
         */
        private String endpoint;
        /**
         * 浏览器下载用的地址，生成预签名地址时用它，空表示和 endpoint 一样。平台走内网 / 容器内地址访问存储时填
         * （如 endpoint 是 http://minio:9000、OSS 内网地址，这里填浏览器能打开的公网地址）
         */
        private String publicEndpoint;
        /**
         * 区域。aws 填桶所在区域（默认 us-east-1）；minio、custom 一般不用填；aliyun 必填如 cn-shenzhen
         * （写成 oss-cn-shenzhen 也行）；tencent 必填如 ap-guangzhou
         */
        private String region;
        /** 桶名，必填 */
        private String bucket;
        /** 访问密钥。不填时按 AWS 默认方式取（环境变量 AWS_ACCESS_KEY_ID 等、实例角色） */
        private String accessKey;
        private String secretKey;
        /**
         * 路径风格访问（endpoint/bucket/key），不填按服务商：minio 开，aws、aliyun、tencent、custom 关
         * （OSS、COS 只支持虚拟主机风格 bucket.endpoint/key）
         */
        private Boolean pathStyle;
        /** 对象键统一前缀，如 vehicle-hub，多个系统共用一个桶时用来区分；空表示放在桶根下 */
        private String prefix = "";
    }
}
