package com.cajamarca.sgi.comando.assignments;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AssignmentRoleGroupingTest {
    private final AssignmentRolePolicy policy=new AssignmentRolePolicy();
    @Test void securityAndResponsibleRolesHaveOneFilterGroup() {
        for(String role:List.of("Agente de Seguridad","AGENTE_SEGURIDAD","Responsable de Punto")) {
            assertTrue(policy.isAssignable(role));
            assertEquals("AGENTE_SEGURIDAD",policy.personnelFilterRole(role));
            assertEquals(List.of("Agente de Seguridad","AGENTE_SEGURIDAD","Responsable de Punto"),policy.roleCodesForFilter(role));
        }
    }
    @Test void responsibleMatchesSecurityPostProfileWithoutBecomingSupervisorOrMonitor() {
        for(String required:List.of("AGENTE_SEGURIDAD","Agente de Seguridad"))
            assertTrue(policy.matchesRequiredRole(required,"Responsable de Punto"));
        assertFalse(policy.matchesRequiredRole("SUPERVISOR_SEGURIDAD","Responsable de Punto"));
        assertFalse(policy.matchesRequiredRole("MONITOR","Responsable de Punto"));
    }
    @Test void otherFilterRolesRemainSeparate() {
        for(String role:List.of("Agente de Consola de Monitoreo Senior","Supervisor de Seguridad","Monitor")) {
            assertEquals(role,policy.personnelFilterRole(role)); assertEquals(List.of(role),policy.roleCodesForFilter(role));
        }
    }
    @Test void existingPostRoleEquivalencesRemainValid() {
        assertTrue(policy.matchesRequiredRole("AGENTE_SEGURIDAD","Agente de Consola de Monitoreo Senior"));
        assertTrue(policy.matchesRequiredRole("MONITOR","Agente de Consola de Monitoreo Senior"));
        assertTrue(policy.matchesRequiredRole("SUPERVISOR_SEGURIDAD","Supervisor de Seguridad CL"));
        assertTrue(policy.matchesRequiredRole("ESCOLTA_SEGURIDAD","Escolta Líder JT"));
    }
}
