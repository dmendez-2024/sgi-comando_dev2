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
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Sorteo automático de puestos por punto y día.
 *
 * <p>Reglas: se ejecuta una vez por punto y día, {@code sgi.draw.lead-minutes} (60 por defecto) antes del primer turno de
 * ese día, y solo en días cuyo primer turno es posterior a guardar la configuración. Toma las asignaciones que el
 * coordinador ya dejó hechas para ese día y reparte al azar las personas entre los puestos del punto: el horario se queda
 * en el puesto y solo cambia quien lo cubre; cada persona ocupa un único puesto durante el día y el intercambio es entre
 * turnos del mismo tipo (diurno con diurno, nocturno con nocturno), y todo agente sorteado cambia de puesto: nadie queda donde estaba. Cada cambio queda como reasignación posterior a la
 * publicación; el plan publicado no se modifica. Un resultado por punto y día (UNIQUE + bloqueo del punto); todo en una
 * sola transacción.
 */
@ApplicationScoped
public class PositionDrawService {
    private static final Logger LOG = Logger.getLogger(PositionDrawService.class);
    static final String ACTOR = "SISTEMA:SORTEO";
    /**
     * Si el sorteo no se resolvió a esta distancia del primer turno del día, se cierra conservando la planificación
     * y el runtime del Operador deja de esperarlo. Entre la anticipación (60 min) y este límite se reintenta cada minuto.
     */
    static final Duration GATE_RELEASE = Duration.ofMinutes(30);

    /** El sorteo diario corre esta cantidad de minutos antes del primer turno del día. */
    @ConfigProperty(name = "sgi.draw.lead-minutes", defaultValue = "60") int leadMinutes;

    @Inject TenantContext tenant;
    @Inject AssignmentOverlapGuard overlapGuard;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject AssignmentRolePolicy roles;
    @Inject PointResponsibilityService responsibilities;
    @Inject AssignmentPublicationService publications;
    private final SecureRandom random = new SecureRandom();

    public enum Outcome { APPLIED, SKIPPED, RETRY, NOTHING }
    public record Group(UUID pointId, String relevoKey) {}
    public record HistoryDto(UUID id, boolean enabled, String reason, int postCount, String changedBy, Instant changedAt) {}
    public record ConfigDto(UUID pointId, boolean enabled, Instant enabledAt, int version, List<UUID> postIds, String updatedBy) {}

    /** Mismo relevo = misma fecha local y mismo código de turno (PENDIENTE DE GERENCIA: criterio definitivo). */
    public static String relevoKey(ShiftOccurrenceEntity s) {
        return s.localDate != null && s.shiftCode != null ? s.localDate + ":" + s.shiftCode : "TS:" + s.startsAt.toEpochMilli();
    }

    /** Día del turno (fecha local del turno). */
    static LocalDate dayOf(ShiftOccurrenceEntity s) {
        return s.localDate != null ? s.localDate : LocalDate.ofInstant(s.startsAt, ZoneOffset.UTC);
    }

    /** Clave del sorteo: una por punto y día. */
    public static String dayKey(LocalDate day) { return "D:" + day; }

