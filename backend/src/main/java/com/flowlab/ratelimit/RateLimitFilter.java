package com.flowlab.ratelimit;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Token-bucket rate limiter for backend API requests.
 *
 * <p>Each client (identified by its IP) is given an independent bucket with the configured
 * capacity and refill rate. Requests without a token are rejected with HTTP 429 and a
 * {@code Retry-After} header describing when the next token becomes available.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    private static final String OPTIONS = "OPTIONS";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    private final boolean enabled;
    private final long capacity;
    private final long refillTokens;
    private final long refillPeriodMillis;

    public RateLimitFilter(boolean enabled, long capacity, long refillTokens, long refillPeriodMillis) {
        this.enabled = enabled;
        this.capacity = capacity;
        this.refillTokens = refillTokens;
        this.refillPeriodMillis = refillPeriodMillis;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        // Let CORS preflight and (optionally) the whole limiter through untouched.
        if (!enabled || OPTIONS.equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        TokenBucket bucket = bucketFor(request);

        if (bucket.tryConsume()) {
            long remaining = bucket.remainingTokens();
            chain.doFilter(request, response);
            // Set after the chain so downstream code cannot overwrite the counters.
            if (!response.isCommitted()) {
                response.setHeader("X-RateLimit-Limit", String.valueOf(capacity));
                response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));
            }
            return;
        }

        long retryAfterSeconds = Math.max(1L, (long) Math.ceil(bucket.millisUntilNextToken() / 1000.0));

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
        response.setHeader("X-RateLimit-Limit", String.valueOf(capacity));
        response.setHeader("X-RateLimit-Remaining", "0");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), Map.of(
                "error", "Too Many Requests",
                "message", "Rate limit exceeded. Please retry in " + retryAfterSeconds + "s.",
                "timestamp", Instant.now().toString()
        ));
    }

    private TokenBucket bucketFor(HttpServletRequest request) {
        String clientKey = resolveClientKey(request);
        return buckets.computeIfAbsent(clientKey, key ->
                new TokenBucket(capacity, refillTokens, TimeUnit.MILLISECONDS.toNanos(refillPeriodMillis)));
    }

    private String resolveClientKey(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
