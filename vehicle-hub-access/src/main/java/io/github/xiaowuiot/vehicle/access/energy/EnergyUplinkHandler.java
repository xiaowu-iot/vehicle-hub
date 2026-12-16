package io.github.xiaowuiot.vehicle.access.energy;

import io.github.xiaowuiot.protocol.codec.proxy.RealAddress;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import io.github.xiaowuiot.protocol.codec.session.Session;
import io.github.xiaowuiot.protocol.codec.util.RateLimitedLog;
import io.github.xiaowuiot.protocol.gb32960.GbFrame;
import io.github.xiaowuiot.protocol.gb32960.server.Gb32960Listener;
import io.github.xiaowuiot.vehicle.access.session.DeviceResolver;
import io.github.xiaowuiot.vehicle.access.session.SessionEventPublisher;
import io.github.xiaowuiot.vehicle.access.support.Values;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.EnergyReported;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.LocationReported;
import io.github.xiaowuiot.vehicle.core.model.Position;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 32960 / HJ 1239 / HJ 1322 上行 → 总线事件：登入、登出 → {@link EnergyReported}，实时 / 补发数据 → {@link EnergyReported}
 * （带有效定位时再发 {@link LocationReported}），HJ 1239 / HJ 1322 的拆除报警、激活信息 → {@link EnergyReported}。
 * <p>
 * 应答由协议库的 {@code Gb32960Server} 在返回的 future 成功后统一发：登入、登出、心跳回成功，校时带平台北京时间，
 * 登出应答之后注销会话；实时、补发标准里不要求应答；HJ 1239 / HJ 1322 只回校时。这里只做内存转换和 {@link EventBus#publish}，不阻塞，立即返回成功。
 * 解析出错（厂家字段不规范）把原因和原始数据交出去，照常应答：重传同样的数据也解析不了。
 * <p>
 * 在 IO 线程里调用，无状态，所有连接共用一个实例。
 */
@Slf4j
@RequiredArgsConstructor
public class EnergyUplinkHandler implements Gb32960Listener {

    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);
    private static final RateLimitedLog FAILURE_LOG =
            new RateLimitedLog(LoggerFactory.getLogger(EnergyUplinkHandler.class), 1000);

    /** 会话属性：上线事件已发过。会话第一次交到这里时发（登入或没登入直接发数据都一样）。 */
    private static final String ANNOUNCED = "vh.access.announced";

    private final EnergyDialect dialect;
    private final boolean publishLocation;
    private final SessionEventPublisher sessionEvents;
    private final DeviceResolver resolver;
    private final EventBus bus;
    private final ZoneId zone;
    private final Clock clock;

    @Override
    public CompletionStage<Void> onFrame(Session session, GbFrame frame) {
        if (session == null) {
            // 旁路已为没登入的数据建好会话，到不了这里
            return DONE;
        }
        announce(session);
        if (dialect.hasResponseFlag() && !frame.isRequest()) {
            // 车辆对平台下行命令的应答，目前平台不主动下发，忽略（HJ 1239 / HJ 1322 的帧头没有应答标志，不走这里）
            return DONE;
        }
        Instant now = clock.instant();
        DeviceRef device = resolver.vin(frame.vin);
        try {
            switch (dialect.command(frame.command)) {
                case LOGIN -> {
                    log.info("{} 车辆登入 {}（{}）", dialect.serverName(), frame.vin,
                            Values.address(RealAddress.of(session.getChannel())));
                    publish(device, frame, dialect.decodeLogin(frame.data), null, now);
                }
                case LOGOUT -> {
                    // 协议库回完应答就注销会话，下线事件里带上这个原因
                    session.getChannel().attr(SessionEventPublisher.OFFLINE_REASON).set(Messages.get("access.session.vehicleLogout"));
                    publish(device, frame, EnergyDialect.decodeLogout(frame.data), null, now);
                }
                case HEARTBEAT, TIME_SYNC -> {
                    // 只需要应答，协议库处理
                }
                case REALTIME, REISSUE -> onRealtime(device, frame, now);
                case OTHER -> onOther(device, frame, now);
            }
        } catch (RuntimeException e) {
            FAILURE_LOG.warn("数据解析失败", session + " " + frame, e);
            publish(device, frame, Map.of("error", String.valueOf(e.getMessage()), "payloadHex", Values.hex(frame.data)),
                    null, now);
        }
        return DONE;
    }

    /** 会话属性在 IO 线程上读写，同一条连接的帧都在同一个线程上，不需要同步。 */
    private void announce(Session session) {
        if (session.getAttribute(ANNOUNCED) == null) {
            session.setAttribute(ANNOUNCED, Boolean.TRUE);
            sessionEvents.online(session);
        }
    }

    private void onOther(DeviceRef device, GbFrame frame, Instant now) {
        EnergyDialect.Other other = frame.encryption == GbFrame.PLAIN ? dialect.decodeOther(frame.command, frame.data) : null;
        if (other == null) {
            log.debug("{} {} 未处理的命令 0x{}", dialect.serverName(), frame.vin, Integer.toHexString(frame.command));
            return;
        }
        Instant collectedAt = other.collectedAt() == null ? null : other.collectedAt().atZone(zone).toInstant();
        publish(device, frame, other.data(), collectedAt, now);
    }

    private void onRealtime(DeviceRef device, GbFrame frame, Instant now) {
        if (frame.encryption != GbFrame.PLAIN) {
            // 加密的数据单元需要和车企约定密钥，这里不解，原样交出去
            publish(device, frame, Map.of("encryption", frame.encryption, "payloadHex", Values.hex(frame.data)), null, now);
            return;
        }
        EnergyDialect.Realtime r = dialect.decodeRealtime(frame.data);
        Instant collectedAt = r.collectedAt() == null ? now : r.collectedAt().atZone(zone).toInstant();
        publish(device, frame, r.data(), collectedAt, now);
        if (publishLocation && r.fix() != null) {
            // 轨迹点时间用这个位置自己的采集时间（HJ 1239 是位置所在数据流的采集时间），不是发送时间
            Instant gpsTime = r.fix().time() == null ? collectedAt : r.fix().time().atZone(zone).toInstant();
            Position position = Position.builder()
                    .lng(r.fix().lng())
                    .lat(r.fix().lat())
                    .speed(r.fix().speed())
                    .mileage(r.fix().mileage())
                    .gpsTime(gpsTime)
                    // 状态位 bit1：已定位
                    .statusFlags(0b10)
                    .build();
            boolean replay = dialect.command(frame.command) == EnergyDialect.Command.REISSUE;
            bus.publish(new LocationReported(device, position, replay, now));
        }
    }

    private void publish(DeviceRef device, GbFrame frame, Map<String, Object> data, Instant collectedAt, Instant now) {
        bus.publish(new EnergyReported(device, protocol(), frame.vin, frame.command, data,
                collectedAt != null ? collectedAt : now, now));
    }

    private Protocol protocol() {
        return dialect.protocol().protocol();
    }
}
