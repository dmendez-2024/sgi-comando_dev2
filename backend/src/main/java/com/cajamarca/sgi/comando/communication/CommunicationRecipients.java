package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.assignments.AssignmentRolePolicy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.text.Normalizer;
import java.time.Instant;
import java.util.*;

/**
 * Destinatarios de Comunicación: todos los empleados activos de la compañía (o de varias compañías) con cargo de Agente
 * o Supervisor de Seguridad, Escolta Líder, Monitor o Coordinador, cada uno con su etiqueta de turno (EN_TURNO /
 * FUERA_DE_TURNO) y su punto y puesto de referencia.
 * <p>Supervisor: cargo de Supervisor de Seguridad, o turno de referencia en un puesto de coordinación (salvo el Monitor y
 * el Coordinador, que nunca cuentan como supervisores).
 * <p>Filtros de cliente, punto y puesto: el agente entra por su referencia. El supervisor (turno en un puesto de
 * coordinación) entra sin filtro de punto ni de puesto; con filtro de punto o de cliente, solo si su ruta de supervisión
 * de referencia cubre ese punto o cliente; con filtro de puesto, nunca.
 */
@ApplicationScoped
public class CommunicationRecipients {
    public static final String SHIFT_ALL = "ALL", SHIFT_ON = "ON", SHIFT_OFF = "OFF";

    @Inject EntityManager em;
    @Inject CommunicationShifts shifts;
    @Inject AssignmentRolePolicy roles;

    public record Filter(UUID clientId, UUID pointId, UUID postId, String shift, String query) {
        public static Filter none() { return new Filter(null, null, null, SHIFT_ALL, null); }
        boolean empty() { return clientId == null && pointId == null && postId == null; }
    }

    public record Recipient(UUID employeeId, Long personaId, String fullName, String role, boolean supervisor,
                            UUID clientId, UUID pointId, String pointName, UUID postId, String postName,
                            String coordinationPostName, UUID assignmentId, boolean onShift,
                            Instant shiftStartsAt, Instant shiftEndsAt, UUID companyId) {
        public boolean reachable() { return personaId != null; }
        public String shiftStatus() { return onShift ? CommunicationShifts.ON_SHIFT : CommunicationShifts.OFF_SHIFT; }
    }

    record Employee(UUID employeeId, Long personaId, String fullName, String roleCode, UUID companyId) {}

    /** Empleados activos de la compañía que son Agente, Supervisor, Escolta Líder, Monitor o Coordinador, con su turno de referencia y el filtro. */
    public List<Recipient> list(UUID tenant, UUID companyId, Filter filter, Instant now) {
        return list(tenant, Set.of(companyId), filter, now);
    }

    /** Lo mismo para varias compañías (p. ej. todas las del alcance del usuario cuando la web no envía compañía). */
    public List<Recipient> list(UUID tenant, Collection<UUID> companies, Filter filter, Instant now) {
        Filter f = filter == null ? Filter.none() : filter;
        if (companies == null || companies.isEmpty()) return List.of();
        List<Employee> employees = employees(tenant, companies);
        if (employees.isEmpty()) return List.of();
        Map<UUID, CommunicationShifts.Reference> refs = shifts.references(tenant, employees.stream().map(Employee::employeeId).toList(), now);
        Set<UUID> routes = new HashSet<>();
        refs.values().forEach(r -> { if (r.coordination() && r.routeId() != null) routes.add(r.routeId()); });
        Map<UUID, CommunicationShifts.RouteCoverage> coverage = (f.pointId() != null || f.clientId() != null)
            ? shifts.routeCoverage(tenant, routes) : Map.of();
        String query = normalize(f.query());
        List<Recipient> out = new ArrayList<>();
        for (Employee e : employees) {
            CommunicationShifts.Reference ref = refs.get(e.employeeId());
            boolean supervisor = supervisor(e.roleCode(), ref);
            Recipient r = ref == null
                ? new Recipient(e.employeeId(), e.personaId(), e.fullName(), e.roleCode(), supervisor, null, null, null, null, null, null, null, false, null, null, e.companyId())
                : new Recipient(e.employeeId(), e.personaId(), e.fullName(), e.roleCode(), supervisor,
                    ref.clientId(), ref.pointId(), ref.pointName(), ref.postId(), ref.postName(), ref.coordinationPostName(),
                    ref.assignmentId(), ref.onShift(), ref.startsAt(), ref.endsAt(), e.companyId());
            if (!matches(r, ref, f, coverage)) continue;
            if (SHIFT_ON.equals(f.shift()) && !r.onShift()) continue;
            if (SHIFT_OFF.equals(f.shift()) && r.onShift()) continue;
            if (query != null && !nameKey(r.fullName()).contains(query)) continue;
            out.add(r);
        }
        out.sort(Comparator.comparing((Recipient r) -> !r.onShift()).thenComparing(r -> nameKey(r.fullName())));
        return out;
    }

