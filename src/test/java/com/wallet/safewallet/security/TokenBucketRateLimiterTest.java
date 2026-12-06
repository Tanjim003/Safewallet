package com.wallet.safewallet.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class TokenBucketRateLimiterTest {

    // Fake clock in nanoseconds: tests move time forward instead of sleeping
    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private TokenBucketRateLimiter limiter;

    @BeforeEach
    void setUp() {
        limiter = new TokenBucketRateLimiter(3, 60, now::get); // 3 tokens per 60 s
    }

    private void advanceSeconds(long s) {
        now.addAndGet(TimeUnit.SECONDS.toNanos(s));
    }

    @Test
    void allowsUpToCapacity_thenDeniesWithRetryAfter() {
        assertTrue(limiter.tryAcquire("ip").allowed());
        assertTrue(limiter.tryAcquire("ip").allowed());
        assertTrue(limiter.tryAcquire("ip").allowed());

        TokenBucketRateLimiter.Decision denied = limiter.tryAcquire("ip");
        assertFalse(denied.allowed());
        assertEquals(20, denied.retryAfterSeconds()); // 1 token every 60/3 = 20 s
    }

    @Test
    void refillsOverTime() {
        for (int i = 0; i < 3; i++) limiter.tryAcquire("ip");
        assertFalse(limiter.tryAcquire("ip").allowed());

        advanceSeconds(20);

        assertTrue(limiter.tryAcquire("ip").allowed());
        assertFalse(limiter.tryAcquire("ip").allowed());
    }

    @Test
    void neverRefillsAboveCapacity() {
        advanceSeconds(3600);

        for (int i = 0; i < 3; i++) assertTrue(limiter.tryAcquire("ip").allowed());
        assertFalse(limiter.tryAcquire("ip").allowed());
    }

    @Test
    void keysAreIndependent() {
        for (int i = 0; i < 3; i++) limiter.tryAcquire("attacker");

        assertFalse(limiter.tryAcquire("attacker").allowed());
        assertTrue(limiter.tryAcquire("someone-else").allowed());
    }

    @Test
    void idleKeysAreSweptToBoundMemory() {
        limiter.tryAcquire("a");
        limiter.tryAcquire("b");
        assertEquals(2, limiter.trackedKeys());

        advanceSeconds(61);
        limiter.tryAcquire("c"); // triggers the sweep

        assertEquals(1, limiter.trackedKeys());
    }
}
