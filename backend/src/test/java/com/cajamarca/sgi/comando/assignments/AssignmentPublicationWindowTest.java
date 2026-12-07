package com.cajamarca.sgi.comando.assignments;

import org.junit.jupiter.api.Test;
import java.time.*;
import static org.junit.jupiter.api.Assertions.*;

/** El corte es el inicio del turno menos el margen de la base (assignments.edit_margin_minutes), no "mañana 00:00". */
class AssignmentPublicationWindowTest {
    static final Duration HOUR=Duration.ofMinutes(60);
    static final Instant MONDAY_10=Instant.parse("2026-12-07T15:00:00Z");      // lunes 10:00 en Ecuador
    static final Instant MONDAY_19=Instant.parse("2026-12-08T00:00:00Z");      // lunes 19:00 en Ecuador

    @Test void tonightsShiftThatHasNotStartedCanStillChange() {
        assertTrue(AssignmentPublicationService.editable(MONDAY_19,MONDAY_10,HOUR));
    }
    @Test void marginClosesTheShiftOneHourBefore() {
        assertTrue(AssignmentPublicationService.editable(MONDAY_19,Instant.parse("2026-12-07T23:00:00Z"),HOUR));   // 18:00 justo
        assertFalse(AssignmentPublicationService.editable(MONDAY_19,Instant.parse("2026-12-07T23:00:01Z"),HOUR));  // 18:00:01
    }
    @Test void startedShiftIsNeverEditable() {
        Instant mondayMorning=Instant.parse("2026-12-07T12:00:00Z");           // lunes 07:00, ya empezó
        assertFalse(AssignmentPublicationService.editable(mondayMorning,MONDAY_10,HOUR));
        assertFalse(AssignmentPublicationService.editable(mondayMorning,MONDAY_10,Duration.ZERO));
    }
    @Test void emptyShiftCanBeCoveredUntilItEnds() {
        Instant start=Instant.parse("2026-12-07T12:00:00Z"),end=Instant.parse("2026-12-08T00:00:00Z"); // lunes 07:00-19:00
        assertTrue(AssignmentPublicationService.fillable(start,end,true,MONDAY_10,HOUR),"vacío y en curso");
        assertFalse(AssignmentPublicationService.fillable(start,end,false,MONDAY_10,HOUR),"ocupado y en curso: va por Consola");
        assertFalse(AssignmentPublicationService.fillable(start,end,true,end,HOUR),"ya terminó");
    }
    @Test void zeroMarginAllowsChangesUntilTheStart() {
        assertTrue(AssignmentPublicationService.editable(MONDAY_19,Instant.parse("2026-12-07T23:59:00Z"),Duration.ZERO));
        assertEquals(MONDAY_10.plus(HOUR),AssignmentPublicationService.cutoff(MONDAY_10,HOUR));
    }
}
