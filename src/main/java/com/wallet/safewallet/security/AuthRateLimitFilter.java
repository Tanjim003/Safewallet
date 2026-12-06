package com.wallet.safewallet.security;

import com.wallet.safewallet.dto.ApiResponseDTO;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Set;

/**
 * Per-IP rate limit on the auth endpoints, against password and OTP brute force.
 * Registered as a plain servlet filter (not in the security chain) and ordered first,
 * so abusive requests are rejected before any security or DB work.
 * Transfers are deliberately not limited here.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Set<String> LIMITED_PATHS =
            Set.of("/api/auth/login", "/api/auth/register", "/api/auth/verify-otp");

    private final boolean enabled;
    private final TokenBucketRateLimiter limiter;
    private final ObjectMapper objectMapper;

    public AuthRateLimitFilter(@Value("${ratelimit.auth.enabled:true}") boolean enabled,
                               @Value("${ratelimit.auth.capacity:10}") int capacity,
                               @Value("${ratelimit.auth.refill-period-seconds:60}") long refillPeriodSeconds,
                               ObjectMapper objectMapper) {
        this.enabled = enabled;
        this.limiter = new TokenBucketRateLimiter(capacity, refillPeriodSeconds, System::nanoTime);
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !enabled
                || !"POST".equals(request.getMethod())
                || !LIMITED_PATHS.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        TokenBucketRateLimiter.Decision decision = limiter.tryAcquire(request.getRemoteAddr());
        if (decision.allowed()) {
            filterChain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(
                ApiResponseDTO.error("Too many requests, try again later")));
    }
}
