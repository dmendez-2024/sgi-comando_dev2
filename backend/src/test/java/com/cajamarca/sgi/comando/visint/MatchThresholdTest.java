package com.cajamarca.sgi.comando.visint;

import org.junit.jupiter.api.Test;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MatchThresholdTest {
    @Test
    void onlyNationalManagementCanEditThePercentage() {
        assertTrue(MatchThreshold.canEdit(Set.of("PRESIDENTE")));
        assertTrue(MatchThreshold.canEdit(Set.of("GERENCIA_GENERAL")));
        assertTrue(MatchThreshold.canEdit(Set.of("DIRECTOR_NACIONAL")));
        assertTrue(MatchThreshold.canEdit(Set.of("DIRECTOR_OPERACIONES_NACIONAL")));
        assertFalse(MatchThreshold.canEdit(Set.of("DIRECTOR_OPERACIONES_LATAM")));
        assertFalse(MatchThreshold.canEdit(Set.of("DIRECTOR_ZONAL")));
        assertFalse(MatchThreshold.canEdit(Set.of("COORDINADOR_COMPANIA")));
    }

    @Test
    void defaultPercentageIsValid() {
        assertEquals(0.60, MatchThreshold.normalize(0.60));
    }
}
