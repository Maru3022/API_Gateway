package com.example.api_gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.MethodNotAllowedException;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GatewayErrorWebExceptionHandlerTest {

    private final GlobalErrorWebExceptionHandler handler =
            new GlobalErrorWebExceptionHandler(new ObjectMapper());

    @ParameterizedTest
    @ValueSource(ints = {400, 404, 405, 413, 429, 502, 503, 504})
    void preservesKnownHttpStatusWithoutExposingExceptionMessage(int status) {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/TRAINING-SERVICE/actuator/env"));

        handler.handle(exchange, new ResponseStatusException(
                HttpStatus.valueOf(status), "internal-password at https://db.internal")).block();

        assertEquals(status, exchange.getResponse().getStatusCode().value());
        String body = exchange.getResponse().getBodyAsString().block();
        assertNotNull(body);
        assertFalse(body.contains("internal-password"));
        assertFalse(body.contains("db.internal"));
        assertTrue(body.contains("\"status\":" + status));
        assertNotNull(exchange.getResponse().getHeaders()
                .getFirst(GlobalCorrelationIdFilter.CORRELATION_ID_HEADER));
    }

    @Test
    void preservesAllowHeaderForMethodNotAllowed() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/missing"));

        handler.handle(exchange, new MethodNotAllowedException("POST", List.of(HttpMethod.GET))).block();

        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, exchange.getResponse().getStatusCode());
        assertTrue(exchange.getResponse().getHeaders().getAllow().contains(HttpMethod.GET));
    }

    @Test
    void unexpectedFailureUsesGenericSafeInternalServerError() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/test"));
        exchange.getResponse().getHeaders()
                .set(GlobalCorrelationIdFilter.CORRELATION_ID_HEADER, "known-request-id");

        handler.handle(exchange, new IllegalStateException("internal-password")).block();

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, exchange.getResponse().getStatusCode());
        String body = exchange.getResponse().getBodyAsString().block();
        assertNotNull(body);
        assertFalse(body.contains("internal-password"));
        assertTrue(body.contains("known-request-id"));
    }

    @Test
    void doesNotRewriteAnAlreadyCommittedResponse() {
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/test"));
        exchange.getResponse().setStatusCode(HttpStatus.OK);
        exchange.getResponse().setComplete().block();

        var failure = new IllegalStateException("already committed");
        var thrown = assertThrows(IllegalStateException.class,
                () -> handler.handle(exchange, failure).block());

        assertSame(failure, thrown);
        assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
    }
}
