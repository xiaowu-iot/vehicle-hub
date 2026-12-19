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
    private final long minFreeBytes;

    public LocalFileStore(Path root, ZoneId zone) throws IOException {
        this(root, zone, 0);
    }

    /** @param minFreeBytes 磁盘至少留这么多空间，写入后会低于它就拒绝写入；0 不检查 */
    public LocalFileStore(Path root, ZoneId zone, long minFreeBytes) throws IOException {
        this.root = Files.createDirectories(root).toRealPath();
        this.zone = zone;
        this.minFreeBytes = Math.max(0, minFreeBytes);
    }

    @Override
    public String put(String category, String fileName, InputStream content, long size) throws IOException {
        ensureSpace(size);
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

    /** 磁盘快满时拒绝写入：附件、多媒体失败重传都没关系，同一块盘上的数据库和其他服务不能被写满 */
    private void ensureSpace(long size) throws IOException {
        if (minFreeBytes <= 0) {
            return;
        }
        long usable = Files.getFileStore(root).getUsableSpace();
        if (usable - Math.max(0, size) < minFreeBytes) {
            throw new IOException(Messages.get("core.file.diskLow", usable / (1024 * 1024), minFreeBytes / (1024 * 1024)));
        }
    }

    private Path resolve(String key) {
        Path p = root.resolve(FileKeys.check(key)).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException(Messages.get("core.file.keyInvalid", key));
        }
        return p;
    }
}
