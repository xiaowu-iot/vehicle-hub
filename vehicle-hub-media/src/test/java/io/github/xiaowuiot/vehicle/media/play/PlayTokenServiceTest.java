package io.github.xiaowuiot.vehicle.media.play;

import io.github.xiaowuiot.vehicle.media.play.PlayTokenService.Scope;
import io.github.xiaowuiot.vehicle.media.stream.StreamId;
import io.github.xiaowuiot.vehicle.media.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlayTokenServiceTest {

    private static final StreamId LIVE = StreamId.live("13800138000", 1);
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-04T08:00:00Z"));
    private final PlayTokenService tokens = new PlayTokenService(key(1), clock, Duration.ofMinutes(10));

    @Test
    void issuedTokenVerifiesForItsStreamAndScope() {
        var issued = tokens.issue(LIVE, Scope.PLAY);

        assertThat(issued.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(issued.token()).matches("[A-Za-z0-9_-]{35}");
        assertThat(tokens.verify(LIVE, Scope.PLAY, issued.token())).isTrue();
    }

    @Test
    void tokenIsBoundToStreamAndScope() {
        String token = tokens.issue(LIVE, Scope.PLAY).token();

        assertThat(tokens.verify(StreamId.live("13800138000", 2), Scope.PLAY, token)).isFalse();
        assertThat(tokens.verify(StreamId.playback("13800138000", 1), Scope.PLAY, token)).isFalse();
        // 播放令牌不能拿来对讲
        assertThat(tokens.verify(LIVE, Scope.TALK, token)).isFalse();
        assertThat(tokens.verify(LIVE, Scope.TALK, tokens.issue(LIVE, Scope.TALK).token())).isTrue();
    }

    @Test
    void forwardTokensUseTheirOwnTtlAndScope() {
        var issued = tokens.issue(LIVE, Scope.FORWARD, Duration.ofHours(2));

        assertThat(issued.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofHours(2)));
        assertThat(tokens.verify(LIVE, Scope.FORWARD, issued.token())).isTrue();
        // 转发令牌和平台播放令牌互不通用
        assertThat(tokens.verify(LIVE, Scope.PLAY, issued.token())).isFalse();
        assertThat(tokens.verify(LIVE, Scope.FORWARD, tokens.issue(LIVE, Scope.PLAY).token())).isFalse();

        clock.advance(Duration.ofHours(2).minusSeconds(1));
        assertThat(tokens.verify(LIVE, Scope.FORWARD, issued.token())).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(tokens.verify(LIVE, Scope.FORWARD, issued.token())).isFalse();
    }

    @Test
    void expiresAfterTtl() {
        String token = tokens.issue(LIVE, Scope.PLAY).token();

        clock.advance(Duration.ofMinutes(10).minusSeconds(1));
        assertThat(tokens.verify(LIVE, Scope.PLAY, token)).isTrue();
        clock.advance(Duration.ofSeconds(1));
        assertThat(tokens.verify(LIVE, Scope.PLAY, token)).isFalse();
    }

    @Test
    void rejectsTamperedForeignAndMalformedTokens() {
        String token = tokens.issue(LIVE, Scope.PLAY).token();
        byte[] raw = Base64.getUrlDecoder().decode(token);
        // 改过期时间想续命：签名对不上
        raw[9]++;
        String tampered = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        var other = new PlayTokenService(key(2), clock, Duration.ofMinutes(10));

        assertThat(tokens.verify(LIVE, Scope.PLAY, tampered)).isFalse();
        assertThat(tokens.verify(LIVE, Scope.PLAY, other.issue(LIVE, Scope.PLAY).token())).isFalse();
        assertThat(tokens.verify(LIVE, Scope.PLAY, null)).isFalse();
        assertThat(tokens.verify(LIVE, Scope.PLAY, "")).isFalse();
        assertThat(tokens.verify(LIVE, Scope.PLAY, "!!!not-base64!!!")).isFalse();
        assertThat(tokens.verify(LIVE, Scope.PLAY, token.substring(1))).isFalse();
        assertThat(tokens.verify(LIVE, Scope.PLAY, "x".repeat(500))).isFalse();
    }

    @Test
    void keyFileIsCreatedOnceAndReused(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("keys").resolve("media-token.key");

        byte[] first = KeyFiles.loadOrCreate(file, 32);
        byte[] second = KeyFiles.loadOrCreate(file, 32);

        assertThat(first).hasSize(32).isEqualTo(second);
        assertThat(Files.size(file)).isEqualTo(32);
        // 重启后用同一把密钥，之前签发的地址仍然有效
        String token = new PlayTokenService(first, clock, Duration.ofMinutes(1)).issue(LIVE, Scope.PLAY).token();
        assertThat(new PlayTokenService(second, clock, Duration.ofMinutes(1)).verify(LIVE, Scope.PLAY, token)).isTrue();
    }

    @Test
    void shortKeyFileIsRejected(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("short.key");
        Files.write(file, new byte[8]);

        assertThatThrownBy(() -> KeyFiles.loadOrCreate(file, 32)).hasMessageContaining("长度不足");
    }

    private static byte[] key(int seed) {
        byte[] k = new byte[32];
        Arrays.fill(k, (byte) seed);
        return k;
    }
}
