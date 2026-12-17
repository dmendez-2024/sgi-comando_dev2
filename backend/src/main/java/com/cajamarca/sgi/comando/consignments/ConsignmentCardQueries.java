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

    /**
     * Obligaciones de consignas de prioridad Crítica (respuesta de Gerencia del 16/12, consulta 5), calculadas desde la configuración
     * y la programación, no desde la sincronización del Operador. Mismas ventanas que el cumplimiento del Dashboard: consigna VIGENTE
     * de protocolo ACTIVO en un punto activo, alcance por Punto o por Puesto, turno obligatorio de un plan publicado; «todo el tiempo»
     * vence al terminar el turno y «calendario» al fin de su rango en los días configurados. Sin horario o días completos no hay
     * obligación (no se inventan valores). Parámetros: tenant, now y cFrom (inicio del período de la tarjeta, para no recorrer
     * todo el historial).
     */
    static final String DUE_CRITICAL_CONSIGNMENTS = """
          select c.id consignment_id, c.code, c.title, c.validity_from, c.validity_until, a.id assignment_id,
                 coalesce(a.actual_employee_id,a.employee_id) employee_id, sh.id shift_id, sh.post_id, sh.instance_country_id,
                 sh.starts_at shift_start, sh.ends_at shift_end,
                 case when c.application_type='CALENDAR' then (d.day::date+c.application_time_from) at time zone 'America/Guayaquil'
                      else sh.starts_at end window_start,
                 case when c.application_type='CALENDAR' then (d.day::date+c.application_time_to
                        + case when c.application_time_to<=c.application_time_from then interval '1 day' else interval '0 day' end)
                        at time zone 'America/Guayaquil'
                      else sh.ends_at end due_at
          from consignment c
          join consignment_protocol cpr on cpr.id=c.protocol_id and cpr.instance_country_id=c.instance_country_id
            and cpr.point_id=c.point_id and cpr.status='ACTIVO'
          join point cpt on cpt.id=c.point_id and cpt.instance_country_id=c.instance_country_id and cpt.status='ACTIVE'
          join post cpo on cpo.point_id=cpt.id and cpo.instance_country_id=cpt.instance_country_id
          join shift_occurrence sh on sh.post_id=cpo.id and sh.instance_country_id=cpo.instance_country_id and sh.required
            and sh.starts_at<:now and sh.ends_at>=:cFrom
          join operational_assignment a on a.shift_occurrence_id=sh.id and a.instance_country_id=sh.instance_country_id and a.status<>'REMOVED'
          join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id and ap.status in ('PUBLISHED','CLOSED')
          cross join lateral generate_series((sh.starts_at at time zone 'America/Guayaquil')::date,
            ((sh.ends_at-interval '1 microsecond') at time zone 'America/Guayaquil')::date, interval '1 day') d(day)
          where c.instance_country_id=:tenant and c.status='VIGENTE' and c.priority='CRITICAL'
            and (c.scope_type='POINT' or exists(select 1 from consignment_post_scope cps
              where cps.consignment_id=c.id and cps.instance_country_id=c.instance_country_id and cps.post_id=cpo.id))
            and (c.application_type='ALL_TIME' and d.day::date=(sh.starts_at at time zone 'America/Guayaquil')::date
              or c.application_type='CALENDAR' and c.application_time_from is not null and c.application_time_to is not null
                and jsonb_exists(c.application_days_json::jsonb, case extract(isodow from d.day::date)::int
                  when 1 then 'MON' when 2 then 'TUE' when 3 then 'WED' when 4 then 'THU'
                  when 5 then 'FRI' when 6 then 'SAT' else 'SUN' end))
        """;

    private static final String ENTITY_COLUMNS = """
        pt.company_id, coalesce(nullif(co.name,''),'—') company, coalesce(nullif(pt.client_name,''),'—') client,
        coalesce(nullif(pt.city,''),'—') city, coalesce(nullif(pt.name,''),'—') point""";

    /**
     * Alertas críticas que requieren intervención. Cada fila es un caso único (clave {@code id} por hecho):
     * <ul>
     *   <li>COBERTURA: turno obligatorio de un plan publicado que ya empezó, no termina y no tiene relevo confirmado
     *       (sin agente, o con agente/reemplazo cuyo relevo no se ha validado).</li>
     *   <li>CONSIGNA: consigna de criticidad Crítica registrada como no cumplida (la sanción no cierra el riesgo), o exigible y
     *       vencida sin ningún registro de cumplimiento en el turno ({@link #DUE_CRITICAL_CONSIGNMENTS}): una alerta por turno y
     *       solo si hubo relevo enviado (el turno sin relevo ya es COBERTURA / Relevo vencido), igual que la sanción automática.</li>
     *   <li>PATRULLAS: racha de dos o más ocurrencias consecutivas de la programación de una patrulla, omitidas o incompletas.
     *       Toda la racha es una sola alerta (fecha de la segunda fallida); una completada la termina y la siguiente racha es otra alerta.</li>
     *   <li>PANICO: alarma de pánico o coacción Nueva o Reconocida, sin resolver.</li>
     *   <li>NOVEDAD: novedad de severidad Crítica con el riesgo sin cerrar (mismo criterio que la tarjeta Críticas de Novedades).</li>
     * </ul>
     * Parámetros: tenant, companies, now y cFrom. El período y los filtros se aplican sobre las columnas {@code happened_at}, company, client,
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
        select 'CONSIGNA', 'csr-'||md5(s.consignment_id::text||':'||s.shift_id::text||':'||s.due_at::text), p.id, coalesce(nullif(p.name,''),'—'),
          coalesce(nullif(p.code,''),'—'), """ + ENTITY_COLUMNS + """
          , coalesce(nullif(btrim(e.full_name),''),'Sin agente asignado'), s.due_at,
          'Consigna crítica '||s.code||' · '||s.title||' vencida sin registro de cumplimiento.'
        -- Una alerta por turno (no por asignación), y solo si el agente estuvo en el puesto (envió su relevo), como la sanción
        -- automática: el turno sin relevo ya es Cobertura / Relevo vencido y no se cuenta otra vez como consigna.
        from (select distinct on (s.consignment_id, s.shift_id, s.due_at) s.*
          from (""" + DUE_CRITICAL_CONSIGNMENTS + """
          ) s
          join operator_relief_submission rs on rs.instance_country_id=s.instance_country_id and rs.assignment_id=s.assignment_id
          order by s.consignment_id, s.shift_id, s.due_at, s.assignment_id
        ) s
        join post p on p.id=s.post_id and p.instance_country_id=s.instance_country_id
        join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        left join employee_operational_snapshot e on e.instance_country_id=s.instance_country_id and e.employee_id=s.employee_id
        where s.window_start>=s.shift_start and s.due_at<=s.shift_end and s.window_start<s.due_at and s.due_at<=:now
          and (s.validity_from is null or s.validity_from<=s.due_at) and (s.validity_until is null or s.validity_until>=s.window_start)
          -- Sin ningún registro del turno (de cualquier asignación del turno, como el Dashboard): un NO_CUMPLIDA ya sale arriba ('cns-')
          -- y un registro tardío concilia la obligación (no se duplica).
          and not exists(select 1 from consignment_compliance cc
            join operational_assignment ca on ca.id=cc.assignment_id and ca.instance_country_id=cc.instance_country_id
            where cc.instance_country_id=s.instance_country_id and cc.consignment_id=s.consignment_id and ca.shift_occurrence_id=s.shift_id)
          and not exists(select 1 from consignment_evidence ce
            join task_execution te on te.target_id=ce.id and te.instance_country_id=ce.instance_country_id
              and te.target_type='CONSIGNMENT_EVIDENCE' and te.shift_occurrence_id=s.shift_id
            where ce.instance_country_id=s.instance_country_id and ce.consignment_id=s.consignment_id)
        union all
        select 'PATRULLAS', 'pat-'||q.id::text, p.id, coalesce(nullif(p.name,''),'—'), coalesce(nullif(p.code,''),'—'), """ + ENTITY_COLUMNS + """
          , coalesce(nullif(btrim(e.full_name),''),'—'), q.window_start,
          case when q.failed_count=2 then 'Dos patrullas consecutivas' else q.failed_count||' patrullas consecutivas' end
            ||' de «'||coalesce(pd.name,'sin nombre')||'» omitidas o incompletas.'
        -- Una racha de patrullas fallidas seguidas del mismo plan es UNA alerta: nace con la segunda fallida (su id y su hora no
        -- cambian si la racha crece) y la racha termina con la siguiente patrulla completada. 3 seguidas = 1 alerta, no 2.
        from (
          select r.patrol_plan_id, count(*) failed_count,
                 (array_agg(r.id order by r.window_start, r.id))[2] id,
                 (array_agg(r.window_start order by r.window_start, r.id))[2] window_start
          from (
            select o.id, o.patrol_plan_id, o.window_start, o.failed,
                   count(*) filter (where not o.failed) over (partition by o.patrol_plan_id order by o.window_start, o.id
                     rows between unbounded preceding and current row) streak
            from (
              select oc.id, oc.patrol_plan_id, oc.window_start, oc.instance_country_id,
                     coalesce(oc.status='NO_EJECUTADA' or exists(select 1 from patrol_execution pe where pe.occurrence_id=oc.id and pe.result in ('INCOMPLETA','NO_EJECUTADA')),false) failed
              from patrol_occurrence oc
              where oc.instance_country_id=:tenant and oc.window_end<=:now and oc.window_start is not null
            ) o
          ) r
          where r.failed
          group by r.patrol_plan_id, r.streak
          having count(*)>=2
        ) q
        join patrol_plan pl on pl.id=q.patrol_plan_id
        left join patrol_definition pd on pd.id=pl.patrol_definition_id and pd.instance_country_id=pl.instance_country_id
        join post p on p.id=pl.post_id and p.instance_country_id=pl.instance_country_id
        join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
        left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
        -- Un solo responsable por alerta: con varios turnos o asignaciones a esa hora en el puesto, la alerta no se repite.
        left join lateral (
          select e.full_name
          from shift_occurrence sh
          join operational_assignment a on a.instance_country_id=sh.instance_country_id and a.shift_occurrence_id=sh.id and a.status<>'REMOVED'
          join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
          where sh.instance_country_id=pl.instance_country_id and sh.post_id=pl.post_id and sh.starts_at<=q.window_start and sh.ends_at>q.window_start
          order by sh.starts_at desc, a.id
          limit 1
        ) e on true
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
