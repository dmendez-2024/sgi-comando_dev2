package com.cajamarca.sgi.comando.draw;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Sorteo automático de puestos por punto y relevo.
 *
 * <p>Reglas: aplica solo a relevos que empiezan después de guardar la configuración; redistribuye a los agentes
 * ya planificados entre las plazas ocupadas de los puestos participantes; escribe el resultado sobre
 * {@code actual_employee_id} (el snapshot publicado y el agente original no cambian); un resultado por punto y
 * relevo (UNIQUE + bloqueo del punto); todo en una sola transacción.
 */
@ApplicationScoped
public class PositionDrawService {
    private static final Logger LOG = Logger.getLogger(PositionDrawService.class);
    static final String ACTOR = "SISTEMA:SORTEO";
    /** Igual a OperatorAssignmentWindow.EARLY_ENTRY: desde ahí el agente ya puede entrar a su puesto. */
    static final Duration EARLY_ENTRY = Duration.ofMinutes(59);
    /** Si el sorteo no se resolvió, el runtime del Operador deja de esperarlo a esta distancia del relevo. */
    static final Duration GATE_RELEASE = Duration.ofMinutes(30);

    /** PENDIENTE DE GERENCIA: anticipación exacta. Debe ser mayor que la entrada anticipada (59 min). */
    @ConfigProperty(name = "sgi.draw.lead-minutes", defaultValue = "120") int leadMinutes;

    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject AssignmentRolePolicy roles;
    @Inject PointResponsibilityService responsibilities;
    private final SecureRandom random = new SecureRandom();

    public enum Outcome { APPLIED, SKIPPED, RETRY, NOTHING }
    public record Group(UUID pointId, String relevoKey) {}
    public record ConfigDto(UUID pointId, boolean enabled, Instant enabledAt, int version, List<UUID> postIds, String updatedBy) {}

    /** Mismo relevo = misma fecha local y mismo código de turno (PENDIENTE DE GERENCIA: criterio definitivo). */
    public static String relevoKey(ShiftOccurrenceEntity s) {
        return s.localDate != null && s.shiftCode != null ? s.localDate + ":" + s.shiftCode : "TS:" + s.startsAt.toEpochMilli();
    }

    // ---------------------------------------------------------------- configuración

    public ConfigDto config(UUID pointId) {
        UUID ic = tenant.instanceCountryId();
        DrawEntities.Config c = DrawEntities.Config.find("instanceCountryId=?1 and pointId=?2", ic, pointId).firstResult();
        List<UUID> posts = DrawEntities.ParticipantPost.<DrawEntities.ParticipantPost>list("instanceCountryId=?1 and pointId=?2", ic, pointId)
            .stream().map(p -> p.postId).sorted().toList();
        if (c == null) return new ConfigDto(pointId, false, null, 0, posts, null);
        return new ConfigDto(pointId, c.enabled, c.enabledAt, c.version, posts, c.updatedBy);
    }

    /** Sin configuración previa = apagado. Cada guardado con el sorteo activo reinicia el corte del turno en curso. */
    @Transactional
    public ConfigDto saveConfig(UUID pointId, boolean enabled, Collection<UUID> requestedPosts, String actor) {
        UUID ic = tenant.instanceCountryId();
        // Se carga dentro de la transacción: bloquear una entidad desprendida falla.
        PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", pointId, ic).firstResult();
        if (point == null) throw new jakarta.ws.rs.NotFoundException("Punto no encontrado");
        em.lock(point, LockModeType.PESSIMISTIC_WRITE);
        Set<UUID> postIds = new LinkedHashSet<>(requestedPosts == null ? List.of() : requestedPosts);
        if (!postIds.isEmpty()) {
            Set<UUID> valid = PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId=?2 and id in ?3", ic, point.id, postIds)
                .stream().filter(p -> "ACTIVE".equalsIgnoreCase(p.commercialStatus)).map(p -> p.id).collect(Collectors.toSet());
            if (!valid.containsAll(postIds)) throw new IllegalArgumentException("Hay puestos que no pertenecen al punto o no están activos.");
        }
        if (enabled && postIds.size() < 2) throw new IllegalArgumentException("Selecciona al menos dos puestos participantes.");
        DrawEntities.Config c = DrawEntities.Config.find("instanceCountryId=?1 and pointId=?2", ic, point.id).firstResult();
        if (c == null) {
            c = new DrawEntities.Config(); c.instanceCountryId = ic; c.pointId = point.id; c.version = 0; c.enabled = false;
        }
        c.enabled = enabled; c.version++; c.updatedBy = actor;
        c.enabledAt = enabled ? Instant.now() : c.enabledAt;
        c.persist();
        DrawEntities.ParticipantPost.delete("instanceCountryId=?1 and pointId=?2", ic, point.id);
        for (UUID postId : postIds) {
            DrawEntities.ParticipantPost p = new DrawEntities.ParticipantPost();
            p.instanceCountryId = ic; p.pointId = point.id; p.postId = postId; p.persist();
        }
        em.flush();
        return config(point.id);
    }

