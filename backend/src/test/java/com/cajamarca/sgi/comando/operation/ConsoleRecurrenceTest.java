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
    void cadaCasoPrevioDiceEnQuePuntoYPuestoFue() {
        var events = List.of(ev("V:1", OTHER_POINT, OTHER_POST, "Aretina S.A", A, "A"));
        var r = ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "aretina s.a", POINT, POST, A, "A", events);
        assertEquals(1L, r.client()); assertEquals(0L, r.point()); assertEquals(0L, r.post());
        var c = r.cases().get(0).named(java.util.Map.of(OTHER_POINT, "Milagro Norte"), java.util.Map.of(OTHER_POST, "GMN1 · Garita"));
        assertEquals(OTHER_POINT, c.pointId()); assertEquals("Milagro Norte", c.pointName()); assertEquals("GMN1 · Garita", c.postName());
    }

    /**
     * QA10 del documento de Consola: 5 hechos previos del mismo tipo y cliente. A tiene 2 y B tiene 1 en el puesto X del punto P;
     * C tiene 1 en el puesto Y de P; A tiene 1 en otro punto del cliente. Caso nuevo de A en X: Lugar 5/4/3 con 3 agentes en P,
     * y Agente A 3/2/2.
     */
    @Test
    void qa10LugarCincoCuatroTresYAgenteTresDosDos() {
        var events = List.of(ev("A1", POINT, POST, "Cli", A, "A"), ev("A2", POINT, POST, "Cli", A, "A"), ev("B1", POINT, POST, "Cli", B, "B"),
            ev("C1", POINT, OTHER_POST, "Cli", C, "C"), ev("A3", OTHER_POINT, OTHER_POST, "Cli", A, "A"));
        var place = ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "cli", POINT, POST, A, "A", events, true);
        assertEquals(List.of(5L, 4L, 3L), List.of(place.client(), place.point(), place.post()), "Lugar: cliente, punto y puesto");
        assertEquals(3L, place.cases().stream().filter(ConsoleRecurrenceResource.Case::point).map(ConsoleRecurrenceResource.Case::employeeId).distinct().count(),
            "3 agentes distintos por identificador en el punto P (A, B y C)");
        // Detalle individual del punto: A con 2 casos, B con 1 y C con 1.
        assertEquals(java.util.Map.of(A, 2L, B, 1L, C, 1L), place.cases().stream().filter(ConsoleRecurrenceResource.Case::point)
            .collect(java.util.stream.Collectors.groupingBy(ConsoleRecurrenceResource.Case::employeeId, java.util.stream.Collectors.counting())));
        var agent = ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "cli", POINT, POST, A, "A", events, false);
        assertEquals(List.of(3L, 2L, 2L), List.of(agent.client(), agent.point(), agent.post()), "Agente A: cliente, punto y puesto");
        assertEquals(3L, agent.agent());
    }

    @Test
    void dosAgentesConElMismoNombreSonDosAgentesDistintosYCadaCasoLlevaSuCedula() {
        var events = List.of(ev("H1", POINT, POST, "Cli", B, "Juan Pérez"), ev("H2", POINT, POST, "Cli", C, "Juan Pérez"), ev("H3", POINT, POST, "Cli", B, "Juan Pérez"));
        var r = ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "cli", POINT, POST, A, "A", events, true);
        assertEquals(1L, r.cases().stream().map(ConsoleRecurrenceResource.Case::employeeName).distinct().count(), "un solo nombre");
        assertEquals(2L, r.cases().stream().map(ConsoleRecurrenceResource.Case::employeeId).distinct().count(), "dos agentes por identificador");
        var named = r.cases().stream().map(c -> c.named(java.util.Map.of(), java.util.Map.of(), java.util.Map.of(B, "0912345678", C, "0987654321"))).toList();
        assertEquals(java.util.Map.of("0912345678", 2L, "0987654321", 1L), named.stream()
            .collect(java.util.stream.Collectors.groupingBy(ConsoleRecurrenceResource.Case::identification, java.util.stream.Collectors.counting())));
    }

    @Test
    void laVistaDelLugarCuentaATodosLosAgentesAunqueElTicketTraigaAgente() {
        var events = List.of(ev("V:1", POINT, POST, "Cli", A, "A"), ev("V:2", POINT, POST, "Cli", B, "B"), ev("V:3", POINT, OTHER_POST, "Cli", C, "C"),
            ev("V:4", OTHER_POINT, OTHER_POST, "Otro", A, "A"), ev("V:5", OTHER_POINT, OTHER_POST, "Cli", D, "D"));
        var r = ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "cli", POINT, POST, A, "A", events, true);
        assertEquals(4L, r.client(), "V:1, V:2, V:3 y V:5: cualquier agente en el cliente");
        assertEquals(3L, r.point()); assertEquals(2L, r.post());
        assertEquals(1L, r.agent(), "el Agente sigue contando solo los suyos en este lugar (V:1)");
        assertEquals(List.of("V:1"), r.cases().stream().filter(ConsoleRecurrenceResource.Case::agent).map(ConsoleRecurrenceResource.Case::code).toList());
        assertEquals(r.client(), r.cases().stream().filter(ConsoleRecurrenceResource.Case::client).count());
        assertEquals(r.point(), r.cases().stream().filter(ConsoleRecurrenceResource.Case::point).count());
        assertEquals(r.post(), r.cases().stream().filter(ConsoleRecurrenceResource.Case::post).count());
        // La vista del agente sobre los mismos eventos cuenta solo los suyos: las dos vistas no se mezclan.
        var mine = ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "cli", POINT, POST, A, "A", events, false);
        assertEquals(1L, mine.client()); assertEquals(1L, mine.point()); assertEquals(1L, mine.post());
    }

    @Test
    void withAgentEveryScopeCountsOnlyTheirCasesInThisPlace() {
        var events = List.of(ev("V:1", POINT, POST, "Cli", A, "A"), ev("V:2", POINT, POST, "Cli", B, "B"), ev("V:3", POINT, OTHER_POST, "Cli", A, "A"),
            ev("V:4", OTHER_POINT, OTHER_POST, "Otro", A, "A"), ev("V:5", OTHER_POINT, OTHER_POST, "Otro", B, "B"),
            ev("V:6", OTHER_POINT, OTHER_POST, "Cli", A, "A"));
        var r = ConsoleRecurrenceResource.build("Incidente", "Relevo", 10, NOW, NOW, "cli", POINT, POST, A, "A", events);
        assertEquals(3L, r.client(), "V:1, V:3 y V:6; V:2 es de otro agente");
        assertEquals(2L, r.point()); assertEquals(1L, r.post());
        assertEquals(3L, r.agent(), "V:1 (puesto), V:3 (punto) y V:6 (cliente); V:4 es de otro lugar");
        assertEquals(A, r.employeeId());
        assertEquals(List.of("V:1", "V:3", "V:6"), r.cases().stream().map(ConsoleRecurrenceResource.Case::code).sorted().toList(),
            "ni otros agentes (V:2, V:5) ni el agente en otro cliente (V:4)");
        // Lo que muestra cada pestaña coincide con su contador.
        assertEquals(r.client(), r.cases().stream().filter(ConsoleRecurrenceResource.Case::client).count());
        assertEquals(r.point(), r.cases().stream().filter(ConsoleRecurrenceResource.Case::point).count());
        assertEquals(r.post(), r.cases().stream().filter(ConsoleRecurrenceResource.Case::post).count());
        assertEquals(r.agent(), r.cases().stream().filter(ConsoleRecurrenceResource.Case::agent).count());
    }

    @Test
    void withoutAgentPlacesCountEveryAgent() {
        var events = List.of(ev("V:1", POINT, POST, "Cli", A, "A"), ev("V:2", POINT, POST, "Cli", B, "B"));
        var r = ConsoleRecurrenceResource.build("Incidente", "Relevo", 10, NOW, NOW, "cli", POINT, POST, null, null, events);
        assertEquals(2L, r.post()); assertNull(r.agent());
    }

    @Test
    void withoutPlaceTheAgentScopeCountsTheirCasesAnywhere() {
        var events = List.of(ev("V:1", POINT, POST, "Cli", A, "A"), ev("V:2", OTHER_POINT, OTHER_POST, "Otro", A, "A"));
        var r = ConsoleRecurrenceResource.build("Incidente", "Relevo", 10, NOW, NOW, null, null, null, A, "A", events);
        assertEquals(2L, r.agent());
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

    /** Un relevo tardío con dos fotos rechazadas es un solo caso, y en la lista queda su incumplimiento; el de otro agente es otro. */
    @Test
    void unRelevoConVariosRegistrosCuentaUnaSolaVez() {
        UUID assignment = UUID.randomUUID();
        String mine = ConsoleRecurrenceResource.reliefKey(assignment, A), other = ConsoleRecurrenceResource.reliefKey(assignment, B);
        assertNotEquals(mine, other);
        var events = List.of(new ConsoleRecurrenceResource.Event(mine, POINT, POST, "Cli", A, "Ana", "REV-1", NOW),
            new ConsoleRecurrenceResource.Event(mine, POINT, POST, "Cli", A, "Ana", "VIS-1", NOW),
            new ConsoleRecurrenceResource.Event(mine, POINT, POST, "Cli", A, "Ana", "VIS-2", NOW),
            new ConsoleRecurrenceResource.Event(other, POINT, POST, "Cli", B, "Beto", "VIS-3", NOW));
        var r = ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "cli", POINT, POST, A, "Ana", events);
        assertEquals(1L, r.post()); assertEquals(List.of("REV-1"), r.cases().stream().map(ConsoleRecurrenceResource.Case::code).toList());
        assertEquals(2L, ConsoleRecurrenceResource.build("Consigna", "Relevo", 30, NOW, NOW, "cli", POINT, POST, A, "Ana", events, true).post());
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
