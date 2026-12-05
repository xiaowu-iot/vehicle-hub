package io.github.xiaowuiot.vehicle.core.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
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
        /** local 或 s3 */
        private String type = "local";
        /** 本地存储目录，默认 {dataDir}/files */
        private Path localDir;
    }
}
