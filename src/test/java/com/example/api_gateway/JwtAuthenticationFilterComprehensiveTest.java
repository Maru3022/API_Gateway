package com.example.api_gateway;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtAuthenticationFilterComprehensiveTest {

    private JwtUtil jwtUtil;
    private JwtAuthenticationFilter filter;
    private SecretKey signingKey;

    @BeforeEach
    void setUp() {
        jwtUtil = mock(JwtUtil.class);
        filter = new JwtAuthenticationFilter(jwtUtil);
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");
        signingKey = Keys.hmacShaKeyFor("test-only-key-with-at-least-32-bytes-long-secret".getBytes(StandardCharsets.UTF_8));
    }

    // --- Valid JWT ---

    @Test
    void validJwtPassesThroughWithCorrectHeaders() {
        String token = createToken("user-123", "USER", "access");
        when(jwtUtil.validateToken(token)).thenReturn(Mono.just(true));
        when(jwtUtil.extractUsername(token)).thenReturn(Mono.just("user-123"));
        when(jwtUtil.extractRole(token)).thenReturn(Mono.just("USER"));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/users/me")
                        .header("Authorization", "Bearer " + token));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        // Response status is set by downstream, not by the filter
        assertNotNull(forwarded.get(), "Chain should be called");
        assertEquals("user-123", forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
        assertEquals("USER", forwarded.get().getRequest().getHeaders().getFirst("X-User-Role"));
        assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders().getFirst("X-Internal-Gateway-Secret"));
    }

    // --- Expired JWT ---

    @Test
    void expiredJwtIsRejected() {
        String token = createToken("user-123", "USER", "access", new Date(System.currentTimeMillis() - 86400000));
        when(jwtUtil.validateToken(token)).thenReturn(Mono.just(false));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Bearer " + token));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    // --- Invalid JWT ---

    @Test
    void invalidJwtSignatureIsRejected() {
        when(jwtUtil.validateToken("invalid.token.here")).thenReturn(Mono.just(false));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Bearer invalid.token.here"));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void malformedTokenIsRejected() {
        when(jwtUtil.validateToken("not-a-jwt")).thenReturn(Mono.just(false));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Bearer not-a-jwt"));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    // --- Missing JWT ---

    @Test
    void missingAuthorizationHeaderIsRejected() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void emptyBearerTokenIsRejected() {
        when(jwtUtil.validateToken("")).thenReturn(Mono.just(false));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Bearer "));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void nonBearerAuthorizationIsRejected() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Basic dXNlcjpwYXNz"));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    // --- Public endpoints ---

    @Test
    void publicAuthEndpointDoesNotRequireJwt() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auth/login"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get(), "Chain should be called for public endpoint");
        assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders().getFirst("X-Internal-Gateway-Secret"));
    }

    @Test
    void publicMediaEndpointDoesNotRequireJwt() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/media/image.png"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get(), "Chain should be called for public media endpoint");
    }

    @Test
    void authenticatedMediaDownloadUsesVerifiedGatewayIdentity() {
        String token = createToken("owner-1", "USER", "access");
        when(jwtUtil.validateToken(token)).thenReturn(Mono.just(true));
        when(jwtUtil.extractUsername(token)).thenReturn(Mono.just("owner-1"));
        when(jwtUtil.extractRole(token)).thenReturn(Mono.just("USER"));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/media/private-photo.png")
                        .header("Authorization", "Bearer " + token)
                        .header("X-User-Id", "forged-admin"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        assertEquals("owner-1", forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
        assertEquals("USER", forwarded.get().getRequest().getHeaders().getFirst("X-User-Role"));
        assertEquals("test-gateway-secret",
                forwarded.get().getRequest().getHeaders().getFirst("X-Internal-Gateway-Secret"));
    }

    @Test
    void invalidBearerMediaDownloadIsRejectedInsteadOfDowngradedToAnonymous() {
        when(jwtUtil.validateToken("invalid-token")).thenReturn(Mono.just(false));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/media/private-photo.png")
                        .header("Authorization", "Bearer invalid-token"));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void publicAvatarEndpointDoesNotRequireJwt() {
        // Use a valid UUID format that matches the regex pattern
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/550e8400-e29b-41d4-a716-446655440000/avatar"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get(), "Chain should be called for public avatar endpoint");
    }

    @Test
    void actuatorEndpointDoesNotRequireJwt() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/health"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get(), "Chain should be called for actuator endpoint");
    }

    // --- Protected endpoints ---

    @Test
    void protectedEndpointWithoutJwtIsRejected() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void protectedPostEndpointWithoutJwtIsRejected() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/trainings"));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    // --- Header spoofing ---

    @Test
    void xForwardedForIsStrippedFromAuthenticatedRequest() {
        String token = createToken("user-123", "USER", "access");
        when(jwtUtil.validateToken(token)).thenReturn(Mono.just(true));
        when(jwtUtil.extractUsername(token)).thenReturn(Mono.just("user-123"));
        when(jwtUtil.extractRole(token)).thenReturn(Mono.just("USER"));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Forwarded-For", "203.0.113.5"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-Forwarded-For"));
    }

    @Test
    void xRealIpIsStrippedFromAuthenticatedRequest() {
        String token = createToken("user-123", "USER", "access");
        when(jwtUtil.validateToken(token)).thenReturn(Mono.just(true));
        when(jwtUtil.extractUsername(token)).thenReturn(Mono.just("user-123"));
        when(jwtUtil.extractRole(token)).thenReturn(Mono.just("USER"));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Real-IP", "10.0.0.1"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-Real-IP"));
    }

    @Test
    void forgedUserIdHeaderIsReplacedWithJwtSubject() {
        String token = createToken("user-123", "USER", "access");
        when(jwtUtil.validateToken(token)).thenReturn(Mono.just(true));
        when(jwtUtil.extractUsername(token)).thenReturn(Mono.just("user-123"));
        when(jwtUtil.extractRole(token)).thenReturn(Mono.just("USER"));

        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("Authorization", "Bearer " + token)
                        .header("X-User-Id", "forged-admin"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertEquals("user-123", forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
    }

    @Test
    void forgedIdentityHeadersStrippedFromPublicRequest() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/media/image.png")
                        .header("X-User-Id", "hacker")
                        .header("X-User-Role", "ADMIN")
                        .header("X-Internal-Gateway-Secret", "forged"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        // Identity headers stripped, internal secret set to gateway value
        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-User-Role"));
        assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders().getFirst("X-Internal-Gateway-Secret"));
    }

    // --- CORS ---

    @Test
    void optionsRequestPassesWithoutJwt() {
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.options("/api/v1/users/me"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get(), "Chain should be called for OPTIONS");
    }

    // --- Helper ---

    private String createToken(String subject, String role, String type) {
        return createToken(subject, role, type, new Date(System.currentTimeMillis() + 86400000));
    }

    private String createToken(String subject, String role, String type, Date expiration) {
        return Jwts.builder()
                .issuer("fitflow")
                .subject(subject)
                .claim("aud", "fitflow-api")
                .claim("role", role)
                .claim("type", type)
                .issuedAt(new Date())
                .notBefore(new Date(System.currentTimeMillis() - 1_000))
                .expiration(expiration)
                .signWith(signingKey)
                .compact();
    }
}
