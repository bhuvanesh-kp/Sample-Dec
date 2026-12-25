package com.system.distributed.api;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Convenience /healthz alias backed by Spring Boot Actuator health (including DB ping).
 */
@RestController
public class HealthController {

    private final HealthEndpoint healthEndpoint;

    public HealthController(HealthEndpoint healthEndpoint) {
        this.healthEndpoint = healthEndpoint;
    }

    @GetMapping("/healthz")
    public ResponseEntity<Map<String, String>> healthz() {
        boolean up = Status.UP.equals(healthEndpoint.health().getStatus());
        Map<String, String> body = new LinkedHashMap<>();
        body.put("status", up ? "ok" : "error");
        body.put("db", up ? "ok" : "unavailable");
        return up ? ResponseEntity.ok(body) : ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }
}
