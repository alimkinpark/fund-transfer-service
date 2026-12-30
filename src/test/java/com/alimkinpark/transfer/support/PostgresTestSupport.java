package com.alimkinpark.transfer.support;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One PostgreSQL container shared by every Spring test context in the JVM. Ryuk cleans it up
 * when the test JVM exits.
 */
public final class PostgresTestSupport {

    public static final String DB_NAME = "fund_transfer";
    public static final String DB_USER = "fund_transfer";
    public static final String DB_PASSWORD = "fund_transfer";

    private static final PostgreSQLContainer<?> CONTAINER =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:17-alpine")
                    .asCompatibleSubstituteFor("postgres"))
                    .withDatabaseName(DB_NAME)
                    .withUsername(DB_USER)
                    .withPassword(DB_PASSWORD);

    static {
        CONTAINER.start();
    }

    private PostgresTestSupport() {
    }

    public static String jdbcUrl() {
        return CONTAINER.getJdbcUrl();
    }
}
