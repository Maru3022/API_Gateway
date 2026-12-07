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
import java.util.concurrent.atomic.AtomicReference;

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
                "eureka.client.fetch-registry=false",
                "eureka.client.register-with-eureka=false",
                "eureka.client.enabled=false",
                "management.tracing.sampling.probability=1",
                "management.tracing.opentelemetry.export.schedule-delay=100ms"
        })
@LoadBalancerClient(
        name = "training-service",
        configuration = OtelPropagationIntegrationTest.TrainingServiceLoadBalancerConfiguration.class)
class OtelPropagationIntegrationTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String INBOUND_SPAN_ID = "00f067aa0ba902b7";
    private static final AtomicReference<String> downstreamTraceparent = new AtomicReference<>();
    private static final AtomicReference<byte[]> exportedOtlpPayload = new AtomicReference<>();
    private static final AtomicBoolean downstreamAvailable = new AtomicBoolean(true);
    private static final HttpServer downstream = startServer(exchange -> {
        if (!downstreamAvailable.get()) {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
            return;
        }
        downstreamTraceparent.set(exchange.getRequestHeaders().getFirst("traceparent"));
        byte[] response = "ok".getBytes();
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    });
    private static final HttpServer otlpReceiver = startServer(exchange -> {
        exportedOtlpPayload.set(exchange.getRequestBody().readAllBytes());
        exchange.sendResponseHeaders(200, -1);
        exchange.close();
    });

    @LocalServerPort
    private int gatewayPort;

    @DynamicPropertySource
    static void configureEndpoints(DynamicPropertyRegistry registry) {
        registry.add("management.otlp.tracing.endpoint", () -> {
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
        HttpResponse<String> recovered = sendTrainingRequest();
        assertEquals(200, recovered.statusCode(), recovered.body());
        assertEquals("ok", recovered.body());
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
        otlpReceiver.stop(0);
    }

    @Test
    void propagatesW3CTraceContextToDownstreamAndExportsSpan() throws Exception {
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
            while (exportedOtlpPayload.get() == null && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }

            byte[] payload = exportedOtlpPayload.get();
            assertNotNull(payload, "The gateway did not export its span to the OTLP receiver");
            assertTrue(contains(payload, traceIdBytes),
                    "The exported OTLP payload did not contain the request trace ID");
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
                    return Flux.just(List.of(new DefaultServiceInstance(
                            "training-service-test",
                            "training-service",
                            "127.0.0.1",
                            downstream.getAddress().getPort(),
                            false)));
                }
            };
        }
    }
}
