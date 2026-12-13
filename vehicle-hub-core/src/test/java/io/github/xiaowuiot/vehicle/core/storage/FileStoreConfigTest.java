package io.github.xiaowuiot.vehicle.core.storage;

import io.github.xiaowuiot.vehicle.core.config.CoreAutoConfiguration;
import io.github.xiaowuiot.vehicle.core.config.HubProperties;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Path;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** vh.storage.type 切换：不配置时仍是本地目录，配 s3 时换成对象存储。 */
class FileStoreConfigTest {

    static FakeS3Server server;

    @TempDir
    Path dir;

    @BeforeAll
    static void start() throws Exception {
        server = new FakeS3Server();
    }

    @AfterAll
    static void stop() {
        server.close();
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(CoreAutoConfiguration.class))
                .withPropertyValues("vh.data-dir=" + dir.toString().replace('\\', '/'));
    }

    @Test
    void defaultsToLocalDirectory() {
        runner().run(ctx -> {
            assertThat(ctx).hasSingleBean(FileStore.class);
            assertThat(ctx.getBean(FileStore.class)).isInstanceOf(LocalFileStore.class);
            assertThat(ctx.getBean(HubProperties.class).getStorage().getPresignTtl()).isEqualTo(Duration.ofMinutes(10));
            assertThat(dir.resolve("files")).isDirectory();
        });
    }

    @Test
    void explicitLocalTypeAndDirectory() {
        runner().withPropertyValues("vh.storage.type=local",
                        "vh.storage.local-dir=" + dir.resolve("custom").toString().replace('\\', '/'))
                .run(ctx -> {
                    assertThat(ctx.getBean(FileStore.class)).isInstanceOf(LocalFileStore.class);
                    assertThat(dir.resolve("custom")).isDirectory();
                });
    }

    @Test
    void switchesToObjectStorage() {
        runner().withPropertyValues(
                        "vh.storage.type=s3",
                        "vh.storage.presign-ttl=30m",
                        "vh.storage.s3.provider=minio",
                        "vh.storage.s3.endpoint=" + server.endpoint(),
                        "vh.storage.s3.bucket=vh-files",
                        "vh.storage.s3.access-key=test-access-key",
                        "vh.storage.s3.secret-key=test-secret-key",
                        "vh.storage.s3.prefix=prod/vehicle-hub")
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(FileStore.class);
                    var s3 = ctx.getBean(HubProperties.class).getStorage().getS3();
                    assertThat(s3.getProvider()).isEqualTo(S3Provider.MINIO);
                    // minio 默认路径风格：请求打到 endpoint/桶 上（假服务只认路径风格）
                    assertThat(S3Provider.resolve(s3).pathStyle()).isTrue();
                    S3FileStore store = (S3FileStore) ctx.getBean(FileStore.class);
                    assertThat(store.bucket()).isEqualTo("vh-files");
                    assertThat(store.prefix()).isEqualTo("prod/vehicle-hub/");
                    assertThat(ctx.getBean(HubProperties.class).getStorage().getPresignTtl())
                            .isEqualTo(Duration.ofMinutes(30));
                    assertThat(server.requests).contains("HEAD /vh-files");
                    assertThat(dir.resolve("files")).doesNotExist();
                });
    }

    @Test
    void bindsCloudProviders() {
        runner().withPropertyValues(
                        "vh.storage.type=s3",
                        "vh.storage.s3.provider=aliyun",
                        "vh.storage.s3.region=oss-cn-shenzhen",
                        // 不连真的 OSS：endpoint 指到一个连不上的本机端口
                        "vh.storage.s3.endpoint=http://127.0.0.1:1",
                        "vh.storage.s3.bucket=vh-files",
                        "vh.storage.s3.access-key=test-access-key",
                        "vh.storage.s3.secret-key=test-secret-key")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    var s3 = ctx.getBean(HubProperties.class).getStorage().getS3();
                    assertThat(s3.getProvider()).isEqualTo(S3Provider.ALIYUN);
                    assertThat(S3Provider.resolve(s3).region()).isEqualTo("cn-shenzhen");
                    assertThat(S3Provider.resolve(s3).pathStyle()).isFalse();
                });
        runner().withPropertyValues("vh.storage.type=s3", "vh.storage.s3.provider=tencent",
                        "vh.storage.s3.bucket=vh-files-1250000000")
                .run(ctx -> assertThat(ctx).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("vh.storage.s3.region"));
    }

    @Test
    void objectStorageStartsEvenWhenServiceIsDown() {
        runner().withPropertyValues(
                        "vh.storage.type=s3",
                        "vh.storage.s3.endpoint=http://127.0.0.1:1",
                        "vh.storage.s3.bucket=vh-files",
                        "vh.storage.s3.access-key=test-access-key",
                        "vh.storage.s3.secret-key=test-secret-key",
                        "vh.storage.s3.path-style=true")
                .run(ctx -> assertThat(ctx).hasNotFailed().hasSingleBean(FileStore.class));
    }

    @Test
    void objectStorageNeedsBucket() {
        runner().withPropertyValues("vh.storage.type=s3", "vh.storage.s3.endpoint=" + server.endpoint())
                .run(ctx -> assertThat(ctx).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("vh.storage.s3.bucket"));
    }
}
