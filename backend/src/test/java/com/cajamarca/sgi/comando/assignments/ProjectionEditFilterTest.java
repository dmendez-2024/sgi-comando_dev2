package com.cajamarca.sgi.comando.assignments;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Qué eventos cuentan como edición del coordinador para la proyección a 56 días. Datos de prueba. */
class ProjectionEditFilterTest {
    static AssignmentEventEntity event(String type, UUID next, String reason) {
        AssignmentEventEntity e = new AssignmentEventEntity();
        e.eventType = type; e.newEmployeeId = next; e.reason = reason;
        return e;
    }
    static final UUID AGENT = UUID.nameUUIDFromBytes("agente".getBytes());

    @Test
    void coordinatorAssignmentsAndRemovalsCount() {
        assertTrue(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_CREATED", AGENT, null)));
        assertTrue(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_COPIED", AGENT, null)));
        assertTrue(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_REMOVED", null, null)), "quitar a alguien cuenta");
        assertTrue(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_REVISION_CHANGED", null, "Retirado del Borrador")));
        assertTrue(AssignmentResource.isCoordinatorEdit(event("REASSIGNMENT_CREATED", AGENT, "Reasignación posterior a publicación")));
    }

    @Test
    void consolaProjectionAndPublishRemovalsDoNotCount() {
        assertFalse(AssignmentResource.isCoordinatorEdit(event("REASSIGNMENT_CREATED", AGENT, "Consola · INASISTENCIA · NOV-1")));
        assertFalse(AssignmentResource.isCoordinatorEdit(event("POST_PUBLICATION_ASSIGNMENT", AGENT, "ADELANTO · Consola · INASISTENCIA · NOV-1 · se liberó: …")));
        assertFalse(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_CREATED", AGENT, CycleProjection.REASON)));
        assertFalse(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_REMOVED", null, CycleProjection.REASON)));
        assertFalse(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_REMOVED", null, AssignmentResource.PUBLISH_REMOVAL_REASON + ": vacaciones")));
        assertFalse(AssignmentResource.isCoordinatorEdit(event("ASSIGNMENT_REVISION_CHANGED", null, AssignmentResource.PUBLISH_REMOVAL_REASON + ": cruce")));
    }
}
