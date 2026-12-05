package io.github.xiaowuiot.vehicle.platform.openapi;

import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.video.VideoForwarding;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/**
 * 测试用的视频转发（真实实现在媒体模块）：和真实实现一样按当前身份检查终端的数据权限，返回固定格式的地址。
 */
@Component
class FakeVideoForwarding implements VideoForwarding {

    private final AccessGuard guard;

    FakeVideoForwarding(AccessGuard guard) {
        this.guard = guard;
    }

    @Override
    public ForwardPlay issue(String terminalId, int channel) {
        guard.checkTerminal(terminalId);
        String stream = terminalId + "_" + channel;
        return new ForwardPlay(terminalId, channel, "live/" + stream,
                Map.of("flv", "http://media.test/live/" + stream + ".live.flv?token=t"),
                Instant.parse("2030-01-01T00:00:00Z"));
    }
}
