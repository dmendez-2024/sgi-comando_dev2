package com.cajamarca.sgi.comando.cjmcon;

import com.cajamarca.sgi.comando.cjmcon.CjmConDto.*;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;

/**
 * Lecturas de SGI Comando para Cajamarca PATRIÆ (CJM_CON). Solo leen; todo filtra por la Instancia País del despliegue.
 * La persona es el persona_id de RRHH (único por Instancia en employee_operational_snapshot).
 */
@ApplicationScoped
public class CjmConQueries {
    /** Rango máximo de shifts-summary, en días. */
    static final int MAX_RANGE_DAYS = 92;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject CountryZone countryZone;

    /** Empleado de SGI de una persona, con su compañía. */
    record Person(UUID employeeId, long personaId, CompanyRef company) {}

    // =====================================================================================================================
    // Personas
    // =====================================================================================================================

    Person person(long personaId) {
        Person p = persons(List.of(personaId)).get(personaId);
        if (p == null) throw CjmConException.personNotFound();
        return p;
    }

    /** Las personas que no existen en la Instancia no van en el mapa. */
    Map<Long, Person> persons(Collection<Long> personaIds) {
        Map<Long, Person> out = new HashMap<>();
        if (personaIds.isEmpty()) return out;
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
            select e.employee_id, e.persona_id, c.id, c.code, c.name
            from employee_operational_snapshot e
            left join company c on c.id=e.company_id and c.instance_country_id=e.instance_country_id
            where e.instance_country_id=:t and e.persona_id in (:personas)
            """).setParameter("t", tenant.instanceCountryId()).setParameter("personas", personaIds).getResultList();
        for (Object[] r : rows) {
            long persona = ((Number) r[1]).longValue();
            out.put(persona, new Person(uuid(r[0]), persona, r[2] == null ? null : new CompanyRef(uuid(r[2]), str(r[3]), str(r[4]))));
        }
        return out;
    }

    // =====================================================================================================================
    // 0001 · Asignación vigente
    // =====================================================================================================================

    /** Una fila de turno publicado de hoy. */
    private record TodayShift(UUID employeeId, UUID assignmentId, Instant updatedAt, Instant startsAt, Instant endsAt,
                              String shiftCode, String shiftName, PostRef post, PointRef point, ClientRef client, String rotationCode) {}

    CurrentAssignment currentAssignment(long personaId) {
        Person person = person(personaId);
        Instant now = Instant.now();
        TodayShift s = chooseToday(todayShifts(List.of(person.employeeId()), now).get(person.employeeId()), now);
        UUID t = tenant.instanceCountryId();
        if (s == null)
            return new CurrentAssignment(personaId, t, now, "UNASSIGNED", person.company(), null, null, null, null, null);
        return new CurrentAssignment(personaId, t, now, "ASSIGNED", person.company(), s.client(), s.point(), s.post(),
            new ShiftRef(s.assignmentId(), s.shiftCode(), s.shiftName(), s.rotationCode(), s.startsAt(), s.endsAt()), s.updatedAt());
    }

    AssignmentList currentAssignments(List<Long> personaIds) {
        Map<Long, Person> persons = persons(personaIds);
        Instant now = Instant.now();
        Map<UUID, List<TodayShift>> shifts = todayShifts(persons.values().stream().map(Person::employeeId).toList(), now);
        List<AssignmentSummary> items = new ArrayList<>();
        for (Long id : personaIds) {
            Person p = persons.get(id);
            if (p == null) continue;
            TodayShift s = chooseToday(shifts.get(p.employeeId()), now);
            items.add(s == null
                ? new AssignmentSummary(id, "UNASSIGNED", p.company(), null, null)
                : new AssignmentSummary(id, "ASSIGNED", p.company(), s.point(), s.updatedAt()));
        }
        return new AssignmentList(tenant.instanceCountryId(), now, items);
    }

    /**
     * «Hoy» en la zona de la Instancia: el turno en curso; si no hay, el próximo que empieza hoy; si no, el último que terminó hoy.
     */
    static <S> S chooseToday(List<S> shifts, Instant now, Function<S, Instant> startsAt,
                             Function<S, Instant> endsAt) {
        if (shifts == null || shifts.isEmpty()) return null;
        S running = null, next = null, last = null;
        for (S s : shifts) {
            Instant start = startsAt.apply(s), end = endsAt.apply(s);
            if (!start.isAfter(now) && end.isAfter(now)) {
                if (running == null || start.isAfter(startsAt.apply(running))) running = s;
            } else if (start.isAfter(now)) {
                if (next == null || start.isBefore(startsAt.apply(next))) next = s;
            } else if (last == null || end.isAfter(endsAt.apply(last))) last = s;
        }
        return running != null ? running : next != null ? next : last;
    }

    private static TodayShift chooseToday(List<TodayShift> shifts, Instant now) {
        return chooseToday(shifts, now, TodayShift::startsAt, TodayShift::endsAt);
    }

    /** Turnos publicados de hoy (los que se cruzan con el día local) de cada empleado. */
    private Map<UUID, List<TodayShift>> todayShifts(List<UUID> employeeIds, Instant now) {
        Map<UUID, List<TodayShift>> out = new HashMap<>();
        if (employeeIds.isEmpty()) return out;
        ZoneId zone = countryZone.zone();
        LocalDate today = LocalDate.ofInstant(now, zone);
        Instant dayStart = today.atStartOfDay(zone).toInstant(), dayEnd = today.plusDays(1).atStartOfDay(zone).toInstant();
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
            select coalesce(a.actual_employee_id,a.employee_id), a.id, a.updated_at, s.starts_at, s.ends_at, s.shift_code, s.shift_name,
                   op.id, op.code, op.name, pt.id, pt.code, pt.name, pt.city, cl.id, cl.code, cl.name,
                   cp.id, cp.code, cp.name, cp.rotation, cyc.rotation_code
            from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
            left join post op on op.id=s.post_id and op.instance_country_id=a.instance_country_id
            left join point pt on pt.id=op.point_id and pt.instance_country_id=a.instance_country_id
            left join service sv on sv.id=pt.service_id and sv.instance_country_id=a.instance_country_id
            left join client cl on cl.id=sv.client_id and cl.instance_country_id=a.instance_country_id
            left join coordination_post cp on cp.id=s.coordination_post_id and cp.instance_country_id=a.instance_country_id
            left join post_planning_cycle_snapshot cyc on cyc.post_id=op.id and cyc.instance_country_id=a.instance_country_id
            where a.instance_country_id=:t and a.status<>'REMOVED' and p.status in ('PUBLISHED','CLOSED')
              and (s.coordination_post_id is not null or (upper(op.commercial_status)='ACTIVE' and upper(pt.status)='ACTIVE'))
              and coalesce(a.actual_employee_id,a.employee_id) in (:employees)
              and s.starts_at<:dayEnd and s.ends_at>:dayStart
            order by s.starts_at, a.id
            """).setParameter("t", tenant.instanceCountryId()).setParameter("employees", employeeIds)
            .setParameter("dayStart", dayStart).setParameter("dayEnd", dayEnd).getResultList();
        for (Object[] r : rows) {
            boolean coordination = r[17] != null;
            PostRef post = coordination
                ? new PostRef(uuid(r[17]), str(r[18]), str(r[19]), "COORDINATION_POST")
                : new PostRef(uuid(r[7]), str(r[8]), str(r[9]), "OPERATIONAL_POST");
            PointRef point = coordination || r[10] == null ? null : new PointRef(uuid(r[10]), str(r[11]), str(r[12]), str(r[13]));
            ClientRef client = coordination || r[14] == null ? null : new ClientRef(uuid(r[14]), str(r[15]), str(r[16]));
            String rotation = coordination ? str(r[20]) : str(r[21]);
            TodayShift s = new TodayShift(uuid(r[0]), uuid(r[1]), instant(r[2]), instant(r[3]), instant(r[4]), str(r[5]), str(r[6]),
                post, point, client, rotation);
            out.computeIfAbsent(s.employeeId(), k -> new ArrayList<>()).add(s);
        }
        return out;
    }

    // =====================================================================================================================
    // 0002 · Historial operativo
    // =====================================================================================================================

    History history(long personaId, int page, int limit, Instant since) {
        Person person = person(personaId);
        List<HistoryItem> items = new ArrayList<>(companyChanges(person.employeeId()));
        items.addAll(pointAndRotationChanges(person.employeeId()));
        items.sort(Comparator.comparing(HistoryItem::effectiveAt).reversed().thenComparing(HistoryItem::type));
        if (since != null) items.removeIf(i -> i.effectiveAt().isBefore(since));
        int fromIndex = Math.min((page - 1) * limit, items.size()), toIndex = Math.min(fromIndex + limit, items.size());
        return new History(personaId, List.copyOf(items.subList(fromIndex, toIndex)), items.size(), page, limit);
    }

    /** Transferencias de compañía ya efectivas (las pendientes, rechazadas o anuladas no cambian nada). */
    private List<HistoryItem> companyChanges(UUID employeeId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
            select coalesce(t.effective_at,t.completed_at,t.decision_at), oc.code, oc.name, dc.code, dc.name, t.reason_label_snapshot
            from employee_company_transfer t
            left join company oc on oc.id=t.origin_company_id and oc.instance_country_id=t.instance_country_id
            left join company dc on dc.id=t.destination_company_id and dc.instance_country_id=t.instance_country_id
            where t.instance_country_id=:t and t.employee_id=:e and t.status='EFFECTIVE'
            """).setParameter("t", tenant.instanceCountryId()).setParameter("e", employeeId).getResultList();
        List<HistoryItem> out = new ArrayList<>();
        for (Object[] r : rows) {
            if (r[0] == null) continue;
            out.add(new HistoryItem("COMPANY_CHANGE", instant(r[0]), new Side(str(r[1]), str(r[2])), new Side(str(r[3]), str(r[4])), str(r[5])));
        }
        return out;
    }

    /** Turno publicado de un puesto operativo, para derivar los cambios de punto y de rotación. */
    record WeekShift(LocalDate weekStart, Instant startsAt, String pointCode, String pointName, String rotationCode) {}

    private List<HistoryItem> pointAndRotationChanges(UUID employeeId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
            select p.week_start, s.starts_at, pt.code, pt.name, cyc.rotation_code
            from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
            join post op on op.id=s.post_id and op.instance_country_id=a.instance_country_id
            join point pt on pt.id=op.point_id and pt.instance_country_id=a.instance_country_id
            left join post_planning_cycle_snapshot cyc on cyc.post_id=op.id and cyc.instance_country_id=a.instance_country_id
            where a.instance_country_id=:t and a.status<>'REMOVED' and p.status in ('PUBLISHED','CLOSED')
              and s.coordination_post_id is null and coalesce(a.actual_employee_id,a.employee_id)=:e
            order by s.starts_at, a.id
            """).setParameter("t", tenant.instanceCountryId()).setParameter("e", employeeId).getResultList();
        List<WeekShift> shifts = new ArrayList<>();
        for (Object[] r : rows) shifts.add(new WeekShift(localDate(r[0]), instant(r[1]), str(r[2]), str(r[3]), str(r[4])));
        return weeklyChanges(shifts);
    }

    /**
     * El punto principal (y la rotación principal) de cada semana de planificación es el que tiene más turnos de la persona;
     * en empate, el que empezó primero. Hay un cambio cuando difiere del de la semana anterior con turnos. Así una cobertura
     * suelta en otro punto no aparece como cambio. El evento vale desde el primer turno de la semana en el punto nuevo.
     */
    static List<HistoryItem> weeklyChanges(List<WeekShift> shifts) {
        Map<LocalDate, List<WeekShift>> byWeek = new TreeMap<>();
        for (WeekShift s : shifts) byWeek.computeIfAbsent(s.weekStart(), k -> new ArrayList<>()).add(s);
        List<HistoryItem> out = new ArrayList<>();
        Side prevPoint = null, prevRotation = null;
        for (List<WeekShift> week : byWeek.values()) {
            WeekShift point = main(week, s -> s.pointCode() == null ? null : s.pointCode() + "\u0000" + s.pointName());
            WeekShift rotation = main(week, WeekShift::rotationCode);
            if (point != null) {
                Side side = new Side(point.pointCode(), point.pointName());
                if (prevPoint != null && !Objects.equals(prevPoint.code(), side.code()))
                    out.add(new HistoryItem("POINT_CHANGE", point.startsAt(), prevPoint, side, null));
                prevPoint = side;
            }
            if (rotation != null) {
                Side side = new Side(rotation.rotationCode(), rotation.rotationCode());
                if (prevRotation != null && !Objects.equals(prevRotation.code(), side.code()))
                    out.add(new HistoryItem("SHIFT_CHANGE", rotation.startsAt(), prevRotation, side, null));
                prevRotation = side;
            }
        }
        return out;
    }

    /** El valor con más turnos de la semana (null se ignora); devuelve su primer turno. */
    private static WeekShift main(List<WeekShift> week, Function<WeekShift, String> key) {
        Map<String, List<WeekShift>> groups = new LinkedHashMap<>();
        for (WeekShift s : week) {
            String k = key.apply(s);
            if (k != null) groups.computeIfAbsent(k, x -> new ArrayList<>()).add(s);
        }
        List<WeekShift> best = null;
        for (List<WeekShift> g : groups.values()) {
            if (best == null || g.size() > best.size()
                || (g.size() == best.size() && g.getFirst().startsAt().isBefore(best.getFirst().startsAt()))) best = g;
        }
        return best == null ? null : best.getFirst();
    }

    // =====================================================================================================================
    // 0003 · Turnos y horas
    // =====================================================================================================================

    /**
     * {@code shiftsPlanned}: turnos publicados de la persona que empiezan entre {@code from} y {@code to} (días de la Instancia).
     * {@code shiftsWorked}: de ellos, los que ya terminaron y cuyo relevo la persona inició o envió en SGI Operador.
     * {@code hoursWorked}: duración planificada de los turnos trabajados.
     */
    ShiftsSummary shiftsSummary(long personaId, LocalDate from, LocalDate to) {
        Person person = person(personaId);
        ZoneId zone = countryZone.zone();
        Instant start = from.atStartOfDay(zone).toInstant(), end = to.plusDays(1).atStartOfDay(zone).toInstant(), now = Instant.now();
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
            select s.starts_at, s.ends_at,
                   (exists (select 1 from operator_relief_start r
                            where r.instance_country_id=a.instance_country_id and r.assignment_id=a.id and r.employee_id=:e)
                    or exists (select 1 from operator_relief_submission r
                            where r.instance_country_id=a.instance_country_id and r.assignment_id=a.id and r.employee_id=:e))
            from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
            where a.instance_country_id=:t and a.status<>'REMOVED' and p.status in ('PUBLISHED','CLOSED')
              and coalesce(a.actual_employee_id,a.employee_id)=:e
              and s.starts_at>=:start and s.starts_at<:end
            """).setParameter("t", tenant.instanceCountryId()).setParameter("e", person.employeeId())
            .setParameter("start", start).setParameter("end", end).getResultList();
        int planned = 0, worked = 0;
        long minutes = 0;
        for (Object[] r : rows) {
            planned++;
            Instant startsAt = instant(r[0]), endsAt = instant(r[1]);
            if (Boolean.TRUE.equals(r[2]) && !endsAt.isAfter(now)) {
                worked++;
                minutes += Duration.between(startsAt, endsAt).toMinutes();
            }
        }
        BigDecimal hours = BigDecimal.valueOf(minutes).divide(BigDecimal.valueOf(60), 1, RoundingMode.HALF_UP);
        return new ShiftsSummary(personaId, from, to, planned, worked, hours, now);
    }

    // =====================================================================================================================
    // 0004 · Compañías y puntos
    // =====================================================================================================================

    /**
     * Sin {@code since}: las compañías ACTIVE. Con {@code since}: las que cambiaron desde entonces (ellas o alguno de sus
     * puntos), con cualquier estado, para que CJM_CON también vea las que se desactivaron. Cada una con sus puntos
     * ACTIVE y asignados operativamente.
     */
    Companies companies(Instant since) {
        UUID t = tenant.instanceCountryId();
        jakarta.persistence.Query query = em.createNativeQuery(since == null ? """
            select c.id, c.code, c.name, c.status, c.company_type, c.always_active, c.updated_at
            from company c where c.instance_country_id=:t and c.status='ACTIVE' order by c.name, c.id
            """ : """
            select c.id, c.code, c.name, c.status, c.company_type, c.always_active, c.updated_at
            from company c where c.instance_country_id=:t
              and (c.updated_at>:since or exists (select 1 from point p
                   where p.instance_country_id=c.instance_country_id and p.company_id=c.id and p.updated_at>:since))
            order by c.name, c.id
            """).setParameter("t", t);
        if (since != null) query.setParameter("since", since);
        @SuppressWarnings("unchecked")
        List<Object[]> companies = query.getResultList();
        Map<UUID, List<PointItem>> points = new HashMap<>();
        List<UUID> ids = companies.stream().map(r -> uuid(r[0])).toList();
        if (!ids.isEmpty()) {
            @SuppressWarnings("unchecked")
            List<Object[]> rows = em.createNativeQuery("""
                select p.company_id, p.id, p.code, p.name, p.city, p.client_name, p.operational_assignment_status, p.updated_at
                from point p
                where p.instance_country_id=:t and p.company_id in (:companies)
                  and p.status='ACTIVE' and p.operational_assignment_status='ASSIGNED'
                order by p.code, p.id
                """).setParameter("t", t).setParameter("companies", ids).getResultList();
            for (Object[] r : rows)
                points.computeIfAbsent(uuid(r[0]), k -> new ArrayList<>())
                    .add(new PointItem(uuid(r[1]), str(r[2]), str(r[3]), str(r[4]), str(r[5]), str(r[6]), instant(r[7])));
        }
        List<CompanyItem> items = new ArrayList<>();
        for (Object[] r : companies) {
            UUID id = uuid(r[0]);
            items.add(new CompanyItem(id, str(r[1]), str(r[2]), str(r[3]), str(r[4]), Boolean.TRUE.equals(r[5]), instant(r[6]),
                points.getOrDefault(id, List.of())));
        }
        return new Companies(t, Instant.now(), items);
    }

    // =====================================================================================================================
    // Conversión de columnas nativas
    // =====================================================================================================================

    static UUID uuid(Object v) {
        return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString());
    }

    static String str(Object v) {
        return v == null ? null : v.toString();
    }

    static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof ZonedDateTime z) return z.toInstant();
        if (v instanceof Timestamp ts) return ts.toInstant();
        return Instant.parse(v.toString());
    }

    static LocalDate localDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate d) return d;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        return LocalDate.parse(v.toString());
    }
}
