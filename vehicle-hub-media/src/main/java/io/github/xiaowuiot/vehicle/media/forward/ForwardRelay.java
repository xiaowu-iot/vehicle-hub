package io.github.xiaowuiot.vehicle.media.forward;

import io.github.xiaowuiot.protocol.jt1078.media.rtmp.RtmpPublisher;
import io.github.xiaowuiot.protocol.jt1078.media.rtmp.RtmpRelay;
import io.github.xiaowuiot.vehicle.media.relay.RtmpRelayListener.RelayStatus;
import io.github.xiaowuiot.vehicle.media.stream.CloseReason;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.stream.StreamListener;
import io.github.xiaowuiot.vehicle.media.stream.StreamSession;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 视频转发的 RTMP 推流：只推 {@link ForwardManager} 正在持有的流，推到设置里的 ZLMediaKit。
 * <p>
 * 和 {@code vh.media.relay}（把所有流都转推出去）是两个独立的协议库 {@link RtmpRelay} 实例，互不影响。
 * 持有开始时终端已经在推就马上推；还没推上来则等 {@link #onPublish}（含终端断线重连）。流关闭时停推并忘掉这路流——
 * 之后平台里有人重新打开同一路流，不会被误推出去。
 */
public class ForwardRelay implements StreamListener, AutoCloseable {

    private final Supplier<ForwardSettings> settings;
    private final RtmpRelay relay;
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    public ForwardRelay(Supplier<ForwardSettings> settings) {
        this.settings = settings;
        this.relay = new RtmpRelay(this::targetOf);
    }

    /** 开始转推这路流（终端还没推上来则等推流）。 */
    void start(StreamSession session) {
        active.add(session.id().toString());
        if (session.publishing()) {
            attach(session);
        }
    }

    void stop(StreamId id) {
        active.remove(id.toString());
        relay.stop(id.toString());
    }

    public Optional<RelayStatus> status(StreamId id) {
        RtmpPublisher p = relay.get(id.toString());
        return p == null ? Optional.empty()
                : Optional.of(new RelayStatus(p.getState().name(), p.getLastError(), p.getBytesOut()));
    }

    @Override
    public void onPublish(StreamSession session) {
        if (active.contains(session.id().toString())) {
            attach(session);
        }
    }

    @Override
    public void onClosed(StreamSession session, CloseReason reason) {
        stop(session.id());
    }

    @Override
    public void close() {
        relay.shutdown();
    }

    private void attach(StreamSession session) {
        relay.setAudio(settings.get().audio());
        relay.attach(session.media());
    }

    /** 流标识 → 推流地址；不是正在转发的流返回 null（协议库据此不推）。 */
    private String targetOf(String key) {
        return active.contains(key) ? ForwardUrls.pushUrl(settings.get(), StreamId.parse(key)) : null;
    }
}
