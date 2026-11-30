package com.cybernet.internet_cafe_management.security;

import com.cybernet.internet_cafe_management.entity.Account;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

@Service
public class JwtService {

    private final SecretKey signingKey;
    private final JwtParser parser;
    private final long accessTokenExpiration;
    private final long refreshTokenExpiration;

    public JwtService(@Value("${jwt.secret}") String secret,
                      @Value("${jwt.access-token-expiration-ms}") long accessTokenExpiration,
                      @Value("${jwt.refresh-token-expiration-ms}") long refreshTokenExpiration) {
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32 || secret.isBlank()) {
            throw new IllegalArgumentException("JWT_SECRET must contain at least 32 bytes.");
        }
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
        this.parser = Jwts.parser().verifyWith(signingKey).build();
        this.accessTokenExpiration = accessTokenExpiration;
        this.refreshTokenExpiration = refreshTokenExpiration;
    }

    /** The account ID and auth generation bind the signed role to a specific login state. */
    public String generateAccessToken(Account account) {
        return Jwts.builder()
                .subject(account.getPhone())
                .claim("accountId", account.getId())
                .claim("role", account.getRole().name())
                .claim("authGeneration", account.getAuthGeneration())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + accessTokenExpiration))
                .signWith(signingKey)
                .compact();
    }

    AccessToken readAccessToken(String token) {
        Claims claims = parser.parseSignedClaims(token).getPayload();
        return new AccessToken(claims.getSubject(), claims.get("accountId", Long.class),
                claims.get("role", String.class), claims.get("authGeneration", String.class));
    }

    record AccessToken(String phone, Long accountId, String role, String authGeneration) {}

    /** Lấy thời hạn refresh token (ms) — dùng cho AuthService */
    public long getRefreshTokenExpirationMs() {
        return refreshTokenExpiration;
    }

    /** Lấy thời hạn access token (ms) — dùng cho AuthResponse */
    public long getAccessTokenExpirationMs() {
        return accessTokenExpiration;
    }

}
