package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.*;

/** D06 and M06 share the reconciled count of expired, required execution windows; approval remains separate. */
@ApplicationScoped
public class ReportingConsignmentSource {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @SuppressWarnings("unchecked")
    void fill(ObjectNode metric,List<UUID> shiftIds,Instant cutoff) {
        List<Object[]> rows=em.createNativeQuery("""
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
              where s.instance_country_id=:tenant and s.id in (:ids) and s.ends_at<=:cutoff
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
            select s.consignment_id,s.shift_id,s.window_start,s.due_at,
              (coalesce(cc.rejected,false) or coalesce(te.rejected,false) or (cc.total=0 and te.total=0)) as failed,
              cc.ids,te.ids,te.review_ids,coalesce(te.simulated,false)
            from slots s
            left join lateral (
              select count(*) as total,bool_or(c.result='NO_CUMPLIDA') as rejected,string_agg(c.id::text,',' order by c.id) as ids
              from consignment_compliance c join operational_assignment a on a.id=c.assignment_id and a.instance_country_id=c.instance_country_id
              where c.instance_country_id=s.instance_country_id and c.consignment_id=s.consignment_id and a.shift_occurrence_id=s.shift_id
                and c.confirmed_at>=s.window_start and c.confirmed_at<=s.due_at
            ) cc on true
            left join lateral (
              select count(*) as total,bool_or(v.status='FAILED' and not v.simulated) as rejected,
                string_agg(distinct t.id::text,',' order by t.id::text) as ids,string_agg(distinct v.id::text,',' order by v.id::text) as review_ids,bool_or(v.simulated) as simulated
              from consignment_evidence e join task_execution t on t.target_id=e.id and t.instance_country_id=e.instance_country_id
                  and t.target_type='CONSIGNMENT_EVIDENCE' and t.shift_occurrence_id=s.shift_id
              left join visual_review v on v.task_execution_id=t.id and v.instance_country_id=t.instance_country_id
                  and coalesce(v.reviewed_at,v.created_at)<=:cutoff
              where e.consignment_id=s.consignment_id and e.instance_country_id=s.instance_country_id
                and t.executed_at>=s.window_start and t.executed_at<=s.due_at
            ) te on true order by s.shift_id,s.consignment_id,s.window_start
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",shiftIds).setParameter("cutoff",cutoff).getResultList();
        metric.put("sourceId","/api/dashboard/consignment-compliance:nonCompliancePct");
        if(rows.stream().anyMatch(r->Boolean.TRUE.equals(r[8]))) {
            metric.put("reason","VISINT simulado detectado; la métrica productiva queda ND y no incorpora esos resultados");return;
        }
        long failed=rows.stream().filter(r->Boolean.TRUE.equals(r[4])).count();
        metric.put("numerator",failed).put("denominator",rows.size()).put("value",ReportingMath.percent((double)failed,(double)rows.size()));
        metric.put("reason",rows.isEmpty()?"N/A: sin ejecuciones exigibles vencidas":"Porcentaje original SGI por ventanas exigibles; no se invierte ni se reutiliza como tasa VISINT/COMANDO");
        metric.set("evidence",mapper.valueToTree(rows));
    }
}