    /** Turnos obligatorios de los puestos participantes en el día, por hora de inicio. */
    private List<ShiftOccurrenceEntity> dayShifts(UUID ic, Collection<UUID> postIds, LocalDate day) {
        if (postIds.isEmpty()) return List.of();
        return ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and required=true and postId in ?2 and localDate=?3 order by startsAt", ic, postIds, day);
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
    public ConfigDto saveConfig(UUID pointId, boolean enabled, Collection<UUID> requestedPosts, String actor, String reason) {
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
        boolean flipped = c.enabled != enabled;
        String why = reason == null ? "" : reason.trim();
        if (flipped && why.length() < 10) throw new IllegalArgumentException(
            "Escribe la justificación de por qué " + (enabled ? "activas" : "desactivas") + " el sorteo (mínimo 10 caracteres).");
        c.enabled = enabled; c.version++; c.updatedBy = actor;
        c.enabledAt = enabled ? Instant.now() : c.enabledAt;
        c.persist();
        DrawEntities.ParticipantPost.delete("instanceCountryId=?1 and pointId=?2", ic, point.id);
        for (UUID postId : postIds) {
            DrawEntities.ParticipantPost p = new DrawEntities.ParticipantPost();
            p.instanceCountryId = ic; p.pointId = point.id; p.postId = postId; p.persist();
        }
        if (flipped) {
            DrawEntities.ConfigHistory h = new DrawEntities.ConfigHistory();
            h.instanceCountryId = ic; h.pointId = point.id; h.enabled = enabled; h.reason = why;
            h.postCount = postIds.size(); h.changedBy = actor; h.persist();
        }
        em.flush();
        return config(point.id);
    }

    /** Quién activó o desactivó el sorteo del punto, cuándo y con qué justificación (más reciente primero). */
    public List<HistoryDto> history(UUID pointId) {
        return DrawEntities.ConfigHistory.<DrawEntities.ConfigHistory>list("instanceCountryId=?1 and pointId=?2 order by createdAt desc",
            tenant.instanceCountryId(), pointId).stream()
            .map(h -> new HistoryDto(h.id, h.enabled, h.reason, h.postCount, h.changedBy, h.createdAt)).toList();
    }

    // ---------------------------------------------------------------- descubrimiento y ejecución

    /** Días con el sorteo habilitado cuyo primer turno entró en la anticipación y que aún no tienen resultado. */
    @Transactional
    public List<Group> dueGroups(Instant now) {
        UUID ic = tenant.instanceCountryId();
        Instant horizon = now.plus(Duration.ofMinutes(leadMinutes));
        List<Group> out = new ArrayList<>();
        for (DrawEntities.Config c : DrawEntities.Config.<DrawEntities.Config>list("instanceCountryId=?1 and enabled=true", ic)) {
            Set<UUID> postIds = participants(ic, c.pointId);
            if (postIds.size() < 2) continue;
            Set<LocalDate> days = ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
                "instanceCountryId=?1 and required=true and postId in ?2 and startsAt>?3 and startsAt<=?4", ic, postIds, now, horizon)
                .stream().map(PositionDrawService::dayOf).collect(Collectors.toCollection(TreeSet::new));
            for (LocalDate day : days) {
                Instant first = dayShifts(ic, postIds, day).stream().map(s -> s.startsAt).min(Comparator.naturalOrder()).orElse(null);
                if (first == null || !first.isAfter(now) || first.isAfter(horizon)) continue;     // solo el primer turno del día dispara
                if (c.enabledAt != null && !first.isAfter(c.enabledAt)) continue;               // el día ya había empezado al activar
                if (ShiftDrawLookup.count(ic, c.pointId, dayKey(day)) == 0) out.add(new Group(c.pointId, dayKey(day)));
            }
        }
        return out;
    }

    /** Los turnos asignados de un puesto y tipo de turno en el día, todos a una misma persona (el "puesto-horario" que se sortea). */
    private record Block(UUID employeeId, UUID postId, String shiftCode, List<ShiftOccurrenceEntity> slots, List<OperationalAssignmentEntity> assignments) {}
    /** La persona del bloque `from` pasa a ocupar el puesto-horario del bloque `to` (el horario se queda en el puesto; cambia la persona). */
    private record Move(Block from, Block to) {}

