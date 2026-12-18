package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.rrhh.ShiftUtilization.*;
import com.cajamarca.sgi.comando.rrhh.ShiftUtilization.Period;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas M01 a M04 del documento «DEV 2 · Motor de utilización» (17/12/2026) sobre {@link ShiftUtilization}, el motor
 * que alimenta Recurso Humano. Reloj fijo (D = 17/12/2026, Ecuador) y datos sintéticos.
 */
class ShiftUtilizationMotorTest {
    static final ZoneId EC = ZoneId.of("America/Guayaquil");
    static final LocalDate D = LocalDate.parse("2026-12-17");
    static final Map<String,Post> POSTS = Map.of(
        "A", new Post("A", "Puesto A", "6-2", false),
        "A2", new Post("A2", "Puesto A2", "6-2", false));
    static final double EPS = 1e-6;

    static Shift shift(String id, String post, int offset, int hour, double hours) {
        Instant s = D.plusDays(offset).atTime(hour, 0).atZone(EC).toInstant();
        return new Shift(id, post, s, s.plusSeconds(Math.round(hours * 3600)), D.plusDays(offset));
    }
    /** 6-2 con el día 0 como primer día activo de la fase. */
    static boolean active(int offset) { return Math.floorMod(offset, 8) < 6; }
    /** 21 días previos de 6-2 a 12 h: ubican la fase y la jornada, no suman horas. */
    static List<Shift> lookback() {
        List<Shift> xs = new ArrayList<>();
        for (int i = -21; i < 0; i++) if (active(i)) xs.add(shift("L" + i, "A", i, 7, 12));
        return xs;
    }
    /** Turnos de 12 h en los primeros {@code n} días activos del período (desde el día {@code from}). */
    static List<Shift> activeDays(int from, int n, List<Shift> into) {
        for (int i = from, k = 0; i < ShiftUtilization.DAYS && k < n; i++) if (active(i)) { into.add(shift("S" + i, "A", i, 7, 12)); k++; }
        return into;
    }
    static Set<LocalDate> published() { Set<LocalDate> d = new TreeSet<>(); for (int i = 0; i < 56; i++) d.add(D.plusDays(i)); return d; }
    static Agent agent(String id, List<Shift> shifts, LocalDate end) { return new Agent(id, null, end, shifts, List.of(), published()); }
    static AgentResult calc(Agent a) { return ShiftUtilization.calculate(D, EC, POSTS, a); }

    // ── M01 · Horas posibles y asignadas ──

    @Test void m01_1_rotacion62De56DiasSonSieteCiclos42JornadasY504Horas() {
        AgentResult full = calc(agent("ADS", activeDays(0, 99, lookback()), null));
        assertEquals(504, full.p56().capacity(), EPS, "7 ciclos × 6 jornadas × 12 h");
        assertEquals(504, full.p56().scheduled(), EPS);
        assertEquals(Status.CALCULADO, full.p56().status());
        // Un día laborable sin turno también aporta capacidad: con un solo turno publicado, C sigue siendo 504 h.
        AgentResult one = calc(agent("ADS", activeDays(0, 1, lookback()), null));
        assertEquals(504, one.p56().capacity(), EPS);
        assertEquals(12, one.p56().scheduled(), EPS);
        assertEquals(41, one.emptyDays().size(), "41 jornadas completas sin programar");
    }

    @Test void m01_2_turnosNocturnosEnLosBordesSeRecortan() {
        // 16/12 19:00 → 17/12 07:00 y 10/02 19:00 → 11/02 07:00 (D + 55).
        AgentResult r = calc(agent("ADS", List.of(shift("N1", "A", -1, 19, 12), shift("N2", "A", 55, 19, 12)), null));
        assertEquals(LocalDate.parse("2026-12-23"), r.p7().to());
        assertEquals(LocalDate.parse("2027-02-10"), r.p56().to());
        assertEquals(7, r.p7().scheduled(), EPS, "Del turno del 16/12 entran 7 h");
        assertEquals(12, r.p56().scheduled(), EPS, "7 h del primero y 5 h del último");
    }

    @Test void m01_4_unTurnoRepetidoCuentaUnaVezYSoloParaQuienLoTrabaja() {
        // El turno de A se reasignó a B: el adaptador entrega el turno solo a B (empleado efectivo), y repetido.
        List<Shift> b = lookback();
        b.add(shift("T", "A", 0, 7, 12)); b.add(shift("T", "A", 0, 7, 12));
        AgentResult rb = calc(agent("B", b, null));
        AgentResult ra = calc(agent("A", activeDays(1, 1, lookback()), null));
        assertEquals(12, rb.p56().scheduled(), EPS);
        assertTrue(rb.conflicts().isEmpty(), "Una fila repetida no es un cruce");
        assertEquals(12, ra.p56().scheduled(), EPS, "A solo tiene su turno del día 1, no el reasignado");
    }

    // ── M02 · Ventanas de 7 y 56 días ──

