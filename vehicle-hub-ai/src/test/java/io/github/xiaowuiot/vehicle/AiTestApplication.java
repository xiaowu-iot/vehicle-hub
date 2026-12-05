package io.github.xiaowuiot.vehicle;

import io.github.xiaowuiot.vehicle.ai.model.ChatClient;
import io.github.xiaowuiot.vehicle.ai.model.ChatRequest;
import io.github.xiaowuiot.vehicle.ai.model.ChatResponse;
import io.github.xiaowuiot.vehicle.ai.model.ModelProfile;
import io.github.xiaowuiot.vehicle.ai.model.StopReason;
import io.github.xiaowuiot.vehicle.ai.model.StreamListener;
import io.github.xiaowuiot.vehicle.ai.model.TokenUsage;
import io.github.xiaowuiot.vehicle.ai.model.ToolCall;
import io.github.xiaowuiot.vehicle.core.command.CommandGateway;
import io.github.xiaowuiot.vehicle.core.command.CommandReply;
import io.github.xiaowuiot.vehicle.core.command.DeviceCommand;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.core.common.CommonError;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * AI 模块测试用的应用入口：假的模型客户端（不连真实接口，按脚本回答）和假的指令网关（记录下发次数）。
 */
@SpringBootApplication
public class AiTestApplication {

    @Bean
    FakeChatClient fakeChatClient() {
        return new FakeChatClient();
    }

    @Bean
    CountingGateway countingGateway() {
        return new CountingGateway();
    }

    /** 按脚本回答的模型；脚本用完后回答「好的」。 */
    public static final class FakeChatClient implements ChatClient {

        public final Deque<Function<ChatRequest, ChatResponse>> script = new ConcurrentLinkedDeque<>();
        public final List<ChatRequest> requests = new CopyOnWriteArrayList<>();
        public final List<ModelProfile> profiles = new CopyOnWriteArrayList<>();

        @Override
        public ChatResponse chat(ModelProfile profile, ChatRequest request, StreamListener listener) {
            requests.add(request);
            profiles.add(profile);
            Function<ChatRequest, ChatResponse> next = script.poll();
            ChatResponse resp = next == null ? text("好的") : next.apply(request);
            if (listener != null && !resp.text().isEmpty()) {
                listener.onTextDelta(resp.text());
            }
            return resp;
        }

        public void reset() {
            script.clear();
            requests.clear();
            profiles.clear();
        }

        public static ChatResponse text(String text) {
            return new ChatResponse(text, List.of(), StopReason.END, new TokenUsage(50, 10), "fake-model", null);
        }

        public static ChatResponse toolCall(String id, String name, JsonNode args) {
            return new ChatResponse("", List.of(new ToolCall(id, name, args, null)), StopReason.TOOL_CALLS,
                    new TokenUsage(80, 15), "fake-model", null);
        }

        public static JsonNode noArgs() {
            return JsonNodeFactory.instance.objectNode();
        }
    }

    /** 终端号以 138 开头的视为在线并成功应答，其余不在线；记录每次下发。 */
    public static final class CountingGateway implements CommandGateway {

        public final List<DeviceCommand> sent = new CopyOnWriteArrayList<>();

        @Override
        public CompletableFuture<CommandReply> send(String terminalId, DeviceCommand command, Duration timeout) {
            sent.add(command);
            if (!terminalId.startsWith("138")) {
                return CompletableFuture.failedFuture(new BizException(CommonError.DEVICE_OFFLINE));
            }
            return CompletableFuture.completedFuture(new CommandReply(terminalId, 0x8300, 0x0001,
                    CommandReply.Status.SUCCESS, null, Instant.now()));
        }

        @Override
        public boolean sendOnly(String terminalId, DeviceCommand command) {
            sent.add(command);
            return terminalId.startsWith("138");
        }
    }
}
