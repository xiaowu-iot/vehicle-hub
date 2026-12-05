package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.protocol.jt1078.media.MediaStream;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 把协议库推来的数据（在 Netty IO 线程上、持有流的锁）转交给阻塞的输出端（Servlet 响应、WebSocket）。
 * <pre>
 * MediaStream ──write(ByteBuf)，不阻塞──▶ 有界队列（按字节计） ──虚拟线程──▶ ChunkSink（阻塞写）
 * </pre>
 * 队列满了 {@link #write} 返回 false，协议库会让这个观看者跳到下一个关键帧——慢的观看者只影响自己。
 * 一次把队列里积压的块合并成一次写，减少系统调用和 flush。
 */
@Slf4j
public final class ChunkPump implements MediaStream.Subscriber {

    /** 关闭信号：唤醒阻塞在队列上的发送线程。 */
    private static final ByteBuf POISON = Unpooled.EMPTY_BUFFER;
    private static final int MAX_BATCH = 64;

    /** 数据要写到哪里。在发送线程上调用，可以阻塞。 */
    public interface ChunkSink {
        void write(byte[] data) throws IOException;

        /** 发送线程结束时调用一次（正常结束、对端断开、流关闭）。 */
        void close();
    }

    private final String id;
    private final ChunkSink sink;
    private final long maxBytes;
    private final boolean coalesce;
    private final LinkedBlockingQueue<ByteBuf> queue = new LinkedBlockingQueue<>();
    private final AtomicLong queuedBytes = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile Runnable onClose = () -> {
    };

    /**
     * @param maxBytes 排队上限（字节）
     * @param coalesce 积压的块合并成一次写（HTTP 流）；false 则一块一写（WebSocket，一条消息一块）
     */
    public ChunkPump(String id, ChunkSink sink, long maxBytes, boolean coalesce) {
        this.id = id;
        this.sink = sink;
        this.maxBytes = maxBytes;
        this.coalesce = coalesce;
    }

    /** 启动发送线程。onClose 在发送线程结束时执行一次（归还观看名额）。 */
    public ChunkPump start(Runnable onClose) {
        this.onClose = onClose;
        Thread.ofVirtual().name("vh-media-out-" + id).start(this::run);
        return this;
    }

    @Override
    public boolean write(ByteBuf data) {
        int n = data.readableBytes();
        if (closed.get() || queuedBytes.addAndGet(n) > maxBytes) {
            if (!closed.get()) {
                queuedBytes.addAndGet(-n);
                dropped.incrementAndGet();
            }
            data.release();
            return false;
        }
        queue.offer(data);
        if (closed.get()) {
            // 和关闭赛跑：发送线程可能已经清空过队列，这里补一次，免得池化内存泄漏
            releaseQueued();
        }
        return true;
    }

    private void releaseQueued() {
        for (ByteBuf b; (b = queue.poll()) != null; ) {
            b.release();
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            queue.offer(POISON);
        }
    }

    @Override
    public String id() {
        return id;
    }

    public long dropped() {
        return dropped.get();
    }

    public boolean closed() {
        return closed.get();
    }

    private void run() {
        List<ByteBuf> batch = new ArrayList<>(MAX_BATCH);
        try {
            while (!closed.get()) {
                ByteBuf first = queue.poll(5, TimeUnit.SECONDS);
                if (first == null || first == POISON) {
                    continue;
                }
                batch.add(first);
                if (coalesce) {
                    queue.drainTo(batch, MAX_BATCH - 1);
                }
                sink.write(merge(batch));
            }
        } catch (IOException e) {
            log.debug("{} 对端已断开：{}", id, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("{} 发送失败", id, e);
        } finally {
            closed.set(true);
            batch.forEach(ByteBuf::release);
            releaseQueued();
            sink.close();
            onClose.run();
        }
    }

    private byte[] merge(List<ByteBuf> batch) {
        int total = 0;
        for (ByteBuf b : batch) {
            total += b.readableBytes();
        }
        byte[] out = new byte[total];
        int offset = 0;
        for (ByteBuf b : batch) {
            int n = b.readableBytes();
            if (b != POISON) {
                b.getBytes(b.readerIndex(), out, offset, n);
                b.release();
            }
            offset += n;
        }
        queuedBytes.addAndGet(-total);
        batch.clear();
        return out;
    }
}