    @Test void m02_1_elHistorialNoCambiaLasVentanasFuturas() {
        List<Shift> heavy = lookback();
        heavy.add(shift("L-3x", "A2", -3, 19, 12)); // carga previa distinta: horas extra en el historial
        List<Shift> light = new ArrayList<>();
        for (Shift s : lookback()) if (!s.id().equals("L-10") && !s.id().equals("L-12")) light.add(s);
        AgentResult a = calc(agent("A", activeDays(0, 30, heavy), null));
        AgentResult b = calc(agent("B", activeDays(0, 30, light), null));
        assertEquals(a.p7(), b.p7());
        assertEquals(a.p56(), b.p56());
        assertEquals(360, a.p56().scheduled(), EPS, "Solo los 30 turnos del período");
    }

    @Test void m02_2_cadaVentanaTieneSuPropioDenominador() {
        // Calendario 6-2 completo (C7 = 72 h, C56 = 504 h). W7: 36 h; W56: 378 h, que incluyen las 36 h de W7.
        List<Shift> xs = lookback();
        for (int i = 0; i < 3; i++) xs.add(shift("W" + i, "A", i, 7, 12));
        int k = 0;
        for (int i = 8; i < 56 && k < 28; i++) if (active(i)) { xs.add(shift("F" + i, "A", i, 7, 12)); k++; }
        xs.add(shift("H", "A", 53, 7, 6));
        AgentResult r = calc(agent("ADS", xs, null));
        assertEquals(72, r.p7().capacity(), EPS); assertEquals(36, r.p7().scheduled(), EPS);
        assertEquals(50, r.p7().utilization(), EPS);
        assertEquals(504, r.p56().capacity(), EPS); assertEquals(378, r.p56().scheduled(), EPS);
        assertEquals(75, r.p56().utilization(), EPS, "Las horas de W7 se cuentan una vez dentro de W56");
    }

    @Test void m02_5_turnosQueSoloTocanElBordeAportanCero() {
        List<Shift> xs = lookback();
        xs.add(shift("S0", "A", 0, 7, 12));
        xs.add(shift("FIN", "A", -1, 19, 5));  // termina justo a las 00:00 de D
        xs.add(shift("INI", "A", 56, 0, 7));   // empieza justo al final de la ventana de 56 días
        AgentResult r = calc(agent("ADS", xs, null));
        assertEquals(12, r.p7().scheduled(), EPS);
        assertEquals(12, r.p56().scheduled(), EPS);
    }

    // ── M03 · Motor individual y contrato ──

    @Test void m03_1_capacidad504YHoras420() {
        AgentResult r = calc(agent("ADS", activeDays(0, 35, lookback()), null));
        Period p = r.p56();
        assertEquals(504, p.capacity(), EPS); assertEquals(420, p.scheduled(), EPS);
        assertEquals(83.333333, p.utilization(), EPS);
        assertEquals(84, p.unscheduled(), EPS);
        assertEquals(0, p.excess(), EPS);
        assertEquals(Status.CALCULADO, p.status());
    }

    @Test void m03_2_sobreasignacionSinTopeDeCien() {
        // 40 jornadas de 12 h y 2 de 24 h (la última jornada antes del descanso): 528 h sobre 504.
        List<Shift> xs = lookback();
        for (int i = 0; i < 56; i++) if (active(i)) xs.add(shift("S" + i, "A", i, 7, i == 5 || i == 13 ? 24 : 12));
        Period p = calc(agent("ADS", xs, null)).p56();
        assertEquals(528, p.scheduled(), EPS);
        assertEquals(104.761905, p.utilization(), EPS);
        assertEquals(0, p.unscheduled(), EPS);
        assertEquals(24, p.excess(), EPS);
        assertEquals(0, p.underutilization(), EPS, "Con sobreasignación la subutilización es 0, no negativa");
        assertEquals(Status.SOBREASIGNACION, p.status());
    }

    @Test void m03_3_ceroValidoCapacidadDesconocidaYCapacidadCeroConHoras() {
        // Capacidad positiva sin turnos en la ventana de 7 días: 0 % válido, saldo = C.
        AgentResult later = calc(agent("ADS", activeDays(8, 10, lookback()), null));
        assertEquals(72, later.p7().capacity(), EPS);
        assertEquals(0, later.p7().scheduled(), EPS);
        assertEquals(0, later.p7().utilization(), EPS);
        assertEquals(72, later.p7().unscheduled(), EPS);
        assertEquals(Status.CALCULADO, later.p7().status());
        // Capacidad desconocida: nada que parezca un cálculo válido.
        Period unknown = calc(agent("ADS", List.of(), null)).p56();
        assertNull(unknown.capacity()); assertNull(unknown.utilization()); assertNull(unknown.unscheduled()); assertNull(unknown.excess());
        assertEquals(Status.CAPACIDAD_NO_DETERMINADA, unknown.status());
        // Capacidad 0 (vigencia laboral terminada) con horas asignadas: sin porcentaje, con incidencia y horas conservadas.
        Period zero = calc(agent("ADS", activeDays(0, 2, lookback()), D.minusDays(1))).p56();
        assertEquals(0, zero.capacity(), EPS);
        assertEquals(24, zero.scheduled(), EPS);
        assertNull(zero.utilization());
        assertEquals(Status.REVISAR_CONFLICTO, zero.status());
    }

