package com.cajamarca.sgi.comando.consignments;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** El detalle de cada tarjeta de Consignas filtra por el mismo criterio que su total (sin base de datos). */
class ConsignmentCardPredicateTest {
    private static ConsignmentExecutionResource.Filters filters(String card) {
        var f=new ConsignmentExecutionResource.Filters();
        f.dateFrom="2026-12-01";f.dateTo="2026-12-07";f.card=card;
        return f;
    }

    @Test void relevosEnCursoSonRelevosIniciadosSinVencer() {
        var p=ConsignmentExecutionResource.predicate(filters("RELIEF_RUNNING"));
        assertEquals("RELIEF",p.parameters().get("type"));
        assertEquals("IN_PROGRESS",p.parameters().get("status"));
    }

    @Test void patrullasEnCurso() {
        var p=ConsignmentExecutionResource.predicate(filters("PATROL_RUNNING"));
        assertEquals("PATROL",p.parameters().get("type"));
        assertEquals("IN_PROGRESS",p.parameters().get("status"));
    }

    @Test void adhocActivasSonPendientesOEnCurso() {
        var p=ConsignmentExecutionResource.predicate(filters("ADHOC_ACTIVE"));
        assertEquals("ADHOC",p.parameters().get("type"));
        assertFalse(p.parameters().containsKey("status"),"el estado va como lista, no como valor único");
        assertTrue(p.sql().contains("status in ('IN_PROGRESS','PENDING')"));
    }

    @Test void laTarjetaSustituyeTipoYEstadoDeLaBusqueda() {
        var f=filters("PATROL_RUNNING");f.type="RELIEF";f.status="COMPLETED";
        var p=ConsignmentExecutionResource.predicate(f);
        assertEquals("PATROL",p.parameters().get("type"));
        assertEquals("IN_PROGRESS",p.parameters().get("status"));
    }

    @Test void conservaLosDemasFiltros() {
        var f=filters("RELIEF_RUNNING");f.company="Galvarino";
        assertEquals("Galvarino",ConsignmentExecutionResource.predicate(f).parameters().get("company"));
    }

    @Test void sinTarjetaNoCambiaNada() {
        var f=filters(null);f.type="RELIEF";f.status="OVERDUE";
        var p=ConsignmentExecutionResource.predicate(f);
        assertEquals("RELIEF",p.parameters().get("type"));
        assertEquals("OVERDUE",p.parameters().get("status"));
    }

    @Test void unaTarjetaDesconocidaSeRechaza() {
        assertThrows(BadRequestException.class,()->ConsignmentExecutionResource.predicate(filters("OTRA")));
    }
}
