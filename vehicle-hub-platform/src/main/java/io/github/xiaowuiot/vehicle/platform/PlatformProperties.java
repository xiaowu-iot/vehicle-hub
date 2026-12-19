package io.github.xiaowuiot.vehicle.platform;

import io.github.xiaowuiot.vehicle.platform.common.OutboundAddressPolicy;
import io.github.xiaowuiot.vehicle.platform.device.RegistrationPolicy;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 平台模块配置 {@code vh.platform.*}。默认值即推荐值，部署时一般不用改。
 */
@Data
@ConfigurationProperties(prefix = "vh.platform")
public class PlatformProperties {

    private Security security = new Security();
    private Web web = new Web();
    private Registration registration = new Registration();
    private Directory directory = new Directory();
    private Shadow shadow = new Shadow();
    private Realtime realtime = new Realtime();
    private Track track = new Track();
    private Command command = new Command();
    private Retention retention = new Retention();
    private Alarm alarm = new Alarm();
    private Fence fence = new Fence();
    private Notify notify = new Notify();
    private Report report = new Report();
    private Ota ota = new Ota();
    private OpenApi openApi = new OpenApi();

    @Data
    public static class Security {
        /** JWT 签名密钥（Base64，至少 32 字节）。不配置时首次启动随机生成，存到 {vh.data-dir}/keys/jwt.key */
        private String jwtSecret;
        private String issuer = "vehicle-hub";
        private Duration accessTokenTtl = Duration.ofHours(2);
        private Duration refreshTokenTtl = Duration.ofDays(7);
        /** 同一账号连续输错几次后锁定 */
        private int maxFailedAttempts = 5;
        private Duration lockDuration = Duration.ofMinutes(15);
        /** 同一 IP 在锁定时长内最多失败几次（不分账号），防止撞库 */
        private int maxFailuresPerIp = 50;
        /** 用户权限缓存时间：角色改了之后最迟这么久生效（本节点立即生效） */
        private Duration authorityCacheTtl = Duration.ofMinutes(1);
        /** 首次启动建 admin 时用的密码；空表示随机生成并只在启动日志打印一次 */
        private String bootstrapAdminPassword;
    }

    @Data
    public static class Web {
        /** 允许跨域的前端地址（开发时 Vite 默认端口） */
        private List<String> corsAllowedOrigins = new ArrayList<>(List.of("http://localhost:5173"));
    }

    @Data
    public static class Registration {
        /** 未登记终端注册时的处理策略；系统设置里改过的以设置为准 */
        private RegistrationPolicy policy = RegistrationPolicy.AUTO;
        /** 自动建档挂到哪个组织 */
        private long defaultOrgId = 1L;
        /** 已注册过的终端再次注册时是否返回原鉴权码；关闭时只在首次注册后的窗口期内返回，防止知道终端号就能冒充 */
        private boolean revealExistingAuthCode = false;
        private Duration reRegisterWindow = Duration.ofMinutes(10);
        /**
         * 待审核注册最多保留多少条（REVIEW 策略）。端口对公网时，伪造的终端号能把待审核表灌满；
         * 到上限后新的未登记终端不再记录（已在列表里的照常更新），审核或删掉一些后恢复。0 表示不限
         */
        private int maxPending = 1000;
    }

    @Data
    public static class Directory {
        private long maximumSize = 200_000;
        /** 兜底过期时间：集群部署时别的节点改了台账，本节点最迟这么久后看到 */
        private Duration expireAfterWrite = Duration.ofMinutes(30);
    }

    @Data
    public static class Shadow {
        /** 设备影子批量落库间隔 */
        private Duration flushInterval = Duration.ofSeconds(5);
        private int partitions = 4;
        private int queueCapacity = 50_000;
    }

    @Data
    public static class Realtime {
        /** 同一辆车在这个窗口内的多次位置合并成一次推送 */
        private Duration mergeWindow = Duration.ofSeconds(1);
        /** 单个连接发送超过这个时间算慢客户端 */
        private Duration sendTimeLimit = Duration.ofSeconds(10);
        /** 单个连接待发缓冲上限，超过后丢最旧的消息 */
        private int bufferSizeLimit = 512 * 1024;
        private int maxSessions = 2000;
    }

    @Data
    public static class Track {
        /** 一批最多写多少个点（多行 insert） */
        private int batchSize = 500;
        private int writerPartitions = 2;
        private int queueCapacity = 100_000;
        /** 轨迹按月分表，保留多少个月 */
        private int retentionMonths = 12;
        /** 一次查询最大时间跨度 */
        private Duration maxQuerySpan = Duration.ofDays(31);
        private int maxQueryPoints = 100_000;
        /** 速度低于阈值且持续时长超过这个值算一次停留 */
        private Duration stopMinDuration = Duration.ofMinutes(3);
        private double stopSpeedThreshold = 1.0;
        /** 两点间推算速度超过这个值视为漂移点 */
        private double driftSpeedKmh = 160;
        /**
         * 轨迹点同时存附加信息（油量、记录仪速度、信号、卫星数，其余附加信息存 JSON），历史数据查询能看到。
         * 附加信息多的终端会让轨迹表明显变大，不需要的部署可以关掉，只存轨迹字段
         */
        private boolean storeExtras = true;
    }

