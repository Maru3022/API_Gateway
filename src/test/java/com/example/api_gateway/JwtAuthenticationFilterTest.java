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
    void anonymousPublicMediaCannotForwardForgedIdentityHeaders() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/public-photo.png")
                .header("X-User-Id", "forged-admin")
                .header("X-User-Role", "ADMIN")
                .header("X-Internal-Gateway-Secret", "forged"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = request -> {
            forwarded.set(request);
            return reactor.core.publisher.Mono.empty();
        };
        var filter = new JwtAuthenticationFilter(mock(JwtUtil.class));
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
        assertNull(forwarded.get().getRequest().getHeaders().getFirst("X-User-Role"));
        assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders()
                .getFirst("X-Internal-Gateway-Secret"));
    }

    @Test
    void invalidBearerTokenCannotDowngradePrivateMediaDownloadToAnonymous() {
        var jwt = mock(JwtUtil.class);
        when(jwt.validateToken("invalid-token")).thenReturn(reactor.core.publisher.Mono.just(false));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/private-document.pdf")
                .header("Authorization", "Bearer invalid-token"));
        var chain = mock(GatewayFilterChain.class);
        var filter = new JwtAuthenticationFilter(jwt);
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");

        filter.filter(exchange, chain).block();

        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void authenticatedMediaDownloadForwardsOnlyVerifiedIdentity() {
        var jwt = mock(JwtUtil.class);
        when(jwt.validateToken("valid-token")).thenReturn(reactor.core.publisher.Mono.just(true));
        when(jwt.extractUsername("valid-token")).thenReturn(reactor.core.publisher.Mono.just("owner-1"));
        when(jwt.extractRole("valid-token")).thenReturn(reactor.core.publisher.Mono.just("USER"));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/private-document.pdf")
                .header("Authorization", "Bearer valid-token")
                .header("X-User-Id", "forged-admin")
                .header("X-User-Role", "ADMIN"));
        var forwarded = new AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = request -> {
            forwarded.set(request);
            return reactor.core.publisher.Mono.empty();
        };
        var filter = new JwtAuthenticationFilter(jwt);
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        assertEquals("owner-1", forwarded.get().getRequest().getHeaders().getFirst("X-User-Id"));
        assertEquals("USER", forwarded.get().getRequest().getHeaders().getFirst("X-User-Role"));
        assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders()
                .getFirst("X-Internal-Gateway-Secret"));
        assertEquals("owner-1", forwarded.get().getAttribute(JwtAuthenticationFilter.VERIFIED_USER_ATTRIBUTE));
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
    void mediaDownloadsRequireAuthentication() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/private-document.pdf"));
        var chain = mock(GatewayFilterChain.class);
        new JwtAuthenticationFilter(mock(JwtUtil.class)).filter(exchange, chain).block();
        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        verifyNoInteractions(chain);
    }

    @Test
    void onlyExactGetHealthProbePathsArePublic() {
        for (String path : new String[]{
                "/actuator/health",
                "/actuator/health/liveness",
                "/actuator/health/readiness"
        }) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
            var forwarded = new AtomicReference<ServerWebExchange>();
            GatewayFilterChain chain = request -> {
                forwarded.set(request);
                return reactor.core.publisher.Mono.empty();
            };
            var filter = new JwtAuthenticationFilter(mock(JwtUtil.class));
            ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");

            filter.filter(exchange, chain).block();

            assertNotNull(forwarded.get(), path);
            assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders()
                    .getFirst("X-Internal-Gateway-Secret"));
        }
    }

    @Test
    void actuatorMetricsAndRouteIntrospectionAreNotPublicOnApplicationPort() {
        for (String path : new String[]{"/actuator/prometheus", "/actuator/metrics", "/actuator/gateway"}) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
            var chain = mock(GatewayFilterChain.class);
            new JwtAuthenticationFilter(mock(JwtUtil.class)).filter(exchange, chain).block();
            assertEquals(HttpStatus.NOT_FOUND, exchange.getResponse().getStatusCode());
            verifyNoInteractions(chain);
        }
    }

    @Test
    void healthDetailsSubpathsAndNonGetProbesAreNotPublic() {
        for (var request : new org.springframework.mock.http.server.reactive.MockServerHttpRequest[]{
                MockServerHttpRequest.get("/actuator/health/db").build(),
                MockServerHttpRequest.post("/actuator/health/readiness").build()
        }) {
            var exchange = MockServerWebExchange.from(request);
            var chain = mock(GatewayFilterChain.class);
            new JwtAuthenticationFilter(mock(JwtUtil.class)).filter(exchange, chain).block();
            assertEquals(HttpStatus.NOT_FOUND, exchange.getResponse().getStatusCode());
            verifyNoInteractions(chain);
        }
    }

    @Test
    void sensitiveActuatorEndpointsReturnNotFound() {
        for (String path : new String[]{
                "/actuator/env",
                "/actuator/env/test",
                "/actuator/heapdump",
                "/actuator/configprops",
                "/actuator/mappings",
                "/actuator/beans",
                "/actuator/conditions",
                "/actuator/threaddump",
                "/actuator/loggers",
                "/actuator/loggers/ROOT",
                "/actuator/caches",
                "/actuator/scheduledtasks",
                "/actuator/shutdown",
                "/actuator/liquibase",
                "/actuator/flyway",
                "/actuator/integrationgraph"
        }) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
            var chain = mock(GatewayFilterChain.class);

            new JwtAuthenticationFilter(mock(JwtUtil.class)).filter(exchange, chain).block();

            assertEquals(HttpStatus.NOT_FOUND, exchange.getResponse().getStatusCode());
            verifyNoInteractions(chain);
        }
    }
}
