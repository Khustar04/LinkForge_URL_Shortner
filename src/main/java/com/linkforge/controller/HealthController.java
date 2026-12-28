package com.linkforge.controller;

import java.util.Map;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {

    @Operation(operationId = "health", tags = "Health", summary = "Check application status", description = """
            Public and unlimited. Reports the application status and original health version, without probing
            PostgreSQL or Redis.
            """)
    @GetMapping("/api/v1/health")
    public Map<String, String> health() {
        return Map.of(
                "application", "LinkForge",
                "status", "UP",
                "version", "1.0"
        );
    }
}
