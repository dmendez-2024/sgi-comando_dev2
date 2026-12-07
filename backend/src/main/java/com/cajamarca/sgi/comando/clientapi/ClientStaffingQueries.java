package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import com.cajamarca.sgi.comando.operation.NonComplianceResource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * IF03: dotación del turno vigente por punto (y cuántos agentes tiene asignados el punto en los turnos del día). Un elemento por punto visible; el turno vigente es el que contiene
 * {@code at}. Fuentes: shift_occurrence + operational_assignment (planes PUBLISHED/CLOSED, igual que Consola),
 * employee_operational_snapshot, operator_relief_start (presencia) y patrol_execution sin finished_at (en patrulla).
 *
 * <p>Presencia: PRESENT con inicio de relevo registrado; ABSENT si pasó la tolerancia del relevo de Consola
 * ({@code console.non_compliance.relief_grace_minutes}) sin registrarlo; si no, UNKNOWN.</p>
 */
@ApplicationScoped
public class ClientStaffingQueries {
    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;
    /** Minutos sin reporte para marcar NO_REPORT (dato nuevo, CR §5.3). 0 = no se marca. */
    @ConfigProperty(name = "sgi.client-api.no-report-minutes", defaultValue = "0") int noReportMinutes;

    private record Occurrence(UUID id, UUID pointId, UUID postId, String postName, Instant startsAt, Instant endsAt,
                              boolean required, String shiftName, UUID assignmentId, UUID employeeId, String status,
                              String employeeName, Instant presentSince) {}

