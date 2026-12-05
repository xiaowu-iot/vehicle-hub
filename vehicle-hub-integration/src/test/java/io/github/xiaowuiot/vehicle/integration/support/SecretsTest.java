package io.github.xiaowuiot.vehicle.integration.support;

import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.integration.push.PushTargetConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretsTest {

    @TempDir
    Path dir;

    @Test
    void encryptsWithPersistentKey() {
        Path key = dir.resolve("keys").resolve("integration.key");
        SecretCipher a = new AesGcmSecretCipher(key);
        String stored = a.encrypt("p@ss-中文");
        assertThat(stored).startsWith("enc:v1:").doesNotContain("p@ss");
        // 每次加密 IV 不同，同一明文的密文不同
        assertThat(a.encrypt("p@ss-中文")).isNotEqualTo(stored);
        // 重启后用同一个密钥文件能解开
        assertThat(new AesGcmSecretCipher(key).decrypt(stored)).isEqualTo("p@ss-中文");
        // 没加密过的旧值原样返回
        assertThat(a.decrypt("plain")).isEqualTo("plain");
        assertThat(a.encrypt(null)).isNull();
    }

    @Test
    void wrongKeyFailsLoudly() {
        String stored = new AesGcmSecretCipher(dir.resolve("a.key")).encrypt("secret");
        SecretCipher other = new AesGcmSecretCipher(dir.resolve("b.key"));
        assertThatThrownBy(() -> other.decrypt(stored)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void secretFieldsAreWriteOnly() {
        var saved = new PushTargetConfig.Webhook("https://example.com/hook", Map.of("X-Token", "t"), "s3cret", null,
                false, null);
        // 接口返回打码
        assertThat(((PushTargetConfig.Webhook) saved.mapSecrets(SecretCipher::mask)).secret()).isEqualTo(SecretCipher.MASK);
        // 表单回传打码值：沿用旧值
        var form = new PushTargetConfig.Webhook("https://example.com/hook2", Map.of(), SecretCipher.MASK, 3000, true, 20);
        var merged = (PushTargetConfig.Webhook) form.keepSecretsFrom(saved);
        assertThat(merged.secret()).isEqualTo("s3cret");
        assertThat(merged.url()).isEqualTo("https://example.com/hook2");
        // 填了新值：用新值
        var changed = new PushTargetConfig.Webhook("https://example.com/hook", Map.of(), "new", null, false, null);
        assertThat(((PushTargetConfig.Webhook) changed.keepSecretsFrom(saved)).secret()).isEqualTo("new");

        var kafka = new PushTargetConfig.Kafka("k:9092", "vh", Map.of("sasl.jaas.config", "secret-jaas",
                "compression.type", "zstd"), null);
        var masked = (PushTargetConfig.Kafka) kafka.mapSecrets(SecretCipher::mask);
        assertThat(masked.properties()).containsEntry("sasl.jaas.config", SecretCipher.MASK)
                .containsEntry("compression.type", "zstd");
        assertThat(((PushTargetConfig.Kafka) masked.keepSecretsFrom(kafka)).properties())
                .containsEntry("sasl.jaas.config", "secret-jaas");
    }

    @Test
    void vehicleScopeMatching() {
        DeviceRef bound = new DeviceRef("1", 10L, 100L, "粤B1", 2, null, 7L);
        DeviceRef unregistered = DeviceRef.unregistered("2");
        assertThat(VehicleScope.all(false).matches(bound)).isTrue();
        assertThat(VehicleScope.all(false).matches(unregistered)).isFalse();
        assertThat(VehicleScope.all(true).matches(unregistered)).isTrue();
        assertThat(new VehicleScope(VehicleScope.Type.ORG, Set.of(7L), false).matches(bound)).isTrue();
        assertThat(new VehicleScope(VehicleScope.Type.ORG, Set.of(8L), false).matches(bound)).isFalse();
        assertThat(new VehicleScope(VehicleScope.Type.VEHICLE, Set.of(100L), false).matches(bound)).isTrue();
        assertThat(new VehicleScope(VehicleScope.Type.VEHICLE, Set.of(100L), true).matches(unregistered)).isFalse();
        VehicleScope parsed = VehicleScope.of("ORG", "3, 1,2", false);
        assertThat(parsed.idsText()).isEqualTo("1,2,3");
        assertThatThrownBy(() -> new VehicleScope(VehicleScope.Type.ORG, Set.of(), false))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
