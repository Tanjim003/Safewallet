package com.wallet.safewallet.security;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * In-memory token bucket, one bucket per key (for example a client IP).
 * Each bucket holds up to {@code capacity} tokens and refills continuously,
 * {@code capacity} tokens per {@code refillPeriod}. A request costs one token.
 *
 * Memory is per JVM: with several app instances each one keeps its own counts.
 */
public class TokenBucketRateLimiter {

    public record Decision(boolean allowed, long retryAfterSeconds) {}

    private final int capacity;
    private final long refillPeriodNanos;
    private final double tokensPerNano;
    private final LongSupplier nanoClock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastSweep;

    public TokenBucketRateLimiter(int capacity, long refillPeriodSeconds, LongSupplier nanoClock) {
        this.capacity = capacity;
        this.refillPeriodNanos = TimeUnit.SECONDS.toNanos(refillPeriodSeconds);
        this.tokensPerNano = (double) capacity / refillPeriodNanos;
        this.nanoClock = nanoClock;
        this.lastSweep = new AtomicLong(nanoClock.getAsLong());
    }

    public Decision tryAcquire(String key) {
        long now = nanoClock.getAsLong();
        sweepIfDue(now);

        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket(capacity, now));
        synchronized (bucket) {
            bucket.refill(now);
            if (bucket.tokens >= 1) {
                bucket.tokens -= 1;
                return new Decision(true, 0);
            }
            double nanosUntilOneToken = (1 - bucket.tokens) / tokensPerNano;
            long seconds = (long) Math.ceil(nanosUntilOneToken / 1_000_000_000.0);
            return new Decision(false, Math.max(1, seconds));
        }
    }

    int trackedKeys() {
        return buckets.size();
    }

    // A bucket untouched for a full refill period is full again, so it is the same
    // as a new bucket and can be dropped. This bounds memory to recently active keys.
    private void sweepIfDue(long now) {
        long last = lastSweep.get();
        if (now - last >= refillPeriodNanos && lastSweep.compareAndSet(last, now)) {
            buckets.values().removeIf(b -> now - b.lastRefill >= refillPeriodNanos);
        }
    }

    private final class Bucket {
        private double tokens;
        private volatile long lastRefill;

        Bucket(double tokens, long now) {
            this.tokens = tokens;
            this.lastRefill = now;
        }

        void refill(long now) {
            tokens = Math.min(capacity, tokens + (now - lastRefill) * tokensPerNano);
            lastRefill = now;
        }
    }
}