    // ---------------------------------------------------------------- descubrimiento y ejecución

    /** Relevos con el sorteo habilitado, dentro de la anticipación y sin resultado todavía. */
    @Transactional
    public List<Group> dueGroups(Instant now) {
        UUID ic = tenant.instanceCountryId();
        List<Group> out = new ArrayList<>();
        for (DrawEntities.Config c : DrawEntities.Config.<DrawEntities.Config>list("instanceCountryId=?1 and enabled=true", ic)) {
            Set<UUID> postIds = participants(ic, c.pointId);
            if (postIds.size() < 2) continue;
            Instant from = c.enabledAt != null && c.enabledAt.isAfter(now) ? c.enabledAt : now;
            Set<String> keys = ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
                "instanceCountryId=?1 and required=true and postId in ?2 and startsAt>?3 and startsAt>?4 and startsAt<=?5",
                ic, postIds, now, from, now.plus(Duration.ofMinutes(leadMinutes))).stream()
                .map(PositionDrawService::relevoKey).collect(Collectors.toCollection(TreeSet::new));
            for (String key : keys)
                if (ShiftDrawLookup.count(ic, c.pointId, key) == 0) out.add(new Group(c.pointId, key));
        }
        return out;
    }

    /** Una transacción por punto y relevo. RETRY = condición transitoria, se reintenta en el siguiente ciclo. */
    @Transactional
    public Outcome execute(UUID pointId, String key, Instant now) {
        UUID ic = tenant.instanceCountryId();
        PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", pointId, ic).firstResult();
        if (point == null) return Outcome.NOTHING;
        em.lock(point, LockModeType.PESSIMISTIC_WRITE);          // serializa ejecuciones, reintentos y nodos concurrentes
        if (ShiftDrawLookup.count(ic, pointId, key) > 0) return Outcome.NOTHING;
        DrawEntities.Config cfg = DrawEntities.Config.find("instanceCountryId=?1 and pointId=?2", ic, pointId).firstResult();
        if (cfg == null || !cfg.enabled || !"ACTIVE".equalsIgnoreCase(point.status)) return Outcome.NOTHING;
        Set<UUID> postIds = PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId=?2 and id in ?3", ic, pointId, participants(ic, pointId))
            .stream().filter(p -> "ACTIVE".equalsIgnoreCase(p.commercialStatus)).map(p -> p.id).collect(Collectors.toSet());
        Instant floor = cfg.enabledAt != null && cfg.enabledAt.isAfter(now) ? cfg.enabledAt : now;
        List<ShiftOccurrenceEntity> shifts = postIds.isEmpty() ? List.of() : ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and required=true and postId in ?2 and startsAt>?3 and startsAt<=?4 order by startsAt",
            ic, postIds, floor, now.plus(Duration.ofHours(48))).stream().filter(s -> key.equals(relevoKey(s))).toList();
        if (shifts.isEmpty()) return Outcome.NOTHING;
        Instant start = shifts.get(0).startsAt;

        Attempt attempt = attempt(point, shifts, postIds.size());
        if (attempt.reason == null) {
            apply(point, cfg, key, start, attempt, now);
            return Outcome.APPLIED;
        }
        LOG.infof("Sorteo no aplicado punto=%s relevo=%s motivo=%s", pointId, key, attempt.reason);
        if (now.isBefore(start.minus(EARLY_ENTRY))) return Outcome.RETRY;
        // Llegó el límite (el agente ya puede entrar): se cierra el relevo conservando la planificación.
        DrawEntities.Draw d = newDraw(point, key, attempt.plan, "SKIPPED", attempt.reason, start, cfg.version, attempt.assignments.size(), now);
        d.persist();
        return Outcome.SKIPPED;
    }

    /** El runtime del Operador no entrega la asignación de un relevo mientras su sorteo siga pendiente. */
    public boolean isPending(ShiftOccurrenceEntity shift, Instant now) {
        if (shift == null || shift.postId == null || !now.isBefore(shift.startsAt.minus(GATE_RELEASE))) return false;
        UUID ic = shift.instanceCountryId;
        PostEntity post = PostEntity.find("id=?1 and instanceCountryId=?2", shift.postId, ic).firstResult();
        if (post == null) return false;
        DrawEntities.Config c = DrawEntities.Config.find("instanceCountryId=?1 and pointId=?2", ic, post.pointId).firstResult();
        if (c == null || !c.enabled || (c.enabledAt != null && !shift.startsAt.isAfter(c.enabledAt))) return false;
        if (DrawEntities.ParticipantPost.count("instanceCountryId=?1 and pointId=?2 and postId=?3", ic, post.pointId, post.id) == 0) return false;
        return ShiftDrawLookup.count(ic, post.pointId, relevoKey(shift)) == 0;
    }

    // ---------------------------------------------------------------- núcleo

    private record Attempt(String reason, AssignmentPlanEntity plan, List<OperationalAssignmentEntity> assignments,
                           Map<UUID, ShiftOccurrenceEntity> shiftById, int[] match) {}

    private Attempt attempt(PointEntity point, List<ShiftOccurrenceEntity> shifts, int participatingPosts) {
        UUID ic = tenant.instanceCountryId();
        Map<UUID, ShiftOccurrenceEntity> shiftById = shifts.stream().collect(Collectors.toMap(s -> s.id, s -> s));
        List<OperationalAssignmentEntity> found = OperationalAssignmentEntity.list(
            "instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2", ic, shiftById.keySet());
        Set<UUID> planIds = found.stream().map(a -> a.assignmentPlanId).collect(Collectors.toSet());
        if (planIds.isEmpty()) return fail("SIN_ASIGNACIONES_PUBLICADAS", null, List.of(), shiftById);
        if (planIds.size() > 1) return fail("VARIOS_PLANES_EN_EL_RELEVO", null, List.of(), shiftById);
        AssignmentPlanEntity plan = AssignmentPlanEntity.find("id=?1 and instanceCountryId=?2", planIds.iterator().next(), ic).firstResult();
        if (plan == null || !"PUBLISHED".equals(plan.status)) return fail("PLAN_NO_PUBLICADO", plan, List.of(), shiftById);
        em.refresh(plan, LockModeType.PESSIMISTIC_WRITE);
        if (!"PUBLISHED".equals(plan.status)) return fail("PLAN_NO_PUBLICADO", plan, List.of(), shiftById);
        found.forEach(a -> em.refresh(a));
        List<OperationalAssignmentEntity> slots = found.stream().filter(a -> a.status != null && !"REMOVED".equals(a.status) && a.effectiveEmployeeId() != null)
            .sorted(Comparator.comparing((OperationalAssignmentEntity a) -> shiftById.get(a.shiftOccurrenceId).startsAt).thenComparing(a -> a.id)).toList();
        if (participatingPosts < 2 || slots.size() < 2) return fail("PLAZAS_INSUFICIENTES", plan, slots, shiftById);

        boolean[][] compat = compatibility(point, plan, slots, shiftById);
        Optional<int[]> match = DrawMatcher.match(compat, random);
        if (match.isEmpty()) return fail("SIN_DISTRIBUCION_VALIDA", plan, slots, shiftById);
        return new Attempt(null, plan, slots, shiftById, match.get());
    }

    private static Attempt fail(String reason, AssignmentPlanEntity plan, List<OperationalAssignmentEntity> slots, Map<UUID, ShiftOccurrenceEntity> shifts) {
        return new Attempt(reason, plan, slots, shifts, null);
    }

    /**
     * compat[i][j]: el agente de la plaza i puede ocupar la plaza j. Se valida contra el estado posterior al sorteo:
     * los turnos que participan se ignoran como "otros turnos" del agente porque dejarán de ser suyos.
     */
    private boolean[][] compatibility(PointEntity point, AssignmentPlanEntity plan, List<OperationalAssignmentEntity> slots, Map<UUID, ShiftOccurrenceEntity> shiftById) {
        UUID ic = tenant.instanceCountryId();
        int n = slots.size();
        Set<UUID> employeeIds = slots.stream().map(OperationalAssignmentEntity::effectiveEmployeeId).collect(Collectors.toSet());
        Map<UUID, EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list(
            "instanceCountryId=?1 and employeeId in ?2", ic, employeeIds).stream().collect(Collectors.toMap(e -> e.employeeId, e -> e, (a, b) -> a));
        Set<UUID> withTransfer = EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list("instanceCountryId=?1 and employeeId in ?2 and status in ?3",
            ic, employeeIds, List.of("PENDING_ACCEPTANCE", "ACCEPTED_PENDING_EFFECTIVE")).stream().map(t -> t.employeeId).collect(Collectors.toSet());
        Instant min = slots.stream().map(a -> shiftById.get(a.shiftOccurrenceId).startsAt).min(Comparator.naturalOrder()).orElseThrow();
        Instant max = slots.stream().map(a -> shiftById.get(a.shiftOccurrenceId).endsAt).max(Comparator.naturalOrder()).orElseThrow();
        Instant from = min.minus(Duration.ofHours(36)), to = max.plus(Duration.ofHours(36));
        List<EmployeeUnavailabilitySnapshot> unavailability = EmployeeUnavailabilitySnapshot.list(
            "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4", ic, employeeIds, max, min);
        Set<UUID> drawShiftIds = shiftById.keySet();
        Map<UUID, ShiftOccurrenceEntity> nearby = ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and startsAt<=?2 and endsAt>=?3", ic, to, from).stream()
            .filter(s -> !drawShiftIds.contains(s.id)).collect(Collectors.toMap(s -> s.id, s -> s));
        Map<UUID, List<ShiftOccurrenceEntity>> otherShifts = new HashMap<>();
        if (!nearby.isEmpty()) {
            for (OperationalAssignmentEntity a : OperationalAssignmentEntity.<OperationalAssignmentEntity>list(
                "instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2 and coalesce(actualEmployeeId,employeeId) in ?3",
                ic, nearby.keySet(), employeeIds))
                otherShifts.computeIfAbsent(a.effectiveEmployeeId(), k -> new ArrayList<>()).add(nearby.get(a.shiftOccurrenceId));
        }
        boolean[][] compat = new boolean[n][n];
        for (int i = 0; i < n; i++) {
            UUID emp = slots.get(i).effectiveEmployeeId();
            EmployeeOperationalSnapshot e = employees.get(emp);
            boolean eligible = e != null && Objects.equals(e.companyId, plan.companyId) && Objects.equals(e.companyId, point.companyId)
                && "ACTIVE".equals(e.employmentStatus) && roles.isAssignable(e.roleCode) && !withTransfer.contains(emp);
            for (int j = 0; j < n; j++) {
                if (!eligible) continue;
                ShiftOccurrenceEntity target = shiftById.get(slots.get(j).shiftOccurrenceId);
                boolean blocked = unavailability.stream().anyMatch(u -> u.employeeId.equals(emp) && u.startsAt.isBefore(target.endsAt) && u.endsAt.isAfter(target.startsAt));
                if (!blocked) for (ShiftOccurrenceEntity other : otherShifts.getOrDefault(emp, List.of())) {
                    boolean overlap = other.startsAt.isBefore(target.endsAt) && other.endsAt.isAfter(target.startsAt);
                    boolean consecutive = other.endsAt.equals(target.startsAt) || target.endsAt.equals(other.startsAt);
                    if (overlap || consecutive) { blocked = true; break; }
                }
                compat[i][j] = !blocked;
            }
        }
        return compat;
    }

    private void apply(PointEntity point, DrawEntities.Config cfg, String key, Instant start, Attempt a, Instant now) {
        UUID ic = tenant.instanceCountryId();
        DrawEntities.Draw draw = newDraw(point, key, a.plan, "APPLIED", null, start, cfg.version, a.assignments.size(), now);
        draw.persist();
        List<OperationalAssignmentEntity> slots = a.assignments;
        UUID[] before = slots.stream().map(OperationalAssignmentEntity::effectiveEmployeeId).toArray(UUID[]::new);
        for (int i = 0; i < slots.size(); i++) {
            int j = a.match[i];
            OperationalAssignmentEntity from = slots.get(i), target = slots.get(j);
            ShiftOccurrenceEntity fromShift = a.shiftById.get(from.shiftOccurrenceId), toShift = a.shiftById.get(target.shiftOccurrenceId);
            DrawEntities.Entry e = new DrawEntities.Entry();
            e.instanceCountryId = ic; e.drawId = draw.id; e.employeeId = before[i];
            e.fromShiftId = fromShift.id; e.fromPostId = fromShift.postId; e.toShiftId = toShift.id; e.toPostId = toShift.postId;
            e.assignmentId = target.id; e.persist();
        }
        for (int i = 0; i < slots.size(); i++) {
            int j = a.match[i];
            if (i == j) continue;                               // conserva su puesto por azar: sin cambio en la asignación
            OperationalAssignmentEntity target = slots.get(j);
            target.actualEmployeeId = before[i]; target.status = "REASSIGNED";
            target.actualAssignedByUsername = ACTOR; target.actualAssignedAt = now;
            target.reassignmentReason = "Sorteo automático de puestos";
            AssignmentEventEntity ev = new AssignmentEventEntity();
            ev.instanceCountryId = ic; ev.assignmentPlanId = a.plan.id; ev.assignmentId = target.id;
            ev.shiftOccurrenceId = target.shiftOccurrenceId; ev.eventType = "POSITION_DRAW_APPLIED";
            ev.originalEmployeeId = before[j]; ev.newEmployeeId = before[i]; ev.actorUsername = ACTOR;
            ev.reason = "Sorteo automático de puestos";
            ev.payloadJson = json(Map.of("drawId", draw.id, "relevoKey", key, "pointId", point.id));
            ev.occurredAt = now; ev.persist();
        }
        em.flush();
        responsibilities.synchronizeAfterRelease(a.plan, ACTOR);
    }

    private DrawEntities.Draw newDraw(PointEntity point, String key, AssignmentPlanEntity plan, String status, String reason,
                                      Instant start, Integer version, int slots, Instant now) {
        DrawEntities.Draw d = new DrawEntities.Draw();
        d.instanceCountryId = tenant.instanceCountryId(); d.pointId = point.id; d.relevoKey = key;
        d.assignmentPlanId = plan == null ? null : plan.id; d.status = status; d.reason = reason;
        d.executedAt = now; d.relevoStartsAt = start; d.configVersion = version; d.slotCount = slots; d.executedBy = ACTOR;
        return d;
    }

    private Set<UUID> participants(UUID ic, UUID pointId) {
        return DrawEntities.ParticipantPost.<DrawEntities.ParticipantPost>list("instanceCountryId=?1 and pointId=?2", ic, pointId)
            .stream().map(p -> p.postId).collect(Collectors.toSet());
    }

    private String json(Object o) {
        try { return mapper.writeValueAsString(o); } catch (JsonProcessingException e) { throw new IllegalStateException("No se pudo auditar el sorteo", e); }
    }

    /** Conteo de resultados definitivos por punto y relevo. */
    static final class ShiftDrawLookup {
        private ShiftDrawLookup() {}
        static long count(UUID ic, UUID pointId, String key) {
            return DrawEntities.Draw.count("instanceCountryId=?1 and pointId=?2 and relevoKey=?3", ic, pointId, key);
        }
    }
}
