package com.flowlab.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Registers the {@link RateLimitFilter} for all backend API routes ({@code /api/v1/**}).
 * The bucket is a token bucket: {@code refill-tokens} refilled every {@code refill-period-ms},
 * capped at {@code capacity}.
 */
@Configuration
public class RateLimitConfig {

    @Value("${flowlab.rate-limit.enabled:true}")
    private boolean enabled;

    @Value("${flowlab.rate-limit.capacity:5}")
    private long capacity;

    @Value("${flowlab.rate-limit.refill-tokens:5}")
    private long refillTokens;

    @Value("${flowlab.rate-limit.refill-period-ms:10000}")
    private long refillPeriodMillis;

    @Bean
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilter() {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(
                new RateLimitFilter(enabled, capacity, refillTokens, refillPeriodMillis));
        registration.setName("rateLimitFilter");
        registration.addUrlPatterns("/api/v1/*");
        // Run after the CORS filter so 429 responses still carry CORS headers.
        registration.setOrder(Ordered.LOWEST_PRECEDENCE);
        return registration;
    }
}
