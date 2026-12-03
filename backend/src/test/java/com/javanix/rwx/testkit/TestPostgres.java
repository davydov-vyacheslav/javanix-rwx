package com.javanix.rwx.testkit;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The superuser database of {@link IntegrationTest}; split from {@link TestInfra} so a test can bring its own restricted one. */
@TestConfiguration(proxyBeanMethods = false)
public class TestPostgres {

    // same major version as the portal CNPG cluster (local and prod): charts/postgres imageName in the portal repo
    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:17-alpine");
    }
}
