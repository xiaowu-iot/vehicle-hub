package io.github.xiaowuiot.vehicle.integration;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台互联配置 {@code vh.integration.*}。默认值写在这里，{@code application.yml} 只在需要改时出现。
 */
@Data
@ConfigurationProperties(prefix = "vh.integration")
public class IntegrationProperties {

    /** 互联模块客户端连接（808 转发、809 链路）共用的 IO 线程数，0 表示按 CPU 核数。 */
    private int ioThreads = 0;

    private Push push = new Push();
    private Forward forward = new Forward();
    private Jt809 jt809 = new Jt809();
    private Gb28181Cascade gb28181Cascade = new Gb28181Cascade();
    private Outbound outbound = new Outbound();

    /**
     * 对外连接（推送目标、808 转发上游、809 上级 / 下级从链路）允许去哪些地址，防止被配置成去连内网（SSRF）。
     * 检查的是域名解析后的地址。上游就在内网时按需放行，优先用 {@code allow-cidrs} 只放具体网段。
     */
    @Data
    public static class Outbound {
        /** 允许连本机回环地址（127.0.0.0/8、::1）。 */
        private boolean allowLoopback = false;
        /** 允许连链路本地地址（169.254.0.0/16、fe80::/10，云厂商元数据接口就在这里）。 */
        private boolean allowLinkLocal = false;
        /**
         * 允许连内网地址（10/8、172.16/12、192.168/16、100.64/10、fc00::/7）。
         * 默认允许：平台多是私有化部署，推送 / 转发的目标通常就在客户内网，且只有管理员能配置目标。
         * 部署在公有云、和其他内部系统同网段时建议关掉，再用 allow-cidrs 精确放行。
         */
        private boolean allowPrivate = true;
        /** 额外放行的地址段（如 {@code 10.1.2.0/24}），优先于上面三项。 */
        private List<String> allowCidrs = new ArrayList<>();
        /** 一律禁止的地址段，优先级最高。 */
        private List<String> denyCidrs = new ArrayList<>();
    }

    @Data
    public static class Push {
        /** 推送中心总开关。 */
        private boolean enabled = true;
        /** 推送中心在事件总线上的分区数（并发处理数）。 */
        private int busPartitions = 4;
        /** 事件总线上每个分区的队列容量。 */
        private int busCapacity = 16_384;
        /** 每个目标的内存队列容量，满了之后新消息直接落 outbox。 */
        private int queueCapacity = 10_000;
        /** 内存里就地重试的次数，用完还失败就落 outbox 按退避继续重试。 */
        private int inlineRetries = 2;
        /** 总投递次数上限（目标没单独配置时），超过进死信。 */
        private int maxAttempts = 10;
        /** 退避起点。 */
        private Duration backoffInitial = Duration.ofSeconds(1);
        /** 退避上限。 */
        private Duration backoffMax = Duration.ofMinutes(10);
        /** 连续失败多少次熔断。 */
        private int breakerFailureThreshold = 5;
        /** 熔断后第一次暂停多久再探测，之后每次翻倍。 */
        private Duration breakerOpenDuration = Duration.ofSeconds(30);
        /** 熔断暂停的上限。 */
        private Duration breakerMaxOpenDuration = Duration.ofMinutes(5);
        /** 多久查一次 outbox 里到期待重发的消息。 */
        private Duration outboxPollInterval = Duration.ofSeconds(5);
        /** 每次从 outbox 取多少条。 */
        private int outboxBatch = 200;
        /** 取出的 outbox 记录被本节点占用多久（集群下防止多个节点重复发送）。 */
        private Duration outboxLease = Duration.ofMinutes(2);
        /** 落 outbox 的异步写队列容量。 */
        private int outboxWriterCapacity = 50_000;
        /** Webhook 批量模式一次最多几条。 */
        private int webhookMaxBatch = 100;
        /** 每个目标保留最近多少条失败明细。 */
        private int recentFailures = 50;
        /** 分钟统计保留天数。 */
        private int statsRetentionDays = 7;
    }

