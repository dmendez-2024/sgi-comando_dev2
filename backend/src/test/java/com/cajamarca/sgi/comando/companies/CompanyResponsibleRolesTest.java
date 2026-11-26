package com.cajamarca.sgi.comando.companies;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import org.junit.jupiter.api.Test;
import jakarta.ws.rs.BadRequestException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompanyResponsibleRolesTest {

    @Test
    void separatesCoordinatorAndAssistantRoles() {
        assertTrue(CompanyResource.isCoordinatorRole("COORDINADOR_COMPANIA"));
        assertTrue(CompanyResource.isCoordinatorRole("Coordinador de Compañía"));
        assertFalse(CompanyResource.isCoordinatorRole("Asistente de Operaciones"));

        assertTrue(CompanyResource.isAssistantRole("ASISTENTE_COORDINACION"));
        assertTrue(CompanyResource.isAssistantRole("Asistente de Operaciones"));
        assertFalse(CompanyResource.isAssistantRole("Coordinador de Compañía"));
    }

    @Test
    void coordinatorIsRequiredOnlyWhenAnEligibleOptionExists() {
        EmployeeOperationalSnapshot assistant = employee("Asistente de Operaciones");
        EmployeeOperationalSnapshot coordinator = employee("Coordinador de Compañía");

        assertFalse(CompanyResource.coordinatorRequired(List.of()));
        assertFalse(CompanyResource.coordinatorRequired(List.of(assistant)));
        assertTrue(CompanyResource.coordinatorRequired(List.of(assistant, coordinator)));
    }

    @Test
    void requiresCoordinatorAndAssistantsToBeDifferentPeople() {
        UUID coordinator = UUID.randomUUID();
        UUID assistant1 = UUID.randomUUID();
        UUID assistant2 = UUID.randomUUID();

        assertDoesNotThrow(() -> CompanyResource.requireDistinctCompanyResponsibles(coordinator, List.of(assistant1, assistant2)));
        assertDoesNotThrow(() -> CompanyResource.requireDistinctCompanyResponsibles(coordinator, List.of(assistant1)));
        assertThrows(BadRequestException.class, () -> CompanyResource.requireDistinctCompanyResponsibles(coordinator, List.of(coordinator)));
        assertThrows(BadRequestException.class, () -> CompanyResource.normalizeAssistantIds(List.of(assistant1, assistant1), null));
        assertThrows(BadRequestException.class, () -> CompanyResource.normalizeAssistantIds(List.of(assistant1, assistant2, UUID.randomUUID()), null));
    }

    private static EmployeeOperationalSnapshot employee(String roleCode) {
        EmployeeOperationalSnapshot employee = new EmployeeOperationalSnapshot();
        employee.roleCode = roleCode;
        return employee;
    }
}
