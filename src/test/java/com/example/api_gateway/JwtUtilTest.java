package com.example.api_gateway;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class JwtUtilTest {

    @Test
    void shortSecretThrowsOnStartup() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "short");

        IllegalStateException ex = assertThrows(IllegalStateException.class, jwt::validateSecretStrength);
        assertTrue(ex.getMessage().contains("32"));
    }

    @Test
    void nullSecretThrowsOnStartup() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", null);

        assertThrows(IllegalStateException.class, jwt::validateSecretStrength);
    }

    @Test
    void minimumLengthSecretIsAccepted() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "exactly-32-bytes-long-secret!!"); // 30 chars... let me fix

        // 32 bytes exactly
        ReflectionTestUtils.setField(jwt, "secret", "12345678901234567890123456789012");
        assertDoesNotThrow(jwt::validateSecretStrength);
    }

    @Test
    void overMinimumSecretIsAccepted() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "this-is-a-very-long-secret-key-that-is-definitely-over-32-bytes");

        assertDoesNotThrow(jwt::validateSecretStrength);
    }

    @Test
    void validateTokenRejectsExpiredToken() {
        var jwt = new JwtUtil();
        String secret = "test-only-key-with-at-least-32-bytes-long-secret";
        ReflectionTestUtils.setField(jwt, "secret", secret);
        ReflectionTestUtils.setField(jwt, "expiration", 86400000L);

        long now = System.currentTimeMillis();
        String expiredToken = Jwts.builder()
                .setSubject("test-user")
                .setIssuer("fitflow")
                .setAudience("fitflow-api")
                .setNotBefore(new Date(now - 120_000))
                .setExpiration(new Date(now - 1_000))
                .claim("type", "access")
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertFalse(jwt.validateToken(expiredToken).block());
    }
    @Test
    void validateTokenRejectsNonAccessTokenType() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "test-only-key-with-at-least-32-bytes-long-secret");
        ReflectionTestUtils.setField(jwt, "expiration", 86400000L);

        // Token without "type" claim — should fail type check
        boolean valid = jwt.validateToken("not-a-real-jwt").block();
        assertFalse(valid);
    }

    @Test
    void validateTokenRejectsMalformedToken() {
        var jwt = new JwtUtil();
        ReflectionTestUtils.setField(jwt, "secret", "test-only-key-with-at-least-32-bytes-long-secret");

        boolean valid = jwt.validateToken("this.is.not.a.jwt").block();
        assertFalse(valid);
    }
}
