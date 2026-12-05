package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.support.IntegrationTasks;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.vehicle.integration.support.VehicleScope;
import io.netty.channel.EventLoopGroup;

import java.time.Clock;
import java.util.function.Supplier;

/**
 * 转发运行时用到的不可变参数。
 */
final class ForwardSpec {

    private ForwardSpec() {
    }

    /**
     * 一个转发目标的参数。
     *
     * @param configVersion 目标记录的版本号：配置改了就重建这个目标的所有链路
     */
    record Target(long id, String name, String host, int port, ForwardVersion version, int heartbeatSeconds,
                  int cacheLimit, VehicleScope scope, long configVersion) {

        static Target of(ForwardTarget t) {
            return new Target(t.getId(), t.getName(), t.getHost(), t.getPort(), ForwardVersion.valueOf(t.getProtocolVersion()),
                    Math.max(10, t.getHeartbeatSeconds()), Math.max(0, t.getCacheLimit()),
                    VehicleScope.of(t.getScopeType(), t.getScopeIds(), t.isIncludeUnregistered()), t.getVersion());
        }
    }

    /**
     * 所有链路共用的东西。
     *
     * @param gateway  指令网关；本节点没有接入角色时返回 null，上游下发的指令回「不支持」
     * @param outbound 上游地址检查（防止转发目标被配置成内网地址）
     */
    record Context(EventLoopGroup group, IntegrationProperties.Forward props, Clock clock, IntegrationTasks tasks,
                   ForwardStore store, Supplier<CommandGateway> gateway, OutboundGuard outbound) {
    }
}
