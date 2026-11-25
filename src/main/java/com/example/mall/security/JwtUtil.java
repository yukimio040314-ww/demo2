package com.example.mall.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;

@Component
public class JwtUtil {
    private final SecretKey key;
    private final long expireSeconds;
    public JwtUtil(@Value("${mall.jwt.secret}") String secret, @Value("${mall.jwt.expire-seconds}") long expireSeconds) { key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)); this.expireSeconds = expireSeconds; }
    /**
     * 必须带 jti：同一秒内为同一用户重复签发时，若载荷完全相同会得到完全相同的 token 字符串，
     * 一旦旧 token 已注销（黑名单按 token 摘要存储）会连带把新 token 一起判为失效。
     */
    public String createToken(LoginUser user) { Date now = new Date(); return Jwts.builder().id(UUID.randomUUID().toString()).subject(String.valueOf(user.id())).claim("username", user.username()).claim("role", user.role()).issuedAt(now).expiration(new Date(now.getTime() + expireSeconds * 1000)).signWith(key).compact(); }
    public LoginUser parse(String token) { Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload(); return new LoginUser(Long.valueOf(claims.getSubject()), claims.get("username", String.class), claims.get("role", String.class)); }
    public long remainingSeconds(String token) { Date expiration = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload().getExpiration(); return Math.max(0, (expiration.getTime() - System.currentTimeMillis() + 999) / 1000); }
}
