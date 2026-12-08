package io.github.xiaowuiot.vehicle.integration.gb28181;

import io.github.xiaowuiot.vehicle.integration.support.ConfigChanged;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 启动时按数据库里启用的上级注册，停机时注销；后台改了配置（事务提交后）重新同步。
 */
@Slf4j
public class GbCascadeLifecycle implements SmartLifecycle {

    private final GbCascadeService service;
    private volatile boolean running;

    public GbCascadeLifecycle(GbCascadeService service) {
        this.service = service;
    }

    @Override
    public void start() {
        running = true;
        reload();
    }

    @Override
    public void stop() {
        running = false;
        service.close();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return DEFAULT_PHASE - 100;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onConfigChanged(ConfigChanged event) {
        if (event.area() == ConfigChanged.Area.GB28181_CASCADE && running) {
            reload();
        }
    }

    private void reload() {
        try {
            service.reload();
        } catch (RuntimeException e) {
            log.error("国标级联加载配置失败", e);
        }
    }
}
