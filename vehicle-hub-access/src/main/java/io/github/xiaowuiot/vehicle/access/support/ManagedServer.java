package io.github.xiaowuiot.vehicle.access.support;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;

/**
 * 接入服务的生命周期：容器全部就绪后才开始监听，停机时最先停。
 * <p>
 * phase 取最大值：启动最晚（平台、总线订阅者都准备好了才放终端进来），停止最早（先不再接收新连接、关闭会话，
 * 再轮到 Web、总线、数据库）。停止的具体顺序（先关监听、再关会话、最后关线程池）由协议库的 TcpServer 保证。
 */
@Slf4j
public abstract class ManagedServer implements SmartLifecycle {

    private volatile boolean running;

    /** 日志里显示的名字。 */
    public abstract String name();

    protected abstract void doStart() throws InterruptedException;

    protected abstract void doStop();

    @Override
    public final void start() {
        try {
            doStart();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(name() + "启动被中断", e);
        }
        running = true;
    }

    @Override
    public final void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            doStop();
        } catch (RuntimeException e) {
            log.warn("{}停止时出错", name(), e);
        }
    }

    @Override
    public final boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return DEFAULT_PHASE;
    }
}
