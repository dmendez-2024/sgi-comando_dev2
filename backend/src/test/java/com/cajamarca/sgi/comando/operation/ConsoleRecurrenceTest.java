package com.cajamarca.sgi.comando.operation;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleRecurrenceTest {
    static final UUID POINT = UUID.randomUUID(), POST = UUID.randomUUID(), OTHER_POINT = UUID.randomUUID(), OTHER_POST = UUID.randomUUID();
    static final UUID A = UUID.randomUUID(), B = UUID.randomUUID(), C = UUID.randomUUID(), D = UUID.randomUUID();
    static final Instant NOW = Instant.parse("2026-12-11T12:00:00Z");

    static ConsoleRecurrenceResource.Event ev(String key, UUID point, UUID post, String client, UUID employee, String name) {
        return new ConsoleRecurrenceResource.Event(key, point, post, client, employee, name, key, NOW);
    }

    @Test
    void countsEachScopeAndListsTheCases() {
        var events = List.of(ev("V:1", POINT, POST, "Aretina S.A", A, "A"), ev("V:2", POINT, OTHER_POST, "Aretina S.A", A, "A"),
            ev("V:3", OTHER_POINT, OTHER_POST, "Aretina S.A", A, "A"), ev("V:4", OTHER_POINT, OTHER_POST, "Otro", A, "A"));
        var r = ConsoleRecurrenceResource.build("Incidente", "Bitácora", 10, NOW, NOW, "aretina s.a", POINT, POST, null, null, events);
        assertEquals(3L, r.client()); assertEquals(2L, r.point()); assertEquals(1L, r.post());
        assertEquals(3, r.cases().size());
    }

    @Test
    void placesCountEveryAgentAndAgentScopeCountsTheirCasesAnywhere() {
        var events = List.of(ev("V:1", POINT, POST, "Cli", A, "A"), ev("V:2", POINT, POST, "Cli", B, "B"), ev("V:3", POINT, OTHER_POST, "Cli", A, "A"),
            ev("V:4", OTHER_POINT, OTHER_POST, "Otro", A, "A"), ev("V:5", OTHER_POINT, OTHER_POST, "Otro", B, "B"));
        var r = ConsoleRecurrenceResource.build("Incidente", "Relevo", 10, NOW, NOW, "cli", POINT, POST, A, "A", events);
        assertEquals(3L, r.client()); assertEquals(3L, r.point()); assertEquals(2L, r.post()); assertEquals(3L, r.agent());
        assertEquals(A, r.employeeId());
        assertEquals(4, r.cases().size(), "V:5 no es de su lugar ni de su agente");
        var other = r.cases().stream().filter(c -> c.code().equals("V:2")).findFirst().orElseThrow();
        assertFalse(other.agent()); assertEquals("B", other.employeeName());
        assertTrue(r.cases().stream().filter(c -> c.code().equals("V:4")).findFirst().orElseThrow().agent());
    }

    @Test
    void withoutAgentTheAgentScopeIsNotApplicable() {
        var r = ConsoleRecurrenceResource.build("Incidente", "Relevo", 10, NOW, NOW, "cli", POINT, POST, null, null, List.of(ev("V:1", POINT, POST, "Cli", A, "A")));
        assertNull(r.agent()); assertFalse(r.cases().get(0).agent());
    }

    @Test
    void sameEventIsCountedOnce() {
        var events = List.of(ev("V:1", POINT, POST, "Cli", A, "Ana"), ev("V:1", POINT, POST, "Cli", A, "Ana"), ev("N:9", POINT, POST, "Cli", A, "Ana"));
        var r = ConsoleRecurrenceResource.build("Incidente", "Patrulla", 10, NOW, NOW, "cli", POINT, POST, null, null, events);
        assertEquals(2L, r.point());
    }

    @Test
    void missingEntityIsNotApplicableAndNoHistoryIsZero() {
        var none = ConsoleRecurrenceResource.build("Incidente", "Relevo", 10, NOW, NOW, null, POINT, null, null, null, List.of());
        assertNull(none.client()); assertNull(none.post()); assertEquals(0L, none.point());
    }

    @Test
    void supportedCombinations() {
        assertTrue(ConsoleRecurrenceResource.supported("Incidente", "Alarma"));
        assertTrue(ConsoleRecurrenceResource.supported("Incidente", "Bitácora"));
        assertTrue(ConsoleRecurrenceResource.supported("Consigna", "Relevo"));
        assertFalse(ConsoleRecurrenceResource.supported("Consigna", "Alarma"));
        assertTrue(ConsoleRecurrenceResource.supported("Consigna", "Consigna ad hoc"));
        assertFalse(ConsoleRecurrenceResource.supported("Incidente", "Servicio"));
        assertTrue(ConsoleRecurrenceResource.supported("Hallazgo", "Limpieza"));
        assertTrue(ConsoleRecurrenceResource.supported("Vulnerabilidad", "Acceso"));
        assertFalse(ConsoleRecurrenceResource.supported("Hallazgo", " "));
        assertFalse(ConsoleRecurrenceResource.supported("Sanción", "Leve"));
    }

    @Test
    void typesMapToTheirSources() {
        assertEquals("BITACORA", ConsoleRecurrenceResource.visintModule("Bitácora"));
        assertEquals("RELEVO", ConsoleRecurrenceResource.visintModule("Relevo"));
        assertTrue(ConsoleRecurrenceResource.nonComplianceKinds("Bitácora").isEmpty());
        assertEquals(List.of("PATRULLA", "PATRULLA_INCOMPLETA"), ConsoleRecurrenceResource.nonComplianceKinds("Patrulla"));
        assertNull(ConsoleRecurrenceResource.visintModule("Alarma"));
    }
}
