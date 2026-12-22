package com.example.codereview.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseUrlEnvironmentPostProcessorTest {

    private final DatabaseUrlEnvironmentPostProcessor processor = new DatabaseUrlEnvironmentPostProcessor();

    @Test
    void parsesRailwayPostgresqlUrlIntoJdbcProperties() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("DATABASE_URL", "postgresql://postgres:secretPass123@roundhouse.proxy.rlwy.net:12345/railway");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertEquals("jdbc:postgresql://roundhouse.proxy.rlwy.net:12345/railway",
                env.getProperty("spring.datasource.url"));
        assertEquals("postgres", env.getProperty("spring.datasource.username"));
        assertEquals("secretPass123", env.getProperty("spring.datasource.password"));
    }

    @Test
    void doesNotOverrideExplicitSpringDatasourceUrl() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("SPRING_DATASOURCE_URL", "jdbc:postgresql://custom:5432/customdb")
                .withProperty("DATABASE_URL", "postgresql://postgres:pass@other:5432/railway");

        processor.postProcessEnvironment(env, new SpringApplication());

        assertNull(env.getProperty("spring.datasource.url"));
    }
}
