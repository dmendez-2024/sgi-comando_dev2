package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.rrhh.ShiftUtilization.*;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Casos de aceptación QA-01 a QA-16 del documento de ajustes del 16/12/2026 (datos de prueba, no reales). */
class ShiftUtilizationTest {
    static final ZoneId EC = ZoneId.of("America/Guayaquil");
    static final LocalDate START = LocalDate.parse("2026-12-17");
    static final Map<String,Post> POSTS = Map.of(
        "A", new Post("A", "Puesto A", "6-2", false),
        "B", new Post("B", "Puesto B", "6-2", true),
        "C", new Post("C", "Puesto C", "5-2", false),
        "D", new Post("D", "Puesto D", "4-2", false),
        "X", new Post("X", "Puesto X", null, false));
    static final double EPS = 1e-6;

    /** Turno de {@code hours} horas que empieza a las {@code hour} del día {@code offset} desde START. */
    static Shift shift(String id, String post, int offset, int hour, double hours) {
        Instant s = START.plusDays(offset).atTime(hour, 0).atZone(EC).toInstant();
        return new Shift(id, post, s, s.plusSeconds(Math.round(hours * 3600)), START.plusDays(offset));
    }
    /** ¿El día offset es activo en una 6-2 con ancla en START? */
    static boolean active62(int offset) { return Math.floorMod(offset, 8) < 6; }
    /** 21 días previos de 6-2 a 12 h: solo ubican la fase y las horas objetivo, no suman horas. */
    static List<Shift> lookback62(String post) {
        List<Shift> xs = new ArrayList<>();
        for (int i = -21; i < 0; i++) if (active62(i)) xs.add(shift("L" + i, post, i, 7, 12));
        return xs;
    }
    static Set<LocalDate> published(int days) { Set<LocalDate> d = new TreeSet<>(); for (int i = 0; i < days; i++) d.add(START.plusDays(i)); return d; }
    static Agent agent(List<Shift> shifts) { return agent(shifts, List.of(), published(56), null, null); }
    static Agent agent(List<Shift> shifts, List<Unavailability> abs, Set<LocalDate> pub, LocalDate from, LocalDate to) {
        return new Agent("ADS", from, to, shifts, abs, pub);
    }
    static AgentResult calc(Agent a) { return ShiftUtilization.calculate(START, EC, POSTS, a); }
    /** n turnos de 12 h en los primeros n días activos de la 6-2. */
    static List<Shift> onActiveDays(String post, int n, List<Shift> into) {
        for (int i = 0, k = 0; i < 56 && k < n; i++) if (active62(i)) { into.add(shift(post + i, post, i, 7, 12)); k++; }
        return into;
    }
    static Unavailability dayOff(int offset) {
        return new Unavailability(START.plusDays(offset).atStartOfDay(EC).toInstant(), START.plusDays(offset + 1).atStartOfDay(EC).toInstant());
    }

    @Test void qa01Individual62() {
        AgentResult r = calc(agent(onActiveDays("A", 28, new ArrayList<>(lookback62("A")))));
        assertEquals("6-2", r.rotation());
        assertEquals(START, r.anchor());
        assertEquals(504, r.p56().capacity(), EPS);
        assertEquals(336, r.p56().scheduled(), EPS);
        assertEquals(66.666667, r.p56().utilization(), EPS);
        assertEquals(33.333333, r.p56().underutilization(), EPS);
        assertEquals(168, r.p56().unscheduled(), EPS);
        assertEquals(Status.CALCULADO, r.p56().status());
        assertEquals(14, r.emptyDays().size());
        assertNull(r.published());
    }

    @Test void qa02PermisosEnJornadasTrabajables() {
        List<Shift> xs = onActiveDays("A", 28, new ArrayList<>(lookback62("A")));
        // Días activos 44 y 45 (sin turno) con permiso.
        AgentResult r = calc(agent(xs, List.of(dayOff(44), dayOff(45)), published(56), null, null));
        assertEquals(480, r.p56().capacity(), EPS);
        assertEquals(336, r.p56().scheduled(), EPS);
        assertEquals(70, r.p56().utilization(), EPS);
        assertEquals(30, r.p56().underutilization(), EPS);
    }

