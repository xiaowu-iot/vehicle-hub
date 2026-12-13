package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 用真实的 SDK 打到本地假服务上：验证请求路径、前缀、分块上传和预签名参数。 */
class S3FileStoreTest extends S3FileStoreContract {

    static FakeS3Server server;
    static S3FileStore store;

    @BeforeAll
    static void start() throws Exception {
        server = new FakeS3Server();
        store = S3FileStore.create(config(server.endpoint(), "/vehicle-hub/"), ZoneId.of("Asia/Shanghai"));
    }

    @AfterAll
    static void stop() {
        store.close();
        server.close();
    }

    @Override
    S3FileStore store() {
        return store;
    }

    static HubProperties.S3 config(String endpoint, String prefix) {
        var cfg = new HubProperties.S3();
        cfg.setEndpoint(endpoint);
        cfg.setBucket("vh-files");
        cfg.setAccessKey("test-access-key");
        cfg.setSecretKey("test-secret-key");
        cfg.setPathStyle(true);
        cfg.setPrefix(prefix);
        return cfg;
    }

    @Test
    void objectsLiveUnderBucketAndPrefix() throws Exception {
        String key = store.put("firmware", "pkg.BIN", "fw".getBytes(StandardCharsets.UTF_8));

        var stored = server.objects.get("/vh-files/vehicle-hub/" + key);
        assertThat(stored).isNotNull();
        assertThat(stored.data()).isEqualTo("fw".getBytes(StandardCharsets.UTF_8));
        assertThat(store.prefix()).isEqualTo("vehicle-hub/");
    }

    @Test
    void contentTypeFollowsExtension() throws Exception {
        String key = store.put("attachment", "photo.jpg", new byte[] {1, 2, 3});
        assertThat(server.objects.get("/vh-files/vehicle-hub/" + key).contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void presignedUrlForPreviewKeepsType() throws Exception {
        String key = store.put("attachment", "photo.jpg", new byte[] {1});
        String url = store.presignedUrl(key, Duration.ofMinutes(10)).orElseThrow();

        assertThat(url).startsWith(server.endpoint() + "/vh-files/vehicle-hub/attachment/")
                .contains("X-Amz-Signature=")
                .doesNotContain("response-content-type");
    }

    @Test
    void presignTtlIsClampedToSevenDays() throws Exception {
        String key = store.put("export", "r.xlsx", new byte[] {1});
        assertThat(store.presignedUrl(key, Duration.ofDays(30)).orElseThrow()).contains("X-Amz-Expires=604800");
        assertThat(store.presignedUrl(key, Duration.ZERO).orElseThrow()).contains("X-Amz-Expires=600");
    }

    @Test
    void presignsAgainstPublicEndpointWhileUploadingInternally() throws Exception {
        var cfg = config(server.endpoint(), "");
        cfg.setPublicEndpoint("https://files.example.com");
        try (S3FileStore split = S3FileStore.create(cfg, ZoneId.of("UTC"))) {
            String key = split.put("media", "a.jpg", new byte[] {1});

            assertThat(server.objects).containsKey("/vh-files/" + key);
            assertThat(split.presignedUrl(key, Duration.ofMinutes(1)).orElseThrow())
                    .startsWith("https://files.example.com/vh-files/" + key + "?");
        }
    }

    @Test
    void checkBucketReachesTheService() {
        store.checkBucket();
        assertThat(server.requests).contains("HEAD /vh-files");
    }

    @Test
    void normalizesPrefix() {
        assertThat(S3FileStore.normalizePrefix(null)).isEmpty();
        assertThat(S3FileStore.normalizePrefix(" / ")).isEmpty();
        assertThat(S3FileStore.normalizePrefix("vh")).isEqualTo("vh/");
        assertThat(S3FileStore.normalizePrefix("/prod/vehicle-hub/")).isEqualTo("prod/vehicle-hub/");
        assertThatThrownBy(() -> S3FileStore.normalizePrefix("a/../b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> S3FileStore.normalizePrefix("a//b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> S3FileStore.normalizePrefix("中文")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contentDispositionHasAsciiFallbackAndUtf8Name() {
        assertThat(S3FileStore.contentDisposition("报警 1.jpg", true))
                .isEqualTo("inline; filename=\"___1.jpg\"; filename*=UTF-8''%E6%8A%A5%E8%AD%A6%201.jpg");
        assertThat(S3FileStore.contentDisposition("a\"b.txt", false)).startsWith("attachment; filename=\"a_b.txt\"");
    }

    @Test
    void bucketIsRequired() {
        var cfg = config(server.endpoint(), "");
        cfg.setBucket(" ");
        assertThatThrownBy(() -> S3FileStore.create(cfg, ZoneId.of("UTC")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("vh.storage.s3.bucket");
    }

    @Test
    void decodesAwsChunkedBodies() throws Exception {
        byte[] body = ("5;chunk-signature=ab\r\nhello\r\n3;chunk-signature=cd\r\n123\r\n0;chunk-signature=ef\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        assertThat(FakeS3Server.decodeAwsChunked(body)).asString(StandardCharsets.US_ASCII).isEqualTo("hello123");
    }
}
