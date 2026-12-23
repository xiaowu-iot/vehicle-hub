package io.github.xiaowuiot.vehicle.access.command;

import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 超时后才到的指令应答。
 * <p>
 * 指令等应答超时后，协议库就不再认这条指令的应答了，终端晚到的 0x0001 只在调试日志里留一行。
 * 有的终端要先去连下发的推流地址，连上或连不上之后才回 0x9101 的应答，经常比默认超时晚一点；
 * 这类应答（尤其是「失败」）正是排查问题最需要的线索，所以这里记下超时的指令，晚到的应答打一条 WARN。
 * <p>
 * 按「终端 + 指令消息 ID」匹配：同一终端同一种指令再次下发时，之前超时的记录作废（分不清是哪一次的应答）。
 * 记录只保留几分钟，数量有上限，不会因为终端一直不回而越积越多。
 */
@Slf4j
public class LateReplies {

    private static final Duration KEEP = Duration.ofMinutes(5);
    private static final int MAX = 10_000;

    private record Key(String terminalId, int messageId) {
    }

    private record TimedOut(String command, Instant sentAt, Instant timedOutAt) {
    }

    private final Map<Key, TimedOut> timedOut = new ConcurrentHashMap<>();
    private final Clock clock;

    public LateReplies(Clock clock) {
        this.clock = clock;
    }

    /** 下发前调用：同一种指令重新下发，旧的超时记录作废。 */
    void sending(String terminalId, int messageId) {
        timedOut.remove(new Key(terminalId, messageId));
    }

    /** 等应答超时时调用。 */
    void timedOut(String terminalId, int messageId, String command, Duration timeout) {
        Instant now = clock.instant();
        if (timedOut.size() >= MAX) {
            timedOut.values().removeIf(t -> t.timedOutAt().plus(KEEP).isBefore(now));
            if (timedOut.size() >= MAX) {
                return;
            }
        }
        timedOut.put(new Key(terminalId, messageId), new TimedOut(command, now.minus(timeout), now));
    }

    /**
     * 收到终端通用应答（0x0001）时调用，对应的指令之前超时了就打日志。
     *
     * @return 是不是一条迟到的应答
     */
    public boolean onGeneralReply(String terminalId, int replyMessageId, int result) {
        return onReply(terminalId, replyMessageId, resultName(result));
    }

    /**
     * 收到用专门的消息应答的结果（如 0x9205 的录像列表 0x1205）时调用，对应的指令之前超时了就打日志。
     *
     * @param requestMessageId 平台下发的指令
     * @param result           应答内容的简单说明，写进日志
     * @return 是不是一条迟到的应答
     */
    public boolean onReply(String terminalId, int requestMessageId, String result) {
        TimedOut t = timedOut.remove(new Key(terminalId, requestMessageId));
        if (t == null) {
            return false;
        }
        Instant now = clock.instant();
        if (t.timedOutAt().plus(KEEP).isBefore(now)) {
            return false;
        }
        double seconds = Duration.between(t.sentAt(), now).toMillis() / 1000.0;
        log.warn("终端 {} 在指令超时后才回了 0x{}（{}）的应答：{}，距下发 {} 秒。经常这样可以调大对应的指令超时（视频是 vh.media.command-timeout）",
                terminalId, hex(requestMessageId), t.command(), result, String.format("%.1f", seconds));
        return true;
    }

    int size() {
        return timedOut.size();
    }

    private static String hex(int messageId) {
        return String.format("%04X", messageId);
    }

    /** 0x0001 的结果码，见 JT/T 808 表「终端通用应答」。 */
    static String resultName(int result) {
        return switch (result) {
            case 0 -> "成功";
            case 1 -> "失败";
            case 2 -> "消息有误";
            case 3 -> "不支持";
            default -> "结果 " + result;
        };
    }
}
