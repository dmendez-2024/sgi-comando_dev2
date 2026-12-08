package com.cajamarca.sgi.comando.consignments;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Las cinco reglas de Alertas críticas y su equivalencia con los tipos de ejecución (sin base de datos). */
class ConsignmentCardQueriesTest {
    @Test void hayCincoReglasConEtiqueta() {
        assertEquals(5,ConsignmentCardQueries.CRITICAL_KINDS.length);
        for(String[] kind:ConsignmentCardQueries.CRITICAL_KINDS) {
            assertTrue(ConsignmentCardQueries.CRITICAL_SQL.contains("'"+kind[0]+"'"),kind[0]+" falta en la consulta");
            assertFalse(kind[1].isBlank());
        }
    }

    @Test void cadaReglaTieneUnIdentificadorPorHecho() {
        for(String prefix:new String[]{"'cov-'","'cns-'","'pat-'","'pan-'","'nov-'"})
            assertTrue(ConsignmentCardQueries.CRITICAL_SQL.contains(prefix),prefix);
    }

    @Test void elTipoDeEjecucionSoloAplicaALasReglasQueLoTienen() {
        assertEquals("RELIEF",ConsignmentCardQueries.typeOf("COBERTURA"));
        assertEquals("ADHOC",ConsignmentCardQueries.typeOf("CONSIGNA"));
        assertEquals("PATROL",ConsignmentCardQueries.typeOf("PATRULLAS"));
        assertNull(ConsignmentCardQueries.typeOf("PANICO"));
        assertNull(ConsignmentCardQueries.typeOf("NOVEDAD"));
    }

    @Test void laConsultaDeAlertasPideSoloLosParametrosQueElResourceEnvia() {
        var sql=ConsignmentCardQueries.CRITICAL_SQL;
        assertTrue(sql.contains(":tenant")&&sql.contains(":now"));
        assertFalse(sql.contains(":companies"),"el alcance se aplica fuera, sobre company_id");
    }
}
