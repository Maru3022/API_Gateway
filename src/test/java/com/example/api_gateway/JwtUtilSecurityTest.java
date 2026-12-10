package com.example.api_gateway;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtUtilSecurityTest {
    private static final String SECRET = "test-only-key-with-at-least-32-bytes-long";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));

    private JwtUtil jwtUtil() {
        var util = new JwtUtil();
        ReflectionTestUtils.setField(util, "secret", SECRET);
        ReflectionTestUtils.setField(util, "issuer", "fitflow");
        return util;
    }

    private String token(String issuer, String subject, String role, String type, Instant issuedAt, Instant expiresAt) {
        var builder = Jwts.builder()
                .subject(subject)
                .claim("role", role)
                .claim("type", type)
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt));
        if (issuer != null) {
            builder.issuer(issuer);
        }
        return builder.signWith(KEY).compact();
    }

    @Test
    void acceptsOnlyValidFitFlowAccessToken() {
        var now = Instant.now();
        String token = token("fitflow", UUID.randomUUID().toString(), "ATHLETE", "access",
                now.minusSeconds(5), now.plusSeconds(60));
        assertTrue(jwtUtil().validateToken(token).block());
    }

    @Test
    void rejectsWrongIssuer() {
        var now = Instant.now();
        String token = token("other-service", UUID.randomUUID().toString(), "ATHLETE", "access",
                now.minusSeconds(5), now.plusSeconds(60));
        assertFalse(jwtUtil().validateToken(token).block());
    }

    @Test
    void rejectsNonUuidSubject() {
        var now = Instant.now();
        String token = token("fitflow", "admin", "ADMIN", "access",
                now.minusSeconds(5), now.plusSeconds(60));
        assertFalse(jwtUtil().validateToken(token).block());
    }

    @Test
    void rejectsUnknownRole() {
        var now = Instant.now();
        String token = token("fitflow", UUID.randomUUID().toString(), "SUPERUSER", "access",
                now.minusSeconds(5), now.plusSeconds(60));
        assertFalse(jwtUtil().validateToken(token).block());
    }

    @Test
    void rejectsRefreshTokenAtProtectedApiRoutes() {
        var now = Instant.now();
        String token = token("fitflow", UUID.randomUUID().toString(), "ATHLETE", "refresh",
                now.minusSeconds(5), now.plusSeconds(60));
        assertFalse(jwtUtil().validateToken(token).block());
    }

    @Test
    void rejectsTokenIssuedInTheFuture() {
        var now = Instant.now();
        String token = token("fitflow", UUID.randomUUID().toString(), "ATHLETE", "access",
                now.plusSeconds(60), now.plusSeconds(120));
        assertFalse(jwtUtil().validateToken(token).block());
    }
}
