package io.github.xiaowuiot.vehicle.ai.setting;

import io.github.xiaowuiot.vehicle.integration.support.AesGcmSecretCipher;
import io.github.xiaowuiot.vehicle.integration.support.SecretCipher;

import java.nio.file.Path;

/**
 * 模型 key 的加密存储。复用互联模块的 AES-GCM 实现，但用独立的密钥文件 {@code keys/ai.key}：
 * 不把它注册成 {@link SecretCipher} 类型的 Bean，免得顶替互联模块的兜底实现、让已有密文解不开。
 * 需要接 KMS 时提供一个自己的 {@code AiSecrets} Bean。
 */
public class AiSecrets {

    private final SecretCipher cipher;

    public AiSecrets(SecretCipher cipher) {
        this.cipher = cipher;
    }

    public static AiSecrets localKey(Path keyFile) {
        return new AiSecrets(new AesGcmSecretCipher(keyFile));
    }

    public String encrypt(String plain) {
        return cipher.encrypt(plain);
    }

    public String decrypt(String stored) {
        return cipher.decrypt(stored);
    }

    /** 前端回传空值或打码值表示不改。 */
    public static boolean unchanged(String value) {
        return SecretCipher.unchanged(value);
    }

    public static String mask(String value) {
        return SecretCipher.mask(value);
    }
}
