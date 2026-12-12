package com.fmi.support;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(IntegrationTestSupport.IntegrationTestConfiguration.class)
public abstract class IntegrationTestSupport {

    private static final String S3_BUCKET = "test-bucket";
    private static final int REDIS_DATABASE_COUNT = 16;
    private static final AtomicInteger CONTEXT_SEQUENCE = new AtomicInteger();

    // 스프링 컨텍스트마다 컨테이너를 만들면 Docker 메모리가 부족해지므로 JVM에서 하나씩만 띄워 공유한다.
    // 컨텍스트 사이의 격리는 MySQL은 데이터베이스, Redis는 DB 번호로 나눈다.
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    public static final GenericContainer<?> S3_CONTAINER = new GenericContainer<>("adobe/s3mock:3.12.0")
            .withEnv("initialBuckets", S3_BUCKET)
            .withExposedPorts(9090)
            .waitingFor(Wait.forLogMessage(".*Started S3MockApplication.*", 1));

    static {
        Startables.deepStart(MYSQL, REDIS, S3_CONTAINER).join();
    }

    // S3Service가 형식과 구조를 확인하므로 실제로 읽을 수 있는 PNG를 사용한다.
    protected static final byte[] PNG_IMAGE;

    static {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", output);
            PNG_IMAGE = output.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @TestConfiguration
    static class IntegrationTestConfiguration {

        @Bean
        DynamicPropertyRegistrar containerProperties() {
            return registry -> {
                int sequence = CONTEXT_SEQUENCE.getAndIncrement();
                String database = "test_" + sequence;
                int redisDatabase = sequence % REDIS_DATABASE_COUNT;
                createDatabase(database);
                flushRedisDatabase(redisDatabase);

                registry.add(
                        "spring.datasource.url",
                        () -> "jdbc:mysql://" + MYSQL.getHost() + ":" + MYSQL.getMappedPort(MySQLContainer.MYSQL_PORT)
                                + "/" + database
                                + "?characterEncoding=UTF-8&serverTimezone=Asia/Seoul&rewriteBatchedStatements=true");
                registry.add("spring.datasource.username", () -> "root");
                registry.add("spring.datasource.password", MYSQL::getPassword);
                registry.add("spring.data.redis.host", REDIS::getHost);
                registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
                registry.add("spring.data.redis.database", () -> redisDatabase);
                registry.add(
                        "spring.cloud.aws.s3.endpoint",
                        () -> "http://" + S3_CONTAINER.getHost() + ":" + S3_CONTAINER.getMappedPort(9090));
                registry.add("spring.cloud.aws.s3.path-style-access-enabled", () -> true);
            };
        }

        @Bean
        @Primary
        Clock integrationTestClock() {
            return Clock.fixed(Instant.parse("2026-09-10T03:00:00Z"), ZoneId.of("Asia/Seoul"));
        }

        private static void createDatabase(String database) {
            try (Connection connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
                    Statement statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE `" + database + "`");
            } catch (SQLException exception) {
                throw new IllegalStateException("테스트 데이터베이스를 만들 수 없습니다: " + database, exception);
            }
        }

        private static void flushRedisDatabase(int redisDatabase) {
            try {
                REDIS.execInContainer("redis-cli", "-n", String.valueOf(redisDatabase), "FLUSHDB");
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Redis 초기화가 중단되었습니다.", exception);
            }
        }
    }
}
