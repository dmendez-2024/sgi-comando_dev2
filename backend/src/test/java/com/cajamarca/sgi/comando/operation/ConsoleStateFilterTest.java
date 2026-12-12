package com.cajamarca.sgi.comando.operation;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ConsoleStateFilterTest {
    @Test
    void sinFiltroNoAgregaCondicion() {
        assertEquals("", ConsoleStateFilter.forNonCompliance(null, " ", ""));
        assertEquals("", ConsoleStateFilter.forVisint(null, null, null));
    }

    @Test
    void losIncumplimientosSoloTienenGestion() {
        assertTrue(ConsoleStateFilter.forNonCompliance("Tardío", null, null).contains("='Tardío'"));
        assertEquals(" and false", ConsoleStateFilter.forNonCompliance(null, "Rechazado", null));
        assertEquals(" and false", ConsoleStateFilter.forNonCompliance("Tardío", null, "Pendiente"));
    }

    @Test
    void lasExcepcionesDeVisintSonEfectuadasYRechazadas() {
        assertEquals(" and x.management='Efectuado'", ConsoleStateFilter.forVisint("Efectuado", "Rechazado", null));
        assertEquals(" and x.management='Tardío'", ConsoleStateFilter.forVisint("Tardío", null, null));
        assertEquals(" and false", ConsoleStateFilter.forVisint("No efectuado", null, null));
        assertEquals(" and false", ConsoleStateFilter.forVisint(null, "Aprobado", null));
    }

    @Test
    void elMonitoreoSaleDelEstadoDeLaExcepcion() {
        assertEquals(" and x.console_status='PENDING'", ConsoleStateFilter.forVisint(null, null, "Pendiente"));
        assertEquals(" and x.console_status in ('APPROVED','CONFIRMED')", ConsoleStateFilter.forVisint(null, null, "Rechazado"));
        assertEquals(" and x.console_status='DISCARDED'", ConsoleStateFilter.forVisint(null, null, "Aprobado"));
    }

    @Test
    void unValorDesconocidoSeRechaza() {
        assertThrows(BadRequestException.class, () -> ConsoleStateFilter.forVisint("x'; drop", null, null));
        assertThrows(BadRequestException.class, () -> ConsoleStateFilter.forNonCompliance(null, "Otro", null));
    }

    @org.junit.jupiter.api.Test
    void executionsFilterByManagementAndVisintWithoutMonitoring() {
        org.junit.jupiter.api.Assertions.assertEquals("", ConsoleStateFilter.forExecutions(null, null, null));
        org.junit.jupiter.api.Assertions.assertEquals(" and x.management='En curso' and x.visint='Aprobado'", ConsoleStateFilter.forExecutions("En curso", "Aprobado", null));
        org.junit.jupiter.api.Assertions.assertEquals(" and false", ConsoleStateFilter.forExecutions("Efectuado", null, "Pendiente"));
        org.junit.jupiter.api.Assertions.assertThrows(jakarta.ws.rs.BadRequestException.class, () -> ConsoleStateFilter.forExecutions("x' or 1=1", null, null));
    }
}
