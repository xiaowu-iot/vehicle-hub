package io.github.xiaowuiot.vehicle.media.play;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Set;

/**
 * 本地密钥文件：第一次启动时随机生成，之后一直沿用（重启后已签发的播放地址仍然有效）。
 * 集群部署时把同一个文件放到每个媒体节点和平台节点的 {@code {data-dir}/keys/} 下。
 */
@Slf4j
public final class KeyFiles {

    private KeyFiles() {
    }

    public static byte[] loadOrCreate(Path file, int length) throws IOException {
        if (!Files.exists(file)) {
            try {
                create(file, length);
            } catch (FileAlreadyExistsException e) {
                // 另一个进程同时首次启动、先建好了：用它的
            }
        }
        byte[] key = Files.readAllBytes(file);
        if (key.length < length) {
            throw new IOException("密钥文件长度不足 " + length + " 字节，删除后重启会重新生成：" + file.toAbsolutePath());
        }
        return key;
    }

    /** CREATE_NEW 保证只有一个进程能建成；类 Unix 上建文件时就限定只有当前用户可读写。 */
    private static void create(Path file, int length) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        byte[] key = new byte[length];
        new SecureRandom().nextBytes(key);
        boolean posix = FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
        FileAttribute<?>[] attrs = posix
                ? new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))}
                : new FileAttribute<?>[0];
        try (SeekableByteChannel ch = Files.newByteChannel(file,
                Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SYNC), attrs)) {
            ch.write(ByteBuffer.wrap(key));
        }
        log.info("已生成密钥文件 {}", file.toAbsolutePath());
    }
}
