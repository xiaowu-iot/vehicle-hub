package io.github.xiaowuiot.vehicle.core.storage;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 对象存储的通用用例：假服务和 MinIO 各跑一遍。 */
abstract class S3FileStoreContract {

    abstract S3FileStore store();

    @Test
    void putOpenSizeDelete() throws Exception {
        S3FileStore store = store();
        String key = store.put("attachment", "a.JPG", "hello".getBytes(StandardCharsets.UTF_8));

        assertThat(key).matches("attachment/\\d{8}/[0-9a-f-]{36}\\.jpg");
        assertThat(FakeS3Server.read(store.open(key).orElseThrow())).asString(StandardCharsets.UTF_8).isEqualTo("hello");
        assertThat(store.size(key)).contains(5L);
        assertThat(store.delete(key)).isTrue();
        assertThat(store.open(key)).isEmpty();
        assertThat(store.size(key)).isEmpty();
        assertThat(store.delete(key)).isFalse();
    }

    @Test
    void putWithUnknownSize() throws Exception {
        S3FileStore store = store();
        byte[] data = new byte[200_000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }
        String key = store.put("media", "v.mp4", new ByteArrayInputStream(data), -1);

        assertThat(store.size(key)).contains((long) data.length);
        assertThat(FakeS3Server.read(store.open(key).orElseThrow())).isEqualTo(data);
    }

    @Test
    void presignedUrlDownloadsWithFileName() throws Exception {
        S3FileStore store = store();
        String key = store.put("attachment", "x.html", "<b>x</b>".getBytes(StandardCharsets.UTF_8));

        String url = store.presignedUrl(key, Duration.ofMinutes(5), "报警 1.html", false).orElseThrow();
        assertThat(url).contains("X-Amz-Expires=300").contains("response-content-disposition");

        HttpResponse<byte[]> resp = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(new String(resp.body(), StandardCharsets.UTF_8)).isEqualTo("<b>x</b>");
        // 不可信的类型强制下载，不让浏览器渲染
        assertThat(resp.headers().firstValue("Content-Type")).contains("application/octet-stream");
        assertThat(resp.headers().firstValue("Content-Disposition").orElseThrow())
                .startsWith("attachment;")
                .contains("filename*=UTF-8''%E6%8A%A5%E8%AD%A6%201.html");
    }

    @Test
    void rejectsKeysOutsideTheFormat() {
        S3FileStore store = store();
        assertThatThrownBy(() -> store.open("../secret")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.presignedUrl("media/2026/x", Duration.ofMinutes(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.put("Bad/Cat", "a.txt", new byte[1])).isInstanceOf(IllegalArgumentException.class);
    }
}
