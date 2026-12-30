package com.flowlab.ratelimit;

/**
 * Thread-safe token bucket.
 *
 * <p>Tokens refill <em>continuously</em> at {@code refillTokens} per {@code refillPeriodNanos}
 * (fractional tokens accrue over time) up to a maximum of {@code capacity}. A request is
 * admitted only when at least one whole token is available.
 */
public final class TokenBucket {

    private final long capacity;
    private final double refillPerNano;

    private double tokens;
    private long lastRefillNanos;

    public TokenBucket(long capacity, long refillTokens, long refillPeriodNanos) {
        this.capacity = capacity;
        this.refillPerNano = (double) refillTokens / (double) refillPeriodNanos;
        this.tokens = capacity;
        this.lastRefillNanos = System.nanoTime();
    }

    /** Attempt to consume a single token. Returns {@code true} if the request is admitted. */
    public synchronized boolean tryConsume() {
        refill();
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }

    /** Milliseconds until at least one full token is available (0 if one is ready now). */
    public synchronized long millisUntilNextToken() {
        refill();
        if (tokens >= 1.0) {
            return 0L;
        }
        double missing = 1.0 - tokens;
        return (long) Math.ceil(missing / refillPerNano / 1_000_000.0);
    }

    /** Whole tokens currently available. */
    public synchronized long remainingTokens() {
        refill();
        return (long) Math.floor(tokens);
    }

    private void refill() {
        long now = System.nanoTime();
        long elapsed = now - lastRefillNanos;
        if (elapsed <= 0) {
            return;
        }
        tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
        lastRefillNanos = now;
    }
}
