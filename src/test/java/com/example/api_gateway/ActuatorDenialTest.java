package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ActuatorDenialTest {

    private JwtAuthenticationFilter filter() {
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(mock(JwtUtil.class));
        ReflectionTestUtils.setField(filter, "gatewaySecret", "test-gateway-secret");
        ReflectionTestUtils.setField(filter, "userIdHeader", "X-User-Id");
        return filter;
    }

    @Test
    void onlyGetHealthProbeEndpointsArePublic() {
        for (String path : new String[]{
                "/actuator/health",
                "/actuator/health/liveness",
                "/actuator/health/readiness"
        }) {
            var exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path));
            var forwarded = new AtomicReference<ServerWebExchange>();
            GatewayFilterChain chain = request -> {
                forwarded.set(request);
                return Mono.empty();
            };

            filter().filter(exchange, chain).block();

            assertNotNull(forwarded.get(), path);
            assertEquals("test-gateway-secret", forwarded.get().getRequest().getHeaders()
                    .getFirst("X-Internal-Gateway-Secret"));
        }
    }

    @Test
    void sensitiveAndNonGetActuatorEndpointsAreRejectedBeforeRouting() {
        Object[][] requests = {
                {HttpMethod.GET, "/actuator"},
                {HttpMethod.GET, "/actuator/env"},
                {HttpMethod.GET, "/actuator/health/db"},
                {HttpMethod.GET, "/actuator/health/custom"},
                {HttpMethod.GET, "/actuator/prometheus"},
                {HttpMethod.GET, "/actuator/heapdump"},
                {HttpMethod.POST, "/actuator/health"},
                {HttpMethod.POST, "/actuator/health/readiness"},
                {HttpMethod.OPTIONS, "/actuator/health"}
        };

        for (Object[] request : requests) {
            var exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.method((HttpMethod) request[0], (String) request[1]));
            GatewayFilterChain chain = mock(GatewayFilterChain.class);

            filter().filter(exchange, chain).block();

            assertEquals(HttpStatus.NOT_FOUND, exchange.getResponse().getStatusCode(),
                    request[0] + " " + request[1]);
            verifyNoInteractions(chain);
        }
    }
}
