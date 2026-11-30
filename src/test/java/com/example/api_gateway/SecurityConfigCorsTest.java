package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.cors.CorsConfiguration;

import static org.junit.jupiter.api.Assertions.*;

class SecurityConfigCorsTest {

    @Test
    void corsAllowsSpecifiedOrigins() {
        var source = new SecurityConfig().corsConfigurationSource();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        var config = source.getCorsConfiguration(exchange);

        assertNotNull(config);
        assertTrue(config.getAllowedOrigins().contains("http://localhost:3000"));
        assertTrue(config.getAllowedOrigins().contains("http://localhost:5173"));
    }

    @Test
    void corsRejectsUnknownOrigin() {
        var source = new SecurityConfig().corsConfigurationSource();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        var config = source.getCorsConfiguration(exchange);

        // When allowCredentials is true, wildcard "*" origin is replaced by explicit list
        assertNull(config.checkOrigin("https://evil.example.com"));
    }

    @Test
    void corsHasExplicitHeadersNotWildcard() {
        var source = new SecurityConfig().corsConfigurationSource();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        var config = source.getCorsConfiguration(exchange);

        // Must NOT contain wildcard — that's invalid with allowCredentials=true
        assertFalse(config.getAllowedHeaders().contains("*"),
                "allowedHeaders must not be '*' when allowCredentials is true");
        assertTrue(config.getAllowedHeaders().contains("Authorization"));
        assertTrue(config.getAllowedHeaders().contains("Content-Type"));
    }

    @Test
    void corsAllowsCredentials() {
        var source = new SecurityConfig().corsConfigurationSource();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        var config = source.getCorsConfiguration(exchange);

        assertTrue(config.getAllowCredentials());
        assertDoesNotThrow(config::validateAllowCredentials);
    }

    @Test
    void corsExposesCorrelationIdHeader() {
        var source = new SecurityConfig().corsConfigurationSource();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        var config = source.getCorsConfiguration(exchange);

        assertTrue(config.getExposedHeaders().contains("X-Correlation-Id"));
    }
}
