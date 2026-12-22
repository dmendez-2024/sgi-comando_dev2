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
        assertTrue(p.sql().contains("type='RELIEF' and status='IN_PROGRESS'"));
    }

    @Test void patrullasEnCurso() {
        var p=ConsignmentExecutionResource.predicate(filters("PATROL_RUNNING"),CountryZone.DEFAULT_ZONE);
        assertTrue(p.sql().contains("type='PATROL' and status='IN_PROGRESS'"));
    }

    @Test void adhocActivasSonPendientesOEnCurso() {
        var p=ConsignmentExecutionResource.predicate(filters("ADHOC_ACTIVE"),CountryZone.DEFAULT_ZONE);
        assertTrue(p.sql().contains("type='ADHOC' and status in ('IN_PROGRESS','PENDING')"));
    }

    /** El resumen cuenta la tarjeta dentro del tipo y estado buscados: el detalle aplica los dos, así no muestra más casos que el total. */
    @Test void laTarjetaSeSumaAlTipoYEstadoDeLaBusqueda() {
        var f=filters("PATROL_RUNNING");f.type="RELIEF";f.status="COMPLETED";
        var p=ConsignmentExecutionResource.predicate(f,CountryZone.DEFAULT_ZONE);
        assertEquals("RELIEF",p.parameters().get("type"));
        assertEquals("COMPLETED",p.parameters().get("status"));
        assertTrue(p.sql().contains("type='PATROL' and status='IN_PROGRESS'"));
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

    /** Vista operativa: desde el turno anterior de la Consola y sin las fechas; el fin no corta el relevo ya abierto del turno siguiente. */
    @Test void laVistaOperativaUsaLaVentanaDeLaConsola() {
        var f=new ConsignmentExecutionResource.Filters();f.operative=true;f.card="RELIEF_RUNNING";
        var start=java.time.Instant.parse("2026-12-22T00:00:00Z");
        var p=ConsignmentExecutionResource.predicate(f,new com.cajamarca.sgi.comando.operation.ConsoleWindowResource.Window(
            "America/Guayaquil","2026-12-22",start.plusSeconds(12*3600L),start,start.plusSeconds(24*3600L)));
        assertEquals(start,p.parameters().get("from"));
        assertFalse(p.parameters().containsKey("to"));
        assertTrue(p.sql().startsWith(" and (started_at>=:from or (type='RELIEF' and id in ("),p.sql());
        assertTrue(p.sql().endsWith(" and type='RELIEF' and status='IN_PROGRESS'"),p.sql());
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
