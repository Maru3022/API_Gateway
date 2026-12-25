package com.example.api_gateway;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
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
                String subject = claims.getSubject();
                return subject != null && !subject.isBlank()
                        && "access".equals(claims.getClaim("type"))
                        && tokenExpiration != null
                        && tokenExpiration.after(new Date());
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
