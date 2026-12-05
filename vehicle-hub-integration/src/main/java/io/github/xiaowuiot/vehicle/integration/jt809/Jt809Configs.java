package io.github.xiaowuiot.vehicle.integration.jt809;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.protocol.jt809.Jt809Config;
import io.github.xiaowuiot.vehicle.core.common.BizException;
import io.github.xiaowuiot.vehicle.integration.IntegrationError;

/**
 * 链路配置 → 协议库的 {@link Jt809Config}：协议版本号、加密参数的解析和校验集中在这里。
 */
public final class Jt809Configs {

    private Jt809Configs() {
    }

    /**
     * 加密参数，由上级平台分配，两边必须一致。
     */
    public record CryptoKeys(long m1, long ia1, long ic1) {

        public static final CryptoKeys NONE = new CryptoKeys(0, 0, 0);

        public CryptoKeys {
            if (m1 < 0 || ia1 < 0 || ic1 < 0 || m1 > 0xFFFFFFFFL || ia1 > 0xFFFFFFFFL || ic1 > 0xFFFFFFFFL) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.crypto.range");
            }
        }

        /** 存库格式 "M1,IA1,IC1"（再整体加密）。 */
        public String text() {
            return m1 + "," + ia1 + "," + ic1;
        }

        public static CryptoKeys parse(String text) {
            if (text == null || text.isBlank()) {
                return NONE;
            }
            String[] p = text.split(",");
            if (p.length != 3) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.crypto.corrupt");
            }
            return new CryptoKeys(Long.parseLong(p[0].trim()), Long.parseLong(p[1].trim()), Long.parseLong(p[2].trim()));
        }
    }

    public static Jt809Config config(long accessCode, String standard, String protocolVersion, boolean encrypt,
                                     CryptoKeys keys) {
        return new Jt809Config(accessCode, versionBytes(protocolVersion), encrypt, keys.m1(), keys.ia1(), keys.ic1())
                .v2019("2019".equals(standard));
    }

    /** "1.2.15" → {1, 2, 15}。 */
    public static byte[] versionBytes(String version) {
        String[] parts = (version == null || version.isBlank() ? "1.2.15" : version.trim()).split("\\.");
        if (parts.length != 3) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.version.format", version);
        }
        byte[] bytes = new byte[3];
        for (int i = 0; i < 3; i++) {
            int v;
            try {
                v = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.version.format", version);
            }
            if (v < 0 || v > 255) {
                throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.version.segment", version);
            }
            bytes[i] = (byte) v;
        }
        return bytes;
    }

    public static String standard(String value) {
        String s = value == null ? "2011" : value.trim();
        if (!s.equals("2011") && !s.equals("2019")) {
            throw BizException.i18n(IntegrationError.INVALID_CONFIG, "jt809.version.only");
        }
        return s;
    }
}
