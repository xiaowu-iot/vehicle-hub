package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.security.AccessGuard;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.core.storage.LocalFileStore;
import io.github.xiaowuiot.vehicle.platform.security.DataScopeResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeviceDataControllerTest {

    @TempDir
    Path dir;

    private static boolean inline(String fileName) {
        return DeviceDataController.inlineSafe(MediaTypeFactory.getMediaType(fileName)
                .orElse(MediaType.APPLICATION_OCTET_STREAM));
    }

    @Test
    void onlyMediaIsShownInline() {
        assertThat(inline("photo.jpg")).isTrue();
        assertThat(inline("clip.mp4")).isTrue();
        assertThat(inline("voice.wav")).isTrue();
        // 附件名由终端上报：能带脚本的类型一律下载，防止在平台域名下执行
        assertThat(inline("evil.html")).isFalse();
        assertThat(inline("evil.svg")).isFalse();
        assertThat(inline("evil.xhtml")).isFalse();
        assertThat(inline("data.bin")).isFalse();
    }

    /** 假装是对象存储：记下预签名时传进来的参数 */
    static final class PresigningStore implements FileStore {
        String fileName;
        Boolean inline;
        Duration ttl;

        @Override
        public String put(String category, String fileName, InputStream content, long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<InputStream> open(String key) {
            throw new AssertionError("对象存储不应该经平台代理下载");
        }

        @Override
        public Optional<Long> size(String key) {
            return Optional.of(1L);
        }

        @Override
        public boolean delete(String key) {
            return false;
        }

        @Override
        public Optional<String> presignedUrl(String key, Duration ttl, String fileName, boolean inline) {
            this.fileName = fileName;
            this.inline = inline;
            this.ttl = ttl;
            return Optional.of("https://bucket.example.com/" + key + "?X-Amz-Signature=x");
        }
    }

    private record Fixture(DeviceDataController controller, AccessGuard guard) {
    }

    private Fixture controller(FileStore files, AttachmentFile attachment) {
        AttachmentFileRepository repo = mock(AttachmentFileRepository.class);
        when(repo.findById(7L)).thenReturn(Optional.of(attachment));
        AccessGuard guard = mock(AccessGuard.class);
        var hub = new HubProperties();
        hub.getStorage().setPresignTtl(Duration.ofMinutes(30));
        return new Fixture(new DeviceDataController(mock(MediaFileRepository.class), repo,
                mock(SafetyAlarmRecordRepository.class), mock(EnergyRecordRepository.class),
                mock(DriverEventRepository.class), mock(DataScopeResolver.class), guard, files, hub), guard);
    }

    private static AttachmentFile attachment(String key, String fileName) {
        var a = new AttachmentFile();
        a.setTerminalId("13800000001");
        a.setFileKey(key);
        a.setFileName(fileName);
        return a;
    }

    @Test
    void objectStorageGivesPresignedLinkAndRedirect() throws IOException {
        var store = new PresigningStore();
        var f = controller(store, attachment("attachment/20261213/abc.html", "evil.html"));

        Instant before = Instant.now();
        var link = f.controller().attachmentLink(7L).data();
        assertThat(link.url()).startsWith("https://bucket.example.com/attachment/20261213/abc.html");
        assertThat(link.expiresAt()).isBetween(before.plus(Duration.ofMinutes(29)), Instant.now().plus(Duration.ofMinutes(30)));
        assertThat(store.ttl).isEqualTo(Duration.ofMinutes(30));
        // 终端给的文件名不在安全扩展名里：下载名补 .bin
        assertThat(store.fileName).isEqualTo("evil.html.bin");
        // 不可信类型的预签名地址也要强制下载
        assertThat(store.inline).isFalse();
        verify(f.guard()).checkTerminal("13800000001");

        ResponseEntity<?> resp = f.controller().attachmentContent(7L);
        assertThat(resp.getStatusCode().value()).isEqualTo(302);
        assertThat(resp.getHeaders().getLocation()).hasToString(link.url());
    }

    @Test
    void localStorageHasNoLinkAndProxiesContent() throws IOException {
        FileStore local = new LocalFileStore(dir, ZoneId.of("UTC"));
        String key = local.put("attachment", "p.jpg", "jpg".getBytes(StandardCharsets.UTF_8));
        var f = controller(local, attachment(key, "p.jpg"));

        var link = f.controller().attachmentLink(7L).data();
        assertThat(link.url()).isNull();
        assertThat(link.expiresAt()).isNull();

        ResponseEntity<?> resp = f.controller().attachmentContent(7L);
        assertThat(resp.getStatusCode().value()).isEqualTo(200);
        assertThat(resp.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_JPEG);
        assertThat(resp.getHeaders().getContentLength()).isEqualTo(3);
    }
}
