package com.cajamarca.sgi.comando.visint;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class VisintPatrolGroupTest {
    @Test
    void failedCheckpointsOfOnePatrolAreOneException() {
        assertTrue(VisintExceptionResource.VISITOR_GROUP.contains("t.patrol_execution_id::text"), "los hitos de una ronda comparten excepción");
        assertTrue(VisintExceptionResource.VISITOR_GROUP.contains("t.group_id::text"), "los documentos de un visitante siguen agrupados");
    }

    @Test
    void onlyFinishedRoundsWithTheLastPhotoOfEachCheckpoint() {
        String f = VisintExceptionResource.ONLY_FINISHED_PATROL_ROUNDS;
        assertTrue(f.contains("t.patrol_execution_id is null or"), "lo que no es patrulla no cambia");
        assertTrue(f.contains("pe.finished_at is not null or ps.ends_at<current_timestamp"), "la ronda entra al cerrarla o al terminar el turno");
        assertTrue(f.contains("t3.capture_no>t.capture_no"), "de cada hito cuenta solo la última foto");
        assertTrue(VisintExceptionResource.EXCEPTION_FILTERS.contains(f), "la lista, la página y Pendientes usan la misma regla");
    }

    @Test
    void searchingTheIncidentCodeFindsTheOriginalCase() {
        assertTrue(VisintExceptionResource.FILTER_COLUMNS.haystack().contains("incident_notification"), "VISINT busca por el código del incidente");
    }

    @Test
    void roundStatusFollowsItsCheckpoints() {
        String st = VisintExceptionResource.CONSOLE_STATUS;
        assertTrue(st.contains("bool_or(r.monitor_decision is null)"), "pendiente si falta decidir algún hito");
        assertTrue(st.contains("bool_or(r.monitor_decision='CONFIRMED')"), "no cumple si algún hito no cumple");
        assertTrue(st.contains("else 'DISCARDED'"), "cumple (descartada) si todos cumplen");
        assertTrue(st.contains("then 'APPROVED'") || st.contains("else 'APPROVED'"), "aprobada mientras no haya incidente");
        assertTrue(st.contains("then 'CONFIRMED'"), "confirmada cuando ya salió el incidente");
        assertTrue(VisintExceptionResource.HAS_INCIDENT.contains("i.status<>'DRAFT'"), "el borrador no confirma");
    }
}
