package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.operations.PostEntity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Datos de la utilización por turno (DEV-01): una sola regla para Recurso Humano y Subutilización.
 *
 * <p>Lee los turnos publicados o cerrados de los agentes (desde {@link UtilizationEngine#LOOKBACK_DAYS} días antes del
 * inicio, solo para ubicar la fase, hasta el fin del período), la rotación de cada puesto, las indisponibilidades
 * activas y los días con plan publicado o cerrado por compañía; y calcula con {@link ShiftUtilization}.
 *
 * <p>Recibe el país y las compañías explícitamente para poder usarse también sin una petición de usuario (cortes
 * automáticos de las 02:00 y 14:00).
 */
@ApplicationScoped
public class UtilizationDataService {
    public static final ZoneId ZONE = ZoneId.of("America/Guayaquil");

    @Inject EntityManager em;

    /** Turno del período, recortado a sus límites. postId: puesto o puesto de coordinación. */
    public record ShiftRow(UUID assignmentId, UUID shiftId, UUID postId, String postName, Instant startsAt, Instant endsAt, double hours) {}
    /** start: inicio del período (00:00 en Ecuador); end: último día incluido; errors: colaboradores que no se pudieron calcular. */
    public record Result(LocalDate start, LocalDate end, Map<UUID,ShiftUtilization.AgentResult> agents, Map<UUID,List<ShiftRow>> shifts,
                         Map<UUID,String> errors) {}

    public Result calculate(UUID tenantId, Set<UUID> companyIds, List<EmployeeOperationalSnapshot> employees, LocalDate start) {
        LocalDate end = start.plusDays(ShiftUtilization.DAYS);
        if (employees.isEmpty() || companyIds.isEmpty()) return new Result(start, end.minusDays(1), Map.of(), Map.of(), Map.of());
        Instant lookFrom = start.minusDays(UtilizationEngine.LOOKBACK_DAYS).atStartOfDay(ZONE).toInstant();
        Instant from = start.atStartOfDay(ZONE).toInstant(), to = end.atStartOfDay(ZONE).toInstant();
        Set<UUID> ids = employees.stream().map(e -> e.employeeId).collect(Collectors.toSet());

        // Turnos efectivos (después de reasignaciones) de planes publicados o cerrados.
        List<Object[]> rows = em.createQuery("select a,s from OperationalAssignmentEntity a "
                + "join ShiftOccurrenceEntity s on s.id=a.shiftOccurrenceId and s.instanceCountryId=a.instanceCountryId "
                + "join AssignmentPlanEntity plan on plan.id=a.assignmentPlanId and plan.instanceCountryId=a.instanceCountryId "
                + "where a.instanceCountryId=:tenant and plan.companyId in :companies and plan.status in ('PUBLISHED','CLOSED') "
                + "and a.status<>'REMOVED' and s.startsAt<:to and s.endsAt>:from "
                + "and coalesce(a.actualEmployeeId,a.employeeId) in :employees", Object[].class)
            .setParameter("tenant", tenantId).setParameter("companies", companyIds)
            .setParameter("to", to).setParameter("from", lookFrom).setParameter("employees", ids).getResultList();
        Map<UUID,List<Object[]>> byEmployee = new HashMap<>();
        Set<UUID> postIds = new HashSet<>(), coordinationIds = new HashSet<>();
        for (Object[] r : rows) {
            OperationalAssignmentEntity a = (OperationalAssignmentEntity) r[0];
            ShiftOccurrenceEntity s = (ShiftOccurrenceEntity) r[1];
            if (s.targetId() == null) continue;
            byEmployee.computeIfAbsent(a.effectiveEmployeeId(), k -> new ArrayList<>()).add(r);
            if (s.coordinationPostId != null) coordinationIds.add(s.coordinationPostId); else postIds.add(s.postId);
        }

        Map<String,ShiftUtilization.Post> posts = posts(tenantId, postIds, coordinationIds);
        Map<UUID,List<EmployeeUnavailabilitySnapshot>> absences = EmployeeUnavailabilitySnapshot.<EmployeeUnavailabilitySnapshot>list(
                "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4", tenantId, ids, to, lookFrom)
            .stream().collect(Collectors.groupingBy(u -> u.employeeId));
        Map<UUID,Set<LocalDate>> published = publishedDays(tenantId, companyIds, start, end);

        Map<UUID,ShiftUtilization.AgentResult> agents = new LinkedHashMap<>();
        Map<UUID,List<ShiftRow>> shiftRows = new HashMap<>();
        Map<UUID,String> errors = new LinkedHashMap<>();
        for (EmployeeOperationalSnapshot e : employees) {
          // Un error de datos de un colaborador no detiene el corte: queda registrado y sin resultado.
          try {
            List<ShiftUtilization.Shift> shifts = new ArrayList<>();
            Map<UUID,ShiftRow> inWindow = new LinkedHashMap<>();
            for (Object[] r : byEmployee.getOrDefault(e.employeeId, List.of())) {
                OperationalAssignmentEntity a = (OperationalAssignmentEntity) r[0];
                ShiftOccurrenceEntity s = (ShiftOccurrenceEntity) r[1];
                shifts.add(new ShiftUtilization.Shift(s.id.toString(), s.targetId().toString(), s.startsAt, s.endsAt, s.localDate));
                Instant f = s.startsAt.isAfter(from) ? s.startsAt : from, t = s.endsAt.isBefore(to) ? s.endsAt : to;
                if (!t.isAfter(f)) continue;
                ShiftUtilization.Post p = posts.get(s.targetId().toString());
                inWindow.putIfAbsent(s.id, new ShiftRow(a.id, s.id, s.targetId(), p == null ? "—" : p.name(), s.startsAt, s.endsAt,
                    Duration.between(f, t).toSeconds() / 3600d));
            }
            List<ShiftUtilization.Unavailability> own = absences.getOrDefault(e.employeeId, List.of()).stream()
                .map(u -> new ShiftUtilization.Unavailability(u.startsAt, u.endsAt)).toList();
            ShiftUtilization.Agent agent = new ShiftUtilization.Agent(e.employeeId.toString(), e.employmentStartDate, null, shifts, own,
                published.getOrDefault(e.companyId, Set.of()));
            agents.put(e.employeeId, ShiftUtilization.calculate(start, ZONE, posts, agent));
            shiftRows.put(e.employeeId, inWindow.values().stream().sorted(Comparator.comparing(ShiftRow::startsAt)).toList());
          } catch (RuntimeException ex) {
            errors.put(e.employeeId, ex.getClass().getSimpleName() + ": " + ex.getMessage());
          }
        }
        return new Result(start, end.minusDays(1), agents, shiftRows, errors);
    }

    /**
     * Rotación de cada puesto: la de su ciclo de planificación o, si no la trae, la regla formato-rotación de Comando.
     * Puesto de coordinación: su propia rotación. observed: formato o FHE fuera de la regla (solo informa).
     */
    private Map<String,ShiftUtilization.Post> posts(UUID tenantId, Set<UUID> postIds, Set<UUID> coordinationIds) {
        Map<String,ShiftUtilization.Post> out = new HashMap<>();
        if (!postIds.isEmpty()) {
            Map<UUID,String> cycles = PostPlanningCycleSnapshot.<PostPlanningCycleSnapshot>list("instanceCountryId=?1 and postId in ?2", tenantId, postIds)
                .stream().collect(Collectors.toMap(c -> c.postId, c -> c.rotationCode, (x, y) -> x));
            for (PostEntity p : PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2", tenantId, postIds)) {
                String rot = cycles.get(p.id);
                if (UtilizationEngine.rotation(rot) == null) rot = UtilizationEngine.rotationFromFormat(p.format);
                boolean observed = rot != null && !UtilizationEngine.validFhe(p.format, rot, p.fhe == null ? null : p.fhe.doubleValue());
                out.put(p.id.toString(), new ShiftUtilization.Post(p.id.toString(), p.code + " · " + p.name, rot, observed));
            }
        }
        if (!coordinationIds.isEmpty())
            for (CoordinationPost c : CoordinationPost.<CoordinationPost>list("instanceCountryId=?1 and id in ?2", tenantId, coordinationIds))
                out.put(c.id.toString(), new ShiftUtilization.Post(c.id.toString(), c.code + " · " + c.name, c.rotation, false));
        return out;
    }

    /** Días del período con plan publicado o cerrado, por compañía. */
    private Map<UUID,Set<LocalDate>> publishedDays(UUID tenantId, Set<UUID> companyIds, LocalDate start, LocalDate end) {
        Map<UUID,Set<LocalDate>> days = new HashMap<>();
        for (AssignmentPlanEntity plan : AssignmentPlanEntity.<AssignmentPlanEntity>list(
                "instanceCountryId=?1 and companyId in ?2 and status in ('PUBLISHED','CLOSED') and weekStart>?3 and weekStart<?4",
                tenantId, companyIds, start.minusDays(7), end))
            for (int i = 0; i < 7; i++) {
                LocalDate d = plan.weekStart.plusDays(i);
                if (!d.isBefore(start) && d.isBefore(end)) days.computeIfAbsent(plan.companyId, k -> new TreeSet<>()).add(d);
            }
        return days;
    }
}
