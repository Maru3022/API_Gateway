package com.example.api_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.util.Objects;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GatewayRetryConfigurationTest {

    // Ensures retry policy stays limited to idempotent requests during future config changes.

    private Properties applicationProperties() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        return Objects.requireNonNull(yaml.getObject());
    }

    @Test
    void retriesOnlySafeMethodsForServerErrorsAndTransientNetworkFailures() {
        Properties properties = applicationProperties();
        String filter = "spring.cloud.gateway.server.webflux.default-filters[0].args.";

        assertEquals("Retry", properties.getProperty(
                "spring.cloud.gateway.server.webflux.default-filters[0].name"));
        assertEquals("2", properties.getProperty(filter + "retries"));
        assertEquals("SERVER_ERROR", properties.getProperty(filter + "series[0]"));
        assertEquals("GET", properties.getProperty(filter + "methods[0]"));
        assertEquals("HEAD", properties.getProperty(filter + "methods[1]"));
        assertEquals("OPTIONS", properties.getProperty(filter + "methods[2]"));
        assertEquals("java.io.IOException", properties.getProperty(filter + "exceptions[0]"));
        assertEquals("org.springframework.cloud.gateway.support.TimeoutException",
                properties.getProperty(filter + "exceptions[1]"));
    }

    @Test
    void boundsConnectionAndResponseTimeouts() {
        Properties properties = applicationProperties();
        String prefix = "spring.cloud.gateway.server.webflux.httpclient.";

        assertEquals("5000", properties.getProperty(prefix + "connect-timeout"));
        assertEquals("5s", properties.getProperty(prefix + "response-timeout"));
    }
}
