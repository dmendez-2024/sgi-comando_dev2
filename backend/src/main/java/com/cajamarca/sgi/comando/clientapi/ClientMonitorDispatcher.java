package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.MonitorAssignment;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * IF19: monitorista que atiende a un usuario del CCC en un cliente (tabla {@code client_monitor_assignment}).
 *
 * <ul>
 *   <li><b>Elegibles</b>: los monitoristas de los Puntos visibles del cliente ({@code obsint_point_monitor}) que están de
 *   turno ahora en un puesto de Monitoreo; si ninguno lo está, los de turno de las Compañías de esos Puntos. Es el mismo
 *   criterio con el que la consola de monitoreo reparte los Puntos ({@code V106__obsint_point_monitors.sql}).</li>
 *   <li><b>Reparto</b>: al que tiene menos usuarios asignados en ese momento (en todos los clientes); entre empatados, al
 *   azar. Con cuatro monitoristas, el primer usuario cae en cualquiera de los cuatro, el segundo en uno de los tres
 *   libres, y así hasta dar la vuelta.</li>
 *   <li><b>Vigencia</b>: hasta que termina el turno del monitorista ({@code ends_at}); si deja el turno antes, en la
 *   siguiente consulta se reparte otra vez. Mientras siga, el usuario conserva al mismo aunque vuelva a entrar.</li>
 * </ul>
 *
 * <p>El reparto corre con un candado por Instancia País ({@code pg_advisory_xact_lock}) para que dos usuarios que entran a
 * la vez no caigan en el mismo monitorista "menos cargado".</p>
 */
@ApplicationScoped
public class ClientMonitorDispatcher {
    private static final Logger LOG = Logger.getLogger(ClientMonitorDispatcher.class);
    static final String POINT_MONITOR = "POINT_MONITOR", COMPANY = "COMPANY";

    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    private record Open(UUID id, UUID employeeId, String source, Instant assignedAt, Instant endsAt) {}
    private record OnShift(UUID employeeId, Instant endsAt) {}

    /** Monitorista del usuario en el cliente; lo asigna si no tiene uno vigente. {@code monitor} nulo si no hay nadie de turno. */
    @Transactional
    public MonitorAssignment assign(ClientRequest r, UUID clientId) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisibleClient(em, r, clientId);
        Instant now = r.now();
        lock(r.tenant());

        Map<UUID, UUID> points = visiblePoints(r, clientId);
        Set<UUID> pointMonitors = pointMonitors(r.tenant(), points.keySet());
        Map<UUID, OnShift> fromPoints = onShift(r.tenant(), "e.employee_id in (:ids)", pointMonitors, now);
        Map<UUID, OnShift> eligible = fromPoints;
        String source = POINT_MONITOR;
        if (eligible.isEmpty()) {
            eligible = onShift(r.tenant(), "cp.company_id in (:ids)", new HashSet<>(points.values()), now);
            source = COMPANY;
        }

        Open open = open(r.tenant(), r.subject(), clientId);
        if (open != null) {
            if (open.endsAt().isAfter(now) && stillOnShift(r.tenant(), open.employeeId(), now))
                return result(r, clientId, open.employeeId(), open.source(), open.assignedAt(), open.endsAt());
            boolean early = open.endsAt().isAfter(now);
            release(open.id(), early ? "OFF_SHIFT" : "SHIFT_ENDED", early ? now : open.endsAt());
        }
        if (eligible.isEmpty()) return new MonitorAssignment(clientId, null, null, null, null, 0);

