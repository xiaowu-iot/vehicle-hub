package io.github.xiaowuiot.vehicle.media.gb28181;

import io.github.xiaowuiot.vehicle.core.device.Protocol;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.gb28181.GbReport;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.Set;

/**
 * 接入角色发来的国标事件 → 点播清理：设备挂断（BYE）、设备下线。媒体和接入可能不在一个进程，所以走总线。
 */
public class GbMediaEvents implements SmartLifecycle {

    private final EventBus bus;
    private final GbPlayManager manager;
    private volatile EventBus.Subscription subscription;

    public GbMediaEvents(EventBus bus, GbPlayManager manager) {
        this.bus = bus;
        this.manager = manager;
    }

    void onEvent(HubEvent event) {
        switch (event) {
            case HubEvent.GbDeviceReported r when r.report() instanceof GbReport.InviteEnded ended ->
                    manager.deviceBye(ended.callId());
            case HubEvent.DeviceDisconnected d when d.protocol() == Protocol.GB28181 ->
                    manager.deviceOffline(d.device().terminalId());
            default -> {
                // 其余国标上报（注册、目录）和点播无关
            }
        }
    }

    @Override
    public void start() {
        subscription = bus.subscribe(EventBus.Spec.of("media-gb28181", EventType.GB28181, EventType.DEVICE_OFFLINE)
                .capacity(1024), this::onEvent);
    }

    @Override
    public void stop() {
        EventBus.Subscription s = subscription;
        subscription = null;
        if (s != null) {
            s.close(Duration.ofSeconds(2));
        }
    }

    @Override
    public boolean isRunning() {
        return subscription != null;
    }
}
