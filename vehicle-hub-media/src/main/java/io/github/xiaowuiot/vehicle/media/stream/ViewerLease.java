package io.github.xiaowuiot.vehicle.media.stream;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一个观看者（或收听者）占的名额。连接断开、播放结束时归还，重复归还无副作用——
 * 归还可能同时来自客户端断开和流被关闭两条路。
 */
public final class ViewerLease implements AutoCloseable {

    private final StreamSession session;
    private final Runnable release;
    private final AtomicBoolean released = new AtomicBoolean();

    ViewerLease(StreamSession session, Runnable release) {
        this.session = session;
        this.release = release;
    }

    public StreamSession session() {
        return session;
    }

    @Override
    public void close() {
        if (released.compareAndSet(false, true)) {
            release.run();
        }
    }
}
