package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.integration.ExternalPorts;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Control de Activos de SIC:RRMM (SGI_COM_SIC_RRMM_0004 y 0005), solo lectura.
 *
 * El listado de RRMM no filtra por puesto ni por compañía: Comando lo recorre completo (páginas de 200) y luego
 * aplica el alcance del usuario. La copia se guarda en memoria unos segundos para no repetir el recorrido en cada
 * filtro o página de la pantalla; no se persiste.
 */
@ApplicationScoped
public class RrmmAssetCatalog {
    static final int PAGE_SIZE = 200;
    static final int MAX_PAGES = 100;
    static final Duration TTL = Duration.ofSeconds(60);

    @Inject ExternalPorts.SicRrmmPort rrmm;

    public record Snapshot(List<JsonNode> items, Instant fetchedAt, long totalItems) {}

    private final ConcurrentHashMap<String, Snapshot> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    /** Todos los activos del Control de Activos; refresh=true ignora la copia en memoria. */
    public Snapshot all(UUID instanceCountryId, boolean includeHistorical, boolean refresh) {
        String key = instanceCountryId + "|" + includeHistorical;
        Snapshot current = cache.get(key);
        if (!refresh && fresh(current)) return current;
        synchronized (locks.computeIfAbsent(key, k -> new Object())) {
            current = cache.get(key);
            if (!refresh && fresh(current)) return current;
            List<JsonNode> items = new ArrayList<>();
            long total = 0;
            for (int page = 0; page < MAX_PAGES; page++) {
                Map<String, String> query = new LinkedHashMap<>();
                query.put("searchMode", "CODE");
                query.put("exact", "false");
                query.put("includeHistorical", String.valueOf(includeHistorical));
                query.put("page", String.valueOf(page));
                query.put("pageSize", String.valueOf(PAGE_SIZE));
                JsonNode body = rrmm.assetControlPage(query);
                JsonNode pageItems = body.path("items");
                for (JsonNode item : pageItems) items.add(item);
                total = body.path("totalItems").asLong(items.size());
                int pages = body.path("totalPages").asInt(0);
                if (pageItems.size() < PAGE_SIZE || page + 1 >= pages) break;
            }
            Snapshot snapshot = new Snapshot(List.copyOf(items), Instant.now(), total);
            cache.put(key, snapshot);
            return snapshot;
        }
    }

    /** Ficha de un activo (SGI_COM_SIC_RRMM_0005); vacío si RRMM no lo encuentra. */
    public Optional<JsonNode> detail(UUID assetId) {
        return rrmm.assetControlDetail(assetId);
    }

    private static boolean fresh(Snapshot snapshot) {
        return snapshot != null && snapshot.fetchedAt().plus(TTL).isAfter(Instant.now());
    }
}
