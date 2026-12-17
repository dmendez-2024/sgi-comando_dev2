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

    @Test void coberturasPendientesYAlertasCriticasCompartenLaMismaConsulta() {
        var from=ConsignmentCardQueries.COVERAGE_FROM;
        assertTrue(from.contains(":tenant")&&from.contains(":now"));
        assertTrue(from.contains("operator_relief_submission"),"la cobertura se verifica con el relevo registrado");
        assertTrue(ConsignmentCardQueries.CRITICAL_SQL.contains(from.trim()),"Alertas críticas · cobertura usa la misma consulta");
    }

    @Test void laConsignaCriticaVencidaSinRegistroAlertaDesdeLaProgramacion() {
        var due=ConsignmentCardQueries.DUE_CRITICAL_CONSIGNMENTS;
        assertTrue(due.contains("c.priority='CRITICAL'"),"solo las de prioridad Crítica");
        assertTrue(due.contains("from consignment c")&&due.contains("shift_occurrence"),"la obligación sale de la configuración y la programación");
        assertFalse(due.contains("SHIFT_SYNC_COMPLETION"),"no depende de la sincronización del Operador");
        assertTrue(due.contains("application_time_from is not null and c.application_time_to is not null"),"sin horario completo no hay obligación");
        var sql=ConsignmentCardQueries.CRITICAL_SQL;
        assertTrue(sql.contains("'csr-'"),"un identificador por obligación vencida");
        assertTrue(sql.contains("s.due_at<=:now"),"solo cuando el plazo ya venció");
        assertTrue(sql.contains("not exists(select 1 from consignment_compliance cc"),"un registro (no cumplido o tardío) no se duplica");
        assertTrue(sql.contains("distinct on (s.consignment_id, s.shift_id, s.due_at)"),"una alerta por turno, no por asignación");
        assertTrue(sql.contains("join operator_relief_submission rs"),"sin relevo el turno ya es Cobertura: no se cuenta dos veces");
        assertTrue(sql.contains("ca.shift_occurrence_id=s.shift_id"),"un registro de cualquier asignación del turno concilia");
    }

    @Test void relevosVencidosSeparaAgenteProgramadoYReemplazo() {
        assertEquals(java.util.List.of("scheduled","replacement","arrived_at","state","coverage"),ConsignmentExecutionResource.RELIEF_OVERDUE_EXTRAS);
    }

    @Test void laSancionNoCierraElRiesgoDeLaConsignaCritica() {
        var sql=ConsignmentCardQueries.CRITICAL_SQL;
        assertTrue(sql.contains("cc.result='NO_CUMPLIDA'"));
        assertFalse(sql.contains("sn.id is null or sn.status='PENDING_APPROVAL'"),"aprobar, rechazar o anular la sanción no cierra la alerta");
    }
    @Test void unaRachaDePatrullasFallidasEsUnaSolaAlerta() {
        var sql=ConsignmentCardQueries.CRITICAL_SQL;
        assertFalse(sql.contains("prev_failed"),"ya no sale una alerta por cada par");
        assertTrue(sql.contains("count(*) filter (where not o.failed) over (partition by o.patrol_plan_id"),"la patrulla completada termina la racha");
        assertTrue(sql.contains("group by r.patrol_plan_id, r.streak") && sql.contains("having count(*)>=2"),"una alerta por racha de dos o más");
        assertTrue(sql.contains("(array_agg(r.id order by r.window_start, r.id))[2] id"),"el id es el de la segunda fallida: no cambia si la racha crece");
        assertTrue(sql.contains("left join lateral (") && sql.contains(") e on true"),"un solo responsable: varios turnos a esa hora no repiten la alerta");
    }
}
