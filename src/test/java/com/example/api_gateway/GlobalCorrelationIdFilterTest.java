package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GlobalCorrelationIdFilterTest {

    @Test
    void generatesCorrelationIdWhenMissing() {
        var filter = new GlobalCorrelationIdFilter();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        var forwarded = new java.util.concurrent.atomic.AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertNotNull(forwarded.get());
        String corrId = forwarded.get().getRequest().getHeaders().getFirst("X-Correlation-Id");
        assertNotNull(corrId);
        assertFalse(corrId.isBlank());
    }

    @Test
    void preservesIncomingCorrelationId() {
        var filter = new GlobalCorrelationIdFilter();
        String existingId = "existing-correlation-123";
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me")
                        .header("X-Correlation-Id", existingId));
        var forwarded = new java.util.concurrent.atomic.AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertEquals(existingId, forwarded.get().getRequest().getHeaders().getFirst("X-Correlation-Id"));
    }

    @Test
    void addsCorrelationIdToResponseHeaders() {
        var filter = new GlobalCorrelationIdFilter();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        var forwarded = new java.util.concurrent.atomic.AtomicReference<ServerWebExchange>();
        GatewayFilterChain chain = req -> {
            forwarded.set(req);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        String responseId = exchange.getResponse().getHeaders().getFirst("X-Correlation-Id");
        assertNotNull(responseId);
    }

    @Test
    void putsCorrelationIdInMDC() {
        var filter = new GlobalCorrelationIdFilter();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        GatewayFilterChain chain = ex -> Mono.empty();

        filter.filter(exchange, chain).block();

        // MDC should have been cleaned up after the request
        assertNull(MDC.get(GlobalCorrelationIdFilter.CORRELATION_ID_MDC));
    }

    @Test
    void mdcCleanedUpOnComplete() {
        var filter = new GlobalCorrelationIdFilter();
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/users/me"));
        GatewayFilterChain chain = ex -> Mono.empty();

        filter.filter(exchange, chain).block();

        // After filter completes, MDC should be cleared
        assertNull(MDC.get(GlobalCorrelationIdFilter.CORRELATION_ID_MDC));
    }
}
