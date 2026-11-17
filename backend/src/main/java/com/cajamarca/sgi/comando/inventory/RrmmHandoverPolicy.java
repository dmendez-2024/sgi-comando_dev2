package com.cajamarca.sgi.comando.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;
import java.util.Set;

/** Only inventory novelties are shared with Materials; all conditions remain in the local relief report. */
public final class RrmmHandoverPolicy {
    private static final Set<String> NOVELTIES = Set.of("WITH_ISSUE", "DAMAGED", "MISSING", "REPLACED", "NOT_VERIFIED");
    private RrmmHandoverPolicy() {}

    public static boolean hasNovelty(String condition) {
        return condition != null && NOVELTIES.contains(condition.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean hasNovelties(JsonNode items) {
        if (!items.isArray()) throw new IllegalArgumentException("items debe ser una lista");
        for (JsonNode item : items) {
            String condition=item.path("condition").asText().trim().toUpperCase(Locale.ROOT);
            if (!"GOOD".equals(condition) && !NOVELTIES.contains(condition))
                throw new IllegalArgumentException("Condición de activo no soportada: " + condition);
        }
        for (JsonNode item : items) if (hasNovelty(item.path("condition").asText())) return true;
        return false;
    }
}