    /** Destinatario concreto de la compañía (sin filtros); null si no es empleado activo elegible. */
    public Recipient one(UUID tenant, UUID companyId, UUID employeeId, Instant now) {
        return list(tenant, companyId, Filter.none(), now).stream().filter(r -> r.employeeId().equals(employeeId)).findFirst().orElse(null);
    }

    static boolean matches(Recipient r, CommunicationShifts.Reference ref, Filter f, Map<UUID, CommunicationShifts.RouteCoverage> coverage) {
        if (f.empty()) return true;
        boolean coordination = ref != null && ref.coordination();
        if (coordination) {
            if (f.postId() != null) return false;
            CommunicationShifts.RouteCoverage c = ref.routeId() == null ? null : coverage.get(ref.routeId());
            if (c == null) return false;
            if (f.pointId() != null && !c.points().contains(f.pointId())) return false;
            return f.clientId() == null || c.clients().contains(f.clientId());
        }
        if (f.clientId() != null && !f.clientId().equals(r.clientId())) return false;
        if (f.pointId() != null && !f.pointId().equals(r.pointId())) return false;
        return f.postId() == null || f.postId().equals(r.postId());
    }

    @SuppressWarnings("unchecked")
    List<Employee> employees(UUID tenant, Collection<UUID> companies) {
        List<Object[]> rows = em.createNativeQuery("""
            select distinct on (e.employee_id) e.employee_id,e.persona_id,e.full_name,e.role_code,e.company_id
            from employee_operational_snapshot e
            where e.instance_country_id=:tenant and e.company_id in (:companies) and e.employment_status='ACTIVE'
            order by e.employee_id,e.updated_from_source_at desc
            """).setParameter("tenant", tenant).setParameter("companies", new ArrayList<>(companies)).getResultList();
        List<Employee> out = new ArrayList<>();
        for (Object[] r : rows) {
            String role = (String) r[3];
            if (!eligible(role)) continue;
            out.add(new Employee(CommunicationShifts.uuid(r[0]), r[1] == null ? null : ((Number) r[1]).longValue(), (String) r[2], role, CommunicationShifts.uuid(r[4])));
        }
        return out;
    }

    /** Cargos que reciben Comunicación: Agente, Supervisor, Escolta Líder, Monitor y Coordinador. */
    boolean eligible(String roleCode) {
        return roles.matchesRequiredRole("AGENTE_SEGURIDAD", roleCode) || roles.matchesRequiredRole("SUPERVISOR_SEGURIDAD", roleCode)
            || roles.matchesRequiredRole("ESCOLTA_SEGURIDAD", roleCode) || roles.matchesRequiredRole("MONITOR", roleCode)
            || coordinator(roleCode);
    }

    /**
     * Supervisor por cargo, o por turno en un puesto de coordinación. El Monitor también trabaja en puestos de coordinación
     * (de tipo monitoreo) y el Coordinador no supervisa rutas: ninguno cuenta como supervisor salvo que su cargo lo sea.
     */
    boolean supervisor(String roleCode, CommunicationShifts.Reference ref) {
        if (roles.matchesRequiredRole("SUPERVISOR_SEGURIDAD", roleCode)) return true;
        if (roles.matchesRequiredRole("MONITOR", roleCode) || coordinator(roleCode)) return false;
        return ref != null && ref.coordination();
    }

    /** Coordinador de Compañía: cargo de DHO que contiene "coordinador" (mismo criterio que los responsables de Compañía). */
    static boolean coordinator(String roleCode) {
        String role = normalize(roleCode);
        return role != null && role.contains("coordinador");
    }

    static String nameKey(String value) { return Objects.requireNonNullElse(normalize(value), ""); }

    static String normalize(String value) {
        if (value == null || value.isBlank()) return null;
        return Normalizer.normalize(value.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }
}
