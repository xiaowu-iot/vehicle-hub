package io.github.xiaowuiot.vehicle.platform.realtime;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.geo.CoordinateSystem;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一个 WebSocket 客户端：订阅条件 + 自己的发件箱。
 * <p>
 * 每个客户端一个虚拟线程负责发送，分发线程只往发件箱里放消息、从不阻塞；发件箱满了丢最旧的（实时数据只关心最新）。
 * 一个慢客户端最多拖住自己的那个虚拟线程，不影响别人。发送卡住超过时限由 {@link RealtimeHub} 巡检关闭。
 */
@Slf4j
public final class RealtimeClient {

    /** 发送一条消息（WebSocket 写出）；测试里可以换成内存实现。 */
    @FunctionalInterface
    public interface Sink {
        void send(String text) throws IOException;

        default void close(String reason) {
        }
    }

    /**
     * 登录用户。
     *
     * @param sessionId 登录会话，退出登录后连接会被巡检关闭
     */
    public record Viewer(long userId, String username, long orgId, boolean superAdmin, long sessionId) {
    }

    /**
     * 订阅条件。集合为空表示不限。
     */
    public record Filter(Set<Long> vehicleIds, Set<String> terminalIds, Set<EventType> events, CoordinateSystem coord) {

        static final Set<EventType> DEFAULT_EVENTS = Set.copyOf(EnumSet.of(EventType.LOCATION, EventType.DEVICE_ONLINE,
                EventType.DEVICE_OFFLINE, EventType.SAFETY_ALARM, EventType.ALARM_RAISED, EventType.ALARM_CLOSED));

        public static final Filter DEFAULT = new Filter(Set.of(), Set.of(), DEFAULT_EVENTS, CoordinateSystem.WGS84);

        public Filter {
            vehicleIds = vehicleIds == null ? Set.of() : Set.copyOf(vehicleIds);
            terminalIds = terminalIds == null ? Set.of() : Set.copyOf(terminalIds);
            events = events == null || events.isEmpty() ? DEFAULT_EVENTS : Set.copyOf(events);
            coord = coord == null ? CoordinateSystem.WGS84 : coord;
        }

        boolean accepts(EventType type, DeviceRef device) {
            return events.contains(type)
                    && (vehicleIds.isEmpty() || device.vehicleId() != null && vehicleIds.contains(device.vehicleId()))
                    && (terminalIds.isEmpty() || terminalIds.contains(device.terminalId()));
        }
    }

    private final String id;
    private final Viewer viewer;
    private final Sink sink;
    private final ArrayBlockingQueue<String> outbox;
    private final AtomicLong dropped = new AtomicLong();
    private final Thread sender;
    private volatile Filter filter = Filter.DEFAULT;
    private volatile long sendingSince;
    private volatile boolean open = true;

    public RealtimeClient(String id, Viewer viewer, Sink sink, int capacity) {
        this.id = id;
        this.viewer = viewer;
        this.sink = sink;
        this.outbox = new ArrayBlockingQueue<>(capacity);
        this.sender = Thread.ofVirtual().name("vh-ws-" + id).start(this::sendLoop);
    }

    public String id() {
        return id;
    }

    public Viewer viewer() {
        return viewer;
    }

    public Filter filter() {
        return filter;
    }

    public void filter(Filter f) {
        this.filter = f;
    }

    public long dropped() {
        return dropped.get();
    }

    public boolean open() {
        return open;
    }

    /** 放进发件箱；满了丢最旧的。从不阻塞。 */
    public void offer(String message) {
        if (!open) {
            return;
        }
        while (!outbox.offer(message)) {
            if (outbox.poll() != null && dropped.incrementAndGet() % 100 == 1) {
                log.debug("WebSocket 客户端 {}（{}）处理太慢，已丢弃 {} 条旧消息", id, viewer.username(), dropped.get());
            }
        }
    }

    /** 当前这条消息已经发了多久（毫秒），没在发送返回 0。 */
    long sendingMillis(long nowNanos) {
        long since = sendingSince;
        return since == 0 ? 0 : (nowNanos - since) / 1_000_000;
    }

    public void close(String reason) {
        if (!open) {
            return;
        }
        open = false;
        sender.interrupt();
        outbox.clear();
        sink.close(reason);
    }

    private void sendLoop() {
        while (open) {
            try {
                String message = outbox.poll(1, TimeUnit.SECONDS);
                if (message == null) {
                    continue;
                }
                sendingSince = System.nanoTime();
                sink.send(message);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (IOException | RuntimeException e) {
                log.debug("WebSocket 客户端 {} 发送失败，关闭连接：{}", id, e.toString());
                close("发送失败");
                return;
            } finally {
                sendingSince = 0;
            }
        }
    }
}