    @Transactional
    public StaffingPage staffing(ClientRequest r, UUID pointId, Instant at, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (r.scope().empty()) return new StaffingPage(paging.page(), paging.size(), 0, null, at, List.of());
        String where = " where " + r.scope().points("pt") + (pointId != null ? " and pt.id=:point" : "");
        var countQuery = ClientSql.scoped(em.createNativeQuery("select count(*) from point pt " + ClientSql.POINT_CLIENT + where), r);
        var pageQuery = ClientSql.scoped(em.createNativeQuery("select pt.id from point pt " + ClientSql.POINT_CLIENT + where
            + " order by cl.name, cl.id, pt.code, pt.id"), r);
        if (pointId != null) { countQuery.setParameter("point", pointId); pageQuery.setParameter("point", pointId); }
        long total = ClientSql.count(countQuery);
        List<UUID> points = new ArrayList<>();
        for (Object id : pageQuery.setFirstResult(paging.offset()).setMaxResults(paging.size()).getResultList()) points.add(Rows.uuid(id));
        if (points.isEmpty()) return new StaffingPage(paging.page(), paging.size(), total, null, at, List.of());

        Duration grace = Duration.ofMinutes(NonComplianceResource.reliefGraceMinutes(em, r.tenant()));
        List<Occurrence> current = new ArrayList<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select s.id, po.point_id, s.post_id, po.name, s.starts_at, s.ends_at, s.required, s.shift_name,
                   a.id, coalesce(a.actual_employee_id,a.employee_id), a.status, e.full_name, rs.started_at
            from shift_occurrence s
            join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            left join lateral (
              select x.id, x.actual_employee_id, x.employee_id, x.status from operational_assignment x
              join assignment_plan ap on ap.id=x.assignment_plan_id and ap.instance_country_id=x.instance_country_id
                and ap.status in ('PUBLISHED','CLOSED')
              where x.instance_country_id=s.instance_country_id and x.shift_occurrence_id=s.id and x.status<>'REMOVED'
              order by x.updated_at desc, x.id limit 1
            ) a on true
            left join employee_operational_snapshot e on e.instance_country_id=s.instance_country_id
              and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
            left join operator_relief_start rs on rs.instance_country_id=s.instance_country_id and rs.assignment_id=a.id
            where s.instance_country_id=:t and po.point_id in (:points) and s.starts_at<=:at and s.ends_at>:at
            order by po.point_id, s.starts_at, po.code, s.id
            """).setParameter("t", r.tenant()).setParameter("points", points).setParameter("at", at)))
            current.add(new Occurrence(Rows.uuid(x[0]), Rows.uuid(x[1]), Rows.uuid(x[2]), Rows.str(x[3]), Rows.instant(x[4]),
                Rows.instant(x[5]), Rows.bool(x[6]), Rows.text(x[7]), Rows.uuid(x[8]), Rows.uuid(x[9]), Rows.text(x[10]),
                Rows.text(x[11]), Rows.instant(x[12])));

        List<UUID> assignmentIds = current.stream().map(Occurrence::assignmentId).filter(Objects::nonNull).toList();
        Set<UUID> onPatrol = new HashSet<>();
        Map<UUID, Instant> lastReport = new HashMap<>();
        if (!assignmentIds.isEmpty()) {
            for (Object id : em.createNativeQuery("""
                select distinct pe.assignment_id from patrol_execution pe
                where pe.instance_country_id=:t and pe.assignment_id in (:a) and pe.finished_at is null and pe.started_at<=:at
                """).setParameter("t", r.tenant()).setParameter("a", assignmentIds).setParameter("at", at).getResultList())
                onPatrol.add(Rows.uuid(id));
            // Último reporte del agente (dato nuevo, CR §5.3): relevo, patrulla, Hito, Bitácora, novedad, consigna o tarea.
            for (Object[] x : ClientSql.rows(em.createNativeQuery("""
                select q.assignment_id, max(q.ts) from (
                  select assignment_id, started_at ts from operator_relief_start where instance_country_id=:t and assignment_id in (:a)
                  union all
                  select pe.assignment_id, pe.started_at from patrol_execution pe where pe.instance_country_id=:t and pe.assignment_id in (:a)
                  union all
                  select pe.assignment_id, pce.validated_at from patrol_checkpoint_execution pce
                  join patrol_execution pe on pe.id=pce.patrol_execution_id and pe.instance_country_id=pce.instance_country_id
                  where pce.instance_country_id=:t and pe.assignment_id in (:a)
                  union all
                  select assignment_id, captured_at from operator_logbook_record where instance_country_id=:t and assignment_id in (:a)
                  union all
                  select assignment_id, created_at from operator_operational_report where instance_country_id=:t and assignment_id in (:a)
                  union all
                  select assignment_id, coalesce(executed_at,confirmed_at) from consignment_compliance where instance_country_id=:t and assignment_id in (:a)
                  union all
                  select assignment_id, executed_at from task_execution where instance_country_id=:t and assignment_id in (:a)
                ) q where q.ts is not null and q.ts<=:at group by q.assignment_id
                """).setParameter("t", r.tenant()).setParameter("a", assignmentIds).setParameter("at", at)))
                lastReport.put(Rows.uuid(x[0]), Rows.instant(x[1]));
        }

        Map<UUID, NextRelief> next = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select distinct on (po.point_id) po.point_id, s.starts_at, s.shift_name
            from shift_occurrence s join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            where s.instance_country_id=:t and po.point_id in (:points) and s.starts_at>:at and s.starts_at<=:horizon
            order by po.point_id, s.starts_at, s.id
            """).setParameter("t", r.tenant()).setParameter("points", points).setParameter("at", at)
            .setParameter("horizon", at.plus(Duration.ofHours(48)))))
            next.put(Rows.uuid(x[0]), new NextRelief(Rows.instant(x[1]), Rows.text(x[2])));

        // Asignados del día (dato nuevo): turnos que empiezan en el día local de `at` (diurno y nocturno de hoy) con un
        // agente en un plan publicado o cerrado. No depende de la hora: a las 10:00 ya cuenta el nocturno de las 19:00.
        java.time.ZoneId zone = zone(r.tenant());
        java.time.LocalDate day = at.atZone(zone).toLocalDate();
        Map<UUID, Integer> assignedToday = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select po.point_id, count(*)
            from shift_occurrence s join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            where s.instance_country_id=:t and po.point_id in (:points) and s.starts_at>=:dayFrom and s.starts_at<:dayTo
              and exists (select 1 from operational_assignment x
                join assignment_plan ap on ap.id=x.assignment_plan_id and ap.instance_country_id=x.instance_country_id
                  and ap.status in ('PUBLISHED','CLOSED')
                where x.instance_country_id=s.instance_country_id and x.shift_occurrence_id=s.id and x.status<>'REMOVED'
                  and coalesce(x.actual_employee_id,x.employee_id) is not null)
            group by po.point_id
            """).setParameter("t", r.tenant()).setParameter("points", points)
            .setParameter("dayFrom", day.atStartOfDay(zone).toInstant()).setParameter("dayTo", day.plusDays(1).atStartOfDay(zone).toInstant())))
            assignedToday.put(Rows.uuid(x[0]), ((Number) x[1]).intValue());

        Map<UUID, List<Occurrence>> byPoint = new HashMap<>();
        for (Occurrence o : current) byPoint.computeIfAbsent(o.pointId(), k -> new ArrayList<>()).add(o);
        List<PointStaffing> items = new ArrayList<>();
        for (UUID p : points) {
            List<Occurrence> occ = byPoint.getOrDefault(p, List.of());
            List<StaffAssignment> assignments = new ArrayList<>();
            List<Vacancy> vacancies = new ArrayList<>();
            int required = 0, assigned = 0, present = 0;
            for (Occurrence o : occ) {
                if (o.required()) required++;
                if (o.assignmentId() == null || o.employeeId() == null) {
                    if (o.required()) vacancies.add(new Vacancy(o.postId(), o.postName(), "UNASSIGNED", null));
                    continue;
                }
                assigned++;
                String presence = o.presentSince() != null ? "PRESENT" : !at.isBefore(o.startsAt().plus(grace)) ? "ABSENT" : "UNKNOWN";
                if ("PRESENT".equals(presence)) present++;
                if ("ABSENT".equals(presence)) vacancies.add(new Vacancy(o.postId(), o.postName(), "ABSENT", null));
                Instant last = lastReport.get(o.assignmentId());
                String activity = onPatrol.contains(o.assignmentId()) ? "ON_PATROL"
                    : "PRESENT".equals(presence) && noReportMinutes > 0 && last != null
                        && Duration.between(last, at).toMinutes() >= noReportMinutes ? "NO_REPORT"
                    : "PRESENT".equals(presence) ? "ON_POST" : "UNKNOWN";
                assignments.add(new StaffAssignment(o.assignmentId(), o.postId(), o.postName(),
                    ClientSql.person(o.employeeId(), o.employeeName(), "Agente de seguridad"), o.startsAt(), o.endsAt(), o.status(),
                    presence, o.presentSince(), activity, last, null));
            }
            items.add(new PointStaffing(p, shift(occ), next.get(p), required, assigned, present, assignments, vacancies,
                assignedToday.getOrDefault(p, 0)));
        }
        return new StaffingPage(paging.page(), paging.size(), total, null, at, items);
    }

    private static final String DEFAULT_ZONE = "America/Guayaquil";

    /** Zona horaria de la Instancia País (la misma de IF04); por defecto Guayaquil. */
    private java.time.ZoneId zone(UUID tenant) {
        List<?> rows = em.createNativeQuery("select timezone from core_instance_country_snapshot where instance_country_id=:t limit 1")
            .setParameter("t", tenant).getResultList();
        String z = rows.isEmpty() || rows.getFirst() == null ? null : rows.getFirst().toString();
        try { return java.time.ZoneId.of(z == null || z.isBlank() ? DEFAULT_ZONE : z); } catch (RuntimeException e) { return java.time.ZoneId.of(DEFAULT_ZONE); }
    }

    /** Turno vigente del punto: el grupo (nombre, inicio, fin) con más puestos; a igualdad, el que empezó antes. */
    private static Shift shift(List<Occurrence> occ) {
        if (occ.isEmpty()) return null;
        Map<List<Object>, Integer> groups = new LinkedHashMap<>();
        for (Occurrence o : occ) groups.merge(Arrays.asList(o.shiftName(), o.startsAt(), o.endsAt()), 1, Integer::sum);
        List<Object> best = null;
        int bestCount = -1;
        for (Map.Entry<List<Object>, Integer> g : groups.entrySet()) {
            Instant starts = (Instant) g.getKey().get(1);
            if (g.getValue() > bestCount || g.getValue() == bestCount && starts.isBefore((Instant) best.get(1))) {
                best = g.getKey();
                bestCount = g.getValue();
            }
        }
        String name = (String) best.get(0);
        return new Shift(name == null ? "Turno" : name, (Instant) best.get(1), (Instant) best.get(2));
    }
}
