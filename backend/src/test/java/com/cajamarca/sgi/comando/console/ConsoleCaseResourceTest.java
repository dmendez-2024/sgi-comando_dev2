package com.cajamarca.sgi.comando.console;

import static org.junit.jupiter.api.Assertions.*;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

class ConsoleCaseResourceTest {

    @Test
    void soloSeAceptanCasosDeConsignas() {
        assertEquals("visint:6f1c2a3b-0000-0000-0000-000000000001", ConsoleCaseResource.caseId(" visint:6f1c2a3b-0000-0000-0000-000000000001 "));
        assertEquals("noncompliance:PATRULLA:dd000000-0000-0000-0000-000000000031",
            ConsoleCaseResource.caseId("noncompliance:PATRULLA:dd000000-0000-0000-0000-000000000031"));
        assertEquals("execution:BIT:dd000000-0000-0000-0000-000000000031", ConsoleCaseResource.caseId("execution:BIT:dd000000-0000-0000-0000-000000000031"));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId("incident:123"));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId("panic:123"));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId(null));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId("visint:" + "x".repeat(200)));
    }

    @Test
    void losMensajesAlAgenteSonCuatroPorTipo() {
        assertEquals(4, ConsoleQuickPhraseResource.AGENT_KINDS.size());
        for (String kind : ConsoleQuickPhraseResource.AGENT_KINDS) {
            assertTrue(ConsoleQuickPhraseResource.KINDS.contains(kind), kind);
            assertEquals(4, ConsoleQuickPhraseResource.limit(kind), kind);
        }
        assertEquals(5, ConsoleQuickPhraseResource.limit("CONFIRM"));
        assertTrue(ConsoleQuickPhraseResource.KINDS.containsAll(ConsoleQuickPhraseResource.REVIEW_KINDS));
    }

    @Test
    void cadaPasoDeLaSancionTieneSuAccion() {
        for (String action : new String[] {"SYSTEM_DETECT", "REGISTER", "APPROVE", "REJECT", "AUTO_FIRM", "DHO_STATUS"})
            assertTrue(ConsoleCaseResource.SANCTION_ACTION.containsKey(action), action);
        for (String status : new String[] {"PENDING_APPROVAL", "APPROVED", "REJECTED", "REGISTERED", "IMPUGNED", "FIRM", "ANNULLED"})
            assertTrue(ConsoleCaseResource.SANCTION_STATUS.containsKey(status), status);
    }
}
