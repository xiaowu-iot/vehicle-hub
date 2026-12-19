package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 文件键的生成和校验，各种存储实现共用：{@code 分类/yyyyMMdd/随机名.扩展名}，只包含安全字符。
 */
public final class FileKeys {

    private static final Pattern KEY = Pattern.compile("[a-z0-9-]{1,32}/\\d{8}/[A-Za-z0-9-]{1,64}(\\.[a-z0-9]{1,8})?");
    private static final Pattern CATEGORY = Pattern.compile("[a-z0-9-]{1,32}");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    /** 终端传上来的文件（报警附件、808 多媒体、809 车辆拍照）：文件名由终端给，不可信 */
    private static final Set<String> TERMINAL_CATEGORIES = Set.of("attachment", "media", "jt809");
    /**
     * 终端文件只保留这些扩展名，其他（exe、bat、ps1、js、html……）一律存成 .bin，
     * 有人在服务器上或下载后双击也不会被当成程序执行
     */
    static final Set<String> TERMINAL_SAFE_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "bmp", "gif", "webp",
            "mp4", "avi", "h264", "h265", "264", "265", "ts", "flv",
            "mp3", "wav", "amr", "aac", "g711", "g726", "pcm",
            "txt", "bin", "dat", "csv", "log");

    private FileKeys() {
    }

    /** 生成新键：分类按 {@code zone} 的当天日期分目录，文件名随机，扩展名取原文件名的（小写、最多 8 位）。 */
    static String newKey(String category, String fileName, ZoneId zone) {
        if (category == null || !CATEGORY.matcher(category).matches()) {
            throw new IllegalArgumentException(Messages.get("core.file.categoryInvalid", category));
        }
        String ext = extension(fileName);
        if (TERMINAL_CATEGORIES.contains(category) && !ext.isEmpty() && !TERMINAL_SAFE_EXTENSIONS.contains(ext.substring(1))) {
            ext = ".bin";
        }
        return category + "/" + LocalDate.now(zone).format(DAY) + "/" + UUID.randomUUID() + ext;
    }

    /**
     * 终端给的文件名用于下载时：扩展名不在安全名单里就在后面补 .bin（例如 {@code a.exe} → {@code a.exe.bin}），
     * 浏览器保存下来也不会被当成程序。
     */
    public static String safeTerminalFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return fileName;
        }
        String ext = extension(fileName);
        return !ext.isEmpty() && TERMINAL_SAFE_EXTENSIONS.contains(ext.substring(1)) ? fileName : fileName + ".bin";
    }

    /** 校验调用方传进来的键，不合法抛 {@link IllegalArgumentException}（防止路径穿越、越权读其他对象）。 */
    static String check(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException(Messages.get("core.file.keyInvalid", key));
        }
        return key;
    }

    static String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        String ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return ext.matches("[a-z0-9]{1,8}") ? "." + ext : "";
    }
}
