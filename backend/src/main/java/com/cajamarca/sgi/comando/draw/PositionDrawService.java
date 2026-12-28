package com.cajamarca.sgi.comando.draw;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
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
 * Sorteo automático de puestos por grupo y día. Un grupo ({@link PositionDrawGroupService}) reúne puestos de uno o varios
 * puntos del mismo cliente y Compañía.
 *
 * <p>Reglas: se ejecuta una vez por grupo y día, {@code sgi.draw.lead-minutes} (60 por defecto) antes del primer turno de
 * ese día entre todos sus puestos. Un cambio de puestos o una activación vale para el siguiente turno que aún no empieza:
 * solo cuentan los días cuyo primer turno es posterior al cambio; el turno en curso y un día ya resuelto no se tocan.
 * Toma las asignaciones que el coordinador ya dejó hechas para ese día y reparte al azar las personas entre los puestos del
 * grupo: el horario se queda en el puesto y solo cambia quien lo cubre; cada persona ocupa un único puesto durante el día,
 * el intercambio es entre turnos del mismo tipo (diurno con diurno, nocturno con nocturno) y todo agente sorteado cambia de
 * puesto (puede seguir en el mismo punto). Cada cambio queda como reasignación posterior a la publicación; el plan
 * publicado no se modifica. Un resultado por grupo y día (UNIQUE + bloqueo del grupo); todo en una sola transacción.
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
    /** Puesto (y turno) del grupo que no se intercambió ese día. Los textos son los del momento de la ejecución. */
    public record Omission(UUID postId, String post, String point, String shift, String reason) {}
    /** Resultado de un día para el historial del sorteo. */
    public record RunDto(UUID id, LocalDate day, String status, String reason, Instant executedAt, Instant firstShiftAt, int slotCount, List<Omission> omitted) {}
    /** Un sorteo pendiente: grupo y día. */
    public record Due(UUID groupId, String relevoKey) {}

    /** Mismo relevo = misma fecha local y mismo código de turno (PENDIENTE DE GERENCIA: criterio definitivo). */
    public static String relevoKey(ShiftOccurrenceEntity s) {
        return s.localDate != null && s.shiftCode != null ? s.localDate + ":" + s.shiftCode : "TS:" + s.startsAt.toEpochMilli();
    }

    /** Día del turno (fecha local del turno). */
    static LocalDate dayOf(ShiftOccurrenceEntity s) {
        return s.localDate != null ? s.localDate : LocalDate.ofInstant(s.startsAt, ZoneOffset.UTC);
    }

    /** Clave del sorteo: una por grupo y día. */
    public static String dayKey(LocalDate day) { return "D:" + day; }

    /** Turnos obligatorios de los puestos participantes en el día, por hora de inicio. */
    private List<ShiftOccurrenceEntity> dayShifts(UUID ic, Collection<UUID> postIds, LocalDate day) {
        if (postIds.isEmpty()) return List.of();
        return ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and required=true and postId in ?2 and localDate=?3 order by startsAt", ic, postIds, day);
    }

    // ---------------------------------------------------------------- descubrimiento y ejecución

    /** Días de grupos habilitados cuyo primer turno entró en la anticipación y que aún no tienen resultado. */
    @Transactional
    public List<Due> dueGroups(Instant now) {
        UUID ic = tenant.instanceCountryId();
        Instant horizon = now.plus(Duration.ofMinutes(leadMinutes));
        List<Due> out = new ArrayList<>();
        for (DrawEntities.Group g : DrawEntities.Group.<DrawEntities.Group>list("instanceCountryId=?1 and enabled=true order by id", ic)) {
            Set<UUID> postIds = activeMembers(ic, g).keySet();
            if (postIds.size() < 2) continue;
            Set<LocalDate> days = ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
                "instanceCountryId=?1 and required=true and postId in ?2 and startsAt>?3 and startsAt<=?4", ic, postIds, now, horizon)
                .stream().map(PositionDrawService::dayOf).collect(Collectors.toCollection(TreeSet::new));
            for (LocalDate day : days) {
                Instant first = dayShifts(ic, postIds, day).stream().map(s -> s.startsAt).min(Comparator.naturalOrder()).orElse(null);
                if (first == null || !first.isAfter(now) || first.isAfter(horizon)) continue;     // solo el primer turno del día dispara
                if (!appliesTo(g, first)) continue;                                              // el día ya había empezado al cambiar
                if (resolved(ic, g.id, dayKey(day)) == 0) out.add(new Due(g.id, dayKey(day)));
            }
        }
        return out;
    }

    /** Una actualización vale para el siguiente turno: el día cuyo primer turno ya había empezado al guardarla no se sortea con ella. */
    static boolean appliesTo(DrawEntities.Group g, Instant firstShift) {
        return g.effectiveAfter == null || firstShift.isAfter(g.effectiveAfter);
    }

    /** Primer turno del próximo día que se sortea con la configuración actual; null si está inactivo o no hay turnos generados. */
    public Instant nextDrawShift(DrawEntities.Group g, Instant now) {
        if (!g.enabled) return null;
        UUID ic = tenant.instanceCountryId();
        Set<UUID> postIds = activeMembers(ic, g).keySet();
        if (postIds.size() < 2) return null;
        TreeMap<LocalDate, Instant> firstByDay = new TreeMap<>();
        for (ShiftOccurrenceEntity s : ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and required=true and postId in ?2 and localDate is not null and startsAt>?3 and startsAt<?4",
            ic, postIds, now.minus(Duration.ofHours(36)), now.plus(Duration.ofDays(8))))
            firstByDay.merge(s.localDate, s.startsAt, (x, y) -> x.isBefore(y) ? x : y);
        for (Map.Entry<LocalDate, Instant> e : firstByDay.entrySet())
            if (e.getValue().isAfter(now) && appliesTo(g, e.getValue()) && resolved(ic, g.id, dayKey(e.getKey())) == 0) return e.getValue();
        return null;
    }

    /** Los turnos asignados de un puesto y tipo de turno en el día, todos a una misma persona (el "puesto-horario" que se sortea). */
    private record Block(UUID employeeId, UUID postId, String shiftCode, List<ShiftOccurrenceEntity> slots, List<OperationalAssignmentEntity> assignments) {}
    /** La persona del bloque `from` pasa a ocupar el puesto-horario del bloque `to` (el horario se queda en el puesto; cambia la persona). */
    private record Move(Block from, Block to) {}

    /**
     * Una transacción por grupo y día. RETRY = condición transitoria, se reintenta en el siguiente ciclo.
     * Orden de bloqueo: plan, grupo y puntos por id (publicar y asignar también bloquean el plan antes que los puntos).
     */
    @Transactional
    public Outcome execute(UUID groupId, String key, Instant now) {
        UUID ic = tenant.instanceCountryId();
        if (key == null || !key.startsWith("D:")) return Outcome.NOTHING;
        LocalDate day;
        try { day = LocalDate.parse(key.substring(2)); } catch (RuntimeException e) { return Outcome.NOTHING; }
        LocalDate week = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));   // el plan de asignación es semanal
        DrawEntities.Group group = DrawEntities.Group.find("id=?1 and instanceCountryId=?2", groupId, ic).firstResult();
        if (group == null) return Outcome.NOTHING;
        AssignmentPlanEntity plan = AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3", ic, group.companyId, week).firstResult();
        if(plan!=null)em.refresh(plan,LockModeType.PESSIMISTIC_WRITE);
        em.refresh(group, LockModeType.PESSIMISTIC_WRITE);       // serializa ejecuciones, reintentos, nodos concurrentes y ediciones del grupo
        if (!group.enabled || resolved(ic, groupId, key) > 0) return Outcome.NOTHING;
        Map<UUID, UUID> pointByPost = activeMembers(ic, group);
        for (PointEntity point : lockOrder(ic, pointByPost.values())) em.lock(point, LockModeType.PESSIMISTIC_WRITE);
        List<ShiftOccurrenceEntity> shifts = dayShifts(ic, pointByPost.keySet(), day);
        if (shifts.isEmpty()) return Outcome.NOTHING;
        Instant start = shifts.get(0).startsAt;
        if (!start.isAfter(now) || !appliesTo(group, start)) return Outcome.NOTHING;

        List<Move> moves = List.of();
        String note = null, reason = null;
        List<Omission> omitted = List.of();
        if (plan == null || !"PUBLISHED".equals(plan.status)) reason = "PLAN_NO_PUBLICADO";
        else {
            em.refresh(plan, LockModeType.PESSIMISTIC_WRITE);
            if (!"PUBLISHED".equals(plan.status)) reason = "PLAN_NO_PUBLICADO";
        }
        if (reason == null) {
            Set<String> failedCodes = new TreeSet<>();
            boolean[] anyGroup = new boolean[1];
            // Quien ya cubre esos turnos queda bloqueado mientras dura el sorteo: otra asignación a la vez no le agrega un turno que se cruce.
            List<UUID> shiftIds = shifts.stream().map(x -> x.id).toList();
            overlapGuard.lock(OperationalAssignmentEntity.<OperationalAssignmentEntity>list("instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2",
                ic, shiftIds).stream().map(OperationalAssignmentEntity::effectiveEmployeeId).toList());
            List<ShiftOccurrenceEntity> pending = withoutDrawn(ic, shifts);
            moves = drawGroup(plan, pending, failedCodes, anyGroup);
            omitted = omissions(group, pointByPost.keySet(), shifts, pending, moves, failedCodes);     // antes de aplicar: con los agentes como estaban
            if (moves.isEmpty()) reason = anyGroup[0] ? "SIN_DISTRIBUCION_VALIDA" : "SIN_ASIGNACIONES";
            else if (!failedCodes.isEmpty()) note = "GRUPOS_SIN_SORTEO=" + failedCodes.size();
        }
        if (!moves.isEmpty()) {
            apply(group, pointByPost, key, start, plan, moves, note, omitted, now);
            // Verificación final: si el reparto dejó a alguien en dos turnos que se cruzan, se revierte todo y el ciclo siguiente lo reintenta.
            overlapGuard.requireNone(moves.stream().map(m -> m.from.employeeId()).toList(), start.minus(Duration.ofHours(36)),
                shifts.stream().map(x -> x.endsAt).max(Comparator.naturalOrder()).orElse(start).plus(Duration.ofHours(36)));
            return Outcome.APPLIED;
        }
        LOG.infof("Sorteo no aplicado grupo=%s dia=%s motivo=%s", groupId, key, reason);
        if (now.isBefore(start.minus(GATE_RELEASE))) return Outcome.RETRY;
        // Llegó el límite: se cierra el día sin asignar nada.
        DrawEntities.Draw d = newDraw(group, pointByPost, key, plan, "SKIPPED", reason, start, 0, omitted, now);
        d.persist();
        return Outcome.SKIPPED;
    }

    /**
     * Sortea los puestos del grupo con las asignaciones que el coordinador ya dejó hechas. Cada puesto y tipo de turno cubierto
     * por una sola persona en el día es un bloque; los bloques del mismo tipo de turno (diurno con diurno, nocturno con
     * nocturno) se reparten al azar entre las personas. El horario se queda en el puesto y solo cambia quien lo cubre; cada
     * persona termina en un único puesto durante el día. Quien tiene turnos en más de un bloque, o un bloque cubierto por
     * varias personas, no entra al sorteo. Devuelve los movimientos de los grupos con un reparto válido.
     */
    private List<Move> drawGroup(AssignmentPlanEntity plan, List<ShiftOccurrenceEntity> shifts, Set<String> failedCodes, boolean[] anyGroup) {
        UUID ic = tenant.instanceCountryId();
        // El margen de Asignaciones es para cambios manuales: el sorteo corre dentro de esa última hora y solo exige que el turno no haya empezado.
        Map<UUID, ShiftOccurrenceEntity> slotById = shifts.stream().filter(x -> x.shiftCode != null && x.startsAt.isAfter(Instant.now()))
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
        Eligibility elig = eligibility(plan, candidates, drawnSlotIds);
        List<Move> out = new ArrayList<>();
        for (List<Block> group : groups.values()) {
            List<Block> g = new ArrayList<>(group);
            g.sort(Comparator.comparing((Block b) -> b.postId));
            int n = g.size();
            boolean[][] compat = new boolean[n][n];
            // Todos cambian de puesto: nadie puede quedar en el puesto que ya tenía (i != j).
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) compat[i][j] = i != j && elig.canTake(g.get(i).employeeId, g.get(j).slots);
            Optional<int[]> match = DrawMatcher.match(compat, random);
            if (match.isEmpty()) { failedCodes.add(g.get(0).shiftCode); continue; }
            int[] m = match.get();
            for (int i = 0; i < n; i++) out.add(new Move(g.get(i), g.get(m[i])));
        }
        return out;
    }

    /**
     * Por qué cada puesto (y turno) del grupo se quedó fuera del reparto del día. Solo describe: no decide nada del sorteo.
     * «Compatible» es la regla de siempre: mismo código de turno, el que envía SIC: Comercial.
     */
    private List<Omission> omissions(DrawEntities.Group group, Set<UUID> active, List<ShiftOccurrenceEntity> shifts, List<ShiftOccurrenceEntity> pending,
                                     List<Move> moves, Set<String> failedCodes) {
        UUID ic = tenant.instanceCountryId();
        List<UUID> members = DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and groupId=?2", ic, group.id).stream().map(m -> m.postId).toList();
        if (members.isEmpty()) return List.of();
        List<PostEntity> posts = PostEntity.list("instanceCountryId=?1 and id in ?2 order by code,id", ic, members);
        Map<UUID, PointEntity> points = PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2", ic,
            posts.stream().map(p -> p.pointId).collect(Collectors.toSet())).stream().collect(Collectors.toMap(p -> p.id, p -> p));
        Set<UUID> pendingIds = pending.stream().map(s -> s.id).collect(Collectors.toSet());
        Map<UUID, Set<UUID>> peopleByShift = new HashMap<>();
        for (OperationalAssignmentEntity a : OperationalAssignmentEntity.<OperationalAssignmentEntity>list(
            "instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2", ic, shifts.stream().map(s -> s.id).toList()))
            if (a.effectiveEmployeeId() != null) peopleByShift.computeIfAbsent(a.shiftOccurrenceId, k -> new HashSet<>()).add(a.effectiveEmployeeId());
        Map<UUID, Set<String>> blocksByPerson = new HashMap<>();
        for (ShiftOccurrenceEntity s : pending)
            for (UUID person : peopleByShift.getOrDefault(s.id, Set.of())) blocksByPerson.computeIfAbsent(person, k -> new HashSet<>()).add(s.postId + "|" + s.shiftCode);
        Set<String> moved = moves.stream().map(m -> m.to.postId + "|" + m.to.shiftCode).collect(Collectors.toSet());

        List<Omission> out = new ArrayList<>();
        for (PostEntity post : posts) {
            PointEntity point = points.get(post.pointId);
            boolean sameCompany = point != null && Objects.equals(point.companyId, group.companyId);
            String label = sameCompany ? post.code + " · " + post.name : "Puesto de otra Compañía", pointName = sameCompany ? point.name : null;
            if (!active.contains(post.id)) { out.add(new Omission(post.id, label, pointName, null, "PUESTO_NO_VIGENTE")); continue; }
            Map<String, List<ShiftOccurrenceEntity>> byCode = shifts.stream().filter(s -> s.postId.equals(post.id))
                .collect(Collectors.groupingBy(s -> String.valueOf(s.shiftCode), LinkedHashMap::new, Collectors.toList()));
            if (byCode.isEmpty()) { out.add(new Omission(post.id, label, pointName, null, "SIN_TURNO")); continue; }
            byCode.forEach((code, slots) -> {
                if (moved.contains(post.id + "|" + code)) return;
                Set<UUID> people = slots.stream().flatMap(s -> peopleByShift.getOrDefault(s.id, Set.of()).stream()).collect(Collectors.toSet());
                String why;
                if (slots.stream().noneMatch(s -> pendingIds.contains(s.id))) why = "YA_SORTEADO";
                else if (shifts.stream().noneMatch(s -> !s.postId.equals(post.id) && code.equals(s.shiftCode))) why = "SIN_PUESTO_COMPATIBLE";
                else if (slots.stream().noneMatch(s -> s.startsAt.isAfter(Instant.now()))) why = "TURNO_CERRADO";
                else if (people.isEmpty()) why = "SIN_AGENTE";
                else if (people.size() > 1) why = "VARIOS_AGENTES";
                else if (blocksByPerson.getOrDefault(people.iterator().next(), Set.of()).size() > 1) why = "AGENTE_EN_VARIOS_TURNOS";
                else why = failedCodes.contains(code) ? "SIN_REPARTO_VALIDO" : "SIN_CONTRAPARTE";
                out.add(new Omission(post.id, label, pointName, slots.get(0).shiftName, why));
            });
        }
        return out;
    }

    /** Últimos días resueltos del sorteo, el más reciente primero. */
    public List<RunDto> runs(UUID groupId) {
        return DrawEntities.Draw.<DrawEntities.Draw>find("instanceCountryId=?1 and drawGroupId=?2 order by relevoStartsAt desc", tenant.instanceCountryId(), groupId)
            .page(0, 30).<DrawEntities.Draw>list().stream().map(d -> new RunDto(d.id, d.relevoKey.startsWith("D:") ? LocalDate.parse(d.relevoKey.substring(2)) : null,
                d.status, d.reason, d.executedAt, d.relevoStartsAt, d.slotCount, omittedOf(d))).toList();
    }

    List<Omission> omittedOf(DrawEntities.Draw d) {
        if (d.omittedJson == null) return List.of();
        try { return mapper.readValue(d.omittedJson, new TypeReference<List<Omission>>() {}); }
        catch (JsonProcessingException e) { throw new IllegalStateException("No se pudo leer el resultado del sorteo", e); }
    }

    private static boolean touches(ShiftOccurrenceEntity a, ShiftOccurrenceEntity b) {
        return a.startsAt.isBefore(b.endsAt) && a.endsAt.isAfter(b.startsAt) || a.endsAt.equals(b.startsAt) || b.endsAt.equals(a.startsAt);
    }

    /** Qué agentes pueden ocupar qué turnos: Compañía del plan (la misma de todos los puntos del grupo, ver activeMembers), activo, rol asignable, sin traslado pendiente, sin indisponibilidad ni turnos que se junten. */
    private interface Eligibility { boolean canTake(UUID employeeId, List<ShiftOccurrenceEntity> slots); }

    private Eligibility eligibility(AssignmentPlanEntity plan, List<Block> blocks, Set<UUID> drawnSlotIds) {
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
            boolean eligible = e != null && Objects.equals(e.companyId, plan.companyId)
                && "ACTIVE".equals(e.employmentStatus) && roles.isAssignable(e.roleCode) && !withTransfer.contains(emp);
            if (!eligible) return false;
            for (ShiftOccurrenceEntity target : slots) {
                if (unavailability.stream().anyMatch(u -> u.employeeId.equals(emp) && u.startsAt.isBefore(target.endsAt) && u.endsAt.isAfter(target.startsAt))) return false;
                for (ShiftOccurrenceEntity other : otherShifts.getOrDefault(emp, List.of())) if (touches(other, target)) return false;
            }
            return true;
        };
    }

    /** Reasigna los turnos que cambian de agente y deja el resultado bajo un único registro de sorteo por grupo y día. */
    private void apply(DrawEntities.Group group, Map<UUID, UUID> pointByPost, String key, Instant start, AssignmentPlanEntity plan, List<Move> moves, String note,
                       List<Omission> omitted, Instant now) {
        UUID ic = tenant.instanceCountryId();
        int slotCount = moves.stream().mapToInt(m -> m.to.slots.size()).sum();
        DrawEntities.Draw draw = newDraw(group, pointByPost, key, plan, "APPLIED", note, start, slotCount, omitted, now);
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
                en.fromPointId = pointByPost.get(from.postId); en.toPointId = pointByPost.get(to.postId);
                en.assignmentId = a.id; en.persist();
                if (!changed) continue;
                AssignmentEventEntity ev = new AssignmentEventEntity();
                ev.instanceCountryId = ic; ev.assignmentPlanId = plan.id; ev.assignmentId = a.id;
                ev.shiftOccurrenceId = to.id; ev.eventType = "POSITION_DRAW_APPLIED";
                ev.originalEmployeeId = before; ev.newEmployeeId = mv.from.employeeId; ev.actorUsername = ACTOR;
                ev.reason = "Sorteo automático de puestos";
                ev.payloadJson = json(Map.of("drawId", draw.id, "drawKey", key, "drawGroupId", group.id,
                    "pointId", en.toPointId, "previousPointId", en.fromPointId, "previousShiftId", from.id));
                ev.occurredAt = now; ev.persist();
            }
        }
        em.flush();
        responsibilities.synchronizeAfterRelease(plan, ACTOR);
        publications.capture(plan,ACTOR,"Sorteo automático de Puestos",null);
    }

    private DrawEntities.Draw newDraw(DrawEntities.Group group, Map<UUID, UUID> pointByPost, String key, AssignmentPlanEntity plan, String status,
                                      String reason, Instant start, int slots, List<Omission> omitted, Instant now) {
        DrawEntities.Draw d = new DrawEntities.Draw();
        d.instanceCountryId = tenant.instanceCountryId(); d.drawGroupId = group.id; d.groupName = group.name; d.relevoKey = key;
        Set<UUID> points = new TreeSet<>(pointByPost.values());
        d.pointId = points.size() == 1 ? points.iterator().next() : null;
        d.membershipJson = json(new TreeMap<>(pointByPost).entrySet().stream().map(e -> Map.of("postId", e.getKey(), "pointId", e.getValue())).toList());
        d.omittedJson = json(omitted);
        d.assignmentPlanId = plan == null ? null : plan.id; d.status = status; d.reason = reason;
        d.executedAt = now; d.relevoStartsAt = start; d.configVersion = group.version; d.slotCount = slots; d.executedBy = ACTOR;
        return d;
    }

    /**
     * Puestos del grupo que hoy pueden sortearse, con su punto real: puesto y punto activos, y el punto sigue siendo del mismo
     * cliente y Compañía del grupo. Los demás conservan su reserva pero no participan; nunca hay un cruce entre Compañías.
     */
    private Map<UUID, UUID> activeMembers(UUID ic, DrawEntities.Group group) {
        List<UUID> ids = DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and groupId=?2", ic, group.id).stream().map(m -> m.postId).toList();
        if (ids.isEmpty()) return Map.of();
        List<PostEntity> posts = PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2", ic, ids).stream()
            .filter(p -> "ACTIVE".equalsIgnoreCase(p.commercialStatus)).toList();
        if (posts.isEmpty()) return Map.of();
        List<PointEntity> points = PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2 and companyId=?3", ic,
            posts.stream().map(p -> p.pointId).collect(Collectors.toSet()), group.companyId).stream()
            .filter(p -> "ACTIVE".equalsIgnoreCase(p.status)).toList();
        if (points.isEmpty()) return Map.of();
        Set<UUID> services = ServiceEntity.<ServiceEntity>list("instanceCountryId=?1 and clientId=?2 and id in ?3", ic, group.clientId,
            points.stream().map(p -> p.serviceId).collect(Collectors.toSet())).stream().map(s -> s.id).collect(Collectors.toSet());
        Set<UUID> valid = points.stream().filter(p -> services.contains(p.serviceId)).map(p -> p.id).collect(Collectors.toSet());
        return posts.stream().filter(p -> valid.contains(p.pointId)).collect(Collectors.toMap(p -> p.id, p -> p.pointId));
    }

    private List<PointEntity> lockOrder(UUID ic, Collection<UUID> pointIds) {
        return pointIds.isEmpty() ? List.of() : PointEntity.list("instanceCountryId=?1 and id in ?2 order by id", ic, new HashSet<>(pointIds));
    }

    /**
     * Quita los turnos que otro sorteo ya repartió: si un puesto pasó de un grupo a otro el mismo día, su turno no se sortea dos veces.
     */
    private List<ShiftOccurrenceEntity> withoutDrawn(UUID ic, List<ShiftOccurrenceEntity> shifts) {
        List<UUID> ids = shifts.stream().map(s -> s.id).toList();
        List<UUID> assignments = OperationalAssignmentEntity.<OperationalAssignmentEntity>list("instanceCountryId=?1 and shiftOccurrenceId in ?2", ic, ids)
            .stream().map(a -> a.id).toList();
        if (assignments.isEmpty()) return shifts;
        Set<UUID> drawn = DrawEntities.Entry.<DrawEntities.Entry>list("instanceCountryId=?1 and assignmentId in ?2", ic, assignments)
            .stream().map(e -> e.toShiftId).collect(Collectors.toSet());
        return drawn.isEmpty() ? shifts : shifts.stream().filter(s -> !drawn.contains(s.id)).toList();
    }

    private String json(Object o) {
        try { return mapper.writeValueAsString(o); } catch (JsonProcessingException e) { throw new IllegalStateException("No se pudo auditar el sorteo", e); }
    }

    /** Resultados definitivos del grupo en ese día (0 o 1). */
    private static long resolved(UUID ic, UUID groupId, String key) {
        return DrawEntities.Draw.count("instanceCountryId=?1 and drawGroupId=?2 and relevoKey=?3", ic, groupId, key);
    }
}
