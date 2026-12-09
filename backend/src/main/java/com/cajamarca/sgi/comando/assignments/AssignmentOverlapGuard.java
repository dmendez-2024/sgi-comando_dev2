package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Un agente no puede ocupar dos turnos que se cruzan. La regla por asignación vive en AssignmentResource.blockers; esta pieza
 * cubre lo que ese chequeo no ve: dos escrituras a la vez para el mismo agente (el bloqueo del plan no alcanza cuando el turno
 * cruza dos semanas) y datos que ya tengan un cruce (una verificación al final, o una consulta de detección).
 */
@ApplicationScoped
public class AssignmentOverlapGuard {
    private static final int CHUNK = 500;

    public record Overlap(UUID employeeId, UUID shiftA, UUID shiftB, Instant startsA, Instant endsA, Instant startsB, Instant endsB) {}

    @Inject EntityManager em;
    @Inject TenantContext tenant;

    /** Dos turnos se cruzan si cada uno empieza antes de que el otro termine; terminar justo cuando el otro empieza no es cruce. */
    public static boolean overlaps(Instant startsA, Instant endsA, Instant startsB, Instant endsB) {
        return startsA.isBefore(endsB) && endsA.isAfter(startsB);
    }

    /** Orden fijo de los agentes a bloquear: dos transacciones que piden los mismos agentes nunca se esperan en círculo. */
    static List<UUID> lockOrder(Collection<UUID> employeeIds) {
        return employeeIds.stream().filter(Objects::nonNull).map(UUID::toString).collect(Collectors.toCollection(TreeSet::new))
            .stream().map(UUID::fromString).toList();
    }

    /** Bloqueo hasta el fin de la transacción: quien asigne al mismo agente espera y luego ve lo que ya quedó escrito. */
    public void lock(Collection<UUID> employeeIds) {
        for (UUID employeeId : lockOrder(employeeIds))
            em.createNativeQuery("select count(*) from (select pg_advisory_xact_lock(hashtextextended(cast(:key as text), 0))) x")
                .setParameter("key", "assignment-employee:" + tenant.instanceCountryId() + ":" + employeeId).getSingleResult();
    }

    static final String OVERLAPS_SQL = """
        select coalesce(a1.actual_employee_id, a1.employee_id), s1.id, s2.id, s1.starts_at, s1.ends_at, s2.starts_at, s2.ends_at
        from operational_assignment a1
        join shift_occurrence s1 on s1.id=a1.shift_occurrence_id and s1.instance_country_id=a1.instance_country_id
        join operational_assignment a2 on a2.instance_country_id=a1.instance_country_id and a2.id>a1.id and a2.status<>'REMOVED'
             and coalesce(a2.actual_employee_id, a2.employee_id)=coalesce(a1.actual_employee_id, a1.employee_id)
        join shift_occurrence s2 on s2.id=a2.shift_occurrence_id and s2.instance_country_id=a2.instance_country_id
             and s2.starts_at<s1.ends_at and s2.ends_at>s1.starts_at
        where a1.instance_country_id=:ic and a1.status<>'REMOVED'
          and coalesce(a1.actual_employee_id, a1.employee_id) in (:employees)
          and s1.ends_at>:from and s1.starts_at<:to
        order by s1.starts_at, s1.id
        """;

    /** Cruces entre las asignaciones vigentes de esos agentes en el intervalo. */
    @SuppressWarnings("unchecked")
    public List<Overlap> find(Collection<UUID> employeeIds, Instant from, Instant to) {
        List<UUID> ids = lockOrder(employeeIds);
        List<Overlap> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += CHUNK) {
            List<Object[]> rows = em.createNativeQuery(OVERLAPS_SQL)
                .setParameter("ic", tenant.instanceCountryId()).setParameter("employees", ids.subList(i, Math.min(ids.size(), i + CHUNK)))
                .setParameter("from", from).setParameter("to", to).getResultList();
            for (Object[] r : rows)
                out.add(new Overlap((UUID) r[0], (UUID) r[1], (UUID) r[2], instant(r[3]), instant(r[4]), instant(r[5]), instant(r[6])));
        }
        return out;
    }

    /** Verificación final de una escritura: si dejó a un agente en dos turnos que se cruzan, se rechaza y la transacción se revierte. */
    public void requireNone(Collection<UUID> employeeIds, Instant from, Instant to) {
        if (employeeIds.isEmpty()) return;
        em.flush();
        List<Overlap> found = find(employeeIds, from, to);
        if (found.isEmpty()) return;
        Overlap first = found.get(0);
        throw new WebApplicationException(Response.status(Response.Status.CONFLICT).type(MediaType.APPLICATION_JSON).entity(Map.of(
            "blocking", true, "message", "La operación dejaría a un colaborador en dos turnos que se cruzan.",
            "problems", List.of(Map.of("code", "OVERLAP", "message", "Existe otra asignación que se solapa con este turno.",
                "employeeId", first.employeeId(), "shiftIds", List.of(first.shiftA(), first.shiftB()))))).build());
    }

    private static Instant instant(Object value) {
        if (value instanceof Instant i) return i;
        if (value instanceof java.time.OffsetDateTime o) return o.toInstant();
        if (value instanceof java.sql.Timestamp t) return t.toInstant();
        return Instant.parse(value.toString());
    }
}
