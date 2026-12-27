package com.example.api_gateway;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import jakarta.annotation.PostConstruct;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.util.Date;
import java.util.Set;
import java.util.function.Function;

@Component
public class JwtUtil {

    private static final Set<JWSAlgorithm> ALLOWED_ALGORITHMS = Set.of(
            JWSAlgorithm.HS256,
            JWSAlgorithm.HS384,
            JWSAlgorithm.HS512
    );

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private long expiration;

    @Value("${jwt.issuer:fitflow}")
    private String issuer = "fitflow";

    @Value("${jwt.audience:fitflow-api}")
    private String audience = "fitflow-api";

    private static final int MIN_SECRET_BYTES = 32;

    @PostConstruct
    void validateSecretStrength() {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("JWT secret must contain at least 32 bytes (256 bits)");
        }
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalStateException("JWT issuer and audience must be configured");
        }
    }

    public Mono<String> extractUsername(String token) {
        return Mono.fromCallable(() -> extractClaim(token, JWTClaimsSet::getSubject));
    }

    public Mono<String> extractRole(String token) {
        return Mono.fromCallable(() -> extractClaim(token, claims -> (String) claims.getClaim("role")));
    }

    public Mono<String> extractType(String token) {
        return Mono.fromCallable(() -> extractClaim(token, claims -> (String) claims.getClaim("type")));
    }

    public Mono<Date> extractExpiration(String token) {
        return Mono.fromCallable(() -> extractClaim(token, JWTClaimsSet::getExpirationTime));
    }

    public <T> T extractClaim(String token, Function<JWTClaimsSet, T> claimsResolver) {
        return claimsResolver.apply(extractAllClaims(token));
    }

    private JWTClaimsSet extractAllClaims(String token) {
        try {
            SignedJWT signedJwt = SignedJWT.parse(token);
            JWSAlgorithm algorithm = signedJwt.getHeader().getAlgorithm();
            if (!ALLOWED_ALGORITHMS.contains(algorithm)) {
                throw new InvalidTokenException("Unsupported JWT signing algorithm");
            }

            byte[] secretBytes = secret.getBytes(StandardCharsets.UTF_8);
            if (!signedJwt.verify(new MACVerifier(secretBytes))) {
                throw new InvalidTokenException("Invalid JWT signature");
            }

            return signedJwt.getJWTClaimsSet();
        } catch (ParseException | JOSEException exception) {
            throw new InvalidTokenException("Invalid signed JWT", exception);
        }
    }

    public Mono<Boolean> validateToken(String token) {
        return Mono.fromCallable(() -> {
            try {
                JWTClaimsSet claims = extractAllClaims(token);
                Date tokenExpiration = claims.getExpirationTime();
                Date notBefore = claims.getNotBeforeTime();
                String subject = claims.getSubject();
                Date now = new Date();
                return subject != null && !subject.isBlank()
                        && issuer.equals(claims.getIssuer())
                        && claims.getAudience() != null && claims.getAudience().contains(audience)
                        && notBefore != null && !notBefore.after(now)
                        && "access".equals(claims.getClaim("type"))
                        && tokenExpiration != null
                        && tokenExpiration.after(now);
            } catch (InvalidTokenException | IllegalArgumentException exception) {
                return false;
            }
        });
    }

    static final class InvalidTokenException extends RuntimeException {
        InvalidTokenException(String message) {
            super(message);
        }

        InvalidTokenException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
