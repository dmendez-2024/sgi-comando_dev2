package com.cajamarca.sgi.comando.settings;

import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Parámetros de VISINT FACE leídos solo de operational_setting. */
class VisintFaceSettingsTest {
    static final UUID PE = UUID.fromString("11111111-1111-1111-1111-111111111111");

    static VisintFaceSettings settings(Map<String,String> rows) {
        return new VisintFaceSettings() {
            @Override String value(UUID instance, String key) { return rows.get(key); }
        };
    }

    @Test void withoutRowsItIsOnWithTheDefaultThreshold() {
        VisintFaceSettings s = settings(Map.of());
        assertTrue(s.enabled(PE), "encendida por defecto");
        assertEquals(0.50, s.threshold(PE), "umbral por defecto de SGI");
    }

    @Test void rowsTurnItOnAndSetTheThreshold() {
        VisintFaceSettings s = settings(Map.of(VisintFaceSettings.ENABLED_KEY, " TRUE ", VisintFaceSettings.THRESHOLD_KEY, "0.654"));
        assertTrue(s.enabled(PE));
        assertEquals(0.65, s.threshold(PE), "se redondea a dos decimales");
        assertFalse(settings(Map.of(VisintFaceSettings.ENABLED_KEY, "false")).enabled(PE));
        assertFalse(settings(Map.of(VisintFaceSettings.ENABLED_KEY, "si")).enabled(PE), "solo 'true' la activa");
    }

    @Test void unreadableOrOutOfRangeThresholdUsesTheDefault() {
        assertEquals(0.50, settings(Map.of(VisintFaceSettings.THRESHOLD_KEY, "abc")).threshold(PE));
        assertEquals(0.50, settings(Map.of(VisintFaceSettings.THRESHOLD_KEY, "1.7")).threshold(PE));
    }
}
