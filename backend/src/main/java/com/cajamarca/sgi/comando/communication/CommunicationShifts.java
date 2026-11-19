package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Turno de referencia de cada empleado para Comunicación. Cubre al agente (turno en un puesto de punto) y al supervisor
 * (turno en un puesto de coordinación). Solo cuentan asignaciones no eliminadas de planes publicados o cerrados, igual que
 * el ingreso de SGI Operador.
 * <p>Referencia, en este orden: el turno vigente (EN_TURNO); si no hay, el próximo en {@link #NEXT_WINDOW}; si no, el
 * último terminado en {@link #LAST_WINDOW}.
 */
@ApplicationScoped
public class CommunicationShifts {
    public static final String ON_SHIFT = "EN_TURNO", OFF_SHIFT = "FUERA_DE_TURNO";
    static final Duration NEXT_WINDOW = Duration.ofHours(24);
    static final Duration LAST_WINDOW = Duration.ofDays(30);

    @Inject EntityManager em;

    /**
     * Turno de referencia. Para el agente: punto, puesto y cliente. Para el supervisor: puesto de coordinación y su ruta
     * (la fijada en el turno o la activa del puesto).
     */
    public record Reference(UUID employeeId, UUID assignmentId, Instant startsAt, Instant endsAt, boolean onShift,
                            UUID postId, String postName, UUID pointId, String pointName, UUID clientId,
                            UUID coordinationPostId, String coordinationPostName, UUID routeId, UUID companyId) {
        public boolean coordination() { return coordinationPostId != null && postId == null; }
        public String shiftStatus() { return onShift ? ON_SHIFT : OFF_SHIFT; }
    }

    public static String label(boolean onShift) { return onShift ? "En turno" : "Fuera de turno"; }

    /** Referencia por empleado; quien no tiene turno en las ventanas no aparece en el mapa. */
    public Map<UUID, Reference> references(UUID tenant, Collection<UUID> employees, Instant now) {
        if (employees.isEmpty()) return Map.of();
        // Lotes: con todas las compañías del alcance pueden ser miles de empleados (límite de parámetros de Postgres).
        List<UUID> all = new ArrayList<>(employees);
        if (all.size() <= BATCH) return referencesBatch(tenant, all, now);
        Map<UUID, Reference> out = new HashMap<>();
        for (int i = 0; i < all.size(); i += BATCH) out.putAll(referencesBatch(tenant, all.subList(i, Math.min(all.size(), i + BATCH)), now));
        return out;
    }

    static final int BATCH = 1000;

    @SuppressWarnings("unchecked")
    private Map<UUID, Reference> referencesBatch(UUID tenant, Collection<UUID> employees, Instant now) {
        List<Object[]> rows = em.createNativeQuery("""
            select x.employee_id,x.assignment_id,x.starts_at,x.ends_at,x.bucket,x.post_id,x.post_name,x.point_id,x.point_name,
                   x.client_id,x.coordination_post_id,x.coordination_post_name,x.route_id,x.company_id
            from (
              select coalesce(a.actual_employee_id,a.employee_id) employee_id,a.id assignment_id,s.starts_at,s.ends_at,
                     s.post_id,po.name post_name,pt.id point_id,pt.name point_name,sv.client_id,
                     s.coordination_post_id,cp.name coordination_post_name,
                     coalesce(s.supervision_route_id,(select r.id from supervision_route r
                         where r.instance_country_id=s.instance_country_id and r.coordination_post_id=s.coordination_post_id
                           and r.status='ACTIVE' order by r.version_no desc limit 1)) route_id,
                     coalesce(pt.company_id,cp.company_id) company_id,
                     case when s.starts_at<=:now and s.ends_at>:now then 0 when s.starts_at>:now then 1 else 2 end bucket,
                     row_number() over (partition by coalesce(a.actual_employee_id,a.employee_id) order by
                         case when s.starts_at<=:now and s.ends_at>:now then 0 when s.starts_at>:now then 1 else 2 end,
                         case when s.starts_at>:now then s.starts_at end asc nulls last,
                         s.ends_at desc,a.id) rn
              from operational_assignment a
              join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
              join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
              left join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
              left join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
              left join service sv on sv.id=pt.service_id and sv.instance_country_id=pt.instance_country_id
              left join coordination_post cp on cp.id=s.coordination_post_id and cp.instance_country_id=s.instance_country_id
              where a.instance_country_id=:tenant and a.status<>'REMOVED' and p.status in ('PUBLISHED','CLOSED')
                and coalesce(a.actual_employee_id,a.employee_id) in (:employees)
                and s.ends_at>:since and s.starts_at<=:until
            ) x where x.rn=1
            """).setParameter("tenant", tenant).setParameter("employees", new ArrayList<>(employees))
            .setParameter("now", now).setParameter("since", now.minus(LAST_WINDOW)).setParameter("until", now.plus(NEXT_WINDOW))
            .getResultList();
        Map<UUID, Reference> out = new HashMap<>();
        for (Object[] r : rows) {
            UUID employee = uuid(r[0]);
            out.put(employee, new Reference(employee, uuid(r[1]), instant(r[2]), instant(r[3]), ((Number) r[4]).intValue() == 0,
                uuid(r[5]), (String) r[6], uuid(r[7]), (String) r[8], uuid(r[9]), uuid(r[10]), (String) r[11], uuid(r[12]), uuid(r[13])));
        }
        return out;
    }

    /** true si el empleado tiene un turno vigente ahora (agente o supervisor). Regla de "responder solo en turno". */
    public boolean onShift(UUID tenant, UUID employee, Instant now) {
        return !em.createNativeQuery("""
            select 1 from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
            where a.instance_country_id=:tenant and a.status<>'REMOVED' and p.status in ('PUBLISHED','CLOSED')
              and coalesce(a.actual_employee_id,a.employee_id)=:employee and s.starts_at<=:now and s.ends_at>:now
            limit 1""").setParameter("tenant", tenant).setParameter("employee", employee).setParameter("now", now)
            .getResultList().isEmpty();
    }

    /** Puntos (y sus clientes) de cada ruta de supervisión: decide si un supervisor entra en un filtro de punto o cliente. */
    @SuppressWarnings("unchecked")
    public Map<UUID, RouteCoverage> routeCoverage(UUID tenant, Collection<UUID> routes) {
        if (routes.isEmpty()) return Map.of();
        List<Object[]> rows = em.createNativeQuery("""
            select rp.route_id,rp.point_id,sv.client_id
            from supervision_route_point rp
            left join point pt on pt.id=rp.point_id and pt.instance_country_id=rp.instance_country_id
            left join service sv on sv.id=pt.service_id and sv.instance_country_id=pt.instance_country_id
            where rp.instance_country_id=:tenant and rp.route_id in (:routes)
            """).setParameter("tenant", tenant).setParameter("routes", new ArrayList<>(routes)).getResultList();
        Map<UUID, RouteCoverage> out = new HashMap<>();
        for (Object[] r : rows) {
            RouteCoverage c = out.computeIfAbsent(uuid(r[0]), k -> new RouteCoverage(new HashSet<>(), new HashSet<>()));
            if (r[1] != null) c.points().add(uuid(r[1]));
            if (r[2] != null) c.clients().add(uuid(r[2]));
        }
        return out;
    }

    public record RouteCoverage(Set<UUID> points, Set<UUID> clients) {}

    static UUID uuid(Object value) {
        if (value == null) return null;
        return value instanceof UUID u ? u : UUID.fromString(value.toString());
    }

    static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant i) return i;
        if (value instanceof java.time.OffsetDateTime d) return d.toInstant();
        return ((java.sql.Timestamp) value).toInstant();
    }
}
