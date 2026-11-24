package com.cajamarca.sgi.comando.operation;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    void theQueryCoversTheFourKinds() {
        for (String kind : new String[]{"'RELEVO'", "'BITACORA'", "'CONSIGNA'", "'PATRULLA'"})
            assertTrue(NonComplianceResource.SQL.contains(kind), kind);
        assertTrue(NonComplianceResource.SQL.contains("lp.status='ACTIVO'"), "Solo protocolos de bitácora activos");
    }
}
