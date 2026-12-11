package com.example.api_gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;

@Configuration
public class GatewayConfig {

    @Value("${gateway.rate-limiter.replenish-rate}")
    private int replenishRate;

    @Value("${gateway.rate-limiter.burst-capacity}")
    private int burstCapacity;

    @Value("${gateway.jwt.user-id-header:X-User-Id}")
    private String userIdHeader;

    @Bean
    public KeyResolver userKeyResolver() {
        return exchange -> Mono.justOrEmpty(exchange.getRequest().getHeaders().getFirst(userIdHeader))
                .filter(userId -> !userId.isBlank())
                .map(userId -> "user:" + userId)
                .switchIfEmpty(Mono.fromSupplier(() -> clientAddressKey(exchange)));
    }

    private String clientAddressKey(ServerWebExchange exchange) {
        InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
        return remoteAddress == null ? "anonymous" : "ip:" + remoteAddress.getHostString();
    }

    @Bean
    public RedisRateLimiter redisRateLimiter(ReactiveRedisTemplate<String, String> redisTemplate) {
        return new RedisRateLimiter(replenishRate, burstCapacity);
    }
}
