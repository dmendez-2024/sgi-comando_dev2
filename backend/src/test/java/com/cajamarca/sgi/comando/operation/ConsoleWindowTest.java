package com.cajamarca.sgi.comando.operation;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ConsoleWindowTest {
    private static final ZoneId EC = ZoneId.of("America/Guayaquil");

    @Test
    void dayShiftWindowCoversThePreviousNightAndItself() {
        var w = ConsoleWindowResource.compute(Instant.parse("2026-12-08T15:00:00Z"), EC, 7); // 10:00 Ecuador
        assertEquals(Instant.parse("2026-12-08T12:00:00Z"), w.shiftStart());
        assertEquals(Instant.parse("2026-12-08T00:00:00Z"), w.start()); // 19:00 del 7
        assertEquals(Instant.parse("2026-12-09T00:00:00Z"), w.end());   // 19:00 del 8
    }

    @Test
    void nightShiftAfterMidnightStartsTheDayBefore() {
        var w = ConsoleWindowResource.compute(Instant.parse("2026-12-08T08:00:00Z"), EC, 7); // 03:00 Ecuador
        assertEquals(Instant.parse("2026-12-08T00:00:00Z"), w.shiftStart()); // 19:00 del 7
        assertEquals(Instant.parse("2026-12-07T12:00:00Z"), w.start());
    }

    @Test
    void otherCountriesUseTheirOwnZone() {
        var w = ConsoleWindowResource.compute(Instant.parse("2026-12-08T15:00:00Z"), ZoneId.of("America/Bogota"), 7);
        assertEquals("America/Bogota", w.zone());
        var lima = ConsoleWindowResource.compute(Instant.parse("2026-12-08T11:30:00Z"), ZoneId.of("America/Lima"), 7); // 06:30
        assertEquals(Instant.parse("2026-12-08T00:00:00Z"), lima.shiftStart()); // 19:00 del 7 (Lima UTC-5)
    }
}
