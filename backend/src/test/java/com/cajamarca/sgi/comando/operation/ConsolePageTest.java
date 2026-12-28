package com.cajamarca.sgi.comando.operation;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConsolePageTest {
    private static final ConsolePage.Filters.Columns COLS = new ConsolePage.Filters.Columns(
        "company_name", "client_name", "city", "point_name", "post_name", "resp", "st", "hay");

    @Test
    void emptyOrAllDoesNotFilter() {
        Map<String, Object> params = ConsolePage.params();
        assertEquals("", ConsolePage.Filters.of(" ", "ALL", null, "", null, null, null, "ALL").where(COLS, params));
        assertTrue(params.isEmpty());
    }

    @Test
    void filtersCompareWhatTheScreenShowsAndBindValues() {
        Map<String, Object> params = ConsolePage.params();
        String where = ConsolePage.Filters.of(" Abandono ", "Galvarino", "—", null, null, null, "Agente sin ficha", "OVERDUE").where(COLS, params);
        assertTrue(where.contains("coalesce(nullif(trim(company_name),''),'—')=:fCompany"), "espacios sobrantes en la base no impiden coincidir: " + where);
        assertTrue(where.contains("coalesce(nullif(trim(client_name),''),'—')=:fClient"), "vacío se muestra como —");
        assertTrue(where.contains("trim(resp)=:fResponsible"));
        assertTrue(where.contains("st=:fStatus"));
        assertTrue(where.contains("strpos(lower(hay), lower(:fQuery))>0"));
        assertEquals(Map.of("fCompany", "Galvarino", "fClient", "—", "fResponsible", "Agente sin ficha", "fStatus", "OVERDUE", "fQuery", "Abandono"), params);
        assertFalse(where.contains("Galvarino"), "los valores van como parámetros, no en el SQL");
    }

    @Test
    void severalStatusesUseIn() {
        Map<String, Object> params = ConsolePage.params();
        String where = ConsolePage.Filters.of(null, null, null, null, null, null, null, "NEW, ACKNOWLEDGED").where(COLS, params);
        assertTrue(where.contains("st in (:fStatus)"), where);
        assertEquals(java.util.List.of("NEW", "ACKNOWLEDGED"), params.get("fStatus"));
    }

    @Test
    void noveltyUnionSkipsReportsThatAlreadyHaveAnIncident() {
        String union = ConsoleNoveltyResource.union(java.util.Set.of(), false);
        assertTrue(union.contains("x.operational_report_id=r.id"));
        assertFalse(union.contains("limit"), "sin el tope de 200 del listado de reportes");
    }

    @Test
    void noveltyUnionOnlyComputesColumnsTheFiltersNeed() {
        assertFalse(ConsoleNoveltyResource.union(java.util.Set.of(), false).contains("string_agg"), "sin filtros no se calculan responsables");
        assertTrue(ConsoleNoveltyResource.union(java.util.Set.of("responsible"), false).contains("string_agg"));
        assertTrue(ConsoleNoveltyResource.union(java.util.Set.of(), true).contains("i.created_at>=:from"), "la fecha se aplica en cada rama");
        Map<String, Object> params = ConsolePage.params();
        ConsolePage.Filters.of("abc", null, "ACME", null, null, null, null, null).where(COLS, params);
        assertTrue(ConsoleNoveltyResource.neededColumns(params).containsAll(java.util.Set.of("text", "client", "responsible")));
    }

    @Test
    void windowIsBounded() {
        assertDoesNotThrow(() -> ConsolePage.checkWindow(0, 0));
        assertDoesNotThrow(() -> ConsolePage.checkWindow(40, ConsolePage.MAX_LIMIT));
        assertThrows(BadRequestException.class, () -> ConsolePage.checkWindow(-1, 20));
        assertThrows(BadRequestException.class, () -> ConsolePage.checkWindow(0, ConsolePage.MAX_LIMIT + 1));
    }

    @Test
    void nonComplianceUnionHasNoListLimit() {
        assertFalse(NonComplianceResource.UNION.contains("limit"), "la página no hereda el tope de 1000");
        assertTrue(NonComplianceResource.UNION.contains("PATRULLA_INCOMPLETA"));
    }

    @Test
    void noveltyUnionExposesSeverityAndLinkOnlyWhenFiltered() {
        assertFalse(ConsoleNoveltyResource.union(java.util.Set.of(), false).contains("then 'Y'"), "sin filtro no se calcula la columna del vínculo");
        String linked = ConsoleNoveltyResource.union(java.util.Set.of("linked", "severity"), false);
        assertTrue(linked.contains("nonComplianceId") && linked.contains("visintReviewId"), "el incidente enlazado a un incumplimiento o a VISINT");
        assertTrue(linked.contains("upper(coalesce(j->>'severity'"));
        assertTrue(ConsoleNoveltyResource.neededColumns(Map.of("fSeverity", "CRITICAL")).contains("severity"));
        assertTrue(ConsoleNoveltyResource.neededColumns(Map.of("fUnlinked", "N")).contains("linked"));
    }

    @Test
    void criticasDeLaConsolaUsanElRiesgoAbiertoDeNovedades() {
        assertFalse(ConsoleNoveltyResource.union(java.util.Set.of(), false).contains("'OPEN'"), "sin filtro no se calcula el riesgo");
        assertTrue(ConsoleNoveltyResource.neededColumns(Map.of("fRisk", "OPEN")).contains("risk"));
        String risk = ConsoleNoveltyResource.union(java.util.Set.of("risk"), false);
        assertTrue(risk.contains(com.cajamarca.sgi.comando.operator.OperationalReportResource.criticalOpen(
            com.cajamarca.sgi.comando.operator.OperationalReportResource.STATUS, "r.severity", "r.routing_status")),
            "el reporte usa el mismo criterio que Novedades · Críticas");
        assertTrue(risk.contains("i.status='DRAFT' then 'OPEN'"), "el incidente de Consola sigue abierto mientras es borrador");
    }

    @Test
    void anIssuedIncidentLinkedToAnotherCaseIsNotASecondRow() {
        String union = ConsoleNoveltyResource.union(java.util.Set.of(), false);
        assertTrue(union.contains(ConsoleNoveltyResource.HIDE_LINKED_INCIDENT), "el incidente vinculado no se lista aparte");
        assertTrue(ConsoleNoveltyResource.HIDE_LINKED_INCIDENT.contains("i.status<>'DRAFT'"), "el borrador sí se lista");
        assertTrue(ConsoleNoveltyResource.HIDE_LINKED_INCIDENT.contains("visintReviewId") && ConsoleNoveltyResource.HIDE_LINKED_INCIDENT.contains("nonComplianceId"));
    }

    @Test
    void searchingTheIncidentCodeFindsTheOriginalCase() {
        assertTrue(NonComplianceResource.FILTER_COLUMNS.haystack().contains("lk.codes"), "los incumplimientos buscan por el código del incidente");
        assertTrue(NonComplianceResource.LINKS.contains("incident_notification"));
    }

    @Test
    void closedItemsGoLastLikeTheScreen() {
        // La pantalla junta las fuentes y pone al final Aprobada, Descartada, Resuelta y Finalizado; cada fuente debe ordenar igual.
        String union = ConsoleNoveltyResource.union(java.util.Set.of(), false);
        assertTrue(union.contains("'APPROVED'") && union.contains("'DISCARDED'"));
        assertEquals("case when status in ('APPROVED','DISCARDED') or (source='INCIDENT' and status='CONFIRMED') then 1 else 0 end",
            ConsoleNoveltyResource.CLOSED_LAST);
        // Incumplimiento con su incidente emitido (la pantalla lo muestra Confirmada) y ejecución Efectuado: también al final.
        // El relevo tardío con fotos observadas por VISINT ordena por el estado del caso unido.
        assertEquals("case when " + NonComplianceResource.CASE_STATUS + " in ('DISCARDED','CONFIRMED') then 1 else 0 end", NonComplianceResource.CLOSED_LAST);
        assertTrue(NonComplianceResource.CASE_STATUS.startsWith("case when vc.case_status is null then " + NonComplianceResource.CONSOLE_STATUS));
        assertTrue(NonComplianceResource.CONSOLE_STATUS.contains("coalesce(lk.last_status,'DRAFT')<>'DRAFT'"), "mismo criterio que su estado");
        assertEquals("case when x.management='Efectuado' then 1 else 0 end", ConsoleExecutionResource.CLOSED_LAST);
        assertEquals("case when a.status='RESOLVED' then 1 else 0 end", com.cajamarca.sgi.comando.operator.OperatorPanicResource.CLOSED_LAST);
        assertEquals("case when console_status in ('DISCARDED','CONFIRMED') then 1 else 0 end", com.cajamarca.sgi.comando.visint.VisintExceptionResource.CLOSED_LAST);
        assertEquals("case when s.status in ('FIRM','REJECTED','ANNULLED') then 1 else 0 end", com.cajamarca.sgi.comando.sanction.SanctionReviewResource.CLOSED_LAST);
    }
}
