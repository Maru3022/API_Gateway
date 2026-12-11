package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.concurrent.atomic.AtomicReference;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;

class JwtAuthenticationFilterTest {
    @Test
    void gatewayAddsInternalSecretAndRemovesClientSuppliedValue() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/auth/login")
                .header("X-Internal-Gateway-Secret", "forged"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = request -> {
            forwarded.set(request);
            return reactor.core.publisher.Mono.empty();
        };
        var filter = new JwtAuthenticationFilter(mock(JwtUtil.class));
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");

        filter.filter(exchange, chain).block();

        assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders()
                .getFirst("X-Internal-Gateway-Secret"));
    }

    @Test
    void forgedIdentityWithoutTokenIsNotForwarded() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/users/123")
                .header("X-User-Id", "123"));
        var chain = mock(GatewayFilterChain.class);
        new JwtAuthenticationFilter(mock(JwtUtil.class)).filter(exchange, chain).block();
        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void malformedTokenIsRejectedWithoutThrowing() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "test-only-key-with-at-least-32-bytes-long");
        assertFalse(jwt.validateToken("not-a-jwt").block());
    }

    @Test
    void credentialedCorsHasValidOrigins() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/users"));
        var config = new SecurityConfig().corsConfigurationSource().getCorsConfiguration(exchange);
        assertNotNull(config);
        assertDoesNotThrow(config::validateAllowCredentials);
        assertNull(config.checkOrigin("https://untrusted.example"));
    }

    @Test
    void publicMediaDownloadWithoutTokenRemainsAnonymousAndStripsForgedIdentity() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/photo.png")
                .header("X-User-Id", "attacker")
                .header("X-User-Role", "ADMIN")
                .header("X-Internal-Gateway-Secret", "forged"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = request -> {
            forwarded.set(request);
            return reactor.core.publisher.Mono.empty();
        };
        var filter = new JwtAuthenticationFilter(mock(JwtUtil.class));
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-User-Role"));
        assertEquals("test-gateway-secret",
                forwarded.get().getRequest().getHeaders().getFirst("X-Internal-Gateway-Secret"));
    }

    @Test
    void authenticatedMediaDownloadUsesVerifiedGatewayIdentity() {
        var jwt = mock(JwtUtil.class);
        when(jwt.validateToken("valid-token")).thenReturn(reactor.core.publisher.Mono.just(true));
        when(jwt.extractUsername("valid-token")).thenReturn(reactor.core.publisher.Mono.just("owner-1"));
        when(jwt.extractRole("valid-token")).thenReturn(reactor.core.publisher.Mono.just("USER"));

        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/photo.png")
                .header("Authorization", "Bearer valid-token")
                .header("X-User-Id", "attacker"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = request -> {
            forwarded.set(request);
            return reactor.core.publisher.Mono.empty();
        };
        var filter = new JwtAuthenticationFilter(jwt);
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        assertEquals("owner-1", forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
        assertEquals("USER", forwarded.get().getRequest().getHeaders().getFirst("X-User-Role"));
    }

    @Test
    void invalidBearerMediaDownloadIsRejected() {
        var jwt = mock(JwtUtil.class);
        when(jwt.validateToken("invalid-token")).thenReturn(reactor.core.publisher.Mono.just(false));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/photo.png")
                .header("Authorization", "Bearer invalid-token"));
        var chain = mock(GatewayFilterChain.class);

        new JwtAuthenticationFilter(jwt).filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void expiredBearerMediaDownloadIsRejected() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "test-only-key-with-at-least-32-bytes-long");
        String expiredToken = Jwts.builder()
                .subject("owner-1")
                .claim("role", "USER")
                .claim("type", "access")
                .expiration(new Date(System.currentTimeMillis() - 60_000))
                .signWith(Keys.hmacShaKeyFor(
                        "test-only-key-with-at-least-32-bytes-long".getBytes(StandardCharsets.UTF_8)))
                .compact();
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/photo.png")
                .header("Authorization", "Bearer " + expiredToken));
        var chain = mock(GatewayFilterChain.class);
        var filter = new JwtAuthenticationFilter(jwt);
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }
}
