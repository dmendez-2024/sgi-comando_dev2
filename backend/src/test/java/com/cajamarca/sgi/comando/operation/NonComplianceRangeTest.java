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
    void lateCoverageGraceDefaultsToSixtyMinutesAndRejectsInvalidValues() {
        assertEquals(60, NonComplianceResource.lateCoverageGraceMinutes(null), "Sin fila");
        assertEquals(30, NonComplianceResource.lateCoverageGraceMinutes(" 30 "));
        assertEquals(0, NonComplianceResource.lateCoverageGraceMinutes("0"));
        assertEquals(60, NonComplianceResource.lateCoverageGraceMinutes("abc"), "Ilegible");
        assertEquals(60, NonComplianceResource.lateCoverageGraceMinutes("-1"));
        assertEquals(60, NonComplianceResource.lateCoverageGraceMinutes("721"), "Más de 12 horas");
    }

    @Test
    void onlyTheConsoleReliefQueryHasTheLateCoverageException() {
        assertTrue(NonComplianceResource.SQL.contains(":lateCoverageDue"));
        assertFalse(NonComplianceResource.UNREGISTERED_RELIEF_WHERE.contains(":lateCoverageDue"), "Consignas cuenta igual que antes");
    }

    @Test
    void lateCoverageRuleIsSharedWithAutomaticSanctions() {
        assertEquals("(x<=s or d>x+make_interval(mins=>:lateCoverageGrace))", NonComplianceResource.reachable("x", "s", "d"));
        assertTrue(NonComplianceResource.SQL.contains("o.window_end>"), "Consola filtra la patrulla omitida");
        assertTrue(NonComplianceResource.SQL.contains("sh.ends_at>"), "Consola filtra la consigna del turno");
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
        assertFalse(NonComplianceResource.SQL.contains("Alerta preventiva"), "El relevo por iniciar es una alerta preventiva y no suma a Incumplimientos");
        assertTrue(NonComplianceResource.SQL.contains("Asignación tardía"), "el asignado con el turno iniciado es cobertura tardía");
    }

    @Test
    void reliefTitleAndLabelFollowTheCurrentShiftState() {
        String lateExpired = "sh.starts_at+make_interval(mins=>120)<=:now";
        assertTrue(NonComplianceResource.SQL.contains("then 'Asignación tardía' when sh.ends_at<=:now or " + lateExpired + " then 'Relevo no realizado' else 'Relevo no registrado'"),
            "asignado tarde es asignación tardía; pasado T+120 es no realizado");
        assertTrue(NonComplianceResource.SQL.contains("then 'Asignado fuera de hora' when sh.ends_at<=:now then 'Cerró sin relevo' when " + lateExpired + " then 'Puesto sin cobertura' else 'Sigue sin registro'"));
        assertTrue(ConsoleStateFilter.lateRelief("x").contains(">sh.starts_at-make_interval(mins=>10)"), "el relevo enviado desde T−10 es tardío");
        String note = ConsoleStateFilter.lateReliefNote("x");
        assertTrue(note.contains("'Relevo Ejecutado Tardío (+'||floor(extract(epoch from coalesce(lrv.executed_at,ls.received_at)-(case when "),
            "la observación automática cuenta los minutos de retraso");
        assertTrue(note.contains(">sh.starts_at then ") && note.contains("+make_interval(mins=>:lateCoverageGrace) else sh.starts_at-make_interval(mins=>10) end"),
            "desde T−10, o desde la asignación tardía más su tolerancia");
        assertFalse(ConsoleExecutionResource.UNION.contains("then 'Tardío' else 'Efectuado'"), "el relevo ejecutado tarde queda Efectuado (con obs), no Tardío");
        assertTrue(ConsoleExecutionResource.UNION.contains("sh.starts_at>:now and sh.starts_at<=:alertEnd"), "la Consola solo lista el tardío de T−10 a T");
        assertFalse(ConsoleExecutionResource.UNION.contains("Relevo pendiente"), "los relevos pendientes (T−59) se ven en Consignas, no en la Consola");
        assertEquals(10, ConsoleExecutionResource.ALERT_MINUTES);
        assertFalse(NonComplianceResource.SQL.contains("Relevo registrado tarde"), "sin relevo registrado no se dice que se registró tarde");
        assertFalse(NonComplianceResource.SQL.contains("Relevo pendiente"), "pendiente es solo la alerta de antes del turno");
        assertTrue(NonComplianceResource.PAGE_COLUMNS.endsWith("title,label,shift_closed,previous"));
        assertFalse(NonComplianceResource.SQL.contains("u.assigned_since"), "el título se calcula donde la asignación está en alcance");
        assertEquals("Asignación tardía · Guardianía", IncidentNotificationResource.withCurrentReliefStatus("Relevo no registrado · Guardianía", "Asignación tardía"));
        // Notificaciones guardadas con el nombre anterior también toman el estado actual.
        assertEquals("Asignación tardía · Guardianía", IncidentNotificationResource.withCurrentReliefStatus("Relevo tardío · Guardianía", "Asignación tardía"));
        assertEquals("Relevo no realizado · Guardianía", IncidentNotificationResource.withCurrentReliefStatus("Relevo no registrado · Guardianía", "Relevo no realizado"));
        assertEquals("Relevo registrado tarde · Guardianía", IncidentNotificationResource.withCurrentReliefStatus("Relevo registrado · Guardianía", "Relevo registrado tarde"));
        assertEquals("Nota del monitor", IncidentNotificationResource.withCurrentReliefStatus("Nota del monitor", "Relevo tardío"));
    }

    @Test
    void theQueryCoversTheFourKinds() {
        for (String kind : new String[]{"'RELEVO'", "'CONSIGNA'", "'PATRULLA'"})
            assertTrue(NonComplianceResource.SQL.contains(kind), kind);
        assertFalse(NonComplianceResource.SQL.contains("'BITACORA'"), "La bitácora sin registros ya no es un incumplimiento");
    }

    @Test
    void reliefRegisteredBeforeStartClosesTheAlertWithoutGeneratingAnExpiry() {
        // Turno de las 07:00 con relevo registrado a las 06:55: ni la alerta (06:50-07:00) ni el vencimiento (pasadas las 07:00) lo incluyen.
        assertTrue(NonComplianceResource.UNREGISTERED_RELIEF_WHERE.contains(NonComplianceResource.NO_RELIEF_SUBMISSION.trim()), "el vencimiento exige que no haya relevo registrado");
        assertTrue(NonComplianceResource.NO_RELIEF_SUBMISSION.contains("operator_relief_submission"));
        assertTrue(NonComplianceResource.UNREGISTERED_RELIEF_WHERE.contains("sh.starts_at<:reliefDue"), "solo vence tras la hora de inicio");
        assertTrue(NonComplianceResource.UNREGISTERED_RELIEF_WHERE.contains("sh.ends_at>("), "un turno cerrado antes de publicarse no es relevo vencido");
        assertTrue(NonComplianceResource.UNREGISTERED_RELIEF_WHERE.contains("assignment_publication"));
    }

    @Test
    void attentionLeavesOutIncumplimientosAlreadyManagedWithAnIncident() {
        assertTrue(NonComplianceResource.CONSOLE_STATUS.contains("then 'CONFIRMED' else 'PENDING'"), "el filtro usa el mismo estado que la bandeja");
        assertTrue(NonComplianceResource.LINKS.contains("order by i.updated_at desc"), "manda el incidente más reciente");
        assertTrue(NonComplianceResource.CONSOLE_STATUS.contains("lk.last_status"));
        assertTrue(NonComplianceResource.FILTER_COLUMNS.status().contains(NonComplianceResource.CONSOLE_STATUS));
        assertTrue(NonComplianceResource.LINKS.contains("bool_or(i.status<>'DRAFT')"), "solo el incidente ya gestionado cierra el caso");
        assertTrue(NonComplianceResource.HANDLED_EXCLUSION.contains("lk.handled"));
        assertTrue(NonComplianceResource.LINKS.contains("nonComplianceId") && NonComplianceResource.LINKS.contains("lk on lk.nc_id=x.id"));
        assertTrue(NonComplianceResource.LINKS.contains("like '%\"nonComplianceId\"%'"), "mismo predicado que el índice parcial V232");
    }

    @Test
    void reassignmentsAreReplacementProcessesWithoutConfirmedRelief() {
        String sql = ConsoleReassignmentResource.SELECT_FROM;
        assertTrue(sql.contains("a.actual_employee_id is distinct from a.employee_id"), "reemplazo designado");
        assertTrue(sql.contains("a.status<>'REMOVED'"), "retirar la asignación cancela el proceso");
        assertTrue(sql.contains("operator_relief_submission"), "el relevo del reemplazo lo cierra");
        assertTrue(sql.contains("sh.ends_at>:now"), "termina con el turno");
        assertTrue(sql.contains("Sorteo automático de puestos"), "el sorteo no es un proceso de reemplazo");
    }

    @Test
    void soloElRelevoDelAgenteEfectivoAcreditaLaCobertura() {
        String effective = NonComplianceResource.RELIEF_BY_EFFECTIVE_AGENT;
        assertTrue(effective.contains("r.employee_id=coalesce(a.actual_employee_id,a.employee_id)"), "el relevo de otro agente no cierra el caso");
        assertTrue(NonComplianceResource.NO_RELIEF_SUBMISSION.contains(effective), "Incumplimientos y Relevos vencidos");
        assertTrue(ConsoleReassignmentResource.SELECT_FROM.contains(effective), "Reasignaciones activas");
        assertTrue(com.cajamarca.sgi.comando.consignments.ConsignmentCardQueries.COVERAGE_FROM.contains(effective), "Coberturas pendientes y Alertas críticas");
    }

    @Test
    void theOperativeWindowIsAskedAsInstantsNotWholeDays() {
        var window = NonComplianceResource.range("2026-12-07T19:00:00-05:00", "2026-12-08T19:00:00-05:00", java.time.LocalDate.of(2026, 12, 8));
        assertEquals(java.time.Instant.parse("2026-12-08T00:00:00Z"), window.start());
        assertEquals(java.time.Instant.parse("2026-12-09T00:00:00Z"), window.end());
        var shared = com.cajamarca.sgi.comando.common.CountryDayRange.parse("2026-12-07T19:00:00-05:00", "2026-12-08T19:00:00-05:00", () -> java.time.ZoneId.of("America/Guayaquil"));
        assertEquals(window.start(), shared.start());
        assertEquals(window.end(), shared.end());
        assertThrows(jakarta.ws.rs.BadRequestException.class, () -> NonComplianceResource.range("2026-12-08T19:00:00-05:00", "2026-12-07T19:00:00-05:00", java.time.LocalDate.of(2026, 12, 8)));
    }

    @Test
    void wholeDaysStillWorkAsBefore() {
        var day = NonComplianceResource.range("2026-12-08", "2026-12-08", java.time.LocalDate.of(2026, 12, 8));
        assertEquals(java.time.Instant.parse("2026-12-08T05:00:00Z"), day.start());
        assertEquals(java.time.Instant.parse("2026-12-09T05:00:00Z"), day.end());
    }

    /** El estado del relevo en el filtro del servidor sigue la línea de tiempo del detalle (cuadro «Relevo en la Consola»). */
    @Test
    void elEstadoDelRelevoSigueLaLineaDeTiempo() {
        String sql = ConsoleStateFilter.NC_MANAGEMENT;
        int late = sql.indexOf("asignado fuera de hora"), closed = sql.indexOf("shift_closed");
        // Cobertura tardía: Tardío aunque el turno ya cerró, por eso se evalúa antes que el turno cerrado.
        assertTrue(late > 0 && late < closed);
        assertTrue(sql.contains("asignación tardía"));
        // Relevo enviado tarde: ya se ejecutó, «Efectuado (con obs)» como su ejecución y Consignas, no Tardío.
        assertTrue(sql.contains("registrado tarde' then 'Efectuado (con obs)'"));
        // Desde T+120 sin relevo («Puesto sin cobertura») ya es No efectuado, como en el detalle.
        assertTrue(sql.contains("no realizado|cerró sin relevo|sin cobertura' then 'No efectuado'"));
    }
}
