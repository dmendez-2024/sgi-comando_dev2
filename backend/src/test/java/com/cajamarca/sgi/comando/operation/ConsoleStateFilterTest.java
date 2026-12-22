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
        assertTrue(ConsoleStateFilter.forNonCompliance("Tardío", null, "Pendiente").contains("='Tardío' and not "));
    }

    @Test
    void laResolucionDelIncumplimientoSaleDeSuSancionAutomaticaODelIncidente() {
        String resolved = "(x.sanction_status is not null or coalesce(lk.last_status,'DRAFT')<>'DRAFT')";
        String live = "(case when x.sanction_status is not null then x.sanction_status not in ('ANNULLED','REJECTED') else coalesce(lk.live_sanction,false) end)";
        assertEquals(" and not " + resolved, ConsoleStateFilter.forNonCompliance(null, null, "Pendiente"));
        assertEquals(" and " + resolved + " and " + live, ConsoleStateFilter.forNonCompliance(null, null, "Rechazado con sanción"));
        assertEquals(" and " + resolved + " and not " + live, ConsoleStateFilter.forNonCompliance(null, null, "Rechazado sin sanción"));
        assertEquals(" and false", ConsoleStateFilter.forNonCompliance(null, null, "Aprobado"));
    }

    @Test
    void elRechazoDeVisintSeSeparaPorSancion() {
        assertEquals(" and x.console_status in ('APPROVED','CONFIRMED') and x.has_sanction", ConsoleStateFilter.forVisint(null, null, "Rechazado con sanción"));
        assertEquals(" and x.console_status in ('APPROVED','CONFIRMED') and not x.has_sanction", ConsoleStateFilter.forVisint(null, null, "Rechazado sin sanción"));
        assertEquals(" and false", ConsoleStateFilter.forExecutions(null, null, "Rechazado con sanción"));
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
        assertEquals(" and x.management='Efectuado' and x.observation_reason is not null",
            ConsoleStateFilter.forExecutions("Efectuado (con obs)", null, null));
        assertEquals(" and x.management='Efectuado parcialmente' and x.observation_reason is not null",
            ConsoleStateFilter.forExecutions("Efectuado parcialmente (con obs)", null, null));
        assertEquals(" and x.management='Efectuado' and x.observation_reason is null",
            ConsoleStateFilter.forExecutions("Efectuado", null, null));
        assertEquals(" and x.management='Tardío'", ConsoleStateFilter.forExecutions("Tardío", null, null));
    }

    @Test
    void soloElInventarioDanadoONoEncontradoYLaTardanzaSonMotivoDelRelevo() {
        String reason = ConsoleStateFilter.reliefReason("s.instance_country_id", "s.id");
        assertTrue(reason.contains("ivi.observed_condition in ('DAMAGED','MISSING')"));
        assertTrue(reason.contains(ConsoleStateFilter.LATE_RELIEF_NOTE_PREFIX));
        assertFalse(reason.contains("WITH_ISSUE"), "«Con novedad» se muestra, pero no cambia el estado");
        assertFalse(reason.contains("task_execution"), "el texto libre del Agente no es motivo");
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
        // Sin decisión de Comando: Aprobado si VISINT aprobó, Pendiente en lo demás; Bitácora no tiene Monitoreo en la pizarra.
        String approved = "(coalesce(x.visint,'')='Aprobado' and x.management<>'En curso')";
        org.junit.jupiter.api.Assertions.assertEquals(" and x.type<>'Bitácora' and not " + approved + " and x.management='Efectuado' and x.observation_reason is null",
            ConsoleStateFilter.forExecutions("Efectuado", null, "Pendiente"));
        org.junit.jupiter.api.Assertions.assertEquals(" and x.type<>'Bitácora' and " + approved, ConsoleStateFilter.forExecutions(null, null, "Aprobado"));
        org.junit.jupiter.api.Assertions.assertEquals(" and false", ConsoleStateFilter.forExecutions(null, null, "Rechazado sin sanción"));
        // «No aplica»: solo Control de accesos (Bitácora); los incumplimientos y las excepciones de VISINT siempre tienen resolución.
        org.junit.jupiter.api.Assertions.assertEquals(" and x.type='Bitácora'", ConsoleStateFilter.forExecutions(null, null, "No aplica"));
        org.junit.jupiter.api.Assertions.assertEquals(" and false", ConsoleStateFilter.forNonCompliance(null, null, "No aplica"));
        org.junit.jupiter.api.Assertions.assertEquals(" and false", ConsoleStateFilter.forVisint(null, null, "No aplica"));
        org.junit.jupiter.api.Assertions.assertThrows(jakarta.ws.rs.BadRequestException.class, () -> ConsoleStateFilter.forExecutions("x' or 1=1", null, null));
    }
}
