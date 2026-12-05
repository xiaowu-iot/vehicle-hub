package io.github.xiaowuiot.vehicle.media.support;

import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** 记录下发的指令，按需返回应答。默认一律成功。 */
public final class FakeCommandGateway implements CommandGateway {

    public record Sent(String terminalId, DeviceCommand command, boolean waitReply) {
    }

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private volatile Function<DeviceCommand, CompletableFuture<CommandReply>> responder =
            c -> CompletableFuture.completedFuture(reply(CommandReply.Status.SUCCESS, null));

    public static CommandReply reply(CommandReply.Status status, Object body) {
        return new CommandReply("t", 0x9101, 0x0001, status, body, Instant.EPOCH);
    }

    public void respond(Function<DeviceCommand, CompletableFuture<CommandReply>> responder) {
        this.responder = responder;
    }

    @Override
    public CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command, Duration timeout) {
        sent.add(new Sent(terminalId, command, true));
        return responder.apply(command);
    }

    @Override
    public boolean sendOnly(String terminalId, DeviceCommand command) {
        sent.add(new Sent(terminalId, command, false));
        return true;
    }

    public <T extends DeviceCommand> List<T> commands(Class<T> type) {
        return sent.stream().map(Sent::command).filter(type::isInstance).map(type::cast).toList();
    }

    public List<Sent> sent() {
        return List.copyOf(sent);
    }

    public void clear() {
        sent.clear();
    }
}
