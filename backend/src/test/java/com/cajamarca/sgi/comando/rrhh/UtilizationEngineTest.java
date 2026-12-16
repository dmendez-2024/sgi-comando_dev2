package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.rrhh.UtilizationEngine.*;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Valores esperados tomados de MUP.calculate de la calculadora V1.10 (escenario de ejemplo, inicio 2026-12-14). */
class UtilizationEngineTest {
    static final LocalDate START = LocalDate.parse("2026-12-14");
    static final Set<LocalDate> HORIZON = days(0, 56);
    static Set<LocalDate> days(int from, int to) { Set<LocalDate> d = new TreeSet<>(); for (int i = from; i < to; i++) d.add(START.plusDays(i)); return d; }

    static Agent agent(String id, String rot, int offset) {
        int[] r = UtilizationEngine.ROT.get(rot);
        Set<LocalDate> worked = new TreeSet<>();
        List<Double> hours = new ArrayList<>();
        for (int i = -21; i < 56; i++) if (Math.floorMod(i + offset, r[0] + r[1]) < r[0]) { worked.add(START.plusDays(i)); hours.add(12d); }
        return new Agent(id, null, null, worked, hours, HORIZON);
    }

    @Test void coincideConLaCalculadora() {
        List<Post> posts = new ArrayList<>(List.of(
            new Post("P-001", "P-001", "PR-03", "12/5", "6-2", UtilizationEngine.defaultFhe("12/5", "6-2")),
            new Post("P-002", "P-002", "PR-04", "12/1", "6-2", UtilizationEngine.defaultFhe("12/1", "6-2")),
            new Post("P-004", "P-004", "PR-04", "8/7", "6-2", UtilizationEngine.defaultFhe("8/7", "6-2"))));
        for (int i = 1; i <= 9; i++) posts.add(new Post("C-" + i, "C-" + i, "PR-02", i == 1 ? "8/4" : "12/4", "4-2", 1d));
        List<Agent> agents = new ArrayList<>(List.of(agent("ADS-001", "6-2", 0), agent("ADS-002", "6-2", 0), agent("ADS-003", "6-2", 0),
            new Agent("ADS-004", null, null, Set.of(), List.of(), HORIZON)));
        List<Link> links = new ArrayList<>(List.of(new Link("ADS-001", "P-001", 0.9524 * 504), new Link("ADS-003", "P-002", 0.1905 * 504),
            new Link("ADS-002", "P-004", 504), new Link("ADS-003", "P-004", 0.3334 * 504)));
        for (int i = 1; i <= 9; i++) { agents.add(agent("ADS-C" + i, "4-2", 0)); links.add(new Link("ADS-C" + i, "C-" + i, 456)); }

        Result r = UtilizationEngine.calculate(START, posts, agents, links, List.of());

        assertEquals(List.of(), r.errors());
        AgentResult a1 = r.agents().get("ADS-001");
        assertEquals(START, a1.anchor());
        assertEquals(0.9524, a1.fraction(), 1e-9);
        assertEquals(95.24, a1.m7().iu(), 1e-9);
        assertEquals(504, a1.m56().cap(), 1e-9);
        assertEquals(480.0096, a1.m56().used(), 1e-6);
        assertEquals(23.9904, a1.m56().pool(), 1e-6);
        assertEquals(52.39, r.agents().get("ADS-003").m56().iu(), 1e-9);
        assertEquals(456, r.agents().get("ADS-C1").m56().cap(), 1e-9);
        assertEquals(0d, r.agents().get("ADS-C1").m56().pool(), 1e-9);
        AgentResult none = r.agents().get("ADS-004");
        assertNull(none.rot());
        assertNull(none.m7().cap());
        assertEquals(List.of("Sin asignación · capacidad horaria no determinada"), none.alerts());
    }

    @Test void reglasDeFormatoYFase() {
        assertEquals(14 / (7 * 6.0 / 8), UtilizationEngine.fht("24/7", "6-2"), 1e-12);
        assertTrue(UtilizationEngine.validFhe("12/4", "4-2", 1d));
        assertFalse(UtilizationEngine.validFhe("24/7", "6-2", 2d));
        assertEquals("6-1", UtilizationEngine.rotationFromFormat("12/6"));
        assertEquals(8d, UtilizationEngine.inferTarget(List.of(8d, 8d, 12d)));
        assertEquals(START.minusDays(3), UtilizationEngine.inferAnchor("6-2", agent("X", "6-2", 3).worked(), START));
    }

