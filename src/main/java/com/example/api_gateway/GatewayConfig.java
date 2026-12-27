package com.example.api_gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import reactor.core.publisher.Mono;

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

    @Bean
    public RedisRateLimiter authRedisRateLimiter() {
        return new RedisRateLimiter(authReplenishRate, authBurstCapacity);
    }
}
