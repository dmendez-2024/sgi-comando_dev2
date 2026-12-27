package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.assignments.CycleProjection.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pruebas de aceptación de la proyección a 56 días (respuestas de Sistemas v2 del 17/12/2026 y decisiones posteriores).
 * Datos de prueba, no reales. Día 1 = lunes 14/12/2026, como en el calendario de referencia 6-2.
 */
class CycleProjectionTest {
    static final LocalDate DAY1 = LocalDate.parse("2026-12-14");
    static final String ROW = "P:post:day";
    static final UUID A = id("a"), B = id("b"), C = id("c"), D = id("d");
    static final Instant T1 = Instant.parse("2026-12-14T10:00:00Z"), T2 = T1.plusSeconds(3600), T3 = T2.plusSeconds(3600);

    static UUID id(String s) { return UUID.nameUUIDFromBytes(s.getBytes()); }
    static LocalDate day(int n) { return DAY1.plusDays(n - 1L); }
    static UUID shift(String row, LocalDate d) { return UUID.nameUUIDFromBytes((row + d).getBytes()); }

    /** Celdas de la fila del día from en adelante (56 días), con los ocupantes indicados por fecha. */
    static List<Cell> cells(String row, LocalDate from, Map<LocalDate,UUID> occupants, Set<LocalDate> locked) {
        List<Cell> out = new ArrayList<>();
        for (int i = 0; i < CycleProjection.HORIZON_DAYS; i++) {
            LocalDate d = from.plusDays(i);
            out.add(new Cell(row, d, shift(row, d), occupants.get(d), locked.contains(d)));
        }
        return out;
    }
    static Result run(LocalDate from, int length, Map<LocalDate,UUID> occupants, List<Edit> edits) {
        return CycleProjection.plan(from, List.of(new Row(ROW, "Puesto 1 · Día", length)), cells(ROW, from, occupants, Set.of()), edits, Set.of(ROW));
    }
    static Map<LocalDate,UUID> apply(Map<LocalDate,UUID> occupants, Result r) {
        Map<LocalDate,UUID> next = new HashMap<>(occupants);
        for (Op op : r.ops()) if (op.action() == Action.ASSIGN) next.put(op.date(), op.employee()); else next.remove(op.date());
        return next;
    }
    static List<Integer> days(Result r, Action action) {
        return r.ops().stream().filter(o -> o.action() == action).map(o -> (int) (o.date().toEpochDay() - DAY1.toEpochDay()) + 1).sorted().toList();
    }

    /**
     * rotation.cca de CRM (21/12/2026): en un 6-2 con alternancia el ciclo completo es de 16 días. La fila diurna la
     * cubre A seis días, el sacafranco C dos, B (que venía de noche) seis y C otros dos; el día 17 vuelve a empezar.
     */
    @Test
    void sixteenDayCcaCycleKeepsTheDayNightAlternation() {
        Map<LocalDate,UUID> occ = new HashMap<>();
        List<Edit> edits = new ArrayList<>();
        for (int n = 1; n <= 16; n++) {
            UUID who = n <= 6 ? A : n <= 8 ? C : n <= 14 ? B : C;
            occ.put(day(n), who);
            edits.add(new Edit(ROW, day(n), who, T1));
        }
        Result r = run(DAY1, 16, occ, edits);
        Map<LocalDate,UUID> projected = apply(occ, r);
        assertEquals(40, r.ops().size(), "los 40 días restantes del horizonte, ninguno de los 16 asignados a mano");
        assertTrue(days(r, Action.REMOVE).isEmpty());
        for (int n = 17; n <= 56; n++) {
            int position = 1 + (n - 1) % 16;
            UUID expected = position <= 6 ? A : position <= 8 ? C : position <= 14 ? B : C;
            assertEquals(expected, projected.get(day(n)), "día " + n);
        }
        assertEquals(A, projected.get(day(17)), "el día 17 reinicia el ciclo");
        assertEquals(B, projected.get(day(25)), "el segundo bloque sigue siendo de quien alterna");
        // Repetir el mismo guardado no genera cambios.
        assertTrue(run(DAY1, 16, projected, edits).ops().isEmpty());
    }

