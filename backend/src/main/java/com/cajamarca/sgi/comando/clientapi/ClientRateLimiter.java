package com.cajamarca.sgi.comando.clientapi;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Límite de consultas por {@code X-User-Subject} (CR §4.4: 120 por minuto). Ventana deslizante de 60 s en memoria de
 * este backend; con varios backends el límite es por instancia. 0 lo desactiva.
 */
@ApplicationScoped
public class ClientRateLimiter {
    private static final long WINDOW_MS = 60_000;

    @ConfigProperty(name = "sgi.client-api.rate-limit-per-minute", defaultValue = "120") int perMinute;

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();

    /** null si la consulta entra; si no, los segundos que faltan para que entre (Retry-After). */
    Integer acquire(String subject, long nowMs) {
        if (perMinute <= 0) return null;
        if (hits.size() > 20_000) purge(nowMs);
        Deque<Long> q = hits.computeIfAbsent(subject, k -> new ArrayDeque<>());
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
