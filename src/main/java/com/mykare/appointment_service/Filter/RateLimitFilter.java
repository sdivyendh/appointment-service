package com.mykare.appointment_service.Filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mykare.appointment_service.Common.Response.ApiResponse;
import com.mykare.appointment_service.Config.RateLimitProperties;
import com.mykare.appointment_service.DTO.Response.ErrorResponseData;
import com.mykare.appointment_service.Service.Implementation.TokenBucketRateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    private final TokenBucketRateLimiter rateLimiter;
    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !properties.isEnabled()
                || !path.startsWith("/api/")
                || path.startsWith("/api/v1/internal/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        var decision = rateLimiter.tryConsume(resolveClientKey(request));
        response.setHeader("X-RateLimit-Limit", Integer.toString(properties.getCapacity()));
        response.setHeader("X-RateLimit-Remaining", Integer.toString(decision.remaining()));

        if (decision.allowed()) {
            filterChain.doFilter(request, response);
            return;
        }

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(decision.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String message = "Rate limit exceeded. Retry later";
        objectMapper.writeValue(response.getWriter(), ApiResponse.of(
                HttpStatus.TOO_MANY_REQUESTS.value(), message, new ErrorResponseData(message, null)));
    }

    private String resolveClientKey(HttpServletRequest request) {
        Authentication authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getPrincipal())) {
            return "user:" + authentication.getName().toLowerCase();
        }
        return "ip:" + request.getRemoteAddr();
    }
}