    /** Puesto sin rotación de planificación y con un formato fuera de la regla formato-rotación: queda observado, no falla. */
    @Test void puestoSinRotacionNoDetieneElCalculo() {
        assertNull(UtilizationEngine.fht("8/5", null));
        assertFalse(UtilizationEngine.validFhe("8/5", null, 1d));
        assertNull(UtilizationEngine.defaultFhe("8/5", null));
        Result r = UtilizationEngine.calculate(START, List.of(new Post("S", "Sin rotación", "P1", "8/5", null, 1d),
                new Post("A", "A", "P2", "12/4", "4-2", 1d)),
            List.of(agent("X", "6-2", 0), agent("Y", "4-2", 0)), List.of(new Link("X", "S", 160), new Link("Y", "A", 456)), List.of());
        assertTrue(r.agents().get("X").issues().get(0).startsWith("Puesto sin rotación"));
        assertNull(r.agents().get("X").m7());
        assertEquals(100, r.agents().get("Y").m56().iu(), 1e-9);
        assertTrue(r.errors().get(0).startsWith("Puesto Sin rotación"));
    }

    /** Solo una semana publicada: el aporte sale de esa semana y se proyecta a 56 días (no se divide por semanas sin plan). */
    @Test void proyectaElAporteDeLaSemanaPublicada() {
        Agent full = agent("F", "4-2", 0);
        Set<LocalDate> week = days(0, 7);
        Agent measured = new Agent("F", null, null, full.worked(), full.shiftHours(), week);
        double weekCap = UtilizationEngine.capacity("4-2", START, 12, null, null, List.of(), week);
        Result r = UtilizationEngine.calculate(START, List.of(new Post("A", "A", "P1", "12/4", "4-2", 1d)), List.of(measured),
            List.of(new Link("F", "A", weekCap)), List.of());
        assertEquals(100, r.agents().get("F").m56().iu(), 1e-9);
        assertEquals(456, r.agents().get("F").m56().used(), 1e-9);
        Result half = UtilizationEngine.calculate(START, List.of(new Post("A", "A", "P1", "12/4", "4-2", 1d)), List.of(measured),
            List.of(new Link("F", "A", weekCap / 2)), List.of());
        assertEquals(50, half.agents().get("F").m7().iu(), 1e-9);
    }

    /** FHE fuera de FHT..⌈FHT⌉ o formato personalizado: el puesto queda observado, pero el % del agente se calcula. */
    @Test void fheFueraDeRangoNoBloqueaAlAgente() {
        Result r = UtilizationEngine.calculate(START, List.of(new Post("F", "FHE 1", "P1", "12/7", "6-2", 1d),
                new Post("M", "Personalizado", "P1", "Personalizado", "6-2", 1d)),
            List.of(agent("X", "6-2", 0)), List.of(new Link("X", "F", 252), new Link("X", "M", 126)), List.of());
        AgentResult x = r.agents().get("X");
        assertEquals(List.of(), x.issues());
        assertEquals(75, x.m56().iu(), 1e-9);
        assertEquals(List.of("Puesto observado: FHE 1, Personalizado (formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉)"), x.alerts());
        assertTrue(r.errors().stream().anyMatch(e -> e.startsWith("Puesto FHE 1: formato o FHE fuera de la regla")));
        assertTrue(r.errors().stream().anyMatch(e -> e.startsWith("Puesto Personalizado: formato o FHE fuera de la regla")));
    }

    @Test void detectaIncompatibilidades() {
        List<Post> posts = List.of(new Post("A", "A", "P1", "24/7", "6-2", 3d), new Post("B", "B", "P2", "12/4", "4-2", 1d),
            new Post("C", "C", "P3", "12/4", "4-2", 1d));
        Result r = UtilizationEngine.calculate(START, posts, List.of(agent("X", "6-2", 0), agent("Y", "6-2", 0), agent("Z", "6-2", 0)),
            List.of(new Link("X", "A", 600), new Link("Y", "A", 100), new Link("Y", "B", 100), new Link("Z", "B", 100), new Link("Z", "C", 100)),
            List.of());
        assertTrue(r.agents().get("X").alerts().get(0).startsWith("Sobreasignación"));
        assertTrue(r.agents().get("Y").issues().get(0).startsWith("Puestos con rotaciones incompatibles"));
        assertTrue(r.agents().get("Z").issues().contains("Rotación cerrada en múltiples proyectos"));
        assertNull(r.agents().get("Y").m7());
    }
}
