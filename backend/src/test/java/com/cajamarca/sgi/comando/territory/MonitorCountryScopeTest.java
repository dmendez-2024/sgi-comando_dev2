package com.cajamarca.sgi.comando.territory;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El Monitor de turno ve todas las Compañías del país en la consola; fuera de turno no ve nada. */
class MonitorCountryScopeTest {
    @Test
    void theMonitorOnShiftSeesTheWholeCountry() {
        assertTrue(OperationalScopeService.seesWholeCountry(Set.of("MONITOR"), true));
        assertTrue(OperationalScopeService.seesWholeCountry(Set.of("MONITOR", "COORDINADOR_COMPANIA"), true),
            "Con rol de Compañía también ve todo si es Monitor de turno");
    }

    @Test
    void theMonitorOffShiftDoesNotSeeTheCountry() {
        assertFalse(OperationalScopeService.seesWholeCountry(Set.of("MONITOR"), false));
    }

    @Test
    void otherRolesKeepTheirTerritory() {
        assertFalse(OperationalScopeService.seesWholeCountry(Set.of("COORDINADOR_COMPANIA"), true));
        assertFalse(OperationalScopeService.seesWholeCountry(Set.of("SUPERVISOR_SEGURIDAD", "JEFE_REGIONAL"), true));
        assertFalse(OperationalScopeService.seesWholeCountry(Set.of(), true));
        assertFalse(OperationalScopeService.seesWholeCountry(null, true));
    }
}