    /** Respuestas de CRM del 21/12/2026 (pregunta 7): cca.cycleDays solo manda con plantilla verificada. */
    @Test
    void cycleUsedByAssignmentsIsTheCcaCycleOnlyForAVerifiedTemplate() {
        PostPlanningCycleSnapshot cycle = new PostPlanningCycleSnapshot();
        cycle.cycleLengthDays = 8;
        assertEquals(8, cycle.effectiveCycleDays(), "sin cca manda cycleLengthDays");
        cycle.ccaCycleDays = 16;
        cycle.ccaStatus = "verified_template";
        assertEquals(16, cycle.effectiveCycleDays());
        cycle.ccaStatus = "virtual_pool";
        assertEquals(16, cycle.effectiveCycleDays(), "virtual_pool también es una plantilla verificada");
        cycle.ccaStatus = "pending";
        assertEquals(8, cycle.effectiveCycleDays(), "pending no certifica un ciclo");
        cycle.ccaStatus = "otro_estado";
        assertEquals(8, cycle.effectiveCycleDays(), "un estado desconocido no se interpreta");
        cycle.ccaStatus = null;
        assertEquals(8, cycle.effectiveCycleDays());
        cycle.ccaStatus = "virtual_pool";
        cycle.ccaCycleDays = null;
        assertEquals(8, cycle.effectiveCycleDays(), "plantilla verificada sin cycleDays: ciclo base");
    }

    @Test
    void positionFollowsTheReferenceCalendarAcrossWeekMonthAndYear() {
        assertEquals(1, CycleProjection.position(DAY1, LocalDate.parse("2026-12-14"), 8));
        assertEquals(8, CycleProjection.position(DAY1, LocalDate.parse("2026-12-21"), 8));
        assertEquals(1, CycleProjection.position(DAY1, LocalDate.parse("2026-12-22"), 8)); // ciclo 2
        assertEquals(1, CycleProjection.position(DAY1, LocalDate.parse("2026-12-30"), 8)); // ciclo 3
        assertEquals(1, CycleProjection.position(DAY1, LocalDate.parse("2027-01-07"), 8)); // ciclo 4, cruza el año
        assertEquals(1, CycleProjection.position(DAY1, LocalDate.parse("2027-01-31"), 8)); // ciclo 7
        assertEquals(8, CycleProjection.position(DAY1, LocalDate.parse("2027-02-07"), 8)); // día 56
        assertEquals(8, CycleProjection.position(DAY1, LocalDate.parse("2026-12-13"), 8)); // antes del inicio: módulo no negativo
        assertEquals(LocalDate.parse("2027-02-07"), CycleProjection.lastDay(DAY1));
    }

    @Test
    void incompleteCycleRepeatsOnlyTheAssignedPositions() {
        Map<LocalDate,UUID> occ = Map.of(day(1), A, day(3), B, day(6), C);
        Result r = run(DAY1, 8, occ, List.of(new Edit(ROW, day(1), A, T1), new Edit(ROW, day(3), B, T1), new Edit(ROW, day(6), C, T1)));
        // 21 posiciones en 56 días: las 3 editadas ya están; se asignan las otras 18 (9, 11, 14 … 49, 51, 54).
        assertEquals(List.of(9, 11, 14, 17, 19, 22, 25, 27, 30, 33, 35, 38, 41, 43, 46, 49, 51, 54), days(r, Action.ASSIGN));
        assertTrue(days(r, Action.REMOVE).isEmpty(), "una celda nunca editada no borra nada");
        assertEquals(1, r.rows());
    }

    @Test
    void changingPositionThreeUpdatesItsRepetitionsWithoutDuplicates() {
        Map<LocalDate,UUID> occ = Map.of(day(1), A, day(3), B, day(6), C);
        List<Edit> edits = new ArrayList<>(List.of(new Edit(ROW, day(1), A, T1), new Edit(ROW, day(3), B, T1), new Edit(ROW, day(6), C, T1)));
        Map<LocalDate,UUID> projected = apply(occ, run(DAY1, 8, occ, edits));
        // El coordinador cambia la posición 3 (día 3) y vuelve a guardar.
        edits.add(new Edit(ROW, day(3), D, T2));
        projected.put(day(3), D);
        Result r = run(DAY1, 8, projected, edits);
        assertEquals(List.of(11, 19, 27, 35, 43, 51), days(r, Action.ASSIGN));
        assertTrue(r.ops().stream().allMatch(o -> D.equals(o.employee()) && B.equals(o.before())));
        // Repetir el mismo guardado no genera cambios.
        assertTrue(run(DAY1, 8, apply(projected, r), edits).ops().isEmpty());
    }

