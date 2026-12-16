package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.operator.OperationalReportResource;

/**
 * Consultas del detalle de las tarjetas de Consignas que no salen del índice de ejecuciones:
 * Alertas críticas (cinco fuentes) y las columnas del detalle de Relevos vencidos.
 * El total de cada tarjeta y su detalle usan la misma consulta.
 */
public final class ConsignmentCardQueries {
    private ConsignmentCardQueries() {}

    /** Orígenes de una alerta crítica y su etiqueta en la pantalla. */
    static final String[][] CRITICAL_KINDS = {
        {"COBERTURA", "Sin cobertura confirmada"}, {"CONSIGNA", "Consigna crítica vencida"},
        {"PATRULLAS", "Patrullas consecutivas"}, {"PANICO", "Pánico"}, {"NOVEDAD", "Novedad crítica"}};

    /** Tipo de ejecución al que equivale cada origen cuando la búsqueda filtra por tipo (null = solo con tipo "Todos"). */
    static String typeOf(String kind) {
        return switch (kind) { case "COBERTURA" -> "RELIEF"; case "CONSIGNA" -> "ADHOC"; case "PATRULLAS" -> "PATROL"; default -> null; };
    }

    /**
     * Puestos y turnos que requieren cobertura y cuya cobertura efectiva sigue sin verificarse (alias sh, p, pt, co, ap, a, e; parámetros
     * :tenant y :now): turno obligatorio de un plan publicado que ya empezó y no termina, sin agente asignado o con agente (o reemplazo
     * designado) cuyo relevo todavía no se registró. Un reemplazo designado sigue pendiente hasta confirmar SU relevo; si se cancela el
     * proceso de reemplazo y el turno continúa sin relevo, sigue aquí. La comparten Consola · Coberturas pendientes y Alertas críticas.
     */
    public static final String COVERAGE_FROM = """
        from shift_occurrence sh
        join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
        join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        join assignment_plan ap on ap.instance_country_id=sh.instance_country_id and ap.company_id=pt.company_id
          and ap.week_start=(date_trunc('week',sh.starts_at at time zone 'America/Guayaquil'))::date and ap.status in ('PUBLISHED','CLOSED')
        left join operational_assignment a on a.instance_country_id=sh.instance_country_id and a.shift_occurrence_id=sh.id
          and a.assignment_plan_id=ap.id and a.status<>'REMOVED'
        left join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
        where sh.instance_country_id=:tenant and sh.required and sh.starts_at<=:now and sh.ends_at>:now
          and (a.id is null or not exists(""" + com.cajamarca.sgi.comando.operation.NonComplianceResource.RELIEF_BY_EFFECTIVE_AGENT + "))\n";

    private static final String ENTITY_COLUMNS = """
        pt.company_id, coalesce(nullif(co.name,''),'—') company, coalesce(nullif(pt.client_name,''),'—') client,
        coalesce(nullif(pt.city,''),'—') city, coalesce(nullif(pt.name,''),'—') point""";

