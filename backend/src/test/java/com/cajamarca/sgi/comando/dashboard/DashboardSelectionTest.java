package com.cajamarca.sgi.comando.dashboard;

import jakarta.ws.rs.BadRequestException;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DashboardSelectionTest {
    private final LocalDate week = LocalDate.of(2026, 11, 30);
    private final LocalDate today = LocalDate.of(2026, 12, 3);

    @Test void weekViewUsesExactlyTheSelectedWeekEvenWithLegacyPeriod() {
        var selection = new DashboardSelection();
        selection.view = "week";
        var window = selection.window(week, "30d", today);
        assertEquals(Instant.parse("2026-11-30T05:00:00Z"), window.from());
        assertEquals(Instant.parse("2026-12-07T05:00:00Z"), window.to());
    }

    @Test void dayAndNightAreTwelveHoursAndNightKeepsItsStartDate() {
        var selection = new DashboardSelection();
        selection.view = "shift";
        selection.shiftStart = "2026-12-03T12:00:00Z";
        var day = selection.window(week, null, today);
        assertEquals(Instant.parse("2026-12-04T00:00:00Z"), day.to());
        selection.shiftStart = "2026-12-04T00:00:00Z";
        var night = selection.window(week, null, today);
        assertEquals(day.to(), night.from());
        assertEquals(Instant.parse("2026-12-04T12:00:00Z"), night.to());
    }

    @Test void futureAndSundayNightWindowsAreNotClampedToTodayOrWeek() {
        var selection = new DashboardSelection();
        selection.view = "shift";
        selection.shiftStart = "2026-12-07T00:00:00Z";
        var window = selection.window(week, null, today);
        assertEquals(Instant.parse("2026-12-07T12:00:00Z"), window.to());
    }

    @Test void legacyConsumersRetainTheirReportingWindow() {
        var selection = new DashboardSelection();
        assertEquals(DashboardResource.consignmentWindow(week, "30d", today), selection.window(week, "30d", today));
        assertEquals(DashboardResource.consignmentWindow(week, null, today), selection.window(week, null, today));
    }

    @Test void rejectsInvalidViewsAndNonBoundaryStarts() {
        var selection = new DashboardSelection();
        selection.view = "shift";
        assertThrows(BadRequestException.class, () -> selection.window(week, null, today));
        for (String start : new String[]{"invalid", "2026-12-03T05:00:00Z", "2026-12-03T12:00:01Z", "2026-12-03T12:00:00.001Z"}) {
            selection.shiftStart = start;
            assertThrows(BadRequestException.class, () -> selection.window(week, null, today));
        }
        selection.view = "week";
        assertThrows(BadRequestException.class, () -> selection.window(week, null, today));
        selection.view = "invalid";
        assertThrows(BadRequestException.class, () -> selection.window(week, null, today));
    }
}
