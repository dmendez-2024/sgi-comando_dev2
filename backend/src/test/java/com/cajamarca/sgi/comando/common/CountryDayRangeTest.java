package com.cajamarca.sgi.comando.common;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

class CountryDayRangeTest {
    private static final LocalDate TODAY = LocalDate.parse("2026-11-25");
    private static final ZoneId ECUADOR = ZoneId.of("America/Guayaquil");

    @Test
    void withoutDatesKeepsTheOldBehaviour() {
        assertNull(CountryDayRange.parse(null, " ", ECUADOR, TODAY));
    }

    @Test
    void theDayEndsAtTheCountryMidnightNotUtc() {
        CountryDayRange r = CountryDayRange.parse("2026-11-17", "2026-11-17", ECUADOR, TODAY);
        assertEquals(Instant.parse("2026-11-17T05:00:00Z"), r.start());
        assertEquals(Instant.parse("2026-11-18T05:00:00Z"), r.end());
        Instant eightPmOn17 = Instant.parse("2026-11-18T01:00:00Z");
        assertTrue(!eightPmOn17.isBefore(r.start()) && eightPmOn17.isBefore(r.end()), "Las 20:00 del 17 pertenecen al 17");
    }

    @Test
    void eachCountryUsesItsOwnMidnight() {
        assertEquals(Instant.parse("2026-11-17T05:00:00Z"),
            CountryDayRange.parse("2026-11-17", "2026-11-17", ZoneId.of("America/Lima"), TODAY).start());
        assertEquals(Instant.parse("2026-11-17T03:00:00Z"),
            CountryDayRange.parse("2026-11-17", "2026-11-17", ZoneId.of("America/Argentina/Buenos_Aires"), TODAY).start());
    }

    @Test
    void aMissingSideIsCompleted() {
        assertEquals(Instant.parse("2026-10-26T05:00:00Z"), CountryDayRange.parse("", "2026-11-25", ECUADOR, TODAY).start());
        assertEquals(Instant.parse("2026-11-26T05:00:00Z"), CountryDayRange.parse("2026-11-01", null, ECUADOR, TODAY).end());
    }

    @Test
    void invalidRangesAreRejected() {
        assertThrows(BadRequestException.class, () -> CountryDayRange.parse("2026-11-20", "2026-11-10", ECUADOR, TODAY));
        assertThrows(BadRequestException.class, () -> CountryDayRange.parse("2025-01-01", "2026-11-20", ECUADOR, TODAY));
        assertThrows(BadRequestException.class, () -> CountryDayRange.parse("20/11/2026", "2026-11-25", ECUADOR, TODAY));
        assertDoesNotThrow(() -> CountryDayRange.parse("2025-11-25", "2026-11-25", ECUADOR, TODAY));
    }

    @Test
    void anInvalidCountryZoneFallsBackToEcuador() {
        assertEquals(ECUADOR, CountryZone.of(null));
        assertEquals(ECUADOR, CountryZone.of("No/Existe"));
        assertEquals(ZoneId.of("America/Lima"), CountryZone.of(" America/Lima "));
    }
}
