package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import java.net.URI;
import java.time.ZoneId;

/**
 * 真实 MinIO 上跑一遍通用用例（包括预签名地址的签名校验）。本机没有 Docker 时整类自动跳过。
 */
@Testcontainers(disabledWithoutDocker = true)
class S3FileStoreMinioTest extends S3FileStoreContract {

    @Container
    static final MinIOContainer MINIO = new MinIOContainer("minio/minio:RELEASE.2023-09-04T19-57-37Z");

    static S3FileStore store;

    @BeforeAll
    static void createBucket() {
        try (S3Client admin = S3Client.builder()
                .httpClient(UrlConnectionHttpClient.create())
                .endpointOverride(URI.create(MINIO.getS3URL()))
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(MINIO.getUserName(), MINIO.getPassword())))
                .forcePathStyle(true)
                .build()) {
            admin.createBucket(b -> b.bucket("vh-files"));
        }
        // 只填服务商、地址、桶和密钥，路径风格按 minio 的默认值
        var cfg = new HubProperties.S3();
        cfg.setProvider(S3Provider.MINIO);
        cfg.setEndpoint(MINIO.getS3URL());
        cfg.setBucket("vh-files");
        cfg.setAccessKey(MINIO.getUserName());
        cfg.setSecretKey(MINIO.getPassword());
        cfg.setPrefix("vehicle-hub");
        store = S3FileStore.create(cfg, ZoneId.of("Asia/Shanghai"));
        store.checkBucket();
    }

    @AfterAll
    static void close() {
        if (store != null) {
            store.close();
        }
    }

    @Override
    S3FileStore store() {
        return store;
    }
}