        Map<UUID, Integer> load = load(r.tenant(), eligible.keySet(), now);
        int min = eligible.keySet().stream().mapToInt(e -> load.getOrDefault(e, 0)).min().orElse(0);
        List<UUID> lightest = eligible.keySet().stream().filter(e -> load.getOrDefault(e, 0) == min).sorted().toList();
        UUID chosen = lightest.get(ThreadLocalRandom.current().nextInt(lightest.size()));
        Instant ends = eligible.get(chosen).endsAt();
        em.createNativeQuery("""
            insert into client_monitor_assignment(id,instance_country_id,user_subject,user_email,client_id,employee_id,source,assigned_at,ends_at)
            values(:id,:t,:subject,:email,:client,:employee,:source,:now,:ends)
            """).setParameter("id", UUID.randomUUID()).setParameter("t", r.tenant()).setParameter("subject", r.subject())
            .setParameter("email", r.email()).setParameter("client", clientId).setParameter("employee", chosen)
            .setParameter("source", source).setParameter("now", now).setParameter("ends", ends).executeUpdate();
        LOG.infof("[SGI-CLT-API] monitor asignado client=%s subject=%s employee=%s source=%s carga=%d elegibles=%d hasta=%s",
            clientId, r.subject(), chosen, source, min + 1, eligible.size(), ends);
        return result(r, clientId, chosen, source, now, ends);
    }

    /** Monitorista asignado vigente del usuario en el cliente, sin asignar; null si no tiene. Lo usa el chat del Punto. */
    public UUID current(ClientRequest r, UUID clientId) {
        if (clientId == null || r.subject() == null) return null;
        List<?> rows = em.createNativeQuery("""
            select employee_id from client_monitor_assignment
            where instance_country_id=:t and user_subject=:subject and client_id=:client and released_at is null and ends_at>:now
            """).setParameter("t", r.tenant()).setParameter("subject", r.subject()).setParameter("client", clientId)
            .setParameter("now", r.now()).setMaxResults(1).getResultList();
        return rows.isEmpty() ? null : Rows.uuid(rows.getFirst());
    }

    private MonitorAssignment result(ClientRequest r, UUID clientId, UUID employee, String source, Instant at, Instant until) {
        String name = ClientSql.employeeNames(em, r.tenant(), List.of(employee)).get(employee);
        return new MonitorAssignment(clientId, ClientSql.person(employee, name, "Monitorista"), source, at, until,
            load(r.tenant(), Set.of(employee), r.now()).getOrDefault(employee, 0));
    }

    private void lock(UUID tenant) {
        em.createNativeQuery("select 1 from (select pg_advisory_xact_lock(hashtextextended(:k, 0))) x")
            .setParameter("k", "ccc-monitor:" + tenant).getSingleResult();
    }

    /** Puntos visibles del cliente con su Compañía. */
    private Map<UUID, UUID> visiblePoints(ClientRequest r, UUID clientId) {
        Map<UUID, UUID> out = new LinkedHashMap<>();
        for (Object[] x : ClientSql.rows(ClientSql.scoped(em.createNativeQuery("select pt.id, pt.company_id from point pt "
            + ClientSql.POINT_CLIENT + " where cl.id=:client and " + r.scope().points("pt")), r).setParameter("client", clientId)))
            if (x[1] != null) out.put(Rows.uuid(x[0]), Rows.uuid(x[1]));
        return out;
    }

    private Set<UUID> pointMonitors(UUID t, Collection<UUID> points) {
        Set<UUID> out = new HashSet<>();
        if (points.isEmpty()) return out;
        for (Object id : em.createNativeQuery("select distinct employee_id from obsint_point_monitor where instance_country_id=:t and point_id in (:points)")
            .setParameter("t", t).setParameter("points", points).getResultList()) out.add(Rows.uuid(id));
        return out;
    }

    /**
     * Empleados de turno ahora en un puesto de Monitoreo (plan publicado o cerrado; cuenta a quien cubrió el turno), con
     * el fin de ese turno. {@code filter} limita por empleado o por Compañía del puesto con {@code :ids}.
     */
    private Map<UUID, OnShift> onShift(UUID t, String filter, Collection<UUID> ids, Instant now) {
        Map<UUID, OnShift> out = new LinkedHashMap<>();
        if (ids.isEmpty()) return out;
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select e.employee_id, max(s.ends_at)
            from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
            join coordination_post cp on cp.id=s.coordination_post_id and cp.instance_country_id=a.instance_country_id
            join employee_operational_snapshot e on e.employee_id=coalesce(a.actual_employee_id,a.employee_id) and e.instance_country_id=a.instance_country_id
            where a.instance_country_id=:t and a.status<>'REMOVED' and p.status in ('PUBLISHED','CLOSED')
              and cp.post_type='MONITORING' and cp.company_id is not null and s.starts_at<=:now and s.ends_at>:now and
            """ + filter + " group by e.employee_id")
            .setParameter("t", t).setParameter("ids", ids).setParameter("now", now))) {
            UUID employee = Rows.uuid(x[0]);
            out.put(employee, new OnShift(employee, Rows.instant(x[1])));
        }
        return out;
    }

    private boolean stillOnShift(UUID t, UUID employee, Instant now) {
        return !onShift(t, "e.employee_id in (:ids)", Set.of(employee), now).isEmpty();
    }

    private Open open(UUID t, String subject, UUID client) {
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select id, employee_id, source, assigned_at, ends_at from client_monitor_assignment
            where instance_country_id=:t and user_subject=:subject and client_id=:client and released_at is null
            """).setParameter("t", t).setParameter("subject", subject).setParameter("client", client).setMaxResults(1));
        if (rows.isEmpty()) return null;
        Object[] x = rows.getFirst();
        return new Open(Rows.uuid(x[0]), Rows.uuid(x[1]), Rows.text(x[2]), Rows.instant(x[3]), Rows.instant(x[4]));
    }

    private void release(UUID id, String reason, Instant at) {
        em.createNativeQuery("update client_monitor_assignment set released_at=:at, release_reason=:reason where id=:id and released_at is null")
            .setParameter("at", at).setParameter("reason", reason).setParameter("id", id).executeUpdate();
    }

    /** Usuarios asignados ahora a cada monitorista (asignaciones abiertas y no vencidas, en todos los clientes). */
    private Map<UUID, Integer> load(UUID t, Collection<UUID> employees, Instant now) {
        Map<UUID, Integer> out = new HashMap<>();
        if (employees.isEmpty()) return out;
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select employee_id, count(*) from client_monitor_assignment
            where instance_country_id=:t and released_at is null and ends_at>:now and employee_id in (:employees)
            group by employee_id
            """).setParameter("t", t).setParameter("now", now).setParameter("employees", employees)))
            out.put(Rows.uuid(x[0]), ((Number) x[1]).intValue());
        return out;
    }
}
