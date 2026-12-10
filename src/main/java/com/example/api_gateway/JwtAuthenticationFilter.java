package com.example.api_gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import io.jsonwebtoken.JwtException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Locale;
import java.nio.charset.StandardCharsets;
import jakarta.annotation.PostConstruct;

@Component
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    public static final String VERIFIED_USER_ATTRIBUTE = JwtAuthenticationFilter.class.getName() + ".verifiedUser";

    private static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String USER_ROLE_HEADER = "X-User-Role";
    private static final String INTERNAL_GATEWAY_SECRET_HEADER = "X-Internal-Gateway-Secret";

    @Value("${gateway.jwt.user-id-header}")
    private String userIdHeader;

    @Value("${internal.gateway.secret}")
    private String gatewaySecret;

    private final JwtUtil jwtUtil;

    public JwtAuthenticationFilter(JwtUtil jwtUtil) {
        this.jwtUtil = jwtUtil;
    }

    @PostConstruct
    void validateGatewaySecret() {
        if (gatewaySecret == null || gatewaySecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("INTERNAL_GATEWAY_SECRET must contain at least 32 bytes");
        }
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        exchange.getAttributes().remove(VERIFIED_USER_ATTRIBUTE);
        String path = exchange.getRequest().getURI().getPath();
        if (path.startsWith("/actuator/") && !isPublicHealthProbe(exchange)) {
            exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return exchange.getResponse().setComplete();
        }
        if (HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())
                || path.startsWith("/api/v1/auth/")
                || (HttpMethod.GET.equals(exchange.getRequest().getMethod())
                    && path.matches("/api/v1/users/[0-9a-fA-F-]+/avatar"))
                || isPublicMediaAsset(exchange)
                || isPublicHealthProbe(exchange)) {
            return chain.filter(withoutIdentityHeaders(exchange));
        }

        String authHeader = exchange.getRequest().getHeaders().getFirst(AUTHORIZATION_HEADER);

        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
            return exchange.getResponse().setComplete();
        }

        String token = authHeader.substring(BEARER_PREFIX.length());

        return jwtUtil.validateToken(token)
                .flatMap(valid -> {
                    if (valid) {
                        return Mono.zip(jwtUtil.extractUsername(token), jwtUtil.extractRole(token))
                                .onErrorResume(JwtException.class, error -> Mono.empty())
                                .switchIfEmpty(Mono.defer(() -> {
                                    exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                                    return exchange.getResponse().setComplete().then(Mono.<reactor.util.function.Tuple2<String, String>>empty());
                                }))
                                .flatMap(identity -> {
                                    ServerHttpRequest mutatedRequest = exchange.getRequest().mutate()
                                            .headers(headers -> {
                                                headers.remove(userIdHeader);
                                                headers.remove(USER_ROLE_HEADER);
                                                headers.remove(INTERNAL_GATEWAY_SECRET_HEADER);
                                                headers.set(userIdHeader, identity.getT1());
                                                headers.set(USER_ROLE_HEADER, identity.getT2());
                                                headers.set(INTERNAL_GATEWAY_SECRET_HEADER, gatewaySecret);
                                            })
                                            .build();
                                    ServerWebExchange authenticatedExchange = exchange.mutate()
                                            .request(mutatedRequest)
                                            .build();
                                    authenticatedExchange.getAttributes().put(VERIFIED_USER_ATTRIBUTE, identity.getT1());
                                    return chain.filter(authenticatedExchange);
                                });
                    } else {
                        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                        return exchange.getResponse().setComplete();
                    }
                });
    }

    private boolean isPublicMediaAsset(ServerWebExchange exchange) {
        if (!HttpMethod.GET.equals(exchange.getRequest().getMethod())) {
            return false;
        }
        String path = exchange.getRequest().getURI().getPath().toLowerCase(Locale.ROOT);
        if (!path.startsWith("/api/v1/media/")) {
            return false;
        }
        return path.endsWith(".jpg") || path.endsWith(".jpeg")
                || path.endsWith(".png") || path.endsWith(".webp")
                || path.endsWith(".mp4") || path.endsWith(".webm");
    }

    private boolean isPublicHealthProbe(ServerWebExchange exchange) {
        if (!HttpMethod.GET.equals(exchange.getRequest().getMethod())) {
            return false;
        }
        String path = exchange.getRequest().getURI().getPath();
        return "/actuator/health".equals(path)
                || "/actuator/health/liveness".equals(path)
                || "/actuator/health/readiness".equals(path);
    }

    private ServerWebExchange withoutIdentityHeaders(ServerWebExchange exchange) {
        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.remove(userIdHeader);
                    headers.remove(USER_ROLE_HEADER);
                    headers.remove(INTERNAL_GATEWAY_SECRET_HEADER);
                    headers.set(INTERNAL_GATEWAY_SECRET_HEADER, gatewaySecret);
                })
                .build();
        return exchange.mutate().request(request).build();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 2;
    }
}
