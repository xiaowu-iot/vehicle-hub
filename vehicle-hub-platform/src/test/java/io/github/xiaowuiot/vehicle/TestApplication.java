package io.github.xiaowuiot.vehicle;

import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;

/**
 * 测试用应用入口（真实入口在 vehicle-hub-server）。提供可拨动的时钟和一个假的指令网关。
 */
@SpringBootApplication
public class TestApplication {

    @Bean
    MutableClock clock() {
        return new MutableClock(Instant.now());
    }

    /** 终端号以 138 开头的视为在线并成功应答，其余不在线。 */
    @Bean
    CommandGateway fakeCommandGateway() {
        return new CommandGateway() {
            @Override
            public CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command, Duration timeout) {
                if (!terminalId.startsWith("138")) {
                    return CompletableFuture.failedFuture(new BizException(CommonError.DEVICE_OFFLINE));
                }
                return CompletableFuture.completedFuture(new CommandReply(terminalId, 0x8300, 0x0001,
                        CommandReply.Status.SUCCESS, null, Instant.now()));
            }

            @Override
            public boolean sendOnly(String terminalId, DeviceCommand command) {
                return terminalId.startsWith("138");
            }
        };
    }

    /** 测试里可以往前拨的时钟。 */
    public static final class MutableClock extends Clock {
        private volatile Instant now;

        public MutableClock(Instant now) {
            this.now = now;
        }

        public void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