    @Data
    public static class Command {
        private Duration defaultTimeout = Duration.ofSeconds(10);
        private Duration maxTimeout = Duration.ofSeconds(60);
    }

    @Data
    public static class Retention {
        private int auditLogDays = 180;
        private int loginLogDays = 180;
        private int onlineLogDays = 90;
        private int commandRecordDays = 90;
        private int energyRecordDays = 30;
        /**
         * 主动安全报警附件（照片、视频片段）保留天数，到期删存储里的文件和附件记录；0 表示不清理。
         * 车多时附件是硬盘占用的大头，按硬盘容量调小（如 30~90 天）
         */
        private int attachmentDays = 365;
        /** 终端上传的多媒体（0x0801 拍照、录音、录像）保留天数，到期删文件和记录；0 表示不清理 */
        private int mediaDays = 365;
    }

    @Data
    public static class Alarm {
        /** 报警引擎并行分区数（按终端号分区，同一终端顺序处理） */
        private int partitions = 4;
        private int queueCapacity = 100_000;
        /** 报警批量落库：一批最多多少条、最长攒多久 */
        private int writeBatchSize = 500;
        private Duration writeLinger = Duration.ofMillis(300);
        /** 持续中的报警多久把最新位置、持续时间写一次库（结束时一定会写） */
        private Duration progressInterval = Duration.ofSeconds(30);
        /** 定时检查（离线超时、主动安全报警自动结束）的间隔 */
        private Duration tickInterval = Duration.ofSeconds(30);
        /** 只有开始、迟迟没有结束标志的主动安全报警，超过这么久没有新消息自动结束 */
        private Duration safetyAutoClose = Duration.ofMinutes(10);
        /** 超速结束要降到限速以下多少（km/h），避免在限速附近来回跳出一串报警 */
        private double overspeedHysteresis = 3;
        /** 规则、围栏全量重编译的兜底间隔：集群下别的节点改了规则，本节点最迟这么久生效 */
        private Duration ruleRefreshInterval = Duration.ofMinutes(2);
        /** 报警详情里带的轨迹片段：报警前后各多少时间、最多多少点、最长跨度 */
        private Duration trackPadding = Duration.ofMinutes(2);
        private int trackMaxPoints = 2000;
        private Duration trackMaxSpan = Duration.ofHours(6);
        /** 报警记录保留天数，0 表示不清理 */
        private int retentionDays = 365;
    }

    @Data
    public static class Fence {
        /** 空间索引网格边长（度），0.01 度约 1 公里 */
        private double gridSize = 0.01;
        /** 一个围栏最多占多少个网格，更大的围栏进「大围栏」列表，只用外包矩形预筛 */
        private int maxCellsPerFence = 4096;
        /** 下发到终端时等应答的超时 */
        private Duration commandTimeout = Duration.ofSeconds(15);
    }

    @Data
    public static class Notify {
        /** 同时在发的外部通知上限 */
        private int maxConcurrent = 16;
        private int queueCapacity = 10_000;
        private Duration httpTimeout = Duration.ofSeconds(5);
        /** 失败重试次数（不含第一次）和首次退避，之后每次翻倍 */
        private int maxRetries = 2;
        private Duration retryBackoff = Duration.ofSeconds(2);
        /** 邮件发件人，空时用 spring.mail.username */
        private String mailFrom;
        private int recordRetentionDays = 90;
        /** 渠道地址的出站检查：默认不允许 Webhook 指向本机和内网（防 SSRF），内网部署的接收端加白名单 */
        private OutboundAddressPolicy.Settings outbound = new OutboundAddressPolicy.Settings();
    }

    @Data
    public static class Report {
        /** 每天几点汇总前一天的数据（业务时区） */
        private String dailyCron = "0 20 0 * * *";
        /** 同时计算几辆车 */
        private int parallelism = 4;
        /** 相邻两点间隔超过这么久不计入行驶 / 在线时长（断线、盲区） */
        private Duration maxPointGap = Duration.ofMinutes(5);
        /** 报表一次最多查询多少天 */
        private int maxQueryDays = 366;
        /** 白天定时刷新今天的日统计（首页趋势和大屏的今日里程用），关闭后今天的数据要等第二天凌晨 */
        private boolean todayRefresh = true;
        /** 刷新今天日统计的间隔 */
        private Duration todayRefreshInterval = Duration.ofMinutes(10);
    }

    @Data
    public static class Ota {
        /** 升级包大小上限 */
        private long maxPackageBytes = 32L * 1024 * 1024;
        /** 一个任务默认同时给几台终端下发 */
        private int defaultConcurrency = 10;
        private int maxConcurrency = 100;
        /** 等终端应答升级包的超时（808 分包下发，大包要更久） */
        private Duration commandTimeout = Duration.ofMinutes(3);
    }

    @Data
    public static class OpenApi {
        /** 令牌默认限流（每分钟请求数），令牌上可以单独设置 */
        private int defaultRateLimit = 600;
        /** 增量拉取报警时只返回这么久之前产生的，保证游标之前的报警都已落库，不会漏 */
        private Duration alarmCursorLag = Duration.ofSeconds(5);
        /** 批量查最新位置一次最多多少辆 */
        private int maxPositions = 500;
    }
}
