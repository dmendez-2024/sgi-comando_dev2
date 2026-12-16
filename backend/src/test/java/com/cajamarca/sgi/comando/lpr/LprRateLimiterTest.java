package com.cajamarca.sgi.comando.lpr;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LprRateLimiterTest {
    @Test
    void limitsEachSenderWithinTheMinute() {
        LprRateLimiter limiter = new LprRateLimiter();
        limiter.perMinute = 2;
        assertNull(limiter.acquire("a", 1_000));
        assertNull(limiter.acquire("a", 2_000));
        assertEquals(59, limiter.acquire("a", 2_000));
        assertNull(limiter.acquire("b", 2_000), "otro remitente tiene su propio límite");
        assertNull(limiter.acquire("a", 61_001), "la primera ya salió de la ventana");
    }

    @Test
    void zeroDisablesTheLimit() {
        LprRateLimiter limiter = new LprRateLimiter();
        limiter.perMinute = 0;
        for (int i = 0; i < 100; i++) assertNull(limiter.acquire("a", 1_000));
    }
}
