package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * S3 兼容的对象存储：AWS S3、MinIO、阿里云 OSS、腾讯云 COS、华为云 OBS 等都走同一套 S3 接口。
 * <p>
 * 对象键 = 前缀 + 文件键（{@code 分类/yyyyMMdd/随机名.扩展名}），和本地存储的键一致，换存储时库里的键不用改。
 * 浏览器下载走预签名地址，不经过平台转发。
 */
public final class S3FileStore implements FileStore, AutoCloseable {

    private static final Pattern PREFIX = Pattern.compile("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*");
    /** SigV4 预签名最长 7 天 */
    private static final Duration MAX_TTL = Duration.ofDays(7);

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;
    private final String prefix;
    private final ZoneId zone;

    public S3FileStore(S3Client s3, S3Presigner presigner, String bucket, String prefix, ZoneId zone) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException(Messages.get("core.file.s3BucketMissing"));
        }
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = bucket.trim();
        this.prefix = normalizePrefix(prefix);
        this.zone = zone;
    }

    /** 按配置建客户端。只用 JDK 自带的 HTTP 实现，不引入 Netty / Apache HttpClient。 */
    public static S3FileStore create(HubProperties.S3 cfg, ZoneId zone) {
        if (cfg.getBucket() == null || cfg.getBucket().isBlank()) {
            throw new IllegalArgumentException(Messages.get("core.file.s3BucketMissing"));
        }
        S3Provider.Resolved resolved = S3Provider.resolve(cfg);
        Region region = Region.of(resolved.region());
        AwsCredentialsProvider credentials = blank(cfg.getAccessKey())
                ? DefaultCredentialsProvider.builder().build()
                : StaticCredentialsProvider.create(AwsBasicCredentials.create(cfg.getAccessKey().trim(),
                        cfg.getSecretKey() == null ? "" : cfg.getSecretKey().trim()));
        S3Configuration service = S3Configuration.builder().pathStyleAccessEnabled(resolved.pathStyle()).build();
        URI endpoint = resolved.endpoint();
        // 预签名地址给浏览器用：平台走内网地址时，按浏览器能访问的地址签
        URI publicEndpoint = resolved.publicEndpoint();

        var client = S3Client.builder()
                .httpClient(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(10))
                        .socketTimeout(Duration.ofSeconds(60))
                        .build())
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(service)
                // 新版 SDK 默认每次上传都带 CRC 校验头，OSS、COS 和旧版 MinIO 不认，只在接口要求时才带
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        var presign = S3Presigner.builder()
                .region(region)
                .credentialsProvider(credentials)
                .serviceConfiguration(service);
        if (endpoint != null) {
            client.endpointOverride(endpoint);
        }
        if (publicEndpoint != null) {
            presign.endpointOverride(publicEndpoint);
        }
        return new S3FileStore(client.build(), presign.build(), cfg.getBucket(), cfg.getPrefix(), zone);
    }

    @Override
    public String put(String category, String fileName, InputStream content, long size) throws IOException {
        String key = FileKeys.newKey(category, fileName, zone);
        RequestBody body = size >= 0 ? RequestBody.fromInputStream(content, size)
                : RequestBody.fromBytes(content.readAllBytes());
        try {
            s3.putObject(b -> b.bucket(bucket).key(objectKey(key)).contentType(contentType(key)), body);
        } catch (SdkException e) {
            throw failed(e);
        }
        return key;
    }

    @Override
    public Optional<InputStream> open(String key) throws IOException {
        String objectKey = objectKey(key);
        try {
            return Optional.of(s3.getObject(b -> b.bucket(bucket).key(objectKey)));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw failed(e);
        } catch (SdkException e) {
            throw failed(e);
        }
    }

    @Override
    public Optional<Long> size(String key) throws IOException {
        String objectKey = objectKey(key);
        try {
            return Optional.ofNullable(s3.headObject(b -> b.bucket(bucket).key(objectKey)).contentLength());
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw failed(e);
        } catch (SdkException e) {
            throw failed(e);
        }
    }

    /** S3 删除不存在的对象也返回成功，先查一下是否存在，和本地存储的返回值一致。 */
    @Override
    public boolean delete(String key) throws IOException {
        if (size(key).isEmpty()) {
            return false;
        }
        String objectKey = objectKey(key);
        try {
            s3.deleteObject(b -> b.bucket(bucket).key(objectKey));
            return true;
        } catch (SdkException e) {
            throw failed(e);
        }
    }

    @Override
    public Optional<String> presignedUrl(String key, Duration ttl) {
        return presignedUrl(key, ttl, null, true);
    }

    @Override
    public Optional<String> presignedUrl(String key, Duration ttl, String fileName, boolean inline) {
        var get = GetObjectRequest.builder().bucket(bucket).key(objectKey(key));
        if (fileName != null && !fileName.isBlank()) {
            get.responseContentDisposition(contentDisposition(fileName, inline));
        }
        if (!inline) {
            // 存的时候按扩展名设了类型，下载时统一当二进制，浏览器不会直接渲染
            get.responseContentType("application/octet-stream");
        }
        var request = get.build();
        return Optional.of(presigner.presignGetObject(p -> p.signatureDuration(clamp(ttl)).getObjectRequest(request))
                .url().toString());
    }

    /** 启动时检查桶能不能访问，不通只记日志（对象存储可能比平台晚起来），不影响启动。 */
    public void checkBucket() {
        s3.headBucket(b -> b.bucket(bucket));
    }

    public String bucket() {
        return bucket;
    }

    public String prefix() {
        return prefix;
    }

    @Override
    public void close() {
        presigner.close();
        s3.close();
    }

    String objectKey(String key) {
        return prefix + FileKeys.check(key);
    }

    /** 去掉首尾斜杠，末尾补一个；空表示放在桶根下。只允许字母、数字、点、横线、下划线和斜杠分隔。 */
    static String normalizePrefix(String prefix) {
        if (prefix == null) {
            return "";
        }
        String p = prefix.trim();
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        if (p.isEmpty()) {
            return "";
        }
        if (!PREFIX.matcher(p).matches() || p.contains("..")) {
            throw new IllegalArgumentException(Messages.get("core.file.prefixInvalid", prefix));
        }
        return p + "/";
    }

    /** RFC 6266：ASCII 兜底名 + UTF-8 编码的原名，中文文件名在各浏览器都能正确显示。 */
    static String contentDisposition(String fileName, boolean inline) {
        String ascii = fileName.replaceAll("[^A-Za-z0-9._-]", "_");
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        return (inline ? "inline" : "attachment") + "; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    private static String contentType(String key) {
        String type = URLConnection.guessContentTypeFromName(key);
        return type == null ? "application/octet-stream" : type;
    }

    private static Duration clamp(Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            return Duration.ofMinutes(10);
        }
        return ttl.compareTo(MAX_TTL) > 0 ? MAX_TTL : ttl;
    }

    private static IOException failed(SdkException e) {
        return new IOException(Messages.get("core.file.s3Failed", e.getMessage()), e);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
