package com.cajamarca.sgi.comando.lpr;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Límite de envíos por remitente (sub de IDENT): ventana deslizante de 60 s en memoria de este backend. Con varios
 * backends el límite es por instancia. 0 lo desactiva.
 */
@ApplicationScoped
public class LprRateLimiter {
    private static final long WINDOW_MS = 60_000;

    @ConfigProperty(name = "sgi.lpr.rate-limit-per-minute", defaultValue = "600") int perMinute;

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    /** null si el envío entra; si no, los segundos que faltan para que entre (Retry-After). */
    Integer acquire(String sender, long nowMs) {
        if (perMinute <= 0) return null;
        if (hits.size() > 10_000) purge(nowMs);
        Deque<Long> q = hits.computeIfAbsent(sender, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() <= nowMs - WINDOW_MS) q.pollFirst();
            if (q.size() >= perMinute) {
                long wait = q.peekFirst() + WINDOW_MS - nowMs;
                return (int) Math.max(1, (wait + 999) / 1000);
            }
            q.addLast(nowMs);
            return null;
        }
    }

    private void purge(long nowMs) {
        hits.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                Long last = e.getValue().peekLast();
                return last == null || last <= nowMs - WINDOW_MS;
            }
        });
    }
}
