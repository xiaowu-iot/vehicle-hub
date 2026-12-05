package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.integration.push.deliver.Deliverer;
import io.github.xiaowuiot.vehicle.integration.push.deliver.KafkaDeliverer;
import io.github.xiaowuiot.vehicle.integration.push.deliver.MqttDeliverer;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 没有 MQTT / Kafka 服务时测投递器自己的逻辑：主题、消息键、部分成功、断线重建。
 */
class BrokerDeliverersTest {

    private static PushMessage message(long id, String terminal, String type) {
        return new PushMessage(id, 1, 1L, type, terminal, 100L, Instant.now(), "{\"id\":\"" + id + "\"}", 0);
    }

    @Test
    void mqttRendersTopicsAndReconnectsAfterFailure() {
        record Published(String topic, String payload, int qos, boolean retained) {
        }
        List<Published> published = new ArrayList<>();
        AtomicInteger connects = new AtomicInteger();
        AtomicInteger failOn = new AtomicInteger(3);
        var config = new PushTargetConfig.Mqtt("tcp://broker:1883", null, null, null, "fleet/{vehicleId}/{terminalId}/{type}",
                1, true, null);
        MqttDeliverer d = new MqttDeliverer(config, () -> {
            connects.incrementAndGet();
            return new MqttDeliverer.Publisher() {
                @Override
                public void publish(String topic, byte[] payload, int qos, boolean retained) throws Exception {
                    if (published.size() + 1 == failOn.get()) {
                        failOn.set(-1);
                        throw new Exception("connection lost");
                    }
                    published.add(new Published(topic, new String(payload, StandardCharsets.UTF_8), qos, retained));
                }

                @Override
                public void close() {
                }
            };
        });

        Deliverer.Result r = d.deliver(List.of(message(1, "13800138000", "location"), message(2, "13800138000", "alarm.raised"),
                message(3, "13900139000", "location")));
        assertThat(r.success()).isFalse();
        assertThat(r.delivered()).isEqualTo(2);
        assertThat(r.retryable()).isTrue();
        assertThat(published).extracting(Published::topic)
                .containsExactly("fleet/100/13800138000/location", "fleet/100/13800138000/alarm.raised");
        assertThat(published.getFirst().qos()).isEqualTo(1);
        assertThat(published.getFirst().retained()).isTrue();

        // 出错后连接被丢弃，下次投递重建
        Deliverer.Result again = d.deliver(List.of(message(3, "13900139000", "location")));
        assertThat(again.success()).isTrue();
        assertThat(connects.get()).isEqualTo(2);
        assertThat(published.getLast().payload()).isEqualTo("{\"id\":\"3\"}");
    }

    @Test
    void kafkaKeysByTerminalAndReportsPartialFailure() {
        MockProducer<String, String> producer = new MockProducer<>(false, null, new StringSerializer(), new StringSerializer());
        var config = new PushTargetConfig.Kafka("k:9092", "vh.events", Map.of(), 2000);
        KafkaDeliverer d = new KafkaDeliverer(config, () -> producer);

        Thread completer = Thread.ofVirtual().start(() -> {
            while (producer.history().size() < 3) {
                Thread.onSpinWait();
            }
            producer.completeNext();
            producer.errorNext(new RuntimeException("NOT_LEADER"));
            producer.completeNext();
        });
        Deliverer.Result r = d.deliver(List.of(message(1, "A", "location"), message(2, "B", "location"),
                message(3, "A", "location")));
        assertThat(completer).isNotNull();
        assertThat(r.success()).isFalse();
        assertThat(r.delivered()).isEqualTo(1);
        assertThat(r.error()).contains("NOT_LEADER");

        List<ProducerRecord<String, String>> history = producer.history();
        assertThat(history).extracting(ProducerRecord::key).containsExactly("A", "B", "A");
        assertThat(history).extracting(ProducerRecord::topic).containsOnly("vh.events");

        MockProducer<String, String> auto = new MockProducer<>(true, null, new StringSerializer(), new StringSerializer());
        KafkaDeliverer ok = new KafkaDeliverer(config, () -> auto);
        assertThat(ok.deliver(List.of(message(4, "C", "location"))).success()).isTrue();
        assertThat(ok.maxBatch()).isGreaterThan(1);
    }
}