    @Test void qa03VariosPuestosSinCruces() {
        List<Shift> xs = new ArrayList<>(lookback62("A"));
        for (int i = 0, k = 0; i < 56 && k < 28; i++) if (active62(i)) { xs.add(shift("S" + i, k < 20 ? "A" : "B", i, 7, 12)); k++; }
        AgentResult r = calc(agent(xs));
        assertEquals(336, r.p56().scheduled(), EPS);
        assertEquals(66.666667, r.p56().utilization(), EPS);
        assertEquals(240, r.posts().stream().filter(p -> p.post().equals("A")).findFirst().orElseThrow().hours(), EPS);
        // Puesto B está observado (dimensionamiento): se avisa, pero no cambia el porcentaje.
        assertTrue(r.notes().stream().anyMatch(n -> n.startsWith(ShiftUtilization.OBSERVED_PREFIX + "Puesto B")));
        assertEquals(Status.CALCULADO, r.p56().status());
        assertEquals(96, r.posts().stream().filter(p -> p.post().equals("B")).findFirst().orElseThrow().hours(), EPS);
        assertTrue(r.conflicts().isEmpty());
    }

    @Test void qa04YQa05SinTurnosEnElPeriodoNoSeInventaCapacidad() {
        // Mientras Gerencia no defina la fuente del régimen de agentes sin puesto (decisión 3), los turnos previos no
        // bastan para darle capacidad: no hay porcentaje, y sí cuenta como sin asignación.
        AgentResult r = calc(agent(lookback62("A")));
        assertTrue(r.unassigned());
        assertNull(r.p56().capacity());
        assertNull(r.p56().utilization());
        assertEquals(Status.CAPACIDAD_NO_DETERMINADA, r.p56().status());
        assertTrue(r.notes().contains(ShiftUtilization.NO_CAPACITY_ALERT));
        AgentResult none = calc(agent(List.of()));
        assertEquals(Status.CAPACIDAD_NO_DETERMINADA, none.p56().status());
        assertNull(none.rotation());
    }

    @Test void qa06CapacidadCeroEsNoAplica() {
        // Ingresa el día 10: en los primeros 7 días no tiene capacidad ni horas.
        List<Shift> xs = new ArrayList<>(lookback62("A"));
        xs.add(shift("S10", "A", 10, 7, 12));
        AgentResult r = calc(agent(xs, List.of(), published(56), START.plusDays(10), null));
        assertEquals(0, r.p7().capacity(), EPS);
        assertNull(r.p7().utilization());
        assertEquals(Status.NO_APLICA, r.p7().status());
    }

    @Test void qa07PublicacionIncompleta() {
        List<Shift> xs = new ArrayList<>(lookback62("A"));
        for (int i = 0; i < 7; i++) if (active62(i)) xs.add(shift("S" + i, "A", i, 7, 12));
        AgentResult r = calc(agent(xs, List.of(), published(7), null, null));
        assertEquals(7, r.p56().publishedDays());
        assertEquals(Status.PROYECCION_INCOMPLETA, r.p56().status());
        assertNull(r.p56().utilization());
        assertNotNull(r.published());
        assertEquals(START.plusDays(6), r.published().to());
        assertEquals(72, r.published().capacity(), EPS);
        assertEquals(72, r.published().scheduled(), EPS);
        assertEquals(100, r.published().utilization(), EPS);
    }

    @Test void qa08TurnoRepetidoCuentaUnaVez() {
        List<Shift> xs = onActiveDays("A", 28, new ArrayList<>(lookback62("A")));
        xs.add(shift("A0", "A", 0, 7, 12));
        AgentResult r = calc(agent(xs));
        assertEquals(336, r.p56().scheduled(), EPS);
        assertTrue(r.conflicts().isEmpty());
    }

    @Test void qa09PermisoEnDescansoYPermisosSolapados() {
        List<Shift> xs = onActiveDays("A", 28, new ArrayList<>(lookback62("A")));
        Instant d44 = START.plusDays(44).atStartOfDay(EC).toInstant();
        List<Unavailability> abs = List.of(
            dayOff(6),                                                            // descanso: no se descuenta
            new Unavailability(d44, d44.plusSeconds(10 * 3600)),                  // dos permisos sobre la misma jornada
            new Unavailability(d44.plusSeconds(8 * 3600), d44.plusSeconds(20 * 3600)));
        AgentResult r = calc(agent(xs, abs, published(56), null, null));
        assertEquals(492, r.p56().capacity(), EPS);
    }

