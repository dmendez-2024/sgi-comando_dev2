package com.cajamarca.sgi.comando.rrhh;

import org.junit.jupiter.api.Test;

import java.time.*;

import static org.junit.jupiter.api.Assertions.*;

/** Franja vigente de los cortes de 02:00 y 14:00 (hora de Ecuador) y reglas de reintento. */
class UtilizationCutRunnerTest {
    static ZonedDateTime ec(String local) { return LocalDateTime.parse(local).atZone(ZoneId.of("America/Guayaquil")); }

    @Test void franjaVigenteSegunLaHoraDeEcuador() {
        assertEquals(new UtilizationCutRunner.Slot(LocalDate.parse("2026-12-16"), "14:00"), UtilizationCutRunner.dueSlot(ec("2026-12-17T01:59")));
        assertEquals(new UtilizationCutRunner.Slot(LocalDate.parse("2026-12-17"), "02:00"), UtilizationCutRunner.dueSlot(ec("2026-12-17T02:00")));
        assertEquals(new UtilizationCutRunner.Slot(LocalDate.parse("2026-12-17"), "02:00"), UtilizationCutRunner.dueSlot(ec("2026-12-17T13:59")));
        assertEquals(new UtilizationCutRunner.Slot(LocalDate.parse("2026-12-17"), "14:00"), UtilizationCutRunner.dueSlot(ec("2026-12-17T14:00")));
        assertEquals(new UtilizationCutRunner.Slot(LocalDate.parse("2026-12-17"), "14:00"), UtilizationCutRunner.dueSlot(ec("2026-12-17T23:59")));
        // El servidor puede estar en UTC: 07:30 UTC son las 02:30 en Ecuador.
        assertEquals(new UtilizationCutRunner.Slot(LocalDate.parse("2026-12-17"), "02:00"),
            UtilizationCutRunner.dueSlot(ZonedDateTime.parse("2026-12-17T07:30:00Z")));
    }

    @Test void unCorteOkNoSeRepiteYUnoFallidoSeReintentaHastaTresVeces() {
        Instant now = Instant.parse("2026-12-17T19:30:00Z");
        assertFalse(UtilizationCutStore.canRetake(UtilizationCutStore.OK, 1, now.minusSeconds(60), now));
        assertTrue(UtilizationCutStore.canRetake(UtilizationCutStore.FAILED, 1, now.minusSeconds(60), now));
        assertTrue(UtilizationCutStore.canRetake(UtilizationCutStore.FAILED, 2, now.minusSeconds(60), now));
        assertFalse(UtilizationCutStore.canRetake(UtilizationCutStore.FAILED, 3, now.minusSeconds(60), now));
        // En curso: no se toca salvo que esté interrumpido (más de 30 min; el cálculo tiene 15 min como máximo).
        assertFalse(UtilizationCutStore.canRetake(UtilizationCutStore.RUNNING, 1, now.minus(Duration.ofMinutes(20)), now));
        assertTrue(UtilizationCutStore.canRetake(UtilizationCutStore.RUNNING, 1, now.minus(Duration.ofMinutes(31)), now));
    }
}
