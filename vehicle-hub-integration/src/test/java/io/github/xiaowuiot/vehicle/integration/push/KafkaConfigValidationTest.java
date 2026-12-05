package io.github.xiaowuiot.vehicle.integration.push;

import io.github.xiaowuiot.vehicle.core.common.BizException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class KafkaConfigValidationTest {

    @ParameterizedTest
    @ValueSource(strings = {"interceptor.classes", "partitioner.class", "metric.reporters", "key.serializer",
            "sasl.login.callback.handler.class", "config.providers", "config.providers.file.class",
            "sasl.oauthbearer.token.endpoint.url", "bootstrap.servers", " Bootstrap.Servers "})
    void parametersThatLoadClassesReadFilesOrChangeTheTargetAreRejected(String key) {
        var config = new PushTargetConfig.Kafka("kafka.example.com:9092", "vh", Map.of(key, "x"), null);

        assertThatThrownBy(config::validate).isInstanceOf(BizException.class).hasMessageContaining("不允许");
    }

    @ParameterizedTest
    @ValueSource(strings = {"compression.type", "security.protocol", "sasl.mechanism", "sasl.jaas.config", "acks",
            "ssl.truststore.location"})
    void ordinaryProducerTuningIsAllowed(String key) {
        var config = new PushTargetConfig.Kafka("kafka.example.com:9092", "vh", Map.of(key, "x"), null);

        assertThatCode(config::validate).doesNotThrowAnyException();
    }
}