    @Test void qa10Sobreasignacion() {
        // Solo trabaja los 5 primeros días activos (sale el día 4): C = 60 h; P = 72 h en esos días.
        List<Shift> xs = new ArrayList<>(lookback62("A"));
        for (int i = 0; i < 4; i++) xs.add(shift("S" + i, "A", i, 7, 12));
        xs.add(shift("S4", "A", 4, 0, 24));
        AgentResult r = calc(agent(xs, List.of(), published(56), null, START.plusDays(4)));
        assertEquals(60, r.p56().capacity(), EPS);
        assertEquals(72, r.p56().scheduled(), EPS);
        assertEquals(120, r.p56().utilization(), EPS);
        assertEquals(Status.SOBREASIGNACION, r.p56().status());
        assertEquals(0, r.p56().unscheduled(), EPS);
    }

    @Test void qa10HorasFueraDelCalendarioSonConflicto() {
        List<Shift> xs = onActiveDays("A", 28, new ArrayList<>(lookback62("A")));
        xs.add(shift("R6", "A", 6, 7, 12)); // día 6 es descanso en la fase
        AgentResult r = calc(agent(xs));
        assertEquals(Status.REVISAR_CONFLICTO, r.p56().status());
        assertTrue(r.conflicts().get(0).contains(START.plusDays(6).toString()));
    }

    @Test void qa12TurnoNocturnoSeRecortaEnElLimite() {
        List<Shift> xs = new ArrayList<>(lookback62("A"));
        xs.add(shift("N5", "A", 5, 19, 12)); // día 5, 19:00 a día 6, 07:00; el período de 7 días termina el día 7 00:00
        xs.add(shift("N13", "A", 13, 19, 12)); // fuera de los 7 días
        AgentResult r = calc(agent(xs));
        assertEquals(12, r.p7().scheduled(), EPS); // cabe entero
        Shift edge = shift("E", "A", 55, 19, 12);   // 19:00 del último día: 5 h dentro, 7 h fuera
        AgentResult r2 = calc(agent(List.of(edge)));
        assertEquals(5, r2.p56().scheduled(), EPS);
        Shift before = shift("P", "A", -1, 19, 12); // 19:00 de ayer: 7 h dentro del período de hoy
        AgentResult r3 = calc(agent(List.of(before, shift("S0", "A", 0, 19, 12))));
        assertEquals(19, r3.p56().scheduled(), EPS);
    }

    @Test void cruceDeTurnosNoSeSumaDosVeces() {
        List<Shift> xs = onActiveDays("A", 28, new ArrayList<>(lookback62("A")));
        xs.add(shift("B0", "B", 0, 13, 12)); // 13:00–01:00 cruza 6 h con A0 (07:00–19:00)
        AgentResult r = calc(agent(xs));
        assertEquals(342, r.p56().scheduled(), EPS);
        assertEquals(Status.REVISAR_CONFLICTO, r.p56().status());
        assertTrue(r.conflicts().stream().anyMatch(c -> c.startsWith("Turnos cruzados: 6.00")));
    }

    /** Turnos del patrón activos-libres entre los días from y to (excluido), con ancla en from. */
    static List<Shift> pattern(String post, int on, int off, int from, int to) {
        List<Shift> xs = new ArrayList<>();
        for (int i = from; i < to; i++) if ((i - from) % (on + off) < on) xs.add(shift(post + i, post, i, 7, 12));
        return xs;
    }

    /** Cuatro semanas en 4-2 y cuatro en 6-2: manda la 6-2 en todo el período (504 h), sin conflicto por los descansos. */
    @Test void primero42YLuego62UsaLa62() {
        List<Shift> xs = pattern("D", 4, 2, 0, 28);
        xs.addAll(pattern("A", 6, 2, 28, 56));
        AgentResult r = calc(agent(xs));
        assertEquals("6-2", r.rotation());
        assertEquals(504, r.p56().capacity(), EPS);
        assertEquals(504, r.p56().scheduled(), EPS); // 20 + 22 turnos de 12 h
        assertEquals(100, r.p56().utilization(), EPS);
        assertEquals(Status.CALCULADO, r.p56().status());
        assertTrue(r.conflicts().isEmpty(), () -> r.conflicts().toString());
        assertTrue(r.notes().contains("Puestos con rotaciones distintas (4-2, 6-2): se usa la más exigente, 6-2."));
    }