    @Test
    void sevenDayRotationsRepeatEveryWeekWithEightCycles() {
        // 5-2 y 6-1: ciclo de 7 días. La posición 2 aparece 8 veces en 56 días (la editada y 7 repeticiones).
        Result r = run(DAY1, 7, Map.of(day(2), A), List.of(new Edit(ROW, day(2), A, T1)));
        assertEquals(List.of(9, 16, 23, 30, 37, 44, 51), days(r, Action.ASSIGN));
    }

    @Test
    void postWithoutRotationIsNotProjected() {
        Result r = run(DAY1, 0, Map.of(day(1), A), List.of(new Edit(ROW, day(1), A, T1)));
        assertTrue(r.ops().isEmpty());
        assertEquals(List.of(new Skipped(ROW, "Puesto 1 · Día", CycleProjection.NO_ROTATION)), r.skipped());
        Result none = CycleProjection.plan(DAY1, List.of(new Row(ROW, "Puesto 1 · Día", null)), cells(ROW, DAY1, Map.of(), Set.of()),
            List.of(new Edit(ROW, day(1), A, T1)), Set.of(ROW));
        assertEquals(1, none.skipped().size());
    }

    @Test
    void removingSomeoneFromTheCycleRemovesItFromItsRepetitions() {
        Map<LocalDate,UUID> occ = new HashMap<>();
        for (int d = 1; d <= 56; d++) if ((d - 1) % 8 == 6) occ.put(day(d), A); // A proyectado en la posición 7
        occ.remove(day(7)); // el coordinador lo quitó del día 7
        Result r = run(DAY1, 8, occ, List.of(new Edit(ROW, day(7), A, T1), new Edit(ROW, day(7), null, T2)));
        assertEquals(List.of(15, 23, 31, 39, 47, 55), days(r, Action.REMOVE));
        assertTrue(days(r, Action.ASSIGN).isEmpty());
    }

    @Test
    void mostRecentAssignmentWinsFromItsDateOnward() {
        // Día 1 Pérez (A) y, después, día 9 Gómez (B): desde el día 9 la posición 1 es Gómez; el día 1 no cambia.
        Map<LocalDate,UUID> occ = Map.of(day(1), A, day(9), B);
        Result r = run(DAY1, 8, occ, List.of(new Edit(ROW, day(1), A, T1), new Edit(ROW, day(9), B, T2)));
        assertEquals(List.of(17, 25, 33, 41, 49), days(r, Action.ASSIGN));
        assertTrue(r.ops().stream().allMatch(o -> B.equals(o.employee())));
        // Si el día 1 se editó después que el día 9, manda el día 1 también desde el día 9.
        Result later = run(DAY1, 8, occ, List.of(new Edit(ROW, day(1), A, T3), new Edit(ROW, day(9), B, T2)));
        assertEquals(List.of(9, 17, 25, 33, 41, 49), days(later, Action.ASSIGN));
        assertTrue(later.ops().stream().allMatch(o -> A.equals(o.employee())));
    }

    @Test
    void horizonStartsOnTheSaveDateAndSkipsLockedCells() {
        LocalDate saved = LocalDate.parse("2026-12-23");
        Set<LocalDate> locked = Set.of(LocalDate.parse("2026-12-30")); // Consola cubrió este turno
        Result r = CycleProjection.plan(saved, List.of(new Row(ROW, "Puesto 1 · Día", 8)), cells(ROW, saved, Map.of(), locked),
            List.of(new Edit(ROW, day(1), A, T1)), Set.of(ROW));
        assertEquals(LocalDate.parse("2027-02-16"), r.to());
        // Posición 1 desde el 23/12: 30/12 (bloqueado), 07/01, 15/01, 23/01, 31/01, 08/02, 16/02.
        assertEquals(List.of("2027-01-07", "2027-01-15", "2027-01-23", "2027-01-31", "2027-02-08", "2027-02-16"),
            r.ops().stream().map(o -> o.date().toString()).toList());
    }

    @Test
    void rowsNotEditedSinceTheLastProjectionAreNotTouched() {
        Result r = CycleProjection.plan(DAY1, List.of(new Row(ROW, "Puesto 1 · Día", 8)), cells(ROW, DAY1, Map.of(day(1), A), Set.of()),
            List.of(new Edit(ROW, day(1), A, T1)), Set.of());
        assertTrue(r.ops().isEmpty());
        assertEquals(0, r.rows());
    }
}
