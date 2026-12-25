package com.tomato.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final long WINDOW_MILLIS = 60_000L;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> INCREMENT_SCRIPT = buildScript();

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final long requestsPerMinute;

    public RateLimitFilter(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${tomato.rate-limit.enabled:true}") boolean enabled,
            @Value("${tomato.rate-limit.requests-per-minute:120}") long requestsPerMinute) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.requestsPerMinute = requestsPerMinute;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!enabled || requestsPerMinute <= 0) {
            return true;
        }
        String path = request.getRequestURI();
        return "/api/health".equals(path)
                || "/api/payments/webhook".equals(path)
                || "/docs".equals(path)
                || path.startsWith("/docs/")
                || path.startsWith("/swagger-ui")
                || path.startsWith("/v3/api-docs");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String key = "ratelimit:api:" + resolveClientKey(request);
        List<?> result;
        try {
            result = redisTemplate.execute(
                    INCREMENT_SCRIPT,
                    List.of(key),
                    String.valueOf(WINDOW_MILLIS));
        } catch (Exception ex) {
            // Fail open so transient Redis hiccups never take down the entire API.
            log.warn("Rate limiter skipped due to Redis error: {}", ex.getMessage());
            filterChain.doFilter(request, response);
            return;
        }

        if (result == null || result.size() < 2) {
            filterChain.doFilter(request, response);
            return;
        }

        long count = ((Number) result.get(0)).longValue();
        long pttlMs = ((Number) result.get(1)).longValue();
        if (count > requestsPerMinute) {
            long retryAfterSeconds = Math.max(1L, (pttlMs + 999L) / 1000L);
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(
                    response.getWriter(),
                    ApiError.of(
                            ErrorCode.RATE_LIMITED,
                            "Rate limit exceeded",
                            Map.of("retry_after_seconds", retryAfterSeconds)));
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String resolveClientKey(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            return "user:" + auth.getName();
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return "ip:" + forwarded.split(",")[0].trim();
        }
        return "ip:" + request.getRemoteAddr();
    }

    @SuppressWarnings("rawtypes")
    private static DefaultRedisScript<List> buildScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptText(
                "local count = redis.call('INCR', KEYS[1]) "
                        + "if count == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                        + "local ttl = redis.call('PTTL', KEYS[1]) "
                        + "return {count, ttl}");
        script.setResultType(List.class);
        return script;
    }
}
