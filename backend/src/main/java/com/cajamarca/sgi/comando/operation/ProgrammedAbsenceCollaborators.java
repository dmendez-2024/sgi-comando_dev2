package com.cajamarca.sgi.comando.operation;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Consulta exclusiva de ausentes programados; no altera el catálogo histórico del Punto. */
@ApplicationScoped
public class ProgrammedAbsenceCollaborators {
    @Inject EntityManager em;

    public List<OperationResource.CollaboratorRow> list(UUID tenantId, UUID pointId, Instant now) {
        return query("join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id", "po.point_id=:target", tenantId, pointId, now);
    }

    /** Lo mismo para un Puesto de Coordinación (Supervisión o Monitoreo), que no tiene Punto. */
    public List<OperationResource.CollaboratorRow> listCoordination(UUID tenantId, UUID coordinationPostId, Instant now) {
        return query("join coordination_post po on po.id=sh.coordination_post_id and po.instance_country_id=sh.instance_country_id", "po.id=:target",
            tenantId, coordinationPostId, now);
    }

    @SuppressWarnings("unchecked")
    private List<OperationResource.CollaboratorRow> query(String postJoin, String target, UUID tenantId, UUID targetId, Instant now) {
        List<Object[]> rows = em.createNativeQuery("""
            select employee_id, full_name, role_code, post_name, starts_at
            from (
                select distinct on (coalesce(a.actual_employee_id,a.employee_id))
                       coalesce(a.actual_employee_id,a.employee_id) as employee_id,
                       coalesce(e.full_name,'Empleado ' || left(coalesce(a.actual_employee_id,a.employee_id)::text,8)) as full_name,
                       coalesce(e.role_code,'') as role_code, po.name as post_name, sh.starts_at
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                    and ap.status='PUBLISHED'
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                %s
                left join employee_operational_snapshot e on e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
                    and e.instance_country_id=a.instance_country_id
                where a.instance_country_id=:tenant and %s and a.status<>'REMOVED'
                  and coalesce(a.actual_employee_id,a.employee_id) is not null
                  and sh.starts_at>:now and sh.starts_at<=:until
                order by coalesce(a.actual_employee_id,a.employee_id),sh.starts_at,sh.id,a.id
            ) upcoming
            order by starts_at,full_name,employee_id
            """.formatted(postJoin, target)).setParameter("tenant", tenantId).setParameter("target", targetId)
            .setParameter("now", now).setParameter("until", now.plus(Duration.ofDays(14))).getResultList();
        return rows.stream().map(r -> new OperationResource.CollaboratorRow(
            r[0] instanceof UUID id ? id : UUID.fromString(r[0].toString()), (String) r[1], (String) r[2],
            (String) r[3], instant(r[4]), "UPCOMING_SHIFT")).toList();
    }

    private static Instant instant(Object value) {
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime offset) return offset.toInstant();
        return ((java.sql.Timestamp) value).toInstant();
    }
}
