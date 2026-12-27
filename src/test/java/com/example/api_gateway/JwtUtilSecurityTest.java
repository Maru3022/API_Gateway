package com.example.api_gateway;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JwtUtilSecurityTest {

    private static final String SECRET = "test-only-key-with-at-least-32-bytes-long-secret";

    @Test
    void acceptsTokenFromTrainingServiceWithExpectedIssuerAndAudience() throws Exception {
        JwtUtil jwt = configuredJwt();
        assertTrue(jwt.validateToken(token("fitflow", List.of("fitflow-api"),
                Instant.now().minusSeconds(1), Instant.now().plusSeconds(60), "access")).block());
    }

    @Test
    void rejectsWrongIssuerOrAudience() throws Exception {
        JwtUtil jwt = configuredJwt();
        Instant now = Instant.now();
        assertFalse(jwt.validateToken(token("untrusted", List.of("fitflow-api"),
                now.minusSeconds(1), now.plusSeconds(60), "access")).block());
        assertFalse(jwt.validateToken(token("fitflow", List.of("other-api"),
                now.minusSeconds(1), now.plusSeconds(60), "access")).block());
    }

    @Test
    void rejectsMissingOrFutureNotBefore() throws Exception {
        JwtUtil jwt = configuredJwt();
        Instant now = Instant.now();
        assertFalse(jwt.validateToken(token("fitflow", List.of("fitflow-api"),
                null, now.plusSeconds(60), "access")).block());
        assertFalse(jwt.validateToken(token("fitflow", List.of("fitflow-api"),
                now.plusSeconds(60), now.plusSeconds(120), "access")).block());
    }

    @Test
    void rejectsExpiredAndNonAccessTokens() throws Exception {
        JwtUtil jwt = configuredJwt();
        Instant now = Instant.now();
        assertFalse(jwt.validateToken(token("fitflow", List.of("fitflow-api"),
                now.minusSeconds(120), now.minusSeconds(60), "access")).block());
        assertFalse(jwt.validateToken(token("fitflow", List.of("fitflow-api"),
                now.minusSeconds(1), now.plusSeconds(60), "refresh")).block());
    }

    @Test
    void rejectsShortSigningSecretAtStartup() {
        JwtUtil jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "short");
        ReflectionTestUtils.setField(jwt, "issuer", "fitflow");
        ReflectionTestUtils.setField(jwt, "audience", "fitflow-api");
        IllegalStateException error = assertThrows(IllegalStateException.class, jwt::validateSecretStrength);
        assertTrue(error.getMessage().contains("32"));
    }

    private JwtUtil configuredJwt() {
        JwtUtil jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", SECRET);
        ReflectionTestUtils.setField(jwt, "issuer", "fitflow");
        ReflectionTestUtils.setField(jwt, "audience", "fitflow-api");
        return jwt;
    }

    private String token(String issuer, List<String> audience, Instant notBefore,
                         Instant expiration, String type) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject("user-1")
                .audience(audience)
                .claim("role", "USER")
                .claim("type", type)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiration));
        if (notBefore != null) {
            claims.notBeforeTime(Date.from(notBefore));
        }
        SignedJWT signed = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims.build());
        signed.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return signed.serialize();
    }
}
