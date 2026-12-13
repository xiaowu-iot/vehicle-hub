package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.ZoneId;
import java.util.Optional;

/**
 * 本地目录存储。先写临时文件再原子改名，写到一半崩溃不会留下半个文件；键严格校验，防止路径穿越。
 */
public final class LocalFileStore implements FileStore {

    private final Path root;
    private final ZoneId zone;

    public LocalFileStore(Path root, ZoneId zone) throws IOException {
        this.root = Files.createDirectories(root).toRealPath();
        this.zone = zone;
    }

    @Override
    public String put(String category, String fileName, InputStream content, long size) throws IOException {
        String key = FileKeys.newKey(category, fileName, zone);
        Path target = resolve(key);
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
        try {
            Files.copy(content, tmp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
        return key;
    }

    @Override
    public Optional<InputStream> open(String key) throws IOException {
        Path p = resolve(key);
        return Files.isRegularFile(p) ? Optional.of(Files.newInputStream(p)) : Optional.empty();
    }

    @Override
    public Optional<Long> size(String key) throws IOException {
        Path p = resolve(key);
        return Files.isRegularFile(p) ? Optional.of(Files.size(p)) : Optional.empty();
    }

    @Override
    public boolean delete(String key) throws IOException {
        return Files.deleteIfExists(resolve(key));
    }

    private Path resolve(String key) {
        Path p = root.resolve(FileKeys.check(key)).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException(Messages.get("core.file.keyInvalid", key));
        }
        return p;
    }
}
