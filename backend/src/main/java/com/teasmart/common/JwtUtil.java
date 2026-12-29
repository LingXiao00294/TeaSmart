package com.teasmart.common;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

@Component
public class JwtUtil {

    private static final Logger log = LoggerFactory.getLogger(JwtUtil.class);
    private static final int MIN_SECRET_BYTES = 32;

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration}")
    private long expiration;

    private SecretKey signingKey;
    private final boolean production;

    public JwtUtil(Environment environment) {
        production = environment.matchesProfiles("prod");
    }

    @PostConstruct
    public void init() {
        if (secret == null || secret.isBlank()
                || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT 密钥未配置或长度不足 32 字节，请通过环境变量 JWT_SECRET 配置安全的随机密钥");
        }
        if (secret.startsWith("teasmart-dev-only-secret-key")
                || secret.startsWith("teasmart-default-secret-key")
                || secret.startsWith("teasmart-secret-key-at-least-32-chars-long-for-production")) {
            if (production) {
                throw new IllegalStateException("生产环境禁止使用默认或示例 JWT_SECRET，请配置随机密钥");
            }
            log.warn("安全警告：当前正在使用默认开发 JWT 密钥，生产环境请务必通过 JWT_SECRET 环境变量配置强随机密钥！");
        }
        this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    private SecretKey getKey() {
        if (signingKey == null) {
            init();
        }
        return signingKey;
    }

    public String generateToken(Long userId, String username, String role) {
        return generateToken(userId, username, role, 0);
    }

    public String generateToken(Long userId, String username, String role, Integer tokenVersion) {
        int ver = tokenVersion == null ? 0 : tokenVersion;
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("role", role)
                .claim("ver", ver)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getKey())
                .compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean validateToken(String token) {
        try {
            parseToken(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
