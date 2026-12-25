package com.example.api_gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;

import java.net.ConnectException;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class GlobalErrorWebExceptionHandlerTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final GlobalErrorWebExceptionHandler handler = new GlobalErrorWebExceptionHandler(objectMapper);

    @Test
    void responseStatusExceptionMapsStatusAndDoesNotLeakMessage() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/test").build());
        exchange.getRequest().mutate().header(GlobalCorrelationIdFilter.CORRELATION_ID_HEADER, "corr-1").build();
        exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/test")
                .header(GlobalCorrelationIdFilter.CORRELATION_ID_HEADER, "corr-1").build());

        handler.handle(exchange, new ResponseStatusException(HttpStatus.NOT_FOUND, "secret-detail")).block();

        assertEquals(HttpStatus.NOT_FOUND, exchange.getResponse().getStatusCode());
        Map<?, ?> body = objectMapper.readValue(exchange.getResponse().getBodyAsString().block(), Map.class);
        assertEquals(404, body.get("status"));
        assertEquals("Not Found", body.get("error"));
        assertEquals("corr-1", body.get("correlationId"));
        assertEquals("corr-1", body.get("requestId"));
        assertFalse(body.toString().contains("secret-detail"));
    }

    @Test
    void timeoutMapsToGatewayTimeout() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/test").build());
        handler.handle(exchange, new RuntimeException(new TimeoutException("upstream timeout"))).block();

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, exchange.getResponse().getStatusCode());
        Map<?, ?> body = objectMapper.readValue(exchange.getResponse().getBodyAsString().block(), Map.class);
        assertEquals(504, body.get("status"));
        assertEquals("Gateway Timeout", body.get("error"));
    }

    @Test
    void connectExceptionMapsToServiceUnavailable() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/test").build());
        handler.handle(exchange, new RuntimeException(new ConnectException("connection refused"))).block();

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exchange.getResponse().getStatusCode());
        Map<?, ?> body = objectMapper.readValue(exchange.getResponse().getBodyAsString().block(), Map.class);
        assertEquals(503, body.get("status"));
        assertEquals("Service Unavailable", body.get("error"));
    }

    @Test
    void unexpectedExceptionMapsToInternalServerErrorWithoutLeak() throws Exception {
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/test").build());
        handler.handle(exchange, new RuntimeException("db password=secret")).block();

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exchange.getResponse().getStatusCode());
        Map<?, ?> body = objectMapper.readValue(exchange.getResponse().getBodyAsString().block(), Map.class);
        assertEquals(500, body.get("status"));
        assertEquals("Internal Server Error", body.get("error"));
        assertFalse(body.toString().contains("secret"));
    }
}
