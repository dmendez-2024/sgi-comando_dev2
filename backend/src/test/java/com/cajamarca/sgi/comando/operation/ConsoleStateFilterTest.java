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
        assertEquals(" and x.management='Efectuado' and not x.has_observation", ConsoleStateFilter.forVisint("Efectuado", "Rechazado", null));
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

    @Test
    void conObservacionSeDistingueDelEfectuadoSinObservacion() {
        assertEquals(" and x.management='Efectuado' and nullif(trim(x.detail),'') is not null",
            ConsoleStateFilter.forExecutions("Efectuado (con obs)", null, null));
        assertEquals(" and x.management='Efectuado parcialmente' and nullif(trim(x.detail),'') is not null",
            ConsoleStateFilter.forExecutions("Efectuado parcialmente (con obs)", null, null));
        assertEquals(" and x.management='Efectuado' and nullif(trim(x.detail),'') is null",
            ConsoleStateFilter.forExecutions("Efectuado", null, null));
        assertEquals(" and x.management='Tardío'", ConsoleStateFilter.forExecutions("Tardío", null, null));
    }

    @Test
    void lasExcepcionesDeVisintConObservacionUsanSuMarca() {
        assertEquals(" and x.management='Efectuado' and x.has_observation", ConsoleStateFilter.forVisint("Efectuado (con obs)", null, null));
        assertEquals(" and x.management='Efectuado' and not x.has_observation", ConsoleStateFilter.forVisint("Efectuado", null, null));
        assertEquals(" and false", ConsoleStateFilter.forVisint("Efectuado parcialmente (con obs)", null, null));
    }

    @Test
    void losIncumplimientosNoTienenObservacion() {
        assertTrue(ConsoleStateFilter.forNonCompliance("Efectuado parcialmente (con obs)", null, null).endsWith("='Efectuado parcialmente (con obs)'"));
    }

    @org.junit.jupiter.api.Test
    void executionsFilterByManagementAndVisintWithoutMonitoring() {
        org.junit.jupiter.api.Assertions.assertEquals("", ConsoleStateFilter.forExecutions(null, null, null));
        org.junit.jupiter.api.Assertions.assertEquals(" and x.management='En curso' and x.visint='Aprobado'", ConsoleStateFilter.forExecutions("En curso", "Aprobado", null));
        org.junit.jupiter.api.Assertions.assertEquals(" and false", ConsoleStateFilter.forExecutions("Efectuado", null, "Pendiente"));
        org.junit.jupiter.api.Assertions.assertThrows(jakarta.ws.rs.BadRequestException.class, () -> ConsoleStateFilter.forExecutions("x' or 1=1", null, null));
    }
}
