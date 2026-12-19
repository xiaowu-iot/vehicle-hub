package io.github.xiaowuiot.vehicle.access;

import io.github.xiaowuiot.vehicle.core.config.ProxyProtocolProperties;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/**
 * 接入模块配置 {@code vh.access.*}。默认值即推荐值，现场只按需覆盖。
 */
@Data
@ConfigurationProperties(prefix = "vh.access")
public class AccessProperties {

    private Jt808 jt808 = new Jt808();

    private Adas adas = new Adas();

    private Energy gb32960 = new Energy(7814);

    private Energy hj1239 = new Energy(7815);

    /** HJ 1322 没有心跳，标准只要求实时信息至少每 10 分钟一次，空闲超时要比 10 分钟长。 */
    private Energy hj1322 = new Energy(7816, 900);

    private Gb28181 gb28181 = new Gb28181();

    private RawLog rawLog = new RawLog();

    /** 阻塞 IO（多媒体、附件落文件存储）的最大并发；超过时新任务直接失败，终端稍后重传，不在内存里堆积。 */
    private int ioConcurrency = 64;

    /** 一个 TCP 接入服务的公共参数。 */
    @Data
    public abstract static class Server {
        private boolean enabled = true;
        private int port;
        /** 只监听某个网卡地址，空表示全部。 */
        private String bindAddress;
        /** 读空闲超时（秒），建议为心跳间隔的 3 倍。 */
        private int idleSeconds;
        /** 总连接数上限，0 不限。 */
        private int maxConnections;
        /** 单个 IP 的连接数上限，0 不限。物联网卡专网下大量车辆共用出口 IP，谨慎设置。 */
        private int maxConnectionsPerIp;
        /** IO 线程数，0 表示 CPU 核数 × 2。 */
        private int workerThreads;
        /** 前面有 HAProxy / 云负载均衡（TLS 卸载）时打开，从 PROXY 头拿设备真实地址。默认关闭。 */
        private ProxyProtocolProperties proxyProtocol = new ProxyProtocolProperties();

        protected Server(int port, int idleSeconds) {
            this.port = port;
            this.idleSeconds = idleSeconds;
        }
    }

    @Data
    @EqualsAndHashCode(callSuper = true)
    @ToString(callSuper = true)
    public static class Jt808 extends Server {
        /** 连上之后多少秒内必须鉴权，0 不限。 */
        private int authTimeoutSeconds = 60;
        /** 分包下发（升级包等）时最多几包在途未应答，0 不限。 */
        private int uploadWindow = 8;
        /** 分包下发时一包等应答的时间，超时视为已收到继续发（有的终端只应答最后一包）。 */
        private Duration uploadAckTimeout = Duration.ofSeconds(3);

        public Jt808() {
            super(7808, 180);
        }
    }

    /** 主动安全报警附件服务。文件写进文件存储之后才回终端「上传完成」，存储失败让终端把整个文件重传。 */
    @Data
    public static class Adas {
        private boolean enabled = true;
        private int port = 7809;
        private String bindAddress;
        /** 读空闲超时（秒）。终端网络差、大视频传得慢时调大。 */
        private int idleSeconds = 60;
        /** IO 线程数，0 表示 CPU 核数 × 2。 */
        private int workerThreads;
        private int maxConnections;
        private int maxConnectionsPerIp;
        /** 前面有 HAProxy / 云负载均衡（TLS 卸载）时打开，从 PROXY 头拿设备真实地址。默认关闭。 */
        private ProxyProtocolProperties proxyProtocol = new ProxyProtocolProperties();
        /** 下发给终端的附件服务端口（经过 NAT 映射时与监听端口不同），0 表示与实际监听端口相同。 */
        private int publicPort;
        /** 收到带附件的报警时自动下发 0x9208。 */
        private boolean autoFetch = true;
        /** 同一个报警在这段时间内只下发一次 0x9208（终端会在多条 0x0200 里重复带同一个报警）。 */
        private Duration fetchDedupWindow = Duration.ofHours(1);
        /**
         * 收不收平台没有下发过 0x9208 的附件。附件端口不鉴权，默认不收：否则任何人都能往存储里写文件。
         * 代价是平台重启前下发、重启后才传上来的附件会被拒（下发记录在内存里），需要时再打开。
         */
        private boolean acceptUnrequested = false;
        /** 单个附件上限，附件在内存里拼装。 */
        private DataSize maxFileSize = DataSize.ofMegabytes(64);
        /**
         * 所有连接正在拼装、等待存储的附件合计上限，0 表示 max(单个附件上限 × 4, 256MB)。
         * 附件端口不鉴权、存储慢时文件会留在内存里等，必须有总量上限。
         */
        private DataSize maxInFlight = DataSize.ofBytes(0);
    }

    @Data
    @EqualsAndHashCode(callSuper = true)
    @ToString(callSuper = true)
    public static class Energy extends Server {
        /** 数据里带有效定位时，同时发布位置事件（进轨迹、参与围栏判断）。 */
        private boolean publishLocation = true;

        public Energy() {
            this(0);
        }

        public Energy(int port) {
            this(port, 300);
        }

        public Energy(int port, int idleSeconds) {
            super(port, idleSeconds);
        }
    }


    /**
     * GB/T 28181 SIP 信令服务。服务编码、域、地址、端口在启动时读取（改了要重启）；默认密码、自动接入、
     * 位置订阅间隔随时生效。页面「国标接入」里改过的以页面为准（系统设置 {@code gb28181.*}）。
     */
    @Data
    public static class Gb28181 {
        private boolean enabled = true;
        /** 平台的 20 位 SIP 服务编码 */
        private String serverId = "34020000002000000001";
        /** SIP 域（10 位），也是注册鉴权的 realm；空表示取服务编码前 10 位 */
        private String domain = "3402000000";
        /** 设备访问平台用的地址，写进 Via、Contact；空表示用 vh.public-host */
        private String host = "";
        /** 只监听某个网卡地址，空表示全部 */
        private String bindAddress;
        /** UDP 和 TCP 共用的端口 */
        private int port = 5060;
        private boolean udp = true;
        private boolean tcp = true;
        /** 设备没有单独密码时用的注册密码。空表示没有单独密码的设备一律拒绝 */
        private String defaultPassword = "12345678";
        /** 未登记的设备凭默认密码注册成功后自动登记（关掉后只认国标设备页里录好的） */
        private boolean autoRegister = true;
        /** 注册挑战要求的摘要算法：MD5 或 SHA-256（设备在应答里声明的算法优先） */
        private String authAlgorithm = "MD5";
        /** 多久没有心跳（也没刷新注册）算离线，秒 */
        private int keepaliveTimeoutSeconds = 180;
        /** 设备上线后订阅移动位置的上报间隔，秒；0 不订阅 */
        private int positionInterval = 5;
        /** 移动位置订阅有效期，秒（到期前自动续订） */
        private int positionExpires = 3600;
        /** TCP 的 IO 线程数，0 表示 CPU 核数 × 2 */
        private int workerThreads;
    }
    @Data
    public static class RawLog {
        /** 每台终端在内存里保留的上下行报文条数。 */
        private int perTerminal = 50;
        /** 内存里最多保留多少台终端的报文，超过后淘汰最久没有报文的。 */
        private int maxTerminals = 20_000;
        /** 单条报文最多保留的字节数（多媒体、升级包分包只留开头）。 */
        private int maxFrameBytes = 1024;
        /** 全量抓包写盘的队列长度，写不过来时丢弃并计数。 */
        private int captureQueue = 10_000;
    }
}