        /** Una transacción por punto y día. RETRY = condición transitoria, se reintenta en el siguiente ciclo. */
    @Transactional
    public Outcome execute(UUID pointId, String key, Instant now) {
        UUID ic = tenant.instanceCountryId();
        if (key == null || !key.startsWith("D:")) return Outcome.NOTHING;
        LocalDate day;
        try { day = LocalDate.parse(key.substring(2)); } catch (RuntimeException e) { return Outcome.NOTHING; }
        LocalDate week = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));   // el plan de asignación es semanal
        PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", pointId, ic).firstResult();
        if (point == null) return Outcome.NOTHING;
        AssignmentPlanEntity plan = AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3", ic, point.companyId, week).firstResult();
        if(plan!=null)em.refresh(plan,LockModeType.PESSIMISTIC_WRITE);
        em.lock(point, LockModeType.PESSIMISTIC_WRITE);          // serializa ejecuciones, reintentos y nodos concurrentes
        if (ShiftDrawLookup.count(ic, pointId, key) > 0) return Outcome.NOTHING;
        DrawEntities.Config cfg = DrawEntities.Config.find("instanceCountryId=?1 and pointId=?2", ic, pointId).firstResult();
        if (cfg == null || !cfg.enabled || !"ACTIVE".equalsIgnoreCase(point.status)) return Outcome.NOTHING;
        Set<UUID> postIds = PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId=?2 and id in ?3", ic, pointId, participants(ic, pointId))
            .stream().filter(p -> "ACTIVE".equalsIgnoreCase(p.commercialStatus)).map(p -> p.id).collect(Collectors.toSet());
        List<ShiftOccurrenceEntity> shifts = dayShifts(ic, postIds, day);
        if (shifts.isEmpty()) return Outcome.NOTHING;
        Instant start = shifts.get(0).startsAt;
        if (!start.isAfter(now) || (cfg.enabledAt != null && !start.isAfter(cfg.enabledAt))) return Outcome.NOTHING;

        List<Move> moves = List.of();
        String note = null, reason = null;
        if (plan == null || !"PUBLISHED".equals(plan.status)) reason = "PLAN_NO_PUBLICADO";
        else {
            em.refresh(plan, LockModeType.PESSIMISTIC_WRITE);
            if (!"PUBLISHED".equals(plan.status)) reason = "PLAN_NO_PUBLICADO";
        }
        if (reason == null) {
            int[] failedGroups = new int[1];
            boolean[] anyGroup = new boolean[1];
            // Quien ya cubre esos turnos queda bloqueado mientras dura el sorteo: otra asignación a la vez no le agrega un turno que se cruce.
            overlapGuard.lock(OperationalAssignmentEntity.<OperationalAssignmentEntity>list("instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2",
                ic, shifts.stream().map(x -> x.id).toList()).stream().map(OperationalAssignmentEntity::effectiveEmployeeId).toList());
            moves = drawPoint(point, plan, shifts, failedGroups, anyGroup);
            if (moves.isEmpty()) reason = anyGroup[0] ? "SIN_DISTRIBUCION_VALIDA" : "SIN_ASIGNACIONES";
            else if (failedGroups[0] > 0) note = "GRUPOS_SIN_SORTEO=" + failedGroups[0];
        }
        if (!moves.isEmpty()) {
            apply(point, cfg, key, start, plan, moves, note, now);
            // Verificación final: si el reparto dejó a alguien en dos turnos que se cruzan, se revierte todo y el ciclo siguiente lo reintenta.
            overlapGuard.requireNone(moves.stream().map(m -> m.from.employeeId()).toList(), start.minus(Duration.ofHours(36)),
                shifts.stream().map(x -> x.endsAt).max(Comparator.naturalOrder()).orElse(start).plus(Duration.ofHours(36)));
            return Outcome.APPLIED;
        }
        LOG.infof("Sorteo no aplicado punto=%s dia=%s motivo=%s", pointId, key, reason);
        if (now.isBefore(start.minus(GATE_RELEASE))) return Outcome.RETRY;
        // Llegó el límite: se cierra el día sin asignar nada.
        DrawEntities.Draw d = newDraw(point, key, plan, "SKIPPED", reason, start, cfg.version, 0, now);
        d.persist();
        return Outcome.SKIPPED;
    }

    /**
     * Sortea los puestos del punto con las asignaciones que el coordinador ya dejó hechas. Cada puesto y tipo de turno cubierto
     * por una sola persona en el día es un bloque; los bloques del mismo tipo de turno (diurno con diurno, nocturno con
     * nocturno) se reparten al azar entre las personas. El horario se queda en el puesto y solo cambia quien lo cubre; cada
     * persona termina en un único puesto durante el día. Quien tiene turnos en más de un bloque, o un bloque cubierto por
     * varias personas, no entra al sorteo. Devuelve los movimientos de los grupos con un reparto válido.
     */
    private List<Move> drawPoint(PointEntity point, AssignmentPlanEntity plan, List<ShiftOccurrenceEntity> shifts, int[] failedGroups, boolean[] anyGroup) {
        UUID ic = tenant.instanceCountryId();
        Map<UUID, ShiftOccurrenceEntity> slotById = shifts.stream().filter(x -> x.shiftCode != null&&publications.editable(x.startsAt,Instant.now()))
            .collect(Collectors.toMap(x -> x.id, x -> x, (x, y) -> x));
        if (slotById.isEmpty()) return List.of();
        List<OperationalAssignmentEntity> assigned = OperationalAssignmentEntity.<OperationalAssignmentEntity>list(
            "instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2", ic, slotById.keySet()).stream()
            .filter(a -> a.effectiveEmployeeId() != null).toList();
        Map<String, List<OperationalAssignmentEntity>> byBlock = assigned.stream()
            .collect(Collectors.groupingBy(a -> slotById.get(a.shiftOccurrenceId).postId + "|" + slotById.get(a.shiftOccurrenceId).shiftCode));
        List<Block> blocks = new ArrayList<>();
        for (List<OperationalAssignmentEntity> list : byBlock.values()) {
            Set<UUID> people = list.stream().map(OperationalAssignmentEntity::effectiveEmployeeId).collect(Collectors.toSet());
            if (people.size() != 1) continue;                      // varias personas en el mismo puesto y turno: no se toca
            ShiftOccurrenceEntity first = slotById.get(list.get(0).shiftOccurrenceId);
            List<ShiftOccurrenceEntity> slots = list.stream().map(a -> slotById.get(a.shiftOccurrenceId))
                .sorted(Comparator.comparing((ShiftOccurrenceEntity x) -> x.startsAt)).toList();
            blocks.add(new Block(people.iterator().next(), first.postId, first.shiftCode, slots,
                list.stream().sorted(Comparator.comparing((OperationalAssignmentEntity a) -> slotById.get(a.shiftOccurrenceId).startsAt)).toList()));
        }
        // Una persona con más de un bloque (varios puestos o turnos distintos) no se mueve: no se podría dejar en un solo puesto.
        Map<UUID, Long> perPerson = blocks.stream().collect(Collectors.groupingBy(Block::employeeId, Collectors.counting()));
        blocks.removeIf(b -> perPerson.get(b.employeeId) > 1);
        Map<String, List<Block>> groups = blocks.stream().collect(Collectors.groupingBy(Block::shiftCode, TreeMap::new, Collectors.toList()));
        groups.values().removeIf(g -> g.stream().map(Block::postId).distinct().count() < 2);
        if (groups.isEmpty()) return List.of();
        anyGroup[0] = true;

        List<Block> candidates = groups.values().stream().flatMap(List::stream).toList();
        Set<UUID> drawnSlotIds = candidates.stream().flatMap(b -> b.slots.stream()).map(x -> x.id).collect(Collectors.toSet());
        Eligibility elig = eligibility(point, plan, candidates, drawnSlotIds);
        List<Move> out = new ArrayList<>();
        for (List<Block> group : groups.values()) {
            List<Block> g = new ArrayList<>(group);
            g.sort(Comparator.comparing((Block b) -> b.postId));
            int n = g.size();
            boolean[][] compat = new boolean[n][n];
            // Todos cambian de puesto: nadie puede quedar en el puesto que ya tenía (i != j).
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) compat[i][j] = i != j && elig.canTake(g.get(i).employeeId, g.get(j).slots);
            Optional<int[]> match = DrawMatcher.match(compat, random);
            if (match.isEmpty()) { failedGroups[0]++; continue; }
            int[] m = match.get();
            for (int i = 0; i < n; i++) out.add(new Move(g.get(i), g.get(m[i])));
        }
        return out;
    }

    private static boolean touches(ShiftOccurrenceEntity a, ShiftOccurrenceEntity b) {
        return a.startsAt.isBefore(b.endsAt) && a.endsAt.isAfter(b.startsAt) || a.endsAt.equals(b.startsAt) || b.endsAt.equals(a.startsAt);
    }

    /** Qué agentes pueden ocupar qué turnos: Compañía del plan, activo, rol asignable, sin traslado pendiente, sin indisponibilidad ni turnos que se junten. */
    private interface Eligibility { boolean canTake(UUID employeeId, List<ShiftOccurrenceEntity> slots); }

    private Eligibility eligibility(PointEntity point, AssignmentPlanEntity plan, List<Block> blocks, Set<UUID> drawnSlotIds) {
        UUID ic = tenant.instanceCountryId();
        Set<UUID> employeeIds = blocks.stream().map(Block::employeeId).collect(Collectors.toSet());
        Map<UUID, EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list(
            "instanceCountryId=?1 and employeeId in ?2", ic, employeeIds).stream().collect(Collectors.toMap(e -> e.employeeId, e -> e, (x, y) -> x));
        Set<UUID> withTransfer = EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list("instanceCountryId=?1 and employeeId in ?2 and status in ?3",
            ic, employeeIds, List.of("PENDING_ACCEPTANCE", "ACCEPTED_PENDING_EFFECTIVE")).stream().map(t -> t.employeeId).collect(Collectors.toSet());
        Instant min = blocks.stream().flatMap(b -> b.slots.stream()).map(x -> x.startsAt).min(Comparator.naturalOrder()).orElseThrow();
        Instant max = blocks.stream().flatMap(b -> b.slots.stream()).map(x -> x.endsAt).max(Comparator.naturalOrder()).orElseThrow();
        List<EmployeeUnavailabilitySnapshot> unavailability = EmployeeUnavailabilitySnapshot.list(
            "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4", ic, employeeIds, max, min);
        // Los turnos que se están sorteando se ignoran: los reemplaza el resultado del reparto, que conserva el horario de cada agente.
        Map<UUID, ShiftOccurrenceEntity> nearby = ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and startsAt<=?2 and endsAt>=?3", ic, max.plus(Duration.ofHours(36)), min.minus(Duration.ofHours(36))).stream()
            .filter(x -> !drawnSlotIds.contains(x.id)).collect(Collectors.toMap(x -> x.id, x -> x));
        Map<UUID, List<ShiftOccurrenceEntity>> otherShifts = new HashMap<>();
        if (!nearby.isEmpty()) {
            for (OperationalAssignmentEntity a : OperationalAssignmentEntity.<OperationalAssignmentEntity>list(
                "instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2 and coalesce(actualEmployeeId,employeeId) in ?3",
                ic, nearby.keySet(), employeeIds))
                otherShifts.computeIfAbsent(a.effectiveEmployeeId(), k -> new ArrayList<>()).add(nearby.get(a.shiftOccurrenceId));
        }
        return (emp, slots) -> {
            EmployeeOperationalSnapshot e = employees.get(emp);
            boolean eligible = e != null && Objects.equals(e.companyId, plan.companyId) && Objects.equals(e.companyId, point.companyId)
                && "ACTIVE".equals(e.employmentStatus) && roles.isAssignable(e.roleCode) && !withTransfer.contains(emp);
            if (!eligible) return false;
            for (ShiftOccurrenceEntity target : slots) {
                if (unavailability.stream().anyMatch(u -> u.employeeId.equals(emp) && u.startsAt.isBefore(target.endsAt) && u.endsAt.isAfter(target.startsAt))) return false;
                for (ShiftOccurrenceEntity other : otherShifts.getOrDefault(emp, List.of())) if (touches(other, target)) return false;
            }
            return true;
        };
    }

    /** Reasigna los turnos que cambian de agente y deja el resultado bajo un único registro de sorteo por punto y día. */
    private void apply(PointEntity point, DrawEntities.Config cfg, String key, Instant start, AssignmentPlanEntity plan, List<Move> moves, String note, Instant now) {
        UUID ic = tenant.instanceCountryId();
        int slotCount = moves.stream().mapToInt(m -> m.to.slots.size()).sum();
        DrawEntities.Draw draw = newDraw(point, key, plan, "APPLIED", note, start, cfg.version, slotCount, now);
        draw.persist();
        Set<UUID> employeeIds = moves.stream().map(m -> m.from.employeeId).collect(Collectors.toSet());
        Map<UUID, EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list(
            "instanceCountryId=?1 and employeeId in ?2", ic, employeeIds).stream().collect(Collectors.toMap(e -> e.employeeId, e -> e, (x, y) -> x));
        for (Move mv : moves) {
            int n = mv.from.slots.size(), m = mv.to.slots.size();
            // Un registro por pareja (turno anterior, turno nuevo); si un bloque es más corto, se repite su último turno.
            for (int k = 0; k < Math.max(n, m); k++) {
                ShiftOccurrenceEntity from = mv.from.slots.get(Math.min(k, n - 1));
                ShiftOccurrenceEntity to = mv.to.slots.get(Math.min(k, m - 1));
                OperationalAssignmentEntity a = mv.to.assignments.get(Math.min(k, m - 1));
                UUID before = a.effectiveEmployeeId();
                boolean changed = k < m && !Objects.equals(before, mv.from.employeeId);
                if (changed) {
                    a.actualEmployeeId = mv.from.employeeId; a.status = "REASSIGNED";
                    a.actualAssignedByUsername = ACTOR; a.actualAssignedAt = now; a.reassignmentReason = "Sorteo automático de puestos";
                    EmployeeOperationalSnapshot e = employees.get(mv.from.employeeId);
                    if (e != null) a.idScore = e.idScore;
                }
                DrawEntities.Entry en = new DrawEntities.Entry();
                en.instanceCountryId = ic; en.drawId = draw.id; en.employeeId = mv.from.employeeId;
                en.fromShiftId = from.id; en.fromPostId = from.postId; en.toShiftId = to.id; en.toPostId = to.postId;
                en.assignmentId = a.id; en.persist();
                if (!changed) continue;
                AssignmentEventEntity ev = new AssignmentEventEntity();
                ev.instanceCountryId = ic; ev.assignmentPlanId = plan.id; ev.assignmentId = a.id;
                ev.shiftOccurrenceId = to.id; ev.eventType = "POSITION_DRAW_APPLIED";
                ev.originalEmployeeId = before; ev.newEmployeeId = mv.from.employeeId; ev.actorUsername = ACTOR;
                ev.reason = "Sorteo automático de puestos";
                ev.payloadJson = json(Map.of("drawId", draw.id, "drawKey", key, "pointId", point.id, "previousShiftId", from.id));
                ev.occurredAt = now; ev.persist();
            }
        }
        em.flush();
        responsibilities.synchronizeAfterRelease(plan, ACTOR);
        publications.capture(plan,ACTOR,"Sorteo automático de Puestos",null);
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