    @Test void m03_4_unConflictoDelDia30NoAfectaLaVentanaDe7NiAOtroAgente() {
        List<Shift> ok = activeDays(0, 99, lookback());
        List<Shift> withConflict = activeDays(0, 99, lookback());
        withConflict.add(shift("R30", "A", 30, 7, 12)); // el día 30 es descanso en la fase
        Map<String,AgentResult> rs = ShiftUtilization.calculate(D, EC, POSTS, List.of(agent("OK", ok, null), agent("CONFLICTO", withConflict, null)));
        AgentResult first = rs.get("OK"), second = rs.get("CONFLICTO");
        assertEquals(Status.CALCULADO, first.p56().status());
        assertEquals(100, first.p56().utilization(), EPS);
        assertEquals(Status.REVISAR_CONFLICTO, second.p56().status());
        assertTrue(second.conflicts().get(0).contains(D.plusDays(30).toString()));
        assertEquals(Status.CALCULADO, second.p7().status(), "Los primeros 7 días no tienen el conflicto");
        assertEquals(100, second.p7().utilization(), EPS);
    }

    @Test void m03_4_unCruceSoloMarcaLaVentanaDondeOcurre() {
        List<Shift> xs = activeDays(0, 99, lookback());
        xs.add(shift("X28", "A2", 28, 7, 12)); // otro puesto a la misma hora del día 28
        AgentResult r = calc(agent("ADS", xs, null));
        assertEquals(Status.REVISAR_CONFLICTO, r.p56().status());
        assertEquals(504, r.p56().scheduled(), EPS, "La hora cruzada se cuenta una vez");
        assertEquals(Status.CALCULADO, r.p7().status());
    }

    @Test void elResultadoGuardadoAntesDelExcesoSeSigueLeyendo() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Period p = calc(agent("ADS", activeDays(0, 35, lookback()), null)).p56();
        String json = mapper.writeValueAsString(p);
        assertTrue(json.contains("\"excess\":0.0"), json);
        assertEquals(p, mapper.readValue(json, Period.class));
        Period old = mapper.readValue(json.replace(",\"excess\":0.0", ""), Period.class);
        assertNull(old.excess(), "Un corte anterior a este campo no trae exceso");
        assertEquals(p.utilization(), old.utilization());
    }

    // ── M04 · FHT y aporte individual ──

    @Test void m04_1_mismoPuestoCargasDistintasNoCambianElFht() {
        Double fht = UtilizationEngine.fht("24/7", "6-2");
        LocalDate end = D.plusDays(11); // vigencia: días 0-5 y 8-11 → 10 jornadas, 120 h
        List<Shift> a = lookback(), b = lookback();
        for (int i : new int[]{0, 1, 2, 3, 4, 5, 8}) a.add(shift("A" + i, "A", i, 7, 12));
        a.add(shift("A9", "A", 9, 7, 6));
        b.add(shift("B10", "A", 10, 7, 12)); b.add(shift("B11", "A", 11, 7, 12)); b.add(shift("B9", "A", 9, 13, 6));
        Map<String,AgentResult> rs = ShiftUtilization.calculate(D, EC, POSTS, List.of(agent("A", a, end), agent("B", b, end)));
        assertEquals(120, rs.get("A").p56().capacity(), EPS); assertEquals(120, rs.get("B").p56().capacity(), EPS);
        assertEquals(75, rs.get("A").p56().utilization(), EPS);
        assertEquals(25, rs.get("B").p56().utilization(), EPS);
        assertEquals(fht, UtilizationEngine.fht("24/7", "6-2"), "El FHT teórico del puesto no depende de las cargas");
    }

    @Test void m04_2_variosPuestosSeSumanAntesDeDividirUnaVez() {
        LocalDate end = D.plusDays(11);
        List<Shift> xs = lookback();
        for (int i : new int[]{0, 1, 2}) xs.add(shift("P" + i, "A", i, 7, 12));
        for (int i : new int[]{3, 4}) xs.add(shift("Q" + i, "A2", i, 7, 12));
        AgentResult r = calc(agent("ADS", xs, end));
        assertEquals(120, r.p56().capacity(), EPS);
        assertEquals(60, r.p56().scheduled(), EPS);
        assertEquals(50, r.p56().utilization(), EPS);
        Map<String,Double> byPost = new HashMap<>();
        for (PostHours h : r.posts()) byPost.put(h.post(), h.hours());
        assertEquals(Map.of("A", 36.0, "A2", 24.0), byPost);
    }
}