    /** Un solo turno en el puesto más exigente basta: 38 turnos con patrón 4-2 = 456 h de 504 h. */
    @Test void unSoloTurnoEnLa62BastaParaQuePrevalezca() {
        List<Shift> xs = new ArrayList<>(pattern("D", 4, 2, 0, 56));
        xs.set(10, shift("A-cubre", "A", 14, 7, 12)); // el undécimo turno (día 14) lo hace en el puesto 6-2
        AgentResult r = calc(agent(xs));
        assertEquals("6-2", r.rotation());
        assertEquals(504, r.p56().capacity(), EPS);
        assertEquals(456, r.p56().scheduled(), EPS);
        assertEquals(456 / 504d * 100, r.p56().utilization(), EPS);
        assertEquals(Status.CALCULADO, r.p56().status());
    }

    /** La regla no oculta otros problemas: permiso con turno, turnos cruzados y puesto sin rotación. */
    @Test void conRotacionesDistintasSiguenLosOtrosConflictos() {
        List<Shift> xs = pattern("D", 4, 2, 0, 28);
        xs.addAll(pattern("A", 6, 2, 28, 56));
        AgentResult permit = calc(agent(xs, List.of(dayOff(28)), published(56), null, null));
        assertEquals(Status.REVISAR_CONFLICTO, permit.p56().status());
        assertTrue(permit.conflicts().stream().anyMatch(c -> c.startsWith("Turnos en días sin capacidad") && c.endsWith(START.plusDays(28).toString())));

        List<Shift> crossed = new ArrayList<>(xs);
        crossed.add(shift("cruce", "A", 0, 13, 12));
        assertEquals(Status.REVISAR_CONFLICTO, calc(agent(crossed)).p56().status());

        List<Shift> unknown = new ArrayList<>(xs);
        unknown.add(shift("X4", "X", 4, 7, 12));
        AgentResult r = calc(agent(unknown));
        assertNull(r.p56().capacity());
        assertEquals(Status.CAPACIDAD_NO_DETERMINADA, r.p56().status());
    }

    /** Con una sola rotación, trabajar en su descanso sigue siendo conflicto. */
    @Test void conUnaSolaRotacionElDescansoTrabajadoSigueEnConflicto() {
        List<Shift> xs = pattern("D", 4, 2, 0, 56);
        xs.add(shift("descanso", "D", 4, 7, 12));
        AgentResult r = calc(agent(xs));
        assertEquals("4-2", r.rotation());
        assertEquals(Status.REVISAR_CONFLICTO, r.p56().status());
    }

    /** Todas las parejas de rotaciones, en cualquier orden. */
    @Test void laMasExigenteEntreCualquierRotacion() {
        List<String> order = List.of("6-1", "6-2", "5-2", "14-7", "4-2"); // de más a menos exigente
        assertEquals(Set.copyOf(order), UtilizationEngine.ROT.keySet());
        for (int i = 0; i < order.size(); i++) for (int j = i; j < order.size(); j++) {
            assertEquals(order.get(i), ShiftUtilization.mostDemanding(List.of(order.get(i), order.get(j))));
            assertEquals(order.get(i), ShiftUtilization.mostDemanding(List.of(order.get(j), order.get(i))));
        }
        assertNull(ShiftUtilization.mostDemanding(List.of()));
    }

    @Test void puestoSinRotacionNoInventaCapacidad() {
        AgentResult r = calc(agent(List.of(shift("X0", "X", 0, 7, 12))));
        assertEquals(Status.CAPACIDAD_NO_DETERMINADA, r.p56().status());
        assertTrue(r.notes().get(0).startsWith("Puesto sin rotación"));
    }

    @Test void qa16JornadaParcial() {
        // Trabaja solo el día 0 (sale ese día): C = 12 h; P = 8 h dentro de la jornada.
        List<Shift> xs = new ArrayList<>(lookback62("A"));
        xs.add(shift("S0", "A", 0, 7, 8));
        AgentResult r = calc(agent(xs, List.of(), published(56), null, START));
        assertEquals(12, r.p56().capacity(), EPS);
        assertEquals(8, r.p56().scheduled(), EPS);
        assertEquals(66.666667, r.p56().utilization(), EPS);
        assertEquals(33.333333, r.p56().underutilization(), EPS);
        assertEquals(4, r.p56().unscheduled(), EPS);
        assertEquals(List.of(), r.emptyDays());
    }

    @Test void lasHorasPreviasNoSonHorasDelFuturo() {
        AgentResult r = calc(agent(onActiveDays("A", 1, new ArrayList<>(lookback62("A")))));
        assertEquals(12, r.p56().scheduled(), EPS);
    }
}
