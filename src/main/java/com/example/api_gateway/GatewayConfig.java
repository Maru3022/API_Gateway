package com.example.api_gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.ConnectException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeoutException;

@Configuration
public class GatewayConfig {

    @Value("${gateway.rate-limiter.replenish-rate}")
    private int replenishRate;

    @Value("${gateway.rate-limiter.burst-capacity}")
    private int burstCapacity;

    @Value("${gateway.timeout:5000}")
    private long timeoutMs;

    private static final Set<HttpMethod> SAFE_METHODS =
            Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS);

    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> {
            String verifiedUser = exchange.getAttribute(JwtAuthenticationFilter.VERIFIED_USER_ATTRIBUTE);
            if (verifiedUser != null && !verifiedUser.isBlank()) {
                return Mono.just("user:" + verifiedUser);
            }
            // Gateway ingress is network-policy restricted to ingress-nginx, which overwrites X-Real-IP.
            String clientIp = exchange.getRequest().getHeaders().getFirst("X-Real-IP");
            if (clientIp != null && clientIp.length() <= 64 && clientIp.matches("[0-9A-Fa-f:.]+")) {
                return Mono.just("anonymous:" + clientIp);
            }
            String remoteAddress = exchange.getRequest().getRemoteAddress() != null
                    ? exchange.getRequest().getRemoteAddress().getHostString()
                    : "unknown";
            return Mono.just("anonymous:" + remoteAddress);
        };
    }

    @Bean
    @Primary
    public RedisRateLimiter redisRateLimiter(ReactiveRedisTemplate<String, String> redisTemplate) {
        return new RedisRateLimiter(replenishRate, burstCapacity);
    }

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

    @Bean
    public GlobalFilter safeMethodRetryFilter() {
        return (exchange, chain) -> {
            HttpMethod method = exchange.getRequest().getMethod();
            if (method != null && SAFE_METHODS.contains(method)) {
                return retrySafeMethod(exchange, chain, 0);
            }
            return chain.filter(exchange);
        };
    }

    private Mono<Void> retrySafeMethod(
            org.springframework.web.server.ServerWebExchange exchange,
            GatewayFilterChain chain,
            int attempt) {
        return chain.filter(exchange).onErrorResume(t -> {
            if (isRetryable(t) && attempt < 2) {
                Duration delay = Duration.ofMillis(250L * (attempt + 1));
                return Mono.delay(delay)
                        .then(retrySafeMethod(exchange, chain, attempt + 1));
            }
            return Mono.error(t);
        });
    }

    private boolean isRetryable(Throwable throwable) {
        Throwable cause = throwable;
        int depth = 0;
        while (cause != null && depth < 5) {
            if (cause instanceof ResponseStatusException rse
                    && rse.getStatusCode().is5xxServerError()) {
                return true;
            }
            if (cause instanceof ConnectException
                    || cause instanceof TimeoutException) {
                return true;
            }
            cause = cause.getCause();
            depth++;
        }
        return false;
    }
}
