package com.cajamarca.sgi.comando.assignments;

import jakarta.ws.rs.WebApplicationException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Solo se transfiere a un colaborador activo (sin base de datos). */
class TransferEligibilityTest {
    private static EmployeeOperationalSnapshot employee(String status) {
        EmployeeOperationalSnapshot e = new EmployeeOperationalSnapshot();
        e.fullName = "Agente Prueba";
        e.employmentStatus = status;
        return e;
    }

    @Test void colaboradorActivoSePuedeTransferir() {
        assertDoesNotThrow(() -> AssignmentResource.requireTransferable(employee("ACTIVE")));
    }

    @Test void colaboradorInactivoSeRechazaCon409() {
        // En desarrollo había transferencias pendientes de agentes inactivos que nadie podía asignar en el destino.
        var error = assertThrows(WebApplicationException.class, () -> AssignmentResource.requireTransferable(employee("INACTIVE")));
        assertEquals(409, error.getResponse().getStatus());
        @SuppressWarnings("unchecked") var body = (Map<String, Object>) error.getResponse().getEntity();
        var problem = (AssignmentResource.ValidationProblem) ((List<?>) body.get("problems")).getFirst();
        assertEquals("COLABORADOR_INACTIVO", problem.code());
        assertTrue(problem.message().contains("Agente Prueba"));
    }

    @Test void cualquierEstadoDistintoDeActivoSeRechaza() {
        assertThrows(WebApplicationException.class, () -> AssignmentResource.requireTransferable(employee("SUSPENDED")));
    }
}
