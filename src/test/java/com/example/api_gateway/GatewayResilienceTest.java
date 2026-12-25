package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GatewayResilienceTest {

    private final GatewayConfig config = new GatewayConfig();

    @Test
    void timeoutMapsTo504() {
        ReflectionTestUtils.setField(config, "timeoutMs", 25L);
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/trainings").build());

        config.globalTimeoutFilter()
                .filter(exchange, ex -> Mono.never())
                .block();

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, exchange.getResponse().getStatusCode());
    }

    @Test
    void getRetriesConnectException() {
        ReflectionTestUtils.setField(config, "timeoutMs", 5000L);
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/trainings").build());
        int[] calls = {0};
        GatewayFilterChain chain = ex -> {
            calls[0]++;
            return Mono.error(new ConnectException("downstream unavailable"));
        };

        assertThrows(RuntimeException.class,
                () -> config.safeMethodRetryFilter().filter(exchange, chain).block());
        assertEquals(3, calls[0]);
    }

    @Test
    void getRetriesTimeout() {
        ReflectionTestUtils.setField(config, "timeoutMs", 5000L);
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/trainings").build());
        int[] calls = {0};
        GatewayFilterChain chain = ex -> {
            calls[0]++;
            return Mono.error(new TimeoutException("downstream timeout"));
        };

        assertThrows(RuntimeException.class,
                () -> config.safeMethodRetryFilter().filter(exchange, chain).block());
        assertEquals(3, calls[0]);
    }

    @Test
    void postDoesNotRetry() {
        ReflectionTestUtils.setField(config, "timeoutMs", 5000L);
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/trainings").build());
        int[] calls = {0};
        GatewayFilterChain chain = ex -> {
            calls[0]++;
            return Mono.error(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        };

        assertThrows(RuntimeException.class,
                () -> config.safeMethodRetryFilter().filter(exchange, chain).block());
        assertEquals(1, calls[0]);
    }
}
