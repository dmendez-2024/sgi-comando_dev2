package com.cajamarca.sgi.comando.assignments;

import org.junit.jupiter.api.Test;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

class AssignmentPublicationWindowTest {
    @Test void ecuadorMidnightDefinesTomorrowRegardlessOfUtcDate() {
        Instant mondayLate=Instant.parse("2026-12-08T04:59:59Z"); // Monday 23:59:59 in Ecuador.
        assertEquals(Instant.parse("2026-12-08T05:00:00Z"),AssignmentPublicationService.cutoff(mondayLate));
        assertFalse(AssignmentPublicationService.editable(Instant.parse("2026-12-08T04:00:00Z"),mondayLate));
        assertTrue(AssignmentPublicationService.editable(Instant.parse("2026-12-08T05:00:00Z"),mondayLate));
    }
    @Test void delayedPublicationDoesNotMakeTuesdaysChangeEffectiveOnTuesday() {
        Instant monday=Instant.parse("2026-12-07T14:00:00Z"),tuesday=Instant.parse("2026-12-08T05:00:00Z");
        Instant shift=Instant.parse("2026-12-08T11:00:00Z");
        assertTrue(AssignmentPublicationService.editable(shift,monday));
        assertFalse(AssignmentPublicationService.editable(shift,tuesday));
    }
    @Test void overnightShiftStartingTodayIsProtectedInItsEntirety() {
        Instant monday=Instant.parse("2026-12-07T14:00:00Z");
        assertFalse(AssignmentPublicationService.editable(Instant.parse("2026-12-08T01:00:00Z"),monday));
    }
}
