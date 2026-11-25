package com.example.mall.security;

import com.example.mall.common.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import com.example.mall.entity.User;
import com.example.mall.mapper.UserMapper;
import java.util.Arrays;

@Component
public class AuthInterceptor implements HandlerInterceptor {
    private final JwtUtil jwtUtil;
    private final TokenBlacklistService tokenBlacklistService;
    private final UserMapper userMapper;
    public AuthInterceptor(JwtUtil jwtUtil, TokenBlacklistService tokenBlacklistService, UserMapper userMapper) { this.jwtUtil = jwtUtil; this.tokenBlacklistService = tokenBlacklistService; this.userMapper = userMapper; }
    @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) return true;
        String token = request.getHeader("Authorization");
        LoginUser user = null;
        if (token != null && token.startsWith("Bearer ")) {
            try {
                String tokenValue = token.substring(7);
                LoginUser parsed = jwtUtil.parse(tokenValue);
                if (tokenBlacklistService.isRevoked(tokenValue)) throw new BusinessException(401, "登录已失效");
                User current = userMapper.selectById(parsed.id());
                if (current == null || current.getStatus() == null || current.getStatus() != 1) throw new BusinessException(401, "账号已停用或不存在");
                user = new LoginUser(current.getId(), current.getUsername(), current.getRole());
            } catch (BusinessException exception) {
                throw exception;
            } catch (Exception ignored) {
            }
        }
        UserContext.set(user);
        RequireRole role = method.getMethodAnnotation(RequireRole.class);
        if (role == null) role = method.getBeanType().getAnnotation(RequireRole.class);
        if (role != null) { if (user == null) throw new BusinessException(401, "请先登录"); String userRole = user.role(); if (Arrays.stream(role.value()).noneMatch(x -> x.equals(userRole))) throw new BusinessException(403, "无权访问"); }
        return true;
    }
    @Override public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception exception) { UserContext.clear(); }
}
