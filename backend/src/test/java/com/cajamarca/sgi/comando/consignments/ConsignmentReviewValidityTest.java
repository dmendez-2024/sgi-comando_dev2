package com.cajamarca.sgi.comando.consignments;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.*;

/** La fecha final de una propuesta temporal cierra al final del día en la zona del país, no a medianoche UTC (sin base de datos). */
class ConsignmentReviewValidityTest {
    @Test void venceAlCierreDelDiaEnEcuador() {
        // 2026-12-10 en Ecuador termina a las 00:00 del 11 en Guayaquil = 05:00 UTC (antes: 00:00 UTC = 19:00 del día 10).
        assertEquals(Instant.parse("2026-12-11T05:00:00Z"),
            ConsignmentReviewResource.endOfDay("2026-12-10",ZoneId.of("America/Guayaquil")));
    }

    @Test void sigueVigenteLaNocheDelUltimoDia() {
        Instant until=ConsignmentReviewResource.endOfDay("2026-12-10",ZoneId.of("America/Guayaquil"));
        Instant nightShift=Instant.parse("2026-12-11T03:00:00Z"); // 22:00 del día 10 en Ecuador
        assertTrue(!until.isBefore(nightShift));
    }

    @Test void usaLaZonaDelPais() {
        assertEquals(Instant.parse("2026-12-11T03:00:00Z"),
            ConsignmentReviewResource.endOfDay("2026-12-10",ZoneId.of("America/Sao_Paulo")));
    }

    @Test void rechazaFechaInvalida() {
        assertThrows(BadRequestException.class,()->ConsignmentReviewResource.endOfDay("10/12/2026",ZoneId.of("America/Guayaquil")));
    }
}
