package io.github.xiaowuiot.vehicle.access.command;

import io.github.xiaowuiot.protocol.jt808.Jt808Message;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 查询录像（0x9205）时，等终端在通用应答之后再上传的录像列表（0x1205）。
 * <p>
 * 标准里 0x9205 直接用 0x1205 应答，但有的终端先回一条 0x0001「成功」，过一会儿才上传列表。协议库收到第一条应答
 * 就结束等待，后到的列表没人接，页面会显示「没有录像」。所以下发前先登记，收到「成功」后按流水号接着等列表。
 */
public class ResourceListWaits {

    /** 一次等待里最多暂存几条流水号不同的列表，正常只有一条。 */
    private static final int MAX_STASHED = 16;

    private final Map<String, Set<Wait>> waits = new ConcurrentHashMap<>();

    /** 下发之前登记，列表比「开始等」先到也不会漏；用完要关。 */
    Wait open(String terminalId) {
        Wait wait = new Wait(terminalId);
        waits.compute(terminalId, (id, set) -> {
            Set<Wait> s = set == null ? ConcurrentHashMap.newKeySet() : set;
            s.add(wait);
            return s;
        });
        return wait;
    }

    /** 收到终端的 0x1205 时调用；没有人在等就忽略。 */
    public void onList(String terminalId, int replySerialNo, Jt808Message message) {
        Set<Wait> set = waits.get(terminalId);
        if (set != null) {
            set.forEach(w -> w.offer(replySerialNo, message));
        }
    }

    int size() {
        return waits.size();
    }

    final class Wait implements AutoCloseable {
        private final String terminalId;
        private final Map<Integer, CompletableFuture<Jt808Message>> bySerial = new ConcurrentHashMap<>();

        private Wait(String terminalId) {
            this.terminalId = terminalId;
        }

        private void offer(int serialNo, Jt808Message message) {
            if (bySerial.size() < MAX_STASHED || bySerial.containsKey(serialNo)) {
                list(serialNo).complete(message);
            }
        }

        /** @param serialNo 下发 0x9205 的流水号，即 0x1205 里的应答流水号 */
        CompletableFuture<Jt808Message> list(int serialNo) {
            return bySerial.computeIfAbsent(serialNo, s -> new CompletableFuture<>());
        }

        @Override
        public void close() {
            waits.computeIfPresent(terminalId, (id, set) -> {
                set.remove(this);
                return set.isEmpty() ? null : set;
            });
        }
    }
}
