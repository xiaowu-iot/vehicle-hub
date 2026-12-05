package io.github.xiaowuiot.vehicle.integration.support;

import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.util.concurrent.DefaultThreadFactory;

import java.util.concurrent.TimeUnit;

/**
 * 互联模块共用的 Netty IO 线程：808 转发的上千条上游连接、809 主从链路都挂在这一组线程上，
 * 不用每条链路一个线程池。
 */
public final class NettyResources implements AutoCloseable {

    private final EventLoopGroup group;

    public NettyResources(int threads) {
        this.group = new MultiThreadIoEventLoopGroup(Math.max(0, threads),
                new DefaultThreadFactory("vh-integration-io", true), NioIoHandler.newFactory());
    }

    public EventLoopGroup group() {
        return group;
    }

    @Override
    public void close() {
        group.shutdownGracefully(0, 3, TimeUnit.SECONDS).awaitUninterruptibly(5, TimeUnit.SECONDS);
    }
}
