package com.cajamarca.sgi.comando.operation;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Consola · Incumplimientos: período consultado. */
class NonComplianceRangeTest {
    private static final LocalDate TODAY = LocalDate.parse("2026-11-24");

    @Test
    void byDefaultTheLastSevenDaysInGuayaquilTime() {
        NonComplianceResource.Range r = NonComplianceResource.range(null, null, TODAY);
        assertEquals(Instant.parse("2026-11-18T05:00:00Z"), r.start());
        assertEquals(Instant.parse("2026-11-25T05:00:00Z"), r.end(), "Incluye todo el día de hoy");
    }

    @Test
    void theRangeIncludesBothDays() {
        NonComplianceResource.Range r = NonComplianceResource.range("2026-11-01", "2026-11-01", TODAY);
        assertEquals(Instant.parse("2026-11-01T05:00:00Z"), r.start());
        assertEquals(Instant.parse("2026-11-02T05:00:00Z"), r.end());
    }

    @Test
    void invalidRangesAreRejected() {
        assertThrows(BadRequestException.class, () -> NonComplianceResource.range("2026-11-10", "2026-11-01", TODAY));
        assertThrows(BadRequestException.class, () -> NonComplianceResource.range("2026-01-01", "2026-11-01", TODAY));
        assertThrows(BadRequestException.class, () -> NonComplianceResource.range("ayer", null, TODAY));
    }

    @Test
    void theReliefGraceComesFromTheDatabaseWith120ByDefault() {
        assertEquals(120, NonComplianceResource.graceMinutes(null), "Sin fila");
        assertEquals(90, NonComplianceResource.graceMinutes(" 90 "));
        assertEquals(0, NonComplianceResource.graceMinutes("0"));
        assertEquals(120, NonComplianceResource.graceMinutes("abc"), "Ilegible");
        assertEquals(120, NonComplianceResource.graceMinutes("-5"));
        assertEquals(120, NonComplianceResource.graceMinutes("5000"), "Más de un día");
    }

    @Test
    void monitorWindowDefaultsToTenMinutesAndRejectsInvalidValues() {
        assertEquals(10, NonComplianceResource.monitorWindowMinutes(null), "Sin fila");
        assertEquals(15, NonComplianceResource.monitorWindowMinutes(" 15 "));
        assertEquals(0, NonComplianceResource.monitorWindowMinutes("0"), "Sin ventana: tardío desde la hora de inicio");
        assertEquals(10, NonComplianceResource.monitorWindowMinutes("abc"), "Ilegible");
        assertEquals(10, NonComplianceResource.monitorWindowMinutes("-5"));
        assertEquals(10, NonComplianceResource.monitorWindowMinutes("500"), "Más de dos horas");
    }

    @Test
    void reliefDetailDistinguishesMonitorWindowFromLate() {
        assertTrue(NonComplianceResource.SQL.contains("Relevo pendiente"));
        assertTrue(NonComplianceResource.SQL.contains("Relevo tardío"));
    }

    @Test
    void theQueryCoversTheFourKinds() {
        for (String kind : new String[]{"'RELEVO'", "'CONSIGNA'", "'PATRULLA'"})
            assertTrue(NonComplianceResource.SQL.contains(kind), kind);
        assertFalse(NonComplianceResource.SQL.contains("'BITACORA'"), "La bitácora sin registros ya no es un incumplimiento");
    }
}
