package com.example.api_gateway;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtClaimValidationTest {
    private static final String SECRET = "test-only-key-with-at-least-32-bytes-long-secret";

    @Test
    void acceptsExpectedIssuerAudienceAndCurrentNotBefore() {
        assertTrue(configuredJwt().validateToken(token("fitflow", "fitflow-api",
                Instant.now().minusSeconds(1), Instant.now().plusSeconds(60))).block());
    }

    @Test
    void rejectsWrongIssuerAndAudience() {
        var jwt = configuredJwt();
        Instant now = Instant.now();
        Instant notBefore = now.minusSeconds(1);
        Instant expiration = now.plusSeconds(60);

        assertFalse(jwt.validateToken(token("untrusted-issuer", "fitflow-api", notBefore, expiration)).block());
        assertFalse(jwt.validateToken(token("fitflow", "different-api", notBefore, expiration)).block());
    }

    @Test
    void rejectsMissingOrFutureNotBeforeAndExpiredTokens() {
        var jwt = configuredJwt();
        Instant now = Instant.now();

        assertFalse(jwt.validateToken(token("fitflow", "fitflow-api", null, now.plusSeconds(60))).block());
        assertFalse(jwt.validateToken(token("fitflow", "fitflow-api",
                now.plusSeconds(60), now.plusSeconds(120))).block());
        assertFalse(jwt.validateToken(token("fitflow", "fitflow-api",
                now.minusSeconds(120), now.minusSeconds(60))).block());
    }

    private JwtUtil configuredJwt() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", SECRET);
        ReflectionTestUtils.setField(jwt, "issuer", "fitflow");
        ReflectionTestUtils.setField(jwt, "audience", "fitflow-api");
        return jwt;
    }

    private String token(String issuer, String audience, Instant notBefore, Instant expiration) {
        Instant now = Instant.now();
        var builder = Jwts.builder()
                .issuer(issuer)
                .subject("user-1")
                .claim("role", "USER")
                .claim("type", "access")
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiration));
        if (audience != null) {
            builder.claim("aud", audience);
        }
        if (notBefore != null) {
            builder.notBefore(Date.from(notBefore));
        }
        return builder.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
    }
}
