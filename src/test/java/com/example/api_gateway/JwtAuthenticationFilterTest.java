package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.concurrent.atomic.AtomicReference;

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
    void acceptsTrainingServiceHmacAccessToken() throws Exception {
        String secret = "test-only-key-with-at-least-32-bytes-long";
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", secret);

        long now = System.currentTimeMillis();
        var claims = new JWTClaimsSet.Builder()
                .issuer("fitflow")
                .audience(java.util.List.of("fitflow-api"))
                .subject("7f7b1db4-9832-42bc-9ac5-54e0dca7fd11")
                .claim("username", "athlete")
                .claim("role", "ATHLETE")
                .claim("type", "access")
                .notBeforeTime(new java.util.Date(now - 1_000))
                .expirationTime(new java.util.Date(now + 60_000))
                .build();
        var signed = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        signed.sign(new MACSigner(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        assertTrue(jwt.validateToken(signed.serialize()).block());
        assertEquals("7f7b1db4-9832-42bc-9ac5-54e0dca7fd11", jwt.extractUsername(signed.serialize()).block());
        assertEquals("ATHLETE", jwt.extractRole(signed.serialize()).block());
    }

    @Test
    void rejectsEncryptedCompressedJwtWithoutAttemptingDecompression() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "test-only-key-with-at-least-32-bytes-long");
        String header = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"RSA-OAEP\",\"enc\":\"A256GCM\",\"zip\":\"DEF\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertFalse(jwt.validateToken(header + "..AA.AA.AA").block());
    }

    @Test
    void rejectsTokenWithInvalidHmacSignature() throws Exception {
        String secret = "test-only-key-with-at-least-32-bytes-long";
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", secret);
        var claims = new JWTClaimsSet.Builder()
                .subject("athlete")
                .claim("role", "ATHLETE")
                .claim("type", "access")
                .expirationTime(new java.util.Date(System.currentTimeMillis() + 60_000))
                .build();
        var signed = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        signed.sign(new MACSigner("a-different-key-with-at-least-32-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertFalse(jwt.validateToken(signed.serialize()).block());
    }

    @Test
    void publicPrometheusScrapePassesWithoutJwtAndStripsClientIdentity() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/actuator/prometheus")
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
    void nonGetPrometheusRequestRemainsBlocked() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/actuator/prometheus"));
        var chain = mock(GatewayFilterChain.class);

        new JwtAuthenticationFilter(mock(JwtUtil.class)).filter(exchange, chain).block();

        assertEquals(HttpStatus.NOT_FOUND, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void credentialedCorsHasValidOrigins() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/users"));
        var config = new SecurityConfig().corsConfigurationSource().getCorsConfiguration(exchange);
        assertNotNull(config);
        assertDoesNotThrow(config::validateAllowCredentials);
        assertEquals("http://127.0.0.1:5173", config.checkOrigin("http://127.0.0.1:5173"));
        assertEquals("http://localhost:5173", config.checkOrigin("http://localhost:5173"));
        assertEquals("http://127.0.0.1:5174", config.checkOrigin("http://127.0.0.1:5174"));
        assertEquals("http://localhost:5174", config.checkOrigin("http://localhost:5174"));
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
        assertEquals("test-gateway-secret",
                forwarded.get().getRequest().getHeaders().getFirst("X-Internal-Gateway-Secret"));
    }

    @Test
    void invalidBearerMediaDownloadIsRejected() {
        var jwt = mock(JwtUtil.class);
        when(jwt.validateToken("invalid-token")).thenReturn(reactor.core.publisher.Mono.just(false));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/photo.png")
                .header("Authorization", "Bearer invalid-token"));
        var chain = mock(GatewayFilterChain.class);
        var filter = new JwtAuthenticationFilter(jwt);
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }
}
