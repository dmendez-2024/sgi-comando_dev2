package com.cajamarca.sgi.comando.operator;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Consulta paginada de recorridos de Mi Ruta para Seguimiento de escoltas. Solo lee: el alcance y la validación de los
 * filtros los resuelve {@link EscortTrackingResource}. Todo el filtrado ocurre en SQL para que el total y la página sean
 * exactos; las cifras de cada fila (hitos, pausas, última posición) se calculan solo para las filas de la página.
 */
@ApplicationScoped
public class EscortRunSearch {

    /** Estado pedido en el filtro; INCOMPLETE es un recorrido finalizado sin completar. */
    public enum Status { ACTIVE, SUSPENDED, FINISHED, INCOMPLETE }

    /**
     * Filtros ya validados. {@code roleKeys} son los cargos normalizados admitidos ("escolta lider", …);
     * {@code includeOpen} agrega los recorridos abiertos aunque hayan empezado antes de {@code from}.
     */
    public record Criteria(UUID tenantId, UUID companyId, Instant from, Instant to, boolean includeOpen,
                           UUID employeeId, Collection<String> roleKeys, Status status) {}

    /** Fila tal como sale de la base; el cargo va normalizado para que el recurso ponga la etiqueta. */
    public record Row(UUID runId, UUID routeId, String routeName, String status, Boolean completed, Instant startedAt, Instant finishedAt,
                      long pausedSeconds, String observation, UUID employeeId, String employeeName, String roleKey,
                      String clientName, String pointName, int waypoints, int pauses, Instant lastPositionAt) {}

    public record Page(List<Row> items, long total, int page, int size) {}

    /** Cargo sin tildes, guiones bajos ni espacios repetidos, en minúsculas: misma regla que {@code EscortTrackingResource.escortRole}. */
    static final String ROLE_KEY = "lower(regexp_replace(translate(replace(btrim(e.role_code),'_',' '),'ÁÉÍÓÚÜáéíóúü','AEIOUUaeiouu'),'\\s+',' ','g'))";

    /** Filtro común del conteo y de la página. {@code \s} conserva el espacio final que el text block quitaría. */
    static final String FROM = """
         from escort_route_run r
         join employee_operational_snapshot e on e.instance_country_id=r.instance_country_id and e.employee_id=r.employee_id
        where r.instance_country_id=:tenant and e.company_id=:company
          and ((r.started_at>=:from and r.started_at<:to) or (:includeOpen and r.status in ('ACTIVE','SUSPENDED')))
          and (cast(:employee as uuid) is null or r.employee_id=cast(:employee as uuid))
          and\s""" + ROLE_KEY + " in (:roles)\n";

    @Inject EntityManager em;

    public Page search(Criteria criteria, int page, int size) {
        long total = ((Number) bind(em.createNativeQuery(countSql(criteria.status())), criteria).getSingleResult()).longValue();
        if (total == 0 || (long) page * size >= total) return new Page(List.of(), total, page, size);
        List<?> rows = bind(em.createNativeQuery(pageSql(criteria.status())), criteria)
            .setParameter("limit", size).setParameter("offset", page * size).getResultList();
        List<Row> items = new ArrayList<>(rows.size());
        for (Object row : rows) items.add(toRow((Object[]) row));
        return new Page(items, total, page, size);
    }

    static String countSql(Status status) {
        return "select count(*)" + FROM + statusClause(status);
    }

    /** Página de recorridos; las cifras de cada fila se calculan solo para las filas de la página. */
    static String pageSql(Status status) {
        String filter = FROM + statusClause(status);
        return """
            with paged as (
              select r.id,r.route_id,r.status,r.completed,r.started_at,r.finished_at,r.paused_seconds,r.observation,r.assignment_id,
                     e.employee_id,e.full_name,""" + ROLE_KEY + " role_key" + filter + """
               order by case when r.status in ('ACTIVE','SUSPENDED') then 0 else 1 end, r.started_at desc, r.id
               limit :limit offset :offset)
            select p.id,p.route_id,er.name,p.status,p.completed,p.started_at,p.finished_at,p.paused_seconds,p.observation,
                   p.employee_id,p.full_name,p.role_key,pt.client_name,pt.name,
                   (select count(*) from escort_route_point x where x.route_id=p.route_id and x.kind='WAYPOINT'),
                   (select count(*) from escort_route_run_pause x where x.run_id=p.id),
                   (select max(x.captured_at) from escort_route_position x where x.run_id=p.id)
              from paged p
              join escort_route er on er.id=p.route_id
              left join operational_assignment a on a.id=p.assignment_id
              left join shift_occurrence so on so.id=a.shift_occurrence_id
              left join post ps on ps.id=so.post_id
              left join point pt on pt.id=ps.point_id
             order by case when p.status in ('ACTIVE','SUSPENDED') then 0 else 1 end, p.started_at desc, p.id""";
    }

    private static String statusClause(Status status) {
        if (status == null) return "";
        return switch (status) {
            case ACTIVE -> " and r.status='ACTIVE'";
            case SUSPENDED -> " and r.status='SUSPENDED'";
            case FINISHED -> " and r.status='FINISHED' and r.completed is not false";
            case INCOMPLETE -> " and r.status='FINISHED' and r.completed is false";
        };
    }

    private static Query bind(Query query, Criteria c) {
        return query.setParameter("tenant", c.tenantId()).setParameter("company", c.companyId())
            .setParameter("from", java.sql.Timestamp.from(c.from())).setParameter("to", java.sql.Timestamp.from(c.to()))
            .setParameter("includeOpen", c.includeOpen())
            .setParameter("employee", c.employeeId() == null ? null : c.employeeId().toString())
            .setParameter("roles", c.roleKeys());
    }

    private static Row toRow(Object[] r) {
        return new Row(uuid(r[0]), uuid(r[1]), str(r[2]), str(r[3]), (Boolean) r[4], instant(r[5]), instant(r[6]), ((Number) r[7]).longValue(),
            str(r[8]), uuid(r[9]), str(r[10]), str(r[11]), str(r[12]), str(r[13]), ((Number) r[14]).intValue(), ((Number) r[15]).intValue(), instant(r[16]));
    }

    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }
}
