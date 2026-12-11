package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewayRateLimitIdentityTest {
    private String resolve(String user, String path, boolean authenticated) {
        var jwt = mock(JwtUtil.class);
        when(jwt.validateToken("token")).thenReturn(Mono.just(true));
        when(jwt.extractUsername("token")).thenReturn(Mono.just(user));
        when(jwt.extractRole("token")).thenReturn(Mono.just("USER"));
        var filter = new JwtAuthenticationFilter(jwt);
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-secret");

        var builder = MockServerHttpRequest.get(path)
                .remoteAddress(new InetSocketAddress("127.0.0.1", 1234))
                .header("X-User-Id", "forged-user")
                .header("X-Forwarded-For", "203.0.113.5");
        if (authenticated) {
            builder.header("Authorization", "Bearer token");
        }
        var exchange = MockServerWebExchange.from(builder);
        var key = new AtomicReference<String>();
        GatewayFilterChain chain = forwarded -> new GatewayConfig().userKeyResolver()
                .resolve(forwarded).doOnNext(key::set).then();

        filter.filter(exchange, chain).block();
        return key.get();
    }

    @Test
    void authenticatedUsersBehindTheSameProxyHaveIndependentBuckets() {
        assertEquals("user:alice", resolve("alice", "/api/v1/users/me", true));
        assertEquals("user:bob", resolve("bob", "/api/v1/users/me", true));
    }

    @Test
    void anonymousMediaRequestsAreRejectedBeforeRateLimitResolution() {
        var filter = new JwtAuthenticationFilter(mock(JwtUtil.class));
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-secret");
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/media/public-photo.png")
                .remoteAddress(new InetSocketAddress("127.0.0.1", 1234)));
        GatewayFilterChain chain = mock(GatewayFilterChain.class);

        filter.filter(exchange, chain).block();

        assertEquals(org.springframework.http.HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        org.mockito.Mockito.verifyNoInteractions(chain);
    }
}
