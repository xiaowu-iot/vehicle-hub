package io.github.xiaowuiot.vehicle.core.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStoreTest {

    @TempDir
    Path dir;

    @Test
    void putOpenDelete() throws Exception {
        FileStore store = new LocalFileStore(dir, ZoneId.of("Asia/Shanghai"));
        String key = store.put("media", "a.JPG", "hello".getBytes(StandardCharsets.UTF_8));

        assertThat(key).matches("media/\\d{8}/[0-9a-f-]{36}\\.jpg");
        try (var in = store.open(key).orElseThrow()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("hello");
        }
        assertThat(store.size(key)).contains(5L);
        assertThat(store.delete(key)).isTrue();
        assertThat(store.open(key)).isEmpty();
    }

    @Test
    void rejectsPathTraversalAndBadCategory() throws Exception {
        FileStore store = new LocalFileStore(dir, ZoneId.of("UTC"));
        assertThatThrownBy(() -> store.open("../etc/passwd")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.open("media/20260101/..%2F..")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.put("../x", "a.txt", new byte[1])).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void dropsSuspiciousExtensions() throws Exception {
        FileStore store = new LocalFileStore(dir, ZoneId.of("UTC"));
        assertThat(store.put("export", "report.tar.gz/../../x", new byte[1])).doesNotContain("..");
        assertThat(store.put("export", "noext", new byte[1])).doesNotContain(".");
    }

    @Test
    void refusesWritesWhenDiskWouldDropBelowMinimumFree() throws Exception {
        // 要求剩余空间比整块盘还大：一定写不进去，也不会留下文件
        FileStore full = new LocalFileStore(dir, ZoneId.of("UTC"), Long.MAX_VALUE / 2);
        assertThatThrownBy(() -> full.put("attachment", "a.jpg", "x".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(java.io.IOException.class);
        try (var files = java.nio.file.Files.walk(dir)) {
            assertThat(files.filter(java.nio.file.Files::isRegularFile)).isEmpty();
        }

        // 0 表示不检查
        FileStore unchecked = new LocalFileStore(dir, ZoneId.of("UTC"), 0);
        assertThat(unchecked.put("attachment", "a.jpg", "x".getBytes(StandardCharsets.UTF_8))).isNotBlank();
    }
}
