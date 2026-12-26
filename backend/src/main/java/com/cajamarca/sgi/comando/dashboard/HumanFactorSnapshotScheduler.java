package com.cajamarca.sgi.comando.dashboard;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.assignments.AssignmentRolePolicy;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

/** Captures FHE and company workforce at coverage-shift and weekly boundaries. */
@ApplicationScoped
public class HumanFactorSnapshotScheduler {
    private static final Logger LOG = Logger.getLogger(HumanFactorSnapshotScheduler.class);
    private static final ZoneId OPERATING_ZONE = ZoneId.of("America/Guayaquil");
    private static final UUID NO_CLIENT = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject AssignmentRolePolicy rolePolicy;

    @Scheduled(cron = "0 0 0,7,19 * * ?", timeZone = "America/Guayaquil",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    void captureBoundary() {
        UUID instanceCountryId = tenant.instanceCountryId();
        ZonedDateTime localNow = ZonedDateTime.now(OPERATING_ZONE);
        Instant capturedAt = localNow.withMinute(0).withSecond(0).withNano(0).toInstant();
        em.createNativeQuery("delete from dashboard_human_factor_snapshot where instance_country_id=:tenant and captured_at=:capturedAt")
            .setParameter("tenant", instanceCountryId).setParameter("capturedAt", capturedAt).executeUpdate();
        em.createNativeQuery("delete from dashboard_human_factor_workforce_snapshot where instance_country_id=:tenant and captured_at=:capturedAt")
            .setParameter("tenant", instanceCountryId).setParameter("capturedAt", capturedAt).executeUpdate();
        int rows = em.createNativeQuery("""
            insert into dashboard_human_factor_snapshot(instance_country_id,captured_at,company_id,client_id,required_personnel)
            select po.instance_country_id,:capturedAt,p.company_id,coalesce(sv.client_id,:noClient),sum(po.fhe)
            from post po
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where po.instance_country_id=:tenant and p.company_id is not null
              and p.status='ACTIVE' and po.commercial_status='ACTIVE' and sv.commercial_status='ACTIVE'
            group by po.instance_country_id,p.company_id,coalesce(sv.client_id,:noClient)
            """)
            .setParameter("capturedAt", capturedAt).setParameter("tenant", instanceCountryId)
            .setParameter("noClient", NO_CLIENT).executeUpdate();
        int workforceRows = em.createNativeQuery("""
            with assigned as (
                select e.company_id,count(distinct e.employee_id) as personnel
                from employee_operational_snapshot e
                where e.instance_country_id=:tenant and e.employment_status='ACTIVE' and e.role_code in (:roles)
                  and not exists (select 1 from employee_unavailability_snapshot u
                    where u.instance_country_id=e.instance_country_id and u.employee_id=e.employee_id
                      and u.source_status='ACTIVE' and u.starts_at<=:capturedAt and u.ends_at>:capturedAt)
                  and (e.role_code not in ('Monitor','MONITOR') or exists (
                    select 1 from operational_assignment ma
                    join assignment_plan map on map.id=ma.assignment_plan_id and map.instance_country_id=ma.instance_country_id
                    join shift_occurrence msh on msh.id=ma.shift_occurrence_id and msh.instance_country_id=ma.instance_country_id
                    join post mpo on mpo.id=msh.post_id and mpo.instance_country_id=msh.instance_country_id
                    join point mp on mp.id=mpo.point_id and mp.instance_country_id=mpo.instance_country_id
                    join service msv on msv.id=mp.service_id and msv.instance_country_id=mp.instance_country_id
                    where ma.instance_country_id=e.instance_country_id
                      and coalesce(ma.actual_employee_id,ma.employee_id)=e.employee_id and ma.status<>'REMOVED'
                      and map.status in ('PUBLISHED','CLOSED') and msv.client_id is not null
                  ))
                group by e.company_id
            ), working as (
                select p.company_id,count(distinct coalesce(a.actual_employee_id,a.employee_id)) as personnel
                from shift_occurrence sh
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                join assignment_plan ap on ap.instance_country_id=sh.instance_country_id
                    and ap.company_id=p.company_id
                    and ap.week_start=date_trunc('week',sh.starts_at at time zone 'America/Guayaquil')::date
                    and ap.status in ('PUBLISHED','CLOSED')
                join operational_assignment a on a.shift_occurrence_id=sh.id and a.instance_country_id=sh.instance_country_id
                    and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
                join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id
                    and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
                    and e.employment_status='ACTIVE' and e.role_code in (:roles)
                where sh.instance_country_id=:tenant and sh.required=true
                  and sh.starts_at<=:capturedAt and sh.ends_at>:capturedAt and p.status='ACTIVE'
                  and po.commercial_status='ACTIVE' and sv.commercial_status='ACTIVE'
                  and (e.role_code not in ('Monitor','MONITOR') or sv.client_id is not null)
                  and exists (select 1 from relief_event r
                      where r.instance_country_id=sh.instance_country_id and r.executed_at<=:capturedAt
                        and (r.shift_occurrence_id=sh.id or (r.shift_occurrence_id is null
                          and r.planned_at=sh.starts_at and r.post_id=sh.post_id))
                        and r.incoming_employee_id=coalesce(a.actual_employee_id,a.employee_id))
                  and not exists (select 1 from operator_post_closure c
                      where c.instance_country_id=a.instance_country_id and c.assignment_id=a.id)
                  and not exists (select 1 from operator_shift_sync sy
                      where sy.instance_country_id=a.instance_country_id and sy.assignment_id=a.id
                        and sy.completed_at is not null)
                group by p.company_id
            )
            insert into dashboard_human_factor_workforce_snapshot(
                instance_country_id,captured_at,company_id,assigned_personnel,working_personnel)
            select c.instance_country_id,:capturedAt,c.id,coalesce(a.personnel,0),coalesce(w.personnel,0)
            from company c
            left join assigned a on a.company_id=c.id
            left join working w on w.company_id=c.id
            where c.instance_country_id=:tenant
            """).unwrap(org.hibernate.query.NativeQuery.class)
            .setParameter("tenant", instanceCountryId).setParameter("capturedAt", capturedAt)
            .setParameterList("roles", rolePolicy.humanFactorNareRoleCodes()).executeUpdate();
        LOG.infof("dashboard_human_factor_snapshot tenant=%s captured_at=%s scopes=%d workforce=%d", instanceCountryId, capturedAt, rows, workforceRows);
    }
}
