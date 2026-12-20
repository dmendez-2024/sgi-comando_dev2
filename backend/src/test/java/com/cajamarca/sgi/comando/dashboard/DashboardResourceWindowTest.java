package com.cajamarca.sgi.comando.dashboard;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * KPI07/KPI08, sección 3 regla 5 del documento de Gerencia (criterio PROVISIONAL): el helper
 * que ancla "dos turnos" (24h) en vista turno (el seleccionado y el inmediatamente anterior) y,
 * provisionalmente, en vista semana (el turno vigente al corte y el anterior). America/Guayaquil
 * es UTC-5 todo el año, así que 07:00 local = 12:00Z y 19:00 local = 00:00Z del día siguiente.
 */
class DashboardResourceWindowTest {

    @Test void shiftStartAtReturnsTheSameInstantExactlyOnTheBoundary() {
        assertEquals(Instant.parse("2026-12-03T12:00:00Z"), DashboardResource.shiftStartAt(Instant.parse("2026-12-03T12:00:00Z")));
        assertEquals(Instant.parse("2026-12-04T00:00:00Z"), DashboardResource.shiftStartAt(Instant.parse("2026-12-04T00:00:00Z")));
    }

    @Test void shiftStartAtFloorsToTheMostRecentSevenOrNineteen() {
        // 06:59:59 local (just before the day shift) still belongs to the previous night shift.
        assertEquals(Instant.parse("2026-12-03T00:00:00Z"), DashboardResource.shiftStartAt(Instant.parse("2026-12-03T11:59:59Z")));
        // 18:59:59 local (just before the night shift) still belongs to today's day shift.
        assertEquals(Instant.parse("2026-12-03T12:00:00Z"), DashboardResource.shiftStartAt(Instant.parse("2026-12-03T23:59:59Z")));
    }

    @Test void shiftStartAtKeepsTheNightShiftOnItsOwnCalendarDayAcrossMidnight() {
        // 00:00 local (just after midnight) is still the previous day's night shift, not a new one.
        assertEquals(Instant.parse("2026-12-03T00:00:00Z"), DashboardResource.shiftStartAt(Instant.parse("2026-12-03T05:00:00Z")));
        // 06:00 local, same night shift.
        assertEquals(Instant.parse("2026-12-03T00:00:00Z"), DashboardResource.shiftStartAt(Instant.parse("2026-12-03T11:00:00Z")));
    }

    @Test void twoShiftWindowInShiftViewIsTheSelectedShiftAndTheOneBeforeIt() {
        var selected = new DashboardResource.ConsignmentWindow(Instant.parse("2026-12-03T12:00:00Z"), Instant.parse("2026-12-04T00:00:00Z"));
        var window = DashboardResource.twoShiftWindow(selected, true, Instant.parse("2026-12-10T00:00:00Z"));
        assertEquals(Instant.parse("2026-12-03T00:00:00Z"), window.from());
        assertEquals(Instant.parse("2026-12-04T00:00:00Z"), window.to());
    }

    @Test void twoShiftWindowInWeekViewAnchorsAtTheCurrentShiftWhenNowIsInsideTheWeek() {
        var week = new DashboardResource.ConsignmentWindow(Instant.parse("2026-12-03T00:00:00Z"), Instant.parse("2026-12-10T00:00:00Z"));
        // 2026-12-03T15:00:00Z = 10:00 local, mid-way through the day shift.
        var window = DashboardResource.twoShiftWindow(week, false, Instant.parse("2026-12-03T15:00:00Z"));
        assertEquals(Instant.parse("2026-12-03T00:00:00Z"), window.from());
        assertEquals(Instant.parse("2026-12-04T00:00:00Z"), window.to());
    }

    @Test void twoShiftWindowInWeekViewAnchorsAtTheLastShiftOfThePastWeekWhenNowIsAfterIt() {
        var week = new DashboardResource.ConsignmentWindow(Instant.parse("2026-12-03T00:00:00Z"), Instant.parse("2026-12-10T00:00:00Z"));
        // "now" is well after the selected week ended; must not reach outside the week for the anchor.
        var window = DashboardResource.twoShiftWindow(week, false, Instant.parse("2026-12-15T00:00:00Z"));
        assertEquals(Instant.parse("2026-12-09T00:00:00Z"), window.from());
        assertEquals(Instant.parse("2026-12-10T00:00:00Z"), window.to());
    }
}
