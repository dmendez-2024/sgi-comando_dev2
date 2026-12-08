package com.cajamarca.sgi.comando.visint;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class VisintPatrolGroupTest {
    @Test
    void failedCheckpointsOfOnePatrolAreOneException() {
        assertTrue(VisintExceptionResource.VISITOR_GROUP.contains("t.patrol_execution_id::text"), "los hitos de una ronda comparten excepción");
        assertTrue(VisintExceptionResource.VISITOR_GROUP.contains("t.group_id::text"), "los documentos de un visitante siguen agrupados");
    }
}
