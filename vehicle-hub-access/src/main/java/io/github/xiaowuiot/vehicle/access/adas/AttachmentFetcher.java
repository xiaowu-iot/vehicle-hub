package io.github.xiaowuiot.vehicle.access.adas;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand.UploadAttachments;
import io.github.xiaowuiot.vehicle.core.event.EventBus;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.core.event.HubEvent.SafetyAlarmReported;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;

import java.time.Duration;
import java.util.function.IntSupplier;

/**
 * 收到带附件的主动安全报警时，自动下发 0x9208 让终端把附件传到附件服务。
 * <p>
 * 订阅总线而不是在接入链路里直接调用：下发指令要等应答，放在自己的消费线程里不占 IO 线程；
 * 也和指令网关解开了装配上的循环依赖（网关依赖 808 服务，808 服务依赖上行处理）。
 * <p>
 * 同一个报警终端会在开始、结束、补报的多条 0x0200 里重复带，按「终端号 + 报警标识号」在一个时间窗内去重；
 * 下发失败（离线、超时）的会移出去重表，下次再收到同一报警时重试。
 */
@Slf4j
public class AttachmentFetcher implements SmartLifecycle {

    private final EventBus bus;
    private final ObjectProvider<CommandGateway> gateway;
    private final String host;
    private final IntSupplier port;
    private final Cache<String, Boolean> requested;
    private volatile EventBus.Subscription subscription;

    public AttachmentFetcher(EventBus bus, ObjectProvider<CommandGateway> gateway, String host, IntSupplier port,
                             Duration dedupWindow) {
        this.bus = bus;
        this.gateway = gateway;
        this.host = host;
        this.port = port;
        this.requested = Caffeine.newBuilder().maximumSize(200_000).expireAfterWrite(dedupWindow).build();
    }

    void onEvent(HubEvent event) {
        if (event instanceof SafetyAlarmReported(var device, SafetyAlarm alarm, var position, var at)
                && alarm.attachmentCount() > 0 && alarm.alarmKey() != null) {
            fetch(device.terminalId(), alarm);
        }
    }

    private void fetch(String terminalId, SafetyAlarm alarm) {
        String key = terminalId + "/" + alarm.alarmKey();
        if (requested.asMap().putIfAbsent(key, Boolean.TRUE) != null) {
            return;
        }
        String alarmNo = AlarmKeys.newAlarmNo();
        gateway.getObject().send(terminalId, new UploadAttachments(host, port.getAsInt(), 0, alarm.alarmKey(), alarmNo))
                .whenComplete((reply, e) -> {
                    if (e != null || !reply.success()) {
                        requested.invalidate(key);
                        log.info("终端 {} 报警 {} 的附件上传指令未成功：{}", terminalId, alarm.typeName(),
                                e != null ? e.getMessage() : reply.status());
                    } else {
                        log.debug("终端 {} 报警 {} 已下发附件上传指令，报警编号 {}", terminalId, alarm.typeName(), alarmNo);
                    }
                });
    }

    @Override
    public void start() {
        subscription = bus.subscribe(EventBus.Spec.of("access-attachment-fetcher", EventType.SAFETY_ALARM)
                .capacity(4096).partitions(2), this::onEvent);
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

    /** 比接入服务早启动、晚停止：终端一连上来，订阅已经在了。 */
    @Override
    public int getPhase() {
        return DEFAULT_PHASE - 1;
    }
}
