package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 一个转发目标的运行时：终端号 → 上游链路。链路随终端上线建立、下线关闭；
 * 模块启动晚于终端上线、或目标是新加的，收到终端的第一帧时补建。
 */
final class ForwardRuntime {

    private final ForwardSpec.Target spec;
    private final ForwardSpec.Context ctx;
    private final Map<String, UpstreamLink> links = new ConcurrentHashMap<>();

    ForwardRuntime(ForwardSpec.Target spec, ForwardSpec.Context ctx) {
        this.spec = spec;
        this.ctx = ctx;
    }

    ForwardSpec.Target spec() {
        return spec;
    }

    /**
     * @param versionOf 按终端号查它在接入层登记的协议版本（只在新建链路时调用）
     */
    void onFrame(DeviceRef device, byte[] raw, int msgId, Instant at, Function<String, Jt808Version> versionOf) {
        String terminalId = device.terminalId();
        UpstreamLink link = links.get(terminalId);
        if (!spec.scope().matches(device)) {
            // 档案改了（换组织、解绑）不再在范围内：断开
            if (link != null) {
                remove(terminalId, Messages.get("forward.closeReason.outOfScope"));
            }
            return;
        }
        if (link == null) {
            if (!UpstreamLink.forwardable(terminalId)) {
                return;
            }
            link = links.computeIfAbsent(terminalId, k -> create(device, versionOf.apply(k)));
        } else if (!device.equals(link.device())) {
            link.updateDevice(device);
        }
        link.onTerminalFrame(raw, msgId, at);
    }

    void online(DeviceRef device, Jt808Version version) {
        if (spec.scope().matches(device) && UpstreamLink.forwardable(device.terminalId())) {
            links.computeIfAbsent(device.terminalId(), k -> create(device, version));
        }
    }

    void remove(String terminalId, String reason) {
        UpstreamLink link = links.remove(terminalId);
        if (link != null) {
            link.close(reason);
        }
    }

    /** 重连某台终端的链路：关掉，等下一帧或上线事件重建。 */
    boolean reconnect(String terminalId) {
        UpstreamLink link = links.remove(terminalId);
        if (link == null) {
            return false;
        }
        link.close(Messages.get("forward.closeReason.manual"));
        online(link.device(), null);
        return true;
    }

    void close(String reason) {
        links.values().forEach(l -> l.close(reason));
        links.clear();
    }

    int size() {
        return links.size();
    }

    long online() {
        return links.values().stream().filter(l -> l.state() == ForwardLinkStatus.State.ONLINE).count();
    }

    List<ForwardLinkStatus> statuses(Predicate<DeviceRef> visible) {
        return links.values().stream().filter(l -> visible.test(l.device())).map(UpstreamLink::status)
                .sorted(Comparator.comparing(ForwardLinkStatus::terminalId)).toList();
    }

    UpstreamLink link(String terminalId) {
        return links.get(terminalId);
    }

    private UpstreamLink create(DeviceRef device, Jt808Version version) {
        UpstreamLink link = new UpstreamLink(spec, ctx, device, version);
        link.start();
        return link;
    }
}
