package io.github.xiaowuiot.vehicle.integration;

import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * 测试工具：可控时钟、带本模块 Flyway 脚本的 H2、空闲端口。
 */
public final class TestSupport {

    private TestSupport() {
    }

    /** 手动拨动的时钟，测退避、熔断时不用真的等。 */
    public static final class MutableClock extends Clock {
        private volatile Instant now;

        public MutableClock(Instant start) {
            this.now = start;
        }

        public void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** 每次一个独立的内存库，跑本模块的 V200~V202。 */
    public static JdbcTemplate database() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        return new JdbcTemplate(ds);
    }

    public static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 推送测试用的配置：退避、熔断、轮询都调到毫秒级。 */
    public static IntegrationProperties.Push fastPush() {
        IntegrationProperties.Push p = new IntegrationProperties.Push();
        p.setQueueCapacity(1000);
        p.setInlineRetries(1);
        p.setMaxAttempts(6);
        p.setBackoffInitial(Duration.ofMillis(20));
        p.setBackoffMax(Duration.ofMillis(200));
        p.setBreakerFailureThreshold(3);
        p.setBreakerOpenDuration(Duration.ofMillis(100));
        p.setBreakerMaxOpenDuration(Duration.ofMillis(300));
        p.setOutboxPollInterval(Duration.ofMillis(50));
        p.setOutboxBatch(50);
        p.setOutboxLease(Duration.ofSeconds(30));
        return p;
    }
}