    /**
     * Alertas críticas que requieren intervención. Cada fila es un caso único (clave {@code id} por hecho):
     * <ul>
     *   <li>COBERTURA: turno obligatorio de un plan publicado que ya empezó, no termina y no tiene relevo confirmado
     *       (sin agente, o con agente/reemplazo cuyo relevo no se ha validado).</li>
     *   <li>CONSIGNA: consigna de criticidad Crítica no cumplida y sin sanción resuelta (sin sanción o pendiente de aprobación).</li>
     *   <li>PATRULLAS: dos ocurrencias consecutivas de la programación de una patrulla, omitidas o incompletas;
     *       una completada entre ambas interrumpe la consecutividad.</li>
     *   <li>PANICO: alarma de pánico o coacción Nueva o Reconocida, sin resolver.</li>
     *   <li>NOVEDAD: novedad de severidad Crítica con el riesgo sin cerrar (mismo criterio que la tarjeta Críticas de Novedades).</li>
     * </ul>
     * Parámetros: tenant, companies, now. El período y los filtros se aplican sobre las columnas {@code happened_at}, company, client,
     * city, point, post y responsible.
     */
    static final String CRITICAL_SQL = """
        (
        select 'COBERTURA' kind, 'cov-'||sh.id::text id, p.id post_id, coalesce(nullif(p.name,''),'—') post, coalesce(nullif(p.code,''),'—') post_code, """ + ENTITY_COLUMNS + """
          , coalesce(nullif(btrim(e.full_name),''),'Sin agente asignado') responsible, sh.starts_at happened_at,
          case when a.id is null then 'El puesto debía estar cubierto y el turno no tiene agente asignado.'
               when a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id
                 then 'Reemplazo designado: la cobertura sigue pendiente hasta validar su relevo.'
               else 'El turno empezó y el relevo no está confirmado.' end detail
""" + COVERAGE_FROM + """
        union all
        select 'CONSIGNA', 'cns-'||cc.id::text, p.id, coalesce(nullif(p.name,''),'—'), coalesce(nullif(p.code,''),'—'), """ + ENTITY_COLUMNS + """
          , coalesce(nullif(btrim(e.full_name),''),nullif(btrim(cc.username),''),'Operador'), coalesce(cc.occurred_at,cc.created_at),
          'Consigna crítica '||c.code||' · '||c.title||' no cumplida.'||case when sn.status='PENDING_APPROVAL' then ' Sanción pendiente de aprobación.' else '' end
        from consignment_compliance cc
        join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id and c.priority='CRITICAL'
        join operational_assignment a on a.id=cc.assignment_id and a.instance_country_id=cc.instance_country_id
        join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
        join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
        join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        left join employee_operational_snapshot e on e.instance_country_id=cc.instance_country_id and e.employee_id=cc.employee_id
        left join sanction sn on sn.instance_country_id=cc.instance_country_id and sn.origin_type='SYSTEM' and sn.origin_id=cc.id
        -- La sanción es un proceso aparte: aprobarla, rechazarla o anularla no cierra el riesgo de la consigna no cumplida.
        where cc.instance_country_id=:tenant and cc.result='NO_CUMPLIDA'
        union all
        select 'PATRULLAS', 'pat-'||q.id::text, p.id, coalesce(nullif(p.name,''),'—'), coalesce(nullif(p.code,''),'—'), """ + ENTITY_COLUMNS + """
          , coalesce(nullif(btrim(e.full_name),''),'—'), q.window_start,
          'Dos patrullas consecutivas de «'||coalesce(pd.name,'sin nombre')||'» omitidas o incompletas.'
        from (
          select o.id, o.patrol_plan_id, o.window_start, o.failed,
                 lag(o.failed) over (partition by o.patrol_plan_id order by o.window_start) prev_failed
          from (
            select oc.id, oc.patrol_plan_id, oc.window_start, oc.instance_country_id,
                   (oc.status='NO_EJECUTADA' or exists(select 1 from patrol_execution pe where pe.occurrence_id=oc.id and pe.result in ('INCOMPLETA','NO_EJECUTADA'))) failed
            from patrol_occurrence oc
            where oc.instance_country_id=:tenant and oc.window_end<=:now and oc.window_start is not null
          ) o
        ) q
        join patrol_plan pl on pl.id=q.patrol_plan_id
        left join patrol_definition pd on pd.id=pl.patrol_definition_id and pd.instance_country_id=pl.instance_country_id
        join post p on p.id=pl.post_id and p.instance_country_id=pl.instance_country_id
        join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        left join shift_occurrence sh on sh.instance_country_id=pl.instance_country_id and sh.post_id=pl.post_id and sh.starts_at<=q.window_start and sh.ends_at>q.window_start
        left join operational_assignment a on a.instance_country_id=sh.instance_country_id and a.shift_occurrence_id=sh.id and a.status<>'REMOVED'
        left join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
        where q.failed and q.prev_failed
        union all
        select 'PANICO', 'pan-'||pa.id::text, p.id, coalesce(nullif(p.name,''),'—'), coalesce(nullif(p.code,''),'—'), """ + ENTITY_COLUMNS + """
          , coalesce(nullif(btrim(e.full_name),''),nullif(btrim(pa.username),''),'Operador'), pa.triggered_at,
          case when pa.source_type='DURESS' then 'Alarma de coacción sin resolver' else 'Botón de pánico sin resolver' end||' ('||
            case pa.status when 'NEW' then 'nueva' else 'reconocida' end||').'
        from operator_panic_alarm pa
        join post p on p.id=pa.post_id and p.instance_country_id=pa.instance_country_id
        join point pt on pt.id=pa.point_id and pt.instance_country_id=pa.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        left join employee_operational_snapshot e on e.instance_country_id=pa.instance_country_id and e.employee_id=pa.employee_id
        where pa.instance_country_id=:tenant and pa.status in ('NEW','ACKNOWLEDGED') and pa.resolved_at is null
        union all
        select 'NOVEDAD', 'nov-'||r.id::text, p.id, coalesce(nullif(p.name,''),'—'), coalesce(nullif(p.code,''),'—'), """ + ENTITY_COLUMNS + """
          , coalesce(nullif(btrim(coalesce(e.full_name,r.reporter_name,r.username)),''),'Operador'), r.occurred_at,
          'Novedad crítica «'||r.title||'» con el riesgo sin cerrar.'
        from operator_operational_report r
        join point pt on pt.id=r.point_id and pt.instance_country_id=r.instance_country_id
        left join post p on p.id=r.post_id and p.instance_country_id=r.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        left join employee_operational_snapshot e on e.instance_country_id=r.instance_country_id and e.employee_id=r.employee_id
        where r.instance_country_id=:tenant and """ + OperationalReportResource.criticalOpen(OperationalReportResource.STATUS, "r.severity", "r.routing_status") + """

        ) critical_alerts
        """;
}