    @Data
    public static class Forward {
        /** 808 转发总开关。 */
        private boolean enabled = true;
        /** 连上游的超时。 */
        private Duration connectTimeout = Duration.ofSeconds(10);
        /** 上游断线重连的退避起点和上限。 */
        private Duration reconnectInitial = Duration.ofSeconds(2);
        private Duration reconnectMax = Duration.ofMinutes(1);
        /** 上游拒绝注册后多久再试：口令、档案问题不会自己好，别每几秒冲一次。 */
        private Duration registerRejectDelay = Duration.ofMinutes(5);
        /** 上游下发的指令等终端应答的超时。 */
        private Duration commandTimeout = Duration.ofSeconds(30);
        /** 终端应答后等原始报文到达（用来按上游流水号回复专用应答）的时间。 */
        private Duration replyFrameWait = Duration.ofSeconds(3);
        /** 终端注册信息缺失时用的默认制造商 ID、终端型号。 */
        private String defaultMakerId = "VHUB0";
        private String defaultModel = "VH-FORWARD";
    }

    @Data
    public static class Jt809 {
        /** 809 下级平台（向上级上报）总开关；具体链路在后台配置。 */
        private boolean enabled = true;
        /** 平台查岗的应答时限。 */
        private Duration postQueryTimeout = Duration.ofMinutes(15);
        /** 上级要求拍照时，等终端把照片传上来的时间。 */
        private Duration photoTimeout = Duration.ofSeconds(40);
        /** 上级下发监听、文本、应急接入等指令时，等终端应答的时间。 */
        private Duration commandTimeout = Duration.ofSeconds(20);
        /**
         * 平台报警类型 → 809 报警类型（WARN_TYPE）的映射，覆盖内置规则。键是 {@code AlarmInfo.type()}，
         * 值是 809 报警类型编号；值为 0 表示不上报这一类。
         */
        private Map<String, Integer> warnTypes = new LinkedHashMap<>();
        private Upper upper = new Upper();
        private MockUpper mockUpper = new MockUpper();
    }


    /**
     * GB/T 28181 级联（作为下级平台注册到上级国标平台）{@code vh.integration.gb28181-cascade.*}。上级在后台配置；
     * 没有启用的上级时不占端口。
     */
    @Data
    public static class Gb28181Cascade {
        private boolean enabled = true;
        /** 本地 SIP 端口（UDP）；走 TCP 的上级由本平台主动连过去。和设备接入的 5060 分开 */
        private int port = 5061;
        /** 只监听某个地址，空表示所有网卡 */
        private String bindAddress;
        /** Via、Contact 里写的本平台地址（上级能访问到的地址，NAT 后面填公网地址），空表示用 {@code vh.public-host} */
        private String host;
        /** 收到上级 INVITE 后最多等多久准备好推流，超时回 408；要比上级等 INVITE 应答的时间短 */
        private Duration inviteTimeout = Duration.ofSeconds(9);
        /** 位置订阅的最小上报间隔，上级要求更短的按这个发 */
        private int minPositionInterval = 5;
        private String userAgent = "vehicle-hub";
    }
    /** 作为上级平台接收下级平台接入。 */
    @Data
    public static class Upper {
        private boolean enabled = false;
        private int port = 7813;
        /** 只监听某个地址，空表示所有网卡。 */
        private String bindAddress;
        /** 从链路（连下级平台）保持间隔。 */
        private Duration linkTestInterval = Duration.ofSeconds(60);
        /** 主链路多久没收到数据判定断线。 */
        private Duration idleTimeout = Duration.ofMinutes(3);
        /** 主链路端口前面有 HAProxy / 云负载均衡（TLS 卸载）时打开，从 PROXY 头拿下级平台真实地址（IP 白名单按它判断）。默认关闭。 */
        private io.github.xiaowuiot.vehicle.core.config.ProxyProtocolProperties proxyProtocol =
                new io.github.xiaowuiot.vehicle.core.config.ProxyProtocolProperties();
    }

    /** 模拟上级平台：没有真实上级时联调、演示用，基于协议库的 {@code Jt809UpperPlatform}。 */
    @Data
    public static class MockUpper {
        private boolean enabled = false;
        private int port = 7819;
        /** 只监听本机，避免演示用的模拟平台暴露到外网。 */
        private String bindAddress = "127.0.0.1";
        private long userId = 10001;
        private String password = "vhmock01";
        private long accessCode = 10001;
        private boolean encrypt = false;
        private long m1;
        private long ia1;
        private long ic1;
        private boolean v2019 = false;
    }
}
