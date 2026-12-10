package com.example.api_gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeoutException;

@Configuration
public class GatewayConfig {

    @Value("${gateway.rate-limiter.replenish-rate}")
    private int replenishRate;

    @Value("${gateway.rate-limiter.burst-capacity}")
    private int burstCapacity;

    @Value("${gateway.auth-rate-limiter.replenish-rate:2}")
    private int authReplenishRate;

    @Value("${gateway.auth-rate-limiter.burst-capacity:5}")
    private int authBurstCapacity;

    @Value("${gateway.timeout:5000}")
    private long timeoutMs;

    private static final Set<HttpMethod> SAFE_METHODS = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS);

    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> {
            String user = exchange.getAttribute(JwtAuthenticationFilter.VERIFIED_USER_ATTRIBUTE);
            if (user != null && !user.isBlank()) {
                return Mono.just("user:" + user);
            }
            return Mono.just("anonymous:" + (exchange.getRequest().getRemoteAddress() != null
                    ? exchange.getRequest().getRemoteAddress().getHostString() : "unknown"));
        };
    }

    @Bean
    @Primary
    public RedisRateLimiter redisRateLimiter(ReactiveRedisTemplate<String, String> redisTemplate) {
        return new RedisRateLimiter(replenishRate, burstCapacity);
    }

    /**
     * Separate IP-based throttle for anonymous login and registration requests.
     * JwtAuthenticationFilter strips client-supplied identity headers on /auth/**,
     * so userKeyResolver falls back to the socket remote address.
     */
    @Bean
    public RedisRateLimiter authRedisRateLimiter() {
        return new RedisRateLimiter(authReplenishRate, authBurstCapacity);
    }

    /**
     * Global timeout filter — ensures no request hangs indefinitely waiting for downstream.
     * Applied before route-specific Resilience4j circuit breakers.
     */
    @Bean
    public GlobalFilter globalTimeoutFilter() {
        return (exchange, chain) -> {
            Duration timeout = Duration.ofMillis(timeoutMs);
            return chain.filter(exchange).timeout(timeout)
                    .onErrorResume(TimeoutException.class, e -> {
                        exchange.getResponse().setStatusCode(HttpStatus.GATEWAY_TIMEOUT);
                        return exchange.getResponse().setComplete();
                    });
        };
    }

    /**
     * Retry only for safe/idempotent HTTP methods — GET, HEAD, OPTIONS.
     * Does NOT retry POST/PUT/PATCH to avoid duplicate side effects.
     */
    @Bean
    public GlobalFilter safeMethodRetryFilter() {
        return (exchange, chain) -> {
            HttpMethod method = exchange.getRequest().getMethod();
            if (method != null && SAFE_METHODS.contains(method)) {
                return chain.filter(exchange).retryWhen(Retry.backoff(2, Duration.ofMillis(250))
                        .filter(this::isRetryable));
            }
            return chain.filter(exchange);
        };
    }

    private boolean isRetryable(Throwable throwable) {
        // Unwrap Reactor's OnErrorNotImplementedException / OnErrorResume
        Throwable cause = throwable;
        int depth = 0;
        while (cause != null && depth < 5) {
            if (cause instanceof ResponseStatusException rse
                    && rse.getStatusCode().is5xxServerError()) {
                return true;
            }
            cause = cause.getCause();
            depth++;
        }
        return false;
    }
}
