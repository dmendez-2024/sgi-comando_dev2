package com.cajamarca.sgi.comando.cjmcon;

import com.cajamarca.sgi.comando.cjmcon.CjmConDto.HistoryItem;
import com.cajamarca.sgi.comando.cjmcon.CjmConQueries.WeekShift;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Reglas sin base de datos de los servicios para CJM_CON: «hoy», historial semanal y parámetros. */
class CjmConRulesTest {
    private static final Instant NOW = Instant.parse("2026-12-21T15:00:00Z");

    private record Shift(String name, Instant start, Instant end) {}

    private static Shift shift(String name, int startHours, int endHours) {
        return new Shift(name, NOW.plus(Duration.ofHours(startHours)), NOW.plus(Duration.ofHours(endHours)));
    }

    private static Shift today(List<Shift> shifts) {
        return CjmConQueries.chooseToday(shifts, NOW, Shift::start, Shift::end);
    }

    @Test void todayPrefersRunningThenNextThenLast() {
        Shift earlier = shift("earlier", -10, -6), running = shift("running", -2, 10), next = shift("next", 3, 8);
        assertEquals("running", today(List.of(earlier, next, running)).name());
        assertEquals("next", today(List.of(earlier, next)).name());
        assertEquals("earlier", today(List.of(earlier)).name());
        assertNull(today(List.of()));
        assertNull(today(null));
    }

    @Test void todayPicksTheClosestNextAndTheLatestEnded() {
        assertEquals("soon", today(List.of(shift("later", 6, 9), shift("soon", 1, 4))).name());
        assertEquals("recent", today(List.of(shift("old", -12, -8), shift("recent", -5, -1))).name());
        // Un turno que termina justo ahora ya no está en curso.
        assertEquals("ended", today(List.of(shift("ended", -12, 0))).name());
    }

    private static WeekShift ws(String week, int day, String point, String rotation) {
        LocalDate w = LocalDate.parse(week);
        return new WeekShift(w, w.atStartOfDay().plusDays(day).toInstant(java.time.ZoneOffset.UTC), point, point == null ? null : "Punto " + point, rotation);
    }

    @Test void weeklyMainPointIgnoresSingleCoverageShifts() {
        List<HistoryItem> items = CjmConQueries.weeklyChanges(List.of(
            ws("2026-11-02", 0, "P1", "4X4"), ws("2026-11-02", 1, "P1", "4X4"), ws("2026-11-02", 2, "P9", "4X4"),
            ws("2026-11-09", 0, "P1", "4X4"), ws("2026-11-09", 1, "P1", "4X4")));
        assertTrue(items.isEmpty(), "una cobertura suelta en P9 no es un cambio de punto: " + items);
    }

    @Test void weeklyMainPointAndRotationChangesAreReported() {
        List<HistoryItem> items = CjmConQueries.weeklyChanges(List.of(
            ws("2026-11-02", 0, "P1", "4X4"), ws("2026-11-02", 1, "P1", "4X4"),
            ws("2026-11-09", 0, "P1", "4X4"),
            ws("2026-11-16", 2, "P2", "6X2"), ws("2026-11-16", 3, "P2", "6X2"), ws("2026-11-16", 4, "P1", "4X4")));
        assertEquals(2, items.size(), items.toString());
        HistoryItem point = items.stream().filter(i -> i.type().equals("POINT_CHANGE")).findFirst().orElseThrow();
        assertEquals("P1", point.from().code());
        assertEquals("P2", point.to().code());
        assertEquals("Punto P2", point.to().name());
        assertEquals(Instant.parse("2026-11-18T00:00:00Z"), point.effectiveAt(), "vale desde el primer turno de la semana en el punto nuevo");
        HistoryItem rotation = items.stream().filter(i -> i.type().equals("SHIFT_CHANGE")).findFirst().orElseThrow();
        assertEquals("4X4", rotation.from().code());
        assertEquals("6X2", rotation.to().code());
    }

    @Test void weeksWithoutRotationDoNotBreakTheChain() {
        List<HistoryItem> items = CjmConQueries.weeklyChanges(List.of(
            ws("2026-11-02", 0, "P1", "4X4"), ws("2026-11-09", 0, "P1", null), ws("2026-11-16", 0, "P1", "4X4")));
        assertTrue(items.isEmpty(), items.toString());
    }

    @Test void personaParametersAreValidated() {
        assertEquals(6125L, CjmConResource.persona(" 6125 ", "personaId"));
        for (String bad : new String[]{null, "", "0", "-5", "abc", "12345678901234567890"}) {
            CjmConException e = assertThrows(CjmConException.class, () -> CjmConResource.persona(bad, "personaId"), String.valueOf(bad));
            assertEquals(400, e.status);
            assertEquals("INVALID_PARAMETER", e.code);
        }
        assertEquals(List.of(6125L, 6126L), CjmConResource.personas("6125, 6126,6125"));
        StringBuilder many = new StringBuilder("1");
        for (int i = 2; i <= 101; i++) many.append(',').append(i);
        assertEquals(400, assertThrows(CjmConException.class, () -> CjmConResource.personas(many.toString())).status);
        assertEquals(400, assertThrows(CjmConException.class, () -> CjmConResource.personas(" ")).status);
    }

    @Test void pagingAndDatesAreValidated() {
        assertEquals(100, CjmConResource.integer(null, "limit", 100, 1, 100));
        assertEquals(20, CjmConResource.integer("20", "limit", 100, 1, 100));
        assertEquals(400, assertThrows(CjmConException.class, () -> CjmConResource.integer("101", "limit", 100, 1, 100)).status);
        assertEquals(400, assertThrows(CjmConException.class, () -> CjmConResource.integer("x", "page", 1, 1, 10)).status);
        assertEquals(Instant.parse("2026-12-21T20:04:05Z"), CjmConResource.instant("2026-12-21T15:04:05-05:00", "since"));
        assertNull(CjmConResource.instant(" ", "since"));
        assertEquals(400, assertThrows(CjmConException.class, () -> CjmConResource.instant("2026-12-21", "since")).status);
        assertEquals(LocalDate.parse("2026-11-05"), CjmConResource.date("2026-11-05", "from"));
        assertEquals(400, assertThrows(CjmConException.class, () -> CjmConResource.date(null, "from")).status);
    }

    @Test void scopeIsTheReferenceWithoutVersion() {
        assertEquals("CJM_CON_SGI_COM_0003", CjmConGuard.scopeRef("CJM_CON_SGI_COM_0003_v001"));
    }
}
