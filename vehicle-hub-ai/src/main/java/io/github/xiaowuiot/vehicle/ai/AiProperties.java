package io.github.xiaowuiot.vehicle.ai;

import io.github.xiaowuiot.vehicle.platform.common.OutboundAddressPolicy;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * AI 与 Agent 配置 {@code vh.ai.*}。默认整体关闭；模型（地址、key、模型名）不在这里配，由管理员在后台填，加密存库。
 */
@Data
@ConfigurationProperties(prefix = "vh.ai")
public class AiProperties {

    /** 总开关。关闭时所有 AI 接口返回「未启用」，后台任务不运行，平台其他功能不受影响。 */
    private boolean enabled = false;

    private Model model = new Model();
    private Agent agent = new Agent();
    private Action action = new Action();
    private Review review = new Review();
    private Report report = new Report();
    private Patrol patrol = new Patrol();
    private PostQuery postQuery = new PostQuery();
    private Mcp mcp = new Mcp();

    /** 调用日志、工具日志保留天数。 */
    private int logRetentionDays = 30;

    /**
     * 模型接口地址的出站检查（防 SSRF）：默认不允许指向本机和内网。本机或内网部署的模型（如 Ollama）
     * 在这里放行，例如 {@code allowed-hosts: [localhost, 127.0.0.1]}。
     */
    private OutboundAddressPolicy.Settings outbound = new OutboundAddressPolicy.Settings();

    @Data
    public static class Model {
        /** 同时进行的模型调用上限：模型接口按并发计费 / 限流，超出的排队。 */
        private int maxConcurrency = 4;
        /** 排队最多等多久，超过返回「模型繁忙」。 */
        private Duration acquireTimeout = Duration.ofSeconds(30);
        /** 一次调用最多尝试几次（只对超时、429、5xx 这类可重试错误重试）。 */
        private int maxAttempts = 3;
        /** 第一次重试前等待，之后翻倍。 */
        private Duration retryBackoff = Duration.ofSeconds(1);
        private Duration maxRetryBackoff = Duration.ofSeconds(20);
        /** 建立连接的超时；整个调用的超时在模型档案里配。 */
        private Duration connectTimeout = Duration.ofSeconds(10);
    }

    @Data
    public static class Agent {
        /** 一轮对话里模型调用的最大次数（每次可能带若干工具调用）。 */
        private int maxSteps = 8;
        /** 一轮对话的 token 预算（输入 + 输出累计），超过就停。 */
        private long tokenBudget = 200_000;
        /** 一轮对话的总时长上限。 */
        private Duration timeout = Duration.ofMinutes(5);
        /** 带给模型的历史消息条数上限。 */
        private int historyMessages = 40;
        /** 单个工具结果给模型看的最大字符数。 */
        private int toolResultMaxChars = 8000;
    }

    @Data
    public static class Action {
        /** 待确认动作的有效期，过期自动作废。 */
        private Duration ttl = Duration.ofMinutes(30);
    }

    @Data
    public static class Review {
        /** 主动安全附件收齐后自动复核。 */
        private boolean enabled = true;
        /** 最后一个附件到达后再等多久认为「收齐」（终端上报的附件数不准时兜底）。 */
        private Duration settleDelay = Duration.ofSeconds(20);
        /** 一次复核最多带几张图。 */
        private int maxImages = 4;
        /** 单张图片上限，超过的不送模型。 */
        private long maxImageBytes = 5L * 1024 * 1024;
        /** 等待复核的报警上限，超过时丢最早的（防止模型挂了内存涨）。 */
        private int maxPending = 5000;
        /** 高置信度误报自动标记（只在复核表里标记，不改报警记录）。 */
        private boolean autoMarkFalseAlarm = false;
        /** 自动标记的最低置信度。 */
        private double autoMarkMinConfidence = 0.9;
        /** 主动安全报警级别达到这个值视为紧急，永不自动标记（终端级别 1 一级 2 二级）。 */
        private int emergencySafetyLevel = 2;
    }

    @Data
    public static class Report {
        /** 定时生成安全日报（统计前一天）。 */
        private boolean enabled = true;
        /** 生成时间，按 {@code vh.zone} 时区。 */
        private String cron = "0 30 7 * * *";
    }

    @Data
    public static class Patrol {
        private boolean enabled = true;
        /** 巡检间隔。 */
        private Duration interval = Duration.ofMinutes(10);
        /** 在线率比上次巡检下降超过这个比例（绝对值）报警。 */
        private double onlineDropRatio = 0.2;
        /** 车辆少于这个数不判在线率（样本太小没意义）。 */
        private int minVehicles = 10;
        /** 同一终端型号在一个巡检周期内掉线并且仍未恢复的数量达到这个值报警。 */
        private int batchOfflineMin = 5;
        /** 推送目标连续失败次数达到这个值报警。 */
        private int pushFailureThreshold = 5;
        /** 数据目录所在磁盘可用空间低于这个比例报警，低于一半时为严重。 */
        private double diskMinFreeRatio = 0.1;
    }

    @Data
    public static class PostQuery {
        /** 收到 809 查岗后自动起草回答（作为待确认动作，值班员确认后才发出）。 */
        private boolean enabled = true;
        /** 多久检查一次新的查岗。 */
        private Duration pollInterval = Duration.ofSeconds(15);
    }

    @Data
    public static class Mcp {
        /** MCP Server（{@code /mcp}）开关，还要求 {@code vh.ai.enabled=true}。 */
        private boolean enabled = true;
        /** 允许的浏览器来源（Origin 头）。桌面端 / 命令行客户端不带 Origin，不受影响；带了不在名单里的拒绝，防 DNS 重绑定。 */
        private List<String> allowedOrigins = new ArrayList<>();
    }
}
