package com.cajamarca.sgi.comando.settings;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Umbral por defecto de VISINT leído solo de operational_setting (visint.match_threshold). */
class VisintMatchSettingsTest {
    static final UUID PE = UUID.fromString("11111111-1111-1111-1111-111111111111");

    static VisintMatchSettings settings(Map<String,String> rows) {
        return new VisintMatchSettings() {
            @Override String value(UUID instance, String key) { return rows.get(key); }
        };
    }

    @Test void withoutRowItIs070() {
        assertEquals(0.50, settings(Map.of()).threshold(PE));
    }

    @Test void rowSetsTheThresholdWithTwoDecimals() {
        assertEquals(0.85, settings(Map.of(VisintMatchSettings.THRESHOLD_KEY, " 0.849 ")).threshold(PE));
    }

    @Test void unreadableOrOutOfRangeUsesTheDefault() {
        assertEquals(0.50, settings(Map.of(VisintMatchSettings.THRESHOLD_KEY, "alto")).threshold(PE));
        assertEquals(0.50, settings(Map.of(VisintMatchSettings.THRESHOLD_KEY, "1.5")).threshold(PE));
    }
}
