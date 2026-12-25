package com.example.api_gateway;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.util.Date;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import java.util.Set;
import java.util.UUID;
import jakarta.annotation.PostConstruct;

@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private long expiration;

    @Value("${jwt.issuer:fitflow}")
    private String issuer = "fitflow";

    @Value("${jwt.audience:fitflow-api}")
    private String audience = "fitflow-api";

    private static final Set<String> ALLOWED_ROLES = Set.of("ATHLETE", "COACH", "ADMIN");

    @PostConstruct
    void validateConfiguration() {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT_SECRET must contain at least 32 bytes");
        }
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalStateException("JWT_ISSUER must not be blank");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalStateException("JWT_AUDIENCE must not be blank");
        }
    }

    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public Mono<String> extractUsername(String token) {
        return Mono.fromCallable(() -> extractClaim(token, Claims::getSubject));
    }

    public Mono<String> extractRole(String token) {
        return Mono.fromCallable(() -> extractClaim(token, claims -> claims.get("role", String.class)));
    }

    public Mono<String> extractType(String token) {
        return Mono.fromCallable(() -> extractClaim(token, claims -> claims.get("type", String.class)));
    }

    public Mono<Date> extractExpiration(String token) {
        return Mono.just(extractClaim(token, Claims::getExpiration));
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    private Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private boolean isUuid(String value) {
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equalsIgnoreCase(value);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public Mono<Boolean> validateToken(String token) {
        return Mono.fromCallable(() -> {
            try {
                Claims claims = extractAllClaims(token);
                String subject = claims.getSubject();
                String role = claims.get("role", String.class);
                Date issuedAt = claims.getIssuedAt();
                Date expiresAt = claims.getExpiration();
                return subject != null
                        && !subject.isBlank()
                        && isUuid(subject)
                        && issuer.equals(claims.getIssuer())
                        && claims.getAudience() != null
                        && claims.getAudience().contains(audience)
                        && role != null
                        && ALLOWED_ROLES.contains(role)
                        && "access".equals(claims.get("type", String.class))
                        && issuedAt != null
                        && issuedAt.getTime() <= System.currentTimeMillis() + 30_000L
                        && expiresAt != null
                        && expiresAt.after(new Date());
            } catch (JwtException | IllegalArgumentException exception) {
                return false;
            }
        });
    }
}
