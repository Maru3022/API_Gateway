package com.example.api_gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

    private final WebClient webClient;
    private final Map<String, Object> adminState;

    public AdminService(WebClient.Builder webClientBuilder) {
        this.webClient = webClientBuilder.build();
        this.adminState = new ConcurrentHashMap<>();
    }

    public ResponseEntity<Map<String, Object>> getServicesStatus() {
        log.info("Fetching services status from Eureka");
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> status = webClient
                    .get()
                    .uri("http://eureka-server:8761/eureka/apps")
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block();
            return ResponseEntity.ok(status);
        } catch (Exception ex) {
            log.error("Failed to fetch services status: {}", ex.getMessage(), ex);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
    }

    public ResponseEntity<Void> toggleService(String serviceName, boolean enabled) {
        log.info("Toggling service {} to {}", serviceName, enabled);
        adminState.put(serviceName, enabled);
        return ResponseEntity.ok().build();
    }

    public Map<String, Object> getAdminState() {
        return Map.copyOf(adminState);
    }
}
