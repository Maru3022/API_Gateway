package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GatewayRateLimitKeyResolverTest {
    @Test
    void usesAuthenticatedUserIdToIsolateRateLimitBuckets() {
        KeyResolver resolver = resolver();

        var firstUser = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/users/me")
                .header("X-User-Id", "user-1"));
        var secondUser = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/users/me")
                .header("X-User-Id", "user-2"));

        assertEquals("user:user-1", resolver.resolve(firstUser).block());
        assertEquals("user:user-2", resolver.resolve(secondUser).block());
    }

    @Test
    void missingIdentityFallsBackToClientAddressForPublicRoutes() {
        KeyResolver resolver = resolver();
        var firstClient = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/users/me")
                .remoteAddress(new InetSocketAddress("192.0.2.10", 1234)));
        var secondClient = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/users/me")
                .remoteAddress(new InetSocketAddress("198.51.100.10", 1234)));

        assertEquals("ip:192.0.2.10", resolver.resolve(firstClient).block());
        assertEquals("ip:198.51.100.10", resolver.resolve(secondClient).block());
    }

    @Test
    void missingIdentityAndRemoteAddressUsesAnonymousBucket() {
        KeyResolver resolver = resolver();
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/users/me"));

        assertEquals("anonymous", resolver.resolve(exchange).block());
    }

    private KeyResolver resolver() {
        var config = new GatewayConfig();
        ReflectionTestUtils.setField(config, "userIdHeader", "X-User-Id");
        return config.userKeyResolver();
    }
}
