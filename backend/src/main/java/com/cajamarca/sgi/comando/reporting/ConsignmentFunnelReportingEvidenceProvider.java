package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * D06/M06 funnel de consignas (Anexo A §9.2, respuestas confirmadas): Proyectadas → Ejecutadas → Evaluadas/Rechazadas
 * VISINT, con el mismo universo de obligaciones exigibles ("slots") que ya usa ReportingConsignmentSource para la
 * tarjeta D06. Evaluadas/Rechazadas COMANDO quedan en 0 solo cuando Rechazadas VISINT=0 (el universo de revisión de
 * COMANDO está vacío por definición: "Evaluadas COMANDO = instancias rechazadas por VISINT con revisión de COMANDO
 * concluida"); cuando sí hay rechazos VISINT, COMANDO sigue ND porque el sistema no tiene todavía un mecanismo de
 * revisión de COMANDO (confirmación abierta §13.9 del encargo). Sanciones SGI las sigue llenando fillSanctions.
 */
@ApplicationScoped
public class ConsignmentFunnelReportingEvidenceProvider implements ReportingEvidenceProvider {
    @Inject EntityManager em;
    @Inject TenantContext tenant;

    @Override
    @SuppressWarnings("unchecked")
    public void contribute(ObjectNode snapshot, ReportingPeriod period, Instant cutoff) {
        for (JsonNode companyNode : snapshot.path("companies")) {
            ObjectNode company = (ObjectNode) companyNode;
            if (!"CERRADO".equals(company.path("operationStatus").asText())) continue;
            UUID companyId = UUID.fromString(company.path("id").asText());
            List<Object[]> rows = em.createNativeQuery("""
                with candidate as (
                  select c.id as consignment_id,s.id as shift_id,s.instance_country_id,s.starts_at,s.ends_at,
                    case when c.application_type='CALENDAR' then (d.day::date+c.application_time_from) at time zone 'America/Guayaquil'
                         else s.starts_at end as window_start,
                    case when c.application_type='CALENDAR' then (d.day::date+c.application_time_to
                      +case when c.application_time_to<=c.application_time_from then interval '1 day' else interval '0 day' end) at time zone 'America/Guayaquil'
                         else s.ends_at end as due_at,c.validity_from,c.validity_until
                  from shift_occurrence s
                  join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
                  join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
                  join consignment c on c.point_id=p.id and c.instance_country_id=p.instance_country_id and c.status='VIGENTE'
                  join consignment_protocol cp on cp.id=c.protocol_id and cp.instance_country_id=c.instance_country_id and cp.status='ACTIVO'
                  cross join lateral generate_series((s.starts_at at time zone 'America/Guayaquil')::date,
                    ((s.ends_at-interval '1 microsecond') at time zone 'America/Guayaquil')::date,interval '1 day') d(day)
                  where s.instance_country_id=:tenant and p.company_id=:company and s.required=true
                    and (s.starts_at at time zone 'America/Guayaquil')::date>=:from
                    and (s.starts_at at time zone 'America/Guayaquil')::date<:to
                    and (c.scope_type='POINT' or exists(select 1 from consignment_post_scope x
                        where x.consignment_id=c.id and x.instance_country_id=c.instance_country_id and x.post_id=po.id))
                    and exists(select 1 from operational_assignment a where a.shift_occurrence_id=s.id
                        and a.instance_country_id=s.instance_country_id and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null)
                    and (c.application_type='ALL_TIME' and d.day::date=(s.starts_at at time zone 'America/Guayaquil')::date
                      or c.application_type='CALENDAR' and c.application_time_from is not null and c.application_time_to is not null
                        and jsonb_exists(c.application_days_json::jsonb,case extract(isodow from d.day::date)::int
                          when 1 then 'MON' when 2 then 'TUE' when 3 then 'WED' when 4 then 'THU' when 5 then 'FRI' when 6 then 'SAT' else 'SUN' end))
                ), slots as (
                  select * from candidate where window_start>=starts_at and due_at<=ends_at and window_start<due_at and due_at<=:cutoff
                    and (validity_from is null or validity_from<=due_at) and (validity_until is null or validity_until>=window_start)
                )
                select
                  (cc.total>0 or te.total>0) as executed,
                  te.evaluated>0 as visint_evaluated,
                  coalesce(te.rejected,false) as visint_rejected,
                  coalesce(te.simulated,false) as simulated
                from slots s
                left join lateral (
                  select count(*) as total from consignment_compliance c join operational_assignment a on a.id=c.assignment_id and a.instance_country_id=c.instance_country_id
                  where c.instance_country_id=s.instance_country_id and c.consignment_id=s.consignment_id and a.shift_occurrence_id=s.shift_id
                    and c.confirmed_at>=s.window_start and c.confirmed_at<=s.due_at
                ) cc on true
                left join lateral (
                  select count(*) as total,count(*) filter(where v.result in ('PASS','FAIL')) as evaluated,
                    bool_or(v.result='FAIL') as rejected,bool_or(v.simulated) as simulated
                  from consignment_evidence e join task_execution t on t.target_id=e.id and t.instance_country_id=e.instance_country_id
                      and t.target_type='CONSIGNMENT_EVIDENCE' and t.shift_occurrence_id=s.shift_id
                  left join visual_review v on v.task_execution_id=t.id and v.instance_country_id=t.instance_country_id
                      and coalesce(v.reviewed_at,v.created_at)<=:cutoff
                  where e.consignment_id=s.consignment_id and e.instance_country_id=s.instance_country_id
                    and t.executed_at>=s.window_start and t.executed_at<=s.due_at
                ) te on true
                """).setParameter("tenant", tenant.instanceCountryId()).setParameter("company", companyId)
                .setParameter("from", period.date()).setParameter("to", period.endDate())
                .setParameter("cutoff", cutoff).getResultList();
            if (rows.isEmpty()) continue;
            if (rows.stream().anyMatch(r -> Boolean.TRUE.equals(r[3]))) continue;
            long projected = rows.size();
            long executed = rows.stream().filter(r -> Boolean.TRUE.equals(r[0])).count();
            long evaluatedVisint = rows.stream().filter(r -> Boolean.TRUE.equals(r[1])).count();
            long rejectedVisint = rows.stream().filter(r -> Boolean.TRUE.equals(r[2])).count();
            ObjectNode consignments = (ObjectNode) company.path("consignments");
            consignments.put("Consignas proyectadas", projected).put("Consignas ejecutadas", executed)
                .put("Consignas no ejecutadas", projected - executed)
                .put("Evaluadas por VISINT", evaluatedVisint).put("Rechazadas por VISINT", rejectedVisint);
            if (rejectedVisint == 0) consignments.put("Evaluadas por COMANDO", 0).put("Rechazadas por COMANDO", 0);
            company.put("consignmentsReason", "Embudo exigible reconstruido desde consignment/task_execution/visual_review; "
                + "Evaluadas/Rechazadas COMANDO solo se infieren en 0 cuando Rechazadas VISINT=0 (universo vacío); "
                + "si hay rechazos VISINT, COMANDO permanece ND: no existe aún mecanismo de revisión de COMANDO (§13.9)");
        }
    }
}
