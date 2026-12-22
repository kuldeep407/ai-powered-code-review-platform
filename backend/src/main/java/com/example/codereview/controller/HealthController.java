package com.example.codereview.controller;

import com.example.codereview.dto.common.ApiResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final ObjectProvider<DataSource> dataSourceProvider;

    public HealthController(ObjectProvider<DataSource> dataSourceProvider) {
        this.dataSourceProvider = dataSourceProvider;
    }

    @GetMapping("/health")
    public ResponseEntity<ApiResponse<Map<String, String>>> health() {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("service", "codereview-platform");
        details.put("version", "1.0.0");

        DataSource ds = dataSourceProvider.getIfAvailable();
        if (ds != null) {
            try (Connection conn = ds.getConnection()) {
                if (conn.isValid(2)) {
                    details.put("database", "UP");
                    details.put("status", "UP");
                    return ResponseEntity.ok(ApiResponse.ok("AI Code Review Platform Service is running healthy", details));
                }
            } catch (Exception e) {
                details.put("database", "DOWN");
                details.put("status", "DEGRADED");
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .body(ApiResponse.error(HttpStatus.SERVICE_UNAVAILABLE.value(), "Database connectivity check failed", details));
            }
        }

        details.put("status", "UP");
        return ResponseEntity.ok(ApiResponse.ok("AI Code Review Platform Service is running healthy", details));
    }
}
