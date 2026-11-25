package com.cajamarca.sgi.comando.common;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.jboss.logging.Logger;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Zona horaria del país de la instancia según CORE (core_instance_country_snapshot.timezone): Ecuador, Perú, etc.
 * Los filtros por fecha usan sus días de calendario. Sin dato válido se usa America/Guayaquil.
 */
@ApplicationScoped
public class CountryZone {
    public static final ZoneId DEFAULT_ZONE = ZoneId.of("America/Guayaquil");
    private static final Duration TTL = Duration.ofMinutes(10);
    private record Cached(ZoneId zone, Instant readAt) {}
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

    @Inject TenantContext tenant;
    @Inject EntityManager em;

    public ZoneId zone() {
        UUID tenantId = tenant.instanceCountryId();
        Cached cached = cache.get(tenantId);
        if (cached != null && cached.readAt().plus(TTL).isAfter(Instant.now())) return cached.zone();
        @SuppressWarnings("unchecked")
        List<Object> rows = em.createNativeQuery("select timezone from core_instance_country_snapshot where instance_country_id=:tenant")
            .setParameter("tenant", tenantId).getResultList();
        ZoneId zone = of(rows.isEmpty() ? null : rows.getFirst());
        cache.put(tenantId, new Cached(zone, Instant.now()));
        return zone;
    }

    static ZoneId of(Object value) {
        if (value == null || value.toString().isBlank()) return DEFAULT_ZONE;
        try { return ZoneId.of(value.toString().trim()); }
        catch (DateTimeException e) {
            Logger.getLogger(CountryZone.class).warnf("country_zone_invalid timezone=%s; se usa %s", value, DEFAULT_ZONE);
            return DEFAULT_ZONE;
        }
    }
}
