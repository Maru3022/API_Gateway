package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GatewayConfigTest {
    @Test
    void anonymousRateLimitUsesClientIpFromTrustedIngress() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/auth/login")
                .header("X-Real-IP", "203.0.113.42")
                .header("X-User-Id", "forged-user"));
        String key = new GatewayConfig().userKeyResolver().resolve(exchange).block();
        assertEquals("anonymous:203.0.113.42", key);
    }

    @Test
    void authenticatedRateLimitUsesOnlyVerifiedJwtSubject() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/users")
                .header("X-Real-IP", "203.0.113.42")
                .header("X-User-Id", "forged-user"));
        exchange.getAttributes().put(JwtAuthenticationFilter.VERIFIED_USER_ATTRIBUTE, "verified-user");
        String key = new GatewayConfig().userKeyResolver().resolve(exchange).block();
        assertEquals("user:verified-user", key);
    }

    @Test
    void malformedClientIpHeaderFallsBackToRemoteAddress() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/auth/login")
                .header("X-Real-IP", "attacker.example"));
        String key = new GatewayConfig().userKeyResolver().resolve(exchange).block();
        assertEquals("anonymous:unknown", key);
    }
}
