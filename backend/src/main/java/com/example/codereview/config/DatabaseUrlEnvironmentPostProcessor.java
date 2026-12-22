package com.example.codereview.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Converts standard PaaS PostgreSQL URLs (e.g. Railway's DATABASE_URL:
 * postgresql://user:password@host:port/database) into Spring Boot JDBC properties
 * when SPRING_DATASOURCE_URL is not explicitly set.
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String explicitJdbcUrl = environment.getProperty("SPRING_DATASOURCE_URL");
        if (StringUtils.hasText(explicitJdbcUrl)) {
            return;
        }

        String databaseUrl = environment.getProperty("DATABASE_URL");
        if (!StringUtils.hasText(databaseUrl)) {
            return;
        }

        String trimmed = databaseUrl.trim();
        if (trimmed.startsWith("jdbc:")) {
            return;
        }
        if (!trimmed.startsWith("postgres://") && !trimmed.startsWith("postgresql://")) {
            return;
        }

        try {
            URI uri = URI.create(trimmed);
            String host = uri.getHost();
            int port = uri.getPort() > 0 ? uri.getPort() : 5432;
            String path = uri.getPath();
            String query = uri.getQuery();

            if (!StringUtils.hasText(host) || !StringUtils.hasText(path)) {
                return;
            }

            StringBuilder jdbcUrl = new StringBuilder("jdbc:postgresql://")
                    .append(host).append(':').append(port).append(path);
            if (StringUtils.hasText(query)) {
                jdbcUrl.append('?').append(query);
            }

            Map<String, Object> props = new HashMap<>();
            props.put("spring.datasource.url", jdbcUrl.toString());

            String userInfo = uri.getRawUserInfo();
            if (StringUtils.hasText(userInfo)) {
                int colonIdx = userInfo.indexOf(':');
                if (colonIdx >= 0) {
                    props.put("spring.datasource.username", decode(userInfo.substring(0, colonIdx)));
                    props.put("spring.datasource.password", decode(userInfo.substring(colonIdx + 1)));
                } else {
                    props.put("spring.datasource.username", decode(userInfo));
                }
            }

            environment.getPropertySources().addFirst(new MapPropertySource("railwayDatabaseUrl", props));
        } catch (Exception ignored) {
            // Leave Spring datasource properties to standard configuration if URL cannot be parsed
        }
    }

    private String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
