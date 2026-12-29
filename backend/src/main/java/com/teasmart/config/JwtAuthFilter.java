package com.teasmart.config;

import com.teasmart.common.JwtUtil;
import com.teasmart.entity.User;
import com.teasmart.mapper.UserMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final UserMapper userMapper;

    public JwtAuthFilter(JwtUtil jwtUtil, UserMapper userMapper) {
        this.jwtUtil = jwtUtil;
        this.userMapper = userMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            try {
                Claims claims = jwtUtil.parseToken(token);
                String subject = claims.getSubject();
                String roleClaim = claims.get("role", String.class);
                if (subject != null && roleClaim != null) {
                    Long userId = Long.parseLong(subject);
                    Number verClaim = claims.get("ver", Number.class);
                    int tokenVer = verClaim == null ? 0 : verClaim.intValue();

                    User user = userMapper.selectById(userId);
                    if (user != null && user.getRole() != null) {
                        int dbVer = user.getTokenVersion() == null ? 0 : user.getTokenVersion();
                        if (dbVer == tokenVer) {
                            var authorities = List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole()));
                            var auth = new UsernamePasswordAuthenticationToken(user.getId(), null, authorities);
                            auth.setDetails(user.getUsername());
                            SecurityContextHolder.getContext().setAuthentication(auth);
                        }
                    }
                }
            } catch (Exception ignored) {
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }
}
