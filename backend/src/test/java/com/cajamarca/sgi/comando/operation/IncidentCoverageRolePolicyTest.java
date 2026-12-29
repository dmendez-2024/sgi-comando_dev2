package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.assignments.AssignmentResource;
import jakarta.annotation.security.RolesAllowed;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncidentCoverageRolePolicyTest {
    @Test
    void coordinatorsAndAssistantsCanOnlyCoverFutureShifts() {
        for (String role : Set.of("COORDINADOR_COMPANIA", "ASISTENTE_COORDINACION")) {
            assertTrue(IncidentCoverageRolePolicy.allowsFutureShift(Set.of(role)));
            assertFalse(IncidentCoverageRolePolicy.allowsCurrentShift(Set.of(role)));
        }
    }

    @Test
    void nationalDirectorsAndHigherCanCoverCurrentAndFutureShifts() {
        for (String role : Set.of("DIRECTOR_NACIONAL", "DIRECTOR_OPERACIONES_NACIONAL",
                "DIRECTOR_OPERACIONES_LATAM", "GERENCIA_GENERAL", "PRESIDENTE")) {
            assertTrue(IncidentCoverageRolePolicy.allowsFutureShift(Set.of(role)));
            assertTrue(IncidentCoverageRolePolicy.allowsCurrentShift(Set.of(role)));
        }
    }

    @Test
    void monitorRoleCoversBothMonitorAndSeniorConsoleCargo() {
        assertTrue(IncidentCoverageRolePolicy.allowsFutureShift(Set.of("MONITOR")));
        assertTrue(IncidentCoverageRolePolicy.allowsCurrentShift(Set.of("MONITOR")));
    }

    @Test
    void zonalDirectorCanCoverCurrentShiftWithoutGainingFutureShiftPermission() {
        assertTrue(IncidentCoverageRolePolicy.allowsCurrentShift(Set.of("DIRECTOR_ZONAL")));
        assertFalse(IncidentCoverageRolePolicy.allowsFutureShift(Set.of("DIRECTOR_ZONAL")));
    }

    @Test
    void otherRolesDoNotGainCoveragePermission() {
        for (String role : Set.of("JEFE_REGIONAL", "SUPERVISOR_SEGURIDAD", "AGENTE_SEGURIDAD")) {
            assertFalse(IncidentCoverageRolePolicy.allowsFutureShift(Set.of(role)));
            assertFalse(IncidentCoverageRolePolicy.allowsCurrentShift(Set.of(role)));
        }
    }

    /** El adelanto libera el turno futuro y asigna la cobertura en la misma transacción: ambos pasos admiten los mismos roles. */
    @Test
    void advanceReleaseAllowsTheSameRolesAsIncidentCoverage() throws Exception {
        Set<String> coverage = Set.of(AssignmentResource.class.getMethod("assignIncidentCoverage",
                UUID.class, UUID.class, UUID.class, UUID.class, String.class).getAnnotation(RolesAllowed.class).value());
        Set<String> release = Set.of(AssignmentResource.class.getMethod("releaseUpcomingForAdvance",
                UUID.class, List.class, String.class).getAnnotation(RolesAllowed.class).value());
        assertEquals(coverage, release);
        // Un Puesto de Coordinación (Supervisión o Monitoreo) lo reasignan los mismos roles que el Puesto de un cliente.
        assertEquals(coverage, Set.of(AssignmentResource.class.getMethod("assignCoordinationCoverage",
                UUID.class, UUID.class, UUID.class, String.class).getAnnotation(RolesAllowed.class).value()));
        assertTrue(release.contains("MONITOR"));
        assertTrue(release.contains("DIRECTOR_ZONAL"));
    }
}
