package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.vehicle.media.stream.StreamId;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * 短期签名播放令牌。浏览器的播放器（mpegts.js、video 标签、WebSocket）不方便带 Authorization 头，
 * 所以 {@code /media/**} 不走登录认证，凭 URL 里的令牌访问。
 * <pre>
 * 令牌 = base64url( 版本 1B | 用途 1B | 过期时间 8B（秒） | HMAC-SHA256(密钥, 流标识 \0 前 10 字节) 取前 16B )
 * </pre>
 * 无状态：不用存库、不用在节点之间同步，媒体节点和签发节点共用密钥文件即可；
 * 绑定流标识和用途，地址泄露出去也只能在有效期内看这一路，播放令牌不能用来对讲。
 */
public final class PlayTokenService {

    /**
     * 令牌用途：对讲会往车上放声音，权限比看视频高，单独签发；转发令牌给第三方在流媒体服务器上看，
     * 不能拿来访问平台自己的播放地址，反过来也一样。只能在末尾追加（序号写在令牌里）。
     */
    public enum Scope {
        PLAY, TALK, FORWARD,
        /** 国标通道在 ZLMediaKit 上的播放地址（平台页面和第三方共用），签名对象是流名而不是 1078 的流标识 */
        GB28181
    }

    /**
     * @param token     令牌
     * @param expiresAt 过期时间
     */
    public record IssuedToken(String token, Instant expiresAt) {
    }

    private static final byte VERSION = 1;
    private static final int HEADER = 10;
    private static final int MAC_BYTES = 16;
    private static final String ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final Mac prototype;
    private final Clock clock;
    private final Duration ttl;

    public PlayTokenService(byte[] key, Clock clock, Duration ttl) {
        if (key.length < 32) {
            throw new IllegalArgumentException("播放令牌密钥至少 32 字节");
        }
        try {
            this.prototype = Mac.getInstance(ALGORITHM);
            this.prototype.init(new SecretKeySpec(key, ALGORITHM));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("初始化播放令牌签名失败", e);
        }
        this.clock = clock;
        this.ttl = ttl;
    }

    public IssuedToken issue(StreamId stream, Scope scope) {
        return issue(stream, scope, ttl);
    }

    /** 按指定有效期签发（视频转发的有效期在后台单独设置）。 */
    public IssuedToken issue(StreamId stream, Scope scope, Duration ttl) {
        return issue(stream.toString(), scope, ttl);
    }

    /** 按任意签名对象签发（国标流用 {@code 应用/流名}）。只能是 ASCII。 */
    public IssuedToken issue(String subject, Scope scope, Duration ttl) {
        Instant expiresAt = clock.instant().plus(ttl);
        ByteBuffer buf = ByteBuffer.allocate(HEADER + MAC_BYTES);
        buf.put(VERSION).put((byte) scope.ordinal()).putLong(expiresAt.getEpochSecond());
        buf.put(sign(subject, buf.array()), 0, MAC_BYTES);
        return new IssuedToken(ENCODER.encodeToString(buf.array()), expiresAt);
    }

    /** 令牌是否由本服务签发、属于这一路流和这个用途、还没过期。任何格式问题都只返回 false。 */
    public boolean verify(StreamId stream, Scope scope, String token) {
        return verify(stream.toString(), scope, token);
    }

    public boolean verify(String subject, Scope scope, String token) {
        if (token == null || token.length() > 64) {
            return false;
        }
        byte[] raw;
        try {
            raw = DECODER.decode(token);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (raw.length != HEADER + MAC_BYTES || raw[0] != VERSION || raw[1] != (byte) scope.ordinal()) {
            return false;
        }
        byte[] expected = sign(subject, raw);
        byte[] actual = new byte[MAC_BYTES];
        System.arraycopy(raw, HEADER, actual, 0, MAC_BYTES);
        // 先比签名（常量时间），再看过期：不给伪造者留下时间侧信道
        if (!MessageDigest.isEqual(java.util.Arrays.copyOf(expected, MAC_BYTES), actual)) {
            return false;
        }
        long expiresAt = ByteBuffer.wrap(raw, 2, 8).getLong();
        return clock.instant().getEpochSecond() < expiresAt;
    }

    public Duration ttl() {
        return ttl;
    }

    /** 签名覆盖 流标识 + 0 + 令牌头 10 字节。 */
    private byte[] sign(String subject, byte[] header) {
        Mac mac = newMac();
        mac.update(subject.getBytes(StandardCharsets.US_ASCII));
        mac.update((byte) 0);
        mac.update(header, 0, HEADER);
        return mac.doFinal();
    }

    /** Mac 不是线程安全的；克隆已初始化的原型比每次 getInstance + init 便宜得多。 */
    private Mac newMac() {
        try {
            return (Mac) prototype.clone();
        } catch (CloneNotSupportedException e) {
            throw new IllegalStateException("当前安全提供者不支持克隆 Mac", e);
        }
    }
}
