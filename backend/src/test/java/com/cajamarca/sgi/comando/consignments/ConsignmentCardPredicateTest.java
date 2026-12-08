package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.common.CountryZone;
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
        var p=ConsignmentExecutionResource.predicate(filters("RELIEF_RUNNING"),CountryZone.DEFAULT_ZONE);
        assertEquals("RELIEF",p.parameters().get("type"));
        assertEquals("IN_PROGRESS",p.parameters().get("status"));
    }

    @Test void patrullasEnCurso() {
        var p=ConsignmentExecutionResource.predicate(filters("PATROL_RUNNING"),CountryZone.DEFAULT_ZONE);
        assertEquals("PATROL",p.parameters().get("type"));
        assertEquals("IN_PROGRESS",p.parameters().get("status"));
    }

    @Test void adhocActivasSonPendientesOEnCurso() {
        var p=ConsignmentExecutionResource.predicate(filters("ADHOC_ACTIVE"),CountryZone.DEFAULT_ZONE);
        assertEquals("ADHOC",p.parameters().get("type"));
        assertFalse(p.parameters().containsKey("status"),"el estado va como lista, no como valor único");
        assertTrue(p.sql().contains("status in ('IN_PROGRESS','PENDING')"));
    }

    @Test void laTarjetaSustituyeTipoYEstadoDeLaBusqueda() {
        var f=filters("PATROL_RUNNING");f.type="RELIEF";f.status="COMPLETED";
        var p=ConsignmentExecutionResource.predicate(f,CountryZone.DEFAULT_ZONE);
        assertEquals("PATROL",p.parameters().get("type"));
        assertEquals("IN_PROGRESS",p.parameters().get("status"));
    }

    @Test void conservaLosDemasFiltros() {
        var f=filters("RELIEF_RUNNING");f.company="Galvarino";
        assertEquals("Galvarino",ConsignmentExecutionResource.predicate(f,CountryZone.DEFAULT_ZONE).parameters().get("company"));
    }

    @Test void sinTarjetaNoCambiaNada() {
        var f=filters(null);f.type="RELIEF";f.status="OVERDUE";
        var p=ConsignmentExecutionResource.predicate(f,CountryZone.DEFAULT_ZONE);
        assertEquals("RELIEF",p.parameters().get("type"));
        assertEquals("OVERDUE",p.parameters().get("status"));
    }

    @Test void unaTarjetaDesconocidaSeRechaza() {
        assertThrows(BadRequestException.class,()->ConsignmentExecutionResource.predicate(filters("OTRA"),CountryZone.DEFAULT_ZONE));
    }

    @Test void losDiasDelFiltroSonDelPaisDeLaInstancia() {
        var f=filters("RELIEF_RUNNING");f.dateFrom="2026-12-01";f.dateTo="2026-12-01";
        var ecuador=ConsignmentExecutionResource.predicate(f,CountryZone.DEFAULT_ZONE).parameters();
        assertEquals(java.time.Instant.parse("2026-12-01T05:00:00Z"),ecuador.get("from"));
        assertEquals(java.time.Instant.parse("2026-12-02T05:00:00Z"),ecuador.get("to"));
        var brasil=ConsignmentExecutionResource.predicate(f,java.time.ZoneId.of("America/Sao_Paulo")).parameters();
        assertEquals(java.time.Instant.parse("2026-12-01T03:00:00Z"),brasil.get("from"));
        assertEquals(java.time.Instant.parse("2026-12-02T03:00:00Z"),brasil.get("to"));
    }
}
