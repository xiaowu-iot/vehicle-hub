package io.github.xiaowuiot.vehicle.access.rawlog;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.device.RawMessageLog;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 原始报文记录：每台终端在内存里保留最近 N 条上下行帧，内存严格有界。
 * <ul>
 *   <li>每台终端一个定长环（超出丢最老的），每条最多保留 {@code maxFrameBytes} 字节；</li>
 *   <li>终端数量有上限，超过后按最近最少使用淘汰（Caffeine 的 W-TinyLFU，扫描型的垃圾连接不会挤掉活跃终端）；</li>
 *   <li>存原始字节，查询时才转十六进制（十六进制字符串的内存是字节的 4 倍）。</li>
 * </ul>
 * 写入发生在 Netty IO 线程，只做一次数组拷贝和一次短暂加锁；全量抓包的写盘交给 {@link CaptureWriter} 的后台线程。
 */
public class InMemoryRawMessageLog implements RawMessageLog, AutoCloseable {

    /** 国标 SIP 报文单条至少保留的字节数 */
    static final int SIP_FRAME_BYTES = 8192;

    private final int perTerminal;
    private final int maxFrameBytes;
    private final Cache<String, Ring> rings;
    private final CaptureWriter capture;
    private final Clock clock;

    public InMemoryRawMessageLog(int perTerminal, int maxTerminals, int maxFrameBytes, CaptureWriter capture, Clock clock) {
        this.perTerminal = Math.max(1, perTerminal);
        this.maxFrameBytes = Math.max(16, maxFrameBytes);
        this.rings = Caffeine.newBuilder().maximumSize(Math.max(1, maxTerminals)).build();
        this.capture = capture;
        this.clock = clock;
    }

    /**
     * 记录一帧。
     *
     * @param frame   整帧字节（808 为线路上的形式：含首尾 7E、已转义）；超长的只保留开头
     * @param problem 发现的问题，正常为空
     */
    public void record(String terminalId, Direction direction, Protocol protocol, int messageId, byte[] frame,
                       String problem) {
        if (terminalId == null || frame == null) {
            return;
        }
        // SIP 是文本，截在半截 XML 上就看不出设备回了什么，国标报文多留一些
        int limit = protocol == Protocol.GB28181 ? Math.max(maxFrameBytes, SIP_FRAME_BYTES) : maxFrameBytes;
        boolean truncated = frame.length > limit;
        Entry e = new Entry(clock.instant(), direction, protocol, messageId,
                truncated ? Arrays.copyOf(frame, limit) : frame, truncated, problem);
        rings.get(terminalId, k -> new Ring(perTerminal)).add(e);
        if (capture != null && capture.capturing(terminalId)) {
            // 抓包要完整内容，不截断
            capture.offer(terminalId, new Entry(e.time, direction, protocol, messageId, frame, false, problem).toMessage());
        }
    }

    @Override
    public List<RawMessage> recent(String terminalId, int limit) {
        Ring ring = rings.getIfPresent(terminalId);
        if (ring == null || limit <= 0) {
            return List.of();
        }
        return ring.newestFirst(limit).stream().map(Entry::toMessage).toList();
    }

    @Override
    public void setCapture(String terminalId, boolean enabled) {
        if (capture != null) {
            capture.setCapturing(terminalId, enabled);
        }
    }

    @Override
    public boolean capturing(String terminalId) {
        return capture != null && capture.capturing(terminalId);
    }

    /** 内存里有报文的终端数，监控和测试用。 */
    public long terminals() {
        rings.cleanUp();
        return rings.estimatedSize();
    }

    @Override
    public void close() {
        if (capture != null) {
            capture.close();
        }
    }

    private record Entry(Instant time, Direction direction, Protocol protocol, int messageId, byte[] data,
                         boolean truncated, String problem) {

        RawMessage toMessage() {
            return new RawMessage(time, direction, protocol, messageId, Values.hex(data) + (truncated ? "..." : ""),
                    problem);
        }
    }

    /** 定长环。锁的持有时间只有一次入队 / 拷贝，用 ReentrantLock 避免在虚拟线程上钉住载体线程。 */
    private static final class Ring {
        private final int capacity;
        private final ArrayDeque<Entry> entries;
        private final ReentrantLock lock = new ReentrantLock();

        Ring(int capacity) {
            this.capacity = capacity;
            this.entries = new ArrayDeque<>(capacity);
        }

        void add(Entry e) {
            lock.lock();
            try {
                if (entries.size() >= capacity) {
                    entries.pollFirst();
                }
                entries.addLast(e);
            } finally {
                lock.unlock();
            }
        }

        List<Entry> newestFirst(int limit) {
            lock.lock();
            try {
                List<Entry> list = new ArrayList<>(Math.min(limit, entries.size()));
                for (Iterator<Entry> it = entries.descendingIterator(); it.hasNext() && list.size() < limit; ) {
                    list.add(it.next());
                }
                return list;
            } finally {
                lock.unlock();
            }
        }
    }
}
