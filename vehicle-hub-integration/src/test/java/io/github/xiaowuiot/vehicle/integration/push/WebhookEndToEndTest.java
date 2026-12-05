package io.github.xiaowuiot.vehicle.integration.push;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.xiaowuiot.vehicle.integration.support.OutboundGuard;
import io.github.xiaowuiot.vehicle.core.common.Ids;
import io.github.xiaowuiot.vehicle.core.event.EventType;
import io.github.xiaowuiot.vehicle.core.event.HubEvent;
import io.github.xiaowuiot.vehicle.integration.IntegrationProperties;
import io.github.xiaowuiot.vehicle.integration.TestSupport;
import io.github.xiaowuiot.vehicle.integration.push.deliver.Deliverer;
import io.github.xiaowuiot.vehicle.integration.push.deliver.DelivererFactory;
import io.github.xiaowuiot.vehicle.integration.push.deliver.WebhookSigner;
import io.github.xiaowuiot.vehicle.integration.push.outbox.JdbcOutboxStore;
import io.github.xiaowuiot.vehicle.integration.push.outbox.OutboxWriter;
import io.github.xiaowuiot.vehicle.integration.support.Backoff;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Webhook 端到端：接收方先返回 500（故障），再恢复。断言每条消息最终送达、恰好一次，且签名都能验过。
 */
class WebhookEndToEndTest {

    private static final String SECRET = "e2e-secret";
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<String, AtomicInteger> received = new ConcurrentHashMap<>();
    private final AtomicBoolean failing = new AtomicBoolean(true);
    private final AtomicInteger failedRequests = new AtomicInteger();
    private final AtomicInteger badSignatures = new AtomicInteger();
    private HttpServer server;
    private OutboxWriter writer;
    private TargetChannel channel;
    private JdbcOutboxStore outbox;

    @BeforeEach
    void startReceiver() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        if (channel != null) {
            channel.close();
        }
        if (writer != null) {
            writer.close();
        }
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (!WebhookSigner.verify(SECRET, ex.getRequestHeaders().getFirst(WebhookSigner.HEADER_TIMESTAMP),
                ex.getRequestHeaders().getFirst(WebhookSigner.HEADER_SIGNATURE), body, Instant.now(), Duration.ofMinutes(5))) {
            badSignatures.incrementAndGet();
        }
        int status;
        if (failing.get()) {
            failedRequests.incrementAndGet();
            status = 500;
        } else {
            JsonNode node = json.readTree(body);
            List<JsonNode> items = new ArrayList<>();
            if (node.isArray()) {
                node.forEach(items::add);
            } else {
                items.add(node);
            }
            // 接收方按消息 ID 记账：同一个 ID 收到两次就是重复
            items.forEach(n -> received.computeIfAbsent(n.get("id").asString(), k -> new AtomicInteger()).incrementAndGet());
            status = 200;
        }
        ex.sendResponseHeaders(status, -1);
        ex.close();
    }

    @ParameterizedTest(name = "批量模式 {0}")
    @ValueSource(booleans = {false, true})
    void eventuallyDeliversEveryMessageExactlyOnce(boolean batch) {
        IntegrationProperties props = new IntegrationProperties();
        props.setPush(TestSupport.fastPush());
        outbox = new JdbcOutboxStore(TestSupport.database(), Clock.systemUTC());
        writer = new OutboxWriter(outbox, 10_000);
        var ctx = new TargetChannel.Context(props.getPush(), outbox, writer,
                Backoff.exponential(props.getPush().getBackoffInitial(), props.getPush().getBackoffMax()),
                Clock.systemUTC(), new SimpleMeterRegistry());
        var config = new PushTargetConfig.Webhook("http://127.0.0.1:" + server.getAddress().getPort() + "/hook",
                Map.of("X-Tenant", "demo"), SECRET, 2000, batch, 10);
        Deliverer deliverer = new DelivererFactory(props, Clock.systemUTC(), OutboundGuard.permitAll()).create(config, "test");
        channel = new TargetChannel(new TargetChannel.Settings(9, "hook", "webhook", 0, 1000, 0), deliverer, ctx);
        writer.onWritten(channel::hintOutbox);

        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            HubEvent e = SampleEvents.of(EventType.LOCATION, Instant.now());
            long id = Ids.next();
            ids.add(String.valueOf(id));
            channel.offer(new PushMessage(id, 9, 1L, e.type().code(), e.device().terminalId(), null, e.occurredAt(),
                    json.writeValueAsString(StandardMessages.withId(StandardMessages.render(e), id)), 0));
        }

        await().atMost(Duration.ofSeconds(10)).until(() -> failedRequests.get() >= 3 && outbox.countPending(9) > 0);
        failing.set(false);

        await().atMost(Duration.ofSeconds(20)).until(() -> received.size() == 80 && outbox.countPending(9) == 0);
        assertThat(received.keySet()).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(received.values()).allSatisfy(n -> assertThat(n.get()).isEqualTo(1));
        assertThat(badSignatures.get()).isZero();
        assertThat(outbox.countDead(9L)).isZero();
    }
}
