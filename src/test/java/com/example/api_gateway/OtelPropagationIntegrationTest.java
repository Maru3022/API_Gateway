package com.example.api_gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.loadbalancer.annotation.LoadBalancerClient;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "jwt.secret=test-only-key-with-at-least-32-bytes-long",
                "internal.gateway.secret=test-only-internal-gateway-secret",
                "eureka.client.enabled=true",
                "eureka.client.fetch-registry=false",
                "eureka.client.register-with-eureka=true",
                "eureka.client.initial-instance-info-replication-interval-seconds=1",
                "eureka.client.eureka-server-connect-timeout-seconds=1",
                "eureka.client.eureka-server-read-timeout-seconds=1",
                "spring.cloud.loadbalancer.cache.enabled=false",
                "management.tracing.sampling.probability=1",
                "management.opentelemetry.tracing.export.schedule-delay=100ms"
        })
@LoadBalancerClient(
        name = "training-service",
        configuration = OtelPropagationIntegrationTest.TrainingServiceLoadBalancerConfiguration.class)
class OtelPropagationIntegrationTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String INBOUND_SPAN_ID = "00f067aa0ba902b7";
    private static final AtomicReference<String> downstreamTraceparent = new AtomicReference<>();
    private static final List<byte[]> exportedOtlpPayloads = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean downstreamAvailable = new AtomicBoolean(true);
    private static final AtomicBoolean eurekaAvailable = new AtomicBoolean(false);
    private static final AtomicBoolean trainingRegistered = new AtomicBoolean(true);
    private static final AtomicInteger gatewayRegistrationAttempts = new AtomicInteger();
    private static final AtomicInteger successfulGatewayRegistrations = new AtomicInteger();
    private static final AtomicReference<String> registeredApplication = new AtomicReference<>();
    private static final HttpServer downstream = startDownstream("instance-a");
    private static final HttpServer secondDownstream = startDownstream("instance-b");
    private static final HttpServer eureka = startServer(exchange -> {
        if ("POST".equals(exchange.getRequestMethod())
                && exchange.getRequestURI().getPath().matches("/eureka/apps/[^/]+")) {
            gatewayRegistrationAttempts.incrementAndGet();
            registeredApplication.set(exchange.getRequestURI().getPath().substring("/eureka/apps/".length()));
            if (eurekaAvailable.get()) {
                successfulGatewayRegistrations.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
            } else {
                exchange.sendResponseHeaders(503, -1);
            }
        } else {
            exchange.sendResponseHeaders(200, -1);
        }
        exchange.close();
    });
    private static final HttpServer otlpReceiver = startServer(exchange -> {
        exportedOtlpPayloads.add(exchange.getRequestBody().readAllBytes());
        exchange.sendResponseHeaders(200, -1);
        exchange.close();
    });

    @LocalServerPort
    private int gatewayPort;

    @DynamicPropertySource
    static void configureEndpoints(DynamicPropertyRegistry registry) {
        registry.add("eureka.client.service-url.defaultZone",
                () -> "http://127.0.0.1:" + eureka.getAddress().getPort() + "/eureka/");
        registry.add("management.opentelemetry.tracing.export.otlp.endpoint", () -> {
            String collectorEndpoint = System.getProperty("fitflow.otel.collector.endpoint");
            return collectorEndpoint != null
                    ? collectorEndpoint
                    : "http://127.0.0.1:" + otlpReceiver.getAddress().getPort() + "/v1/traces";
        });
    }

    @Test
    void discoversTrainingBackendAndReturnsToHealthyAfterTemporaryFailure() throws Exception {
        downstreamAvailable.set(false);
        HttpResponse<String> unavailable = sendTrainingRequest();
        assertEquals(503, unavailable.statusCode(), unavailable.body());

        downstreamAvailable.set(true);
        HttpResponse<String> first = sendTrainingRequest();
        HttpResponse<String> second = sendTrainingRequest();
        assertEquals(200, first.statusCode(), first.body());
        assertEquals(200, second.statusCode(), second.body());
        assertEquals(java.util.Set.of("instance-a", "instance-b"),
                java.util.Set.of(first.body(), second.body()));
    }

    @Test
    void returnsServiceUnavailableWhenNoTrainingInstanceIsRegistered() throws Exception {
        trainingRegistered.set(false);
        try {
            HttpResponse<String> response = sendTrainingRequest();
            assertEquals(503, response.statusCode(), response.body());
        } finally {
            trainingRegistered.set(true);
        }
    }

    @Test
    void registersGatewayAfterTemporaryEurekaOutage() throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (gatewayRegistrationAttempts.get() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertTrue(gatewayRegistrationAttempts.get() > 0, "Gateway never attempted Eureka registration");

        eurekaAvailable.set(true);
        deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (successfulGatewayRegistrations.get() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertTrue(successfulGatewayRegistrations.get() > 0,
                "Gateway did not register after Eureka recovered");
        assertEquals("API-GATEWAY", registeredApplication.get());
    }

    private HttpResponse<String> sendTrainingRequest() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + gatewayPort + "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @AfterAll
    static void stopServers() {
        downstream.stop(0);
        secondDownstream.stop(0);
        otlpReceiver.stop(0);
        eureka.stop(0);
    }

    @Test
    void propagatesW3CTraceContextToDownstreamAndExportsSpan() throws Exception {
        downstreamTraceparent.set(null);
        exportedOtlpPayloads.clear();
        String traceparent = "00-" + TRACE_ID + "-" + INBOUND_SPAN_ID + "-01";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + gatewayPort + "/api/v1/auth/login"))
                .timeout(Duration.ofSeconds(10))
                .header("traceparent", traceparent)
                .GET()
                .build();

        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode(), response.body());
        String propagatedTraceparent = downstreamTraceparent.get();
        assertNotNull(propagatedTraceparent);
        assertTrue(propagatedTraceparent.startsWith("00-" + TRACE_ID + "-"));
        assertNotEquals(INBOUND_SPAN_ID, propagatedTraceparent.split("-")[2]);

        String jaegerEndpoint = System.getProperty("fitflow.otel.jaeger.endpoint");
        if (jaegerEndpoint != null) {
            awaitJaegerTrace(jaegerEndpoint);
        } else {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            byte[] traceIdBytes = HexFormat.of().parseHex(TRACE_ID);
            boolean traceExported = exportedOtlpPayloads.stream()
                    .anyMatch(payload -> contains(payload, traceIdBytes));
            while (!traceExported && System.nanoTime() < deadline) {
                Thread.sleep(50);
                traceExported = exportedOtlpPayloads.stream()
                        .anyMatch(payload -> contains(payload, traceIdBytes));
            }

            assertTrue(traceExported,
                    "No OTLP export payload contained the request trace ID");
        }
    }

    private static void awaitJaegerTrace(String jaegerEndpoint) throws Exception {
        URI traceUri = URI.create(jaegerEndpoint + "/api/v3/traces/" + TRACE_ID);
        HttpClient client = HttpClient.newHttpClient();
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(traceUri).timeout(Duration.ofSeconds(2)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200 && response.body().contains(TRACE_ID)) {
                return;
            }
            Thread.sleep(100);
        }
        fail("The request trace was not exported through the Collector to Jaeger");
    }

    private static HttpServer startServer(com.sun.net.httpserver.HttpHandler handler) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", handler);
            server.start();
            return server;
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static boolean contains(byte[] bytes, byte[] sequence) {
        for (int i = 0; i <= bytes.length - sequence.length; i++) {
            int j = 0;
            while (j < sequence.length && bytes[i + j] == sequence[j]) {
                j++;
            }
            if (j == sequence.length) {
                return true;
            }
        }
        return false;
    }

    private static HttpServer startDownstream(String responseBody) {
        return startServer(exchange -> {
            if (!downstreamAvailable.get()) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            downstreamTraceparent.set(exchange.getRequestHeaders().getFirst("traceparent"));
            byte[] response = responseBody.getBytes();
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TrainingServiceLoadBalancerConfiguration {

        @Bean
        ServiceInstanceListSupplier trainingServiceInstanceListSupplier() {
            return new ServiceInstanceListSupplier() {
                @Override
                public String getServiceId() {
                    return "training-service";
                }

                @Override
                public Flux<List<ServiceInstance>> get() {
                    return Flux.just(trainingRegistered.get() ? List.of(
                            new DefaultServiceInstance(
                                    "training-service-a",
                                    "training-service",
                                    "127.0.0.1",
                                    downstream.getAddress().getPort(),
                                    false),
                            new DefaultServiceInstance(
                                    "training-service-b",
                                    "training-service",
                                    "127.0.0.1",
                                    secondDownstream.getAddress().getPort(),
                                    false)) : List.of());
                }
            };
        }
    }
}
