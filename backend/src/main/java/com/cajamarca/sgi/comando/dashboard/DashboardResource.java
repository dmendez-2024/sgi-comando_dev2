package com.cajamarca.sgi.comando.dashboard;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.assignments.AssignmentRolePolicy;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.assignments.EmployeeUnavailabilitySnapshot;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.rrhh.ShiftUtilization;
import com.cajamarca.sgi.comando.rrhh.UtilizationCutStore;
import com.cajamarca.sgi.comando.rrhh.UtilizationLevels;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.hibernate.query.NativeQuery;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Aggregates stored records; missing execution sources are not inferred from planning. */
@Path("/api/dashboard")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
public class DashboardResource {
    private static final ZoneId OPERATING_ZONE = ZoneId.of("America/Guayaquil");
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject EntityManager em;
    @Inject AssignmentRolePolicy rolePolicy;
    @Inject CriticalIncidentHistory criticalHistory;
    @Inject UtilizationCutStore cuts;
    @BeanParam DashboardSelection selection = new DashboardSelection();
    private static final Duration COVERAGE_CACHE_TTL = Duration.ofSeconds(20);
    private final Map<String, CachedCoverage> coverageCache = new ConcurrentHashMap<>();
    private record CachedCoverage(OperationalCoverage value, Instant expiresAt) {}

    private ConsignmentWindow selectedWindow(LocalDate week, String period) {
        return selection.window(week, period, LocalDate.now(OPERATING_ZONE));
    }

    public record HumanFactor(Instant calculatedAt, BigDecimal requiredPersonnel, Long workingPersonnel,
                              Long assignedPersonnel, BigDecimal balance, boolean available) {}

    /** Current company FHE, NARE personnel assigned to the company, and NARE personnel currently working. */
    @GET @Path("/human-factor")
    public HumanFactor humanFactor(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        Instant now = Instant.now();
        LocalDate week = parseWeek(weekStart);
        ConsignmentWindow window = selectedWindow(week, null);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        // FHE se compara contra el personal NARE asignado a nivel de compañía; el filtro de cliente no es aplicable.
        if (clientId != null) return unavailableHumanFactor(now);
        if (allowed.isEmpty()) return new HumanFactor(now, BigDecimal.ZERO, 0L, 0L, BigDecimal.ZERO, true);
        if (window.from().isAfter(now)) return unavailableHumanFactor(window.to());
        if (!window.to().isAfter(now)) {
            WorkforceSnapshot workforce = workforceSnapshot(window.to(), allowed);
            if (workforce == null) return unavailableHumanFactor(window.to());
            BigDecimal historicalFhe = requiredPersonnelSnapshot(window.to(), allowed, null);
            if (historicalFhe == null) return unavailableHumanFactor(window.to());
            return new HumanFactor(window.to(), historicalFhe, workforce.workingPersonnel(), workforce.assignedPersonnel(),
                BigDecimal.valueOf(workforce.assignedPersonnel()).subtract(historicalFhe), true);
        }
        String sql = liveWorkforceCtes(clientId != null) + """
            select (select personnel from required),(select count(*) from working),(select count(*) from available)
            """;
        NativeQuery<?> query = em.createNativeQuery(sql).unwrap(NativeQuery.class);
        query.setParameter("tenant", tenant.instanceCountryId());
        query.setParameterList("companies", allowed);
        query.setParameterList("roles", rolePolicy.humanFactorNareRoleCodes());
        query.setParameter("now", now);
        if (clientId != null) query.setParameter("client", clientId);
        Object[] counts = (Object[]) query.getSingleResult();
        BigDecimal liveRequired = (BigDecimal)counts[0];
        long working = ((Number)counts[1]).longValue(), assigned = ((Number)counts[2]).longValue();
        return new HumanFactor(now, liveRequired, working, assigned,
            BigDecimal.valueOf(assigned).subtract(liveRequired), true);
    }

    public record FactorPerson(String employeeId, String status, String post) {}
    public record FactorPersonnel(Instant calculatedAt, boolean available, List<FactorPerson> items) {}

    /** Personal de la tarjeta Factor hombre, en vivo, con su estado: TRABAJANDO, EXCLUIDO (indisponible) o ASIGNADO. */
    @GET @Path("/human-factor/personnel")
    public FactorPersonnel humanFactorPersonnel(@QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        Instant now = Instant.now();
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (clientId != null) return new FactorPersonnel(now, false, List.of());
        if (allowed.isEmpty()) return new FactorPersonnel(now, true, List.of());
        return new FactorPersonnel(now, true, factorPeople(now, allowed));
    }

    /** Personas de la tarjeta Factor hombre en vivo, con su estado. Las usan la tarjeta y la tabla (mismo conjunto). */
    List<FactorPerson> factorPeople(Instant now, Set<UUID> allowed) {
        String sql = liveWorkforceCtes(false) + """
            , working_posts as (
                select wr.employee_id,min(po.name) as post_name
                from working_rows wr
                join post po on po.id=wr.post_id and po.instance_country_id=:tenant
                group by wr.employee_id
            )
            select e.employee_id,
                case when wp.employee_id is not null then 'WORKING'
                     when exists (select 1 from employee_unavailability_snapshot u
                        where u.instance_country_id=e.instance_country_id and u.employee_id=e.employee_id
                          and u.source_status='ACTIVE' and u.starts_at<=:now and u.ends_at>:now) then 'EXCLUDED'
                     else 'ASSIGNED' end as status,
                wp.post_name
            from employee_operational_snapshot e
            left join working_posts wp on wp.employee_id=e.employee_id
            where e.instance_country_id=:tenant and e.company_id in (:companies)
              and e.employment_status='ACTIVE' and e.role_code in (:roles)
              and (e.role_code not in ('Monitor','MONITOR') or wp.employee_id is not null or exists (
                select 1 from operational_assignment ma
                join assignment_plan map on map.id=ma.assignment_plan_id and map.instance_country_id=ma.instance_country_id
                join shift_occurrence msh on msh.id=ma.shift_occurrence_id and msh.instance_country_id=ma.instance_country_id
                join post mpo on mpo.id=msh.post_id and mpo.instance_country_id=msh.instance_country_id
                join point mp on mp.id=mpo.point_id and mp.instance_country_id=mpo.instance_country_id
                join service msv on msv.id=mp.service_id and msv.instance_country_id=mp.instance_country_id
                where ma.instance_country_id=e.instance_country_id
                  and coalesce(ma.actual_employee_id,ma.employee_id)=e.employee_id and ma.status<>'REMOVED'
                  and map.status in ('PUBLISHED','CLOSED') and msv.client_id is not null))
            order by e.employee_id
            """;
        NativeQuery<?> query = em.createNativeQuery(sql).unwrap(NativeQuery.class);
        query.setParameter("tenant", tenant.instanceCountryId());
        query.setParameterList("companies", allowed);
        query.setParameterList("roles", rolePolicy.humanFactorNareRoleCodes());
        query.setParameter("now", now);
        List<FactorPerson> items = new ArrayList<>();
        for (Object row : query.getResultList()) {
            Object[] values = (Object[]) row;
            items.add(new FactorPerson(String.valueOf(values[0]), (String) values[1], (String) values[2]));
        }
        return items;
    }

    public record FactorTableUtilization(String status, String level, Double utilization, Double scheduled, Double capacity) {}
    public record FactorTableUnavailability(String type, Instant startsAt, Instant endsAt) {}
    public record FactorTablePerson(String employeeId, String name, String role, String company, String status, String post,
                                    FactorTableUtilization utilization, FactorTableUnavailability unavailability) {}
    public record FactorTable(boolean available, LocalDate utilizationStart, LocalDate end56, UtilizationCutStore.CutInfo cut,
                              List<FactorTablePerson> items) {}

    static final ZoneId ZONE_EC = ZoneId.of("America/Guayaquil");

    /**
     * Tabla del clic en Factor hombre: el mismo personal de la tarjeta con nombre, utilización de 56 días del último corte
     * e indisponibilidad de la semana actual. Sin leer las asignaciones.
     */
    @GET @Path("/human-factor/table")
    public FactorTable humanFactorTable(@QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        Instant now = Instant.now();
        UUID tenantId = tenant.instanceCountryId();
        LocalDate today = LocalDate.now(ZONE_EC);
        UtilizationCutStore.CutInfo cut = cuts.latest();
        LocalDate utilizationStart = cut == null ? today : cut.periodStart();
        LocalDate end56 = utilizationStart.plusDays(ShiftUtilization.DAYS - 1);
        if (clientId != null) return new FactorTable(false, utilizationStart, end56, cut, List.of());
        // Mismo alcance que la tarjeta y que la tabla anterior (personal de la tarjeta), no el de la lista de Recursos Humanos.
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        List<FactorPerson> people = allowed.isEmpty() ? List.of() : factorPeople(now, allowed);
        if (people.isEmpty()) return new FactorTable(true, utilizationStart, end56, cut, List.of());
        Set<UUID> ids = people.stream().map(p -> UUID.fromString(p.employeeId())).collect(Collectors.toSet());
        Map<UUID, EmployeeOperationalSnapshot> employees = new HashMap<>();
        for (EmployeeOperationalSnapshot e : EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list(
                "instanceCountryId=?1 and employeeId in ?2", tenantId, ids)) employees.put(e.employeeId, e);
        Set<UUID> companyIds = employees.values().stream().map(e -> e.companyId).collect(Collectors.toSet());
        Map<UUID, String> names = Company.<Company>list("instanceCountryId=?1 and id in ?2", tenantId, companyIds).stream()
            .collect(Collectors.toMap(c -> c.id, c -> c.name, (a, b) -> a));
        // Indisponibilidad de la semana actual: la primera (por inicio), como en Recursos Humanos.
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Instant weekFrom = weekStart.atStartOfDay(ZONE_EC).toInstant();
        Instant weekTo = weekStart.plusDays(7).atStartOfDay(ZONE_EC).toInstant();
        Map<UUID, EmployeeUnavailabilitySnapshot> firstUnavailable = new HashMap<>();
        for (EmployeeUnavailabilitySnapshot u : EmployeeUnavailabilitySnapshot.<EmployeeUnavailabilitySnapshot>list(
                "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4", tenantId, ids, weekTo, weekFrom))
            firstUnavailable.merge(u.employeeId, u, (a, b) -> b.startsAt.isBefore(a.startsAt) ? b : a);
        Map<UUID, UtilizationCutStore.AgentSnapshot> results = cut == null ? Map.of() : cuts.results(cut.id(), ids);
        List<FactorTablePerson> items = new ArrayList<>();
        for (FactorPerson p : people) {
            UUID id = UUID.fromString(p.employeeId());
            EmployeeOperationalSnapshot e = employees.get(id);
            if (e == null) continue;
            UtilizationCutStore.AgentSnapshot snapshot = results.get(id);
            FactorTableUtilization utilization = snapshot == null
                ? new FactorTableUtilization("SIN_CORTE", null, null, null, null)
                : tableUtilization(snapshot.result().p56());
            EmployeeUnavailabilitySnapshot u = firstUnavailable.get(id);
            items.add(new FactorTablePerson(p.employeeId(), e.fullName, e.roleCode, names.getOrDefault(e.companyId, "—"),
                p.status(), p.post(), utilization,
                u == null ? null : new FactorTableUnavailability(u.type, u.startsAt, u.endsAt)));
        }
        return new FactorTable(true, utilizationStart, end56, cut, items);
    }

    private static FactorTableUtilization tableUtilization(ShiftUtilization.Period p) {
        return new FactorTableUtilization(p.status().name(), UtilizationLevels.of(p.utilization()), p.utilization(),
            p.scheduled(), p.capacity());
    }

    /** CTE del factor hombre en vivo: FHE, personal en turno con relevo ejecutado y personal disponible. */
    private static String liveWorkforceCtes(boolean clientFilter) {
        return """
            with required as (
                select coalesce(sum(po.fhe),0) as personnel
                from post po
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                where po.instance_country_id=:tenant and p.company_id in (:companies)
                  and p.status='ACTIVE' and po.commercial_status='ACTIVE' and sv.commercial_status='ACTIVE'
            """ + (clientFilter ? " and sv.client_id=:client\n" : "") + """
            ), current_shifts as (
                select sh.*,coalesce(p.company_id,cp.company_id) as company_id,sv.client_id as client_id
                from shift_occurrence sh
                left join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                left join point p on p.id=po.point_id and p.instance_country_id=sh.instance_country_id
                left join service sv on sv.id=p.service_id and sv.instance_country_id=sh.instance_country_id
                left join coordination_post cp on cp.id=sh.coordination_post_id and cp.instance_country_id=sh.instance_country_id
                where sh.instance_country_id=:tenant and coalesce(p.company_id,cp.company_id) in (:companies)
                  and sh.required=true and sh.starts_at<=:now and sh.ends_at>:now
                  and ((p.status='ACTIVE' and po.commercial_status='ACTIVE'
                        and (p.operational_transition_until is null or sh.starts_at>=p.operational_transition_until))
                       or cp.status='ACTIVE')
                  and exists (select 1 from assignment_plan ap where ap.instance_country_id=sh.instance_country_id
                    and ap.company_id=coalesce(p.company_id,cp.company_id) and ap.status in ('PUBLISHED','CLOSED')
                    and ap.week_start=date_trunc('week',sh.starts_at at time zone 'America/Guayaquil')::date)
            ), working_rows as (
                select coalesce(a.actual_employee_id,a.employee_id) as employee_id,sh.post_id
                from current_shifts sh
                join operational_assignment a on a.shift_occurrence_id=sh.id and a.instance_country_id=sh.instance_country_id
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id
                    and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
                    and e.employment_status='ACTIVE' and e.role_code in (:roles)
                where sh.post_id is not null and a.status<>'REMOVED' and ap.status in ('PUBLISHED','CLOSED')
                  and (e.role_code not in ('Monitor','MONITOR') or sh.client_id is not null)
                  and coalesce(a.actual_employee_id,a.employee_id)=(
                    select r.incoming_employee_id from relief_event r
                    where r.instance_country_id=sh.instance_country_id and r.executed_at<=:now
                      and (r.shift_occurrence_id=sh.id or r.shift_occurrence_id is null
                        and r.planned_at=sh.starts_at and (r.post_id=sh.post_id or r.coordination_post_id=sh.coordination_post_id))
                    order by r.executed_at desc,r.created_at desc,r.id desc limit 1)
                  and not exists (select 1 from operator_post_closure c where c.instance_country_id=a.instance_country_id and c.assignment_id=a.id)
                  and not exists (select 1 from operator_shift_sync sy where sy.instance_country_id=a.instance_country_id
                    and sy.assignment_id=a.id and sy.completed_at is not null)
            ), working as (
                select distinct employee_id from working_rows
            ), available as (
                select distinct e.employee_id from employee_operational_snapshot e
                where e.instance_country_id=:tenant and e.company_id in (:companies)
                  and e.employment_status='ACTIVE' and e.role_code in (:roles)
                  and not exists (select 1 from employee_unavailability_snapshot u
                    where u.instance_country_id=e.instance_country_id and u.employee_id=e.employee_id
                      and u.source_status='ACTIVE' and u.starts_at<=:now and u.ends_at>:now)
                  and (e.role_code not in ('Monitor','MONITOR') or exists (
                    select 1 from operational_assignment ma
                    join assignment_plan map on map.id=ma.assignment_plan_id and map.instance_country_id=ma.instance_country_id
                    join shift_occurrence msh on msh.id=ma.shift_occurrence_id and msh.instance_country_id=ma.instance_country_id
                    join post mpo on mpo.id=msh.post_id and mpo.instance_country_id=msh.instance_country_id
                    join point mp on mp.id=mpo.point_id and mp.instance_country_id=mpo.instance_country_id
                    join service msv on msv.id=mp.service_id and msv.instance_country_id=mp.instance_country_id
                    where ma.instance_country_id=e.instance_country_id
                      and coalesce(ma.actual_employee_id,ma.employee_id)=e.employee_id and ma.status<>'REMOVED'
                      and map.status in ('PUBLISHED','CLOSED') and msv.client_id is not null
                  ))
            )
            """;
    }

    private HumanFactor unavailableHumanFactor(Instant capturedAt) {
        return new HumanFactor(capturedAt, null, null, null, null, false);
    }

    private record WorkforceSnapshot(long assignedPersonnel, long workingPersonnel) {}

    private WorkforceSnapshot workforceSnapshot(Instant capturedAt, Set<UUID> companies) {
        Object[] row = (Object[]) em.createNativeQuery("""
            select count(*),sum(assigned_personnel),sum(working_personnel)
            from dashboard_human_factor_workforce_snapshot
            where instance_country_id=:tenant and captured_at=:capturedAt and company_id in (:companies)
            """).unwrap(NativeQuery.class)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("capturedAt", capturedAt)
            .setParameterList("companies", companies).getSingleResult();
        if (((Number) row[0]).longValue() != companies.size() || row[1] == null || row[2] == null) return null;
        return new WorkforceSnapshot(((Number) row[1]).longValue(), ((Number) row[2]).longValue());
    }

    public HumanFactor humanFactor(UUID companyId, UUID clientId) {
        return humanFactor(null, companyId, clientId);
    }

    private BigDecimal requiredPersonnelSnapshot(Instant capturedAt, Set<UUID> allowed, UUID clientId) {
        String sql = """
            select sum(required_personnel)
            from dashboard_human_factor_snapshot
            where instance_country_id=:tenant and captured_at=:capturedAt and company_id in (:companies)
            """ + (clientId == null ? "" : " and client_id=:client");
        NativeQuery<?> query = em.createNativeQuery(sql).unwrap(NativeQuery.class);
        query.setParameter("tenant", tenant.instanceCountryId());
        query.setParameter("capturedAt", capturedAt);
        query.setParameterList("companies", allowed);
        if (clientId != null) query.setParameter("client", clientId);
        return (BigDecimal) query.getSingleResult();
    }

    public record Metrics(LocalDate weekStart, Instant calculatedAt, Double idAverage, Double icAverage,
                          long idSamples, long icSamples, long lateReliefs, long requiredReliefs,
                          Double lateReliefPct, long reliefsOverThreeHours, long previousLateReliefs,
                          long previousRequiredReliefs, Double previousLateReliefPct) {
        /** Backwards-compatible names retained for existing API consumers. */
        @JsonProperty("publishedAssignments") public long publishedAssignments() { return requiredReliefs; }
        @JsonProperty("recordedReliefs") public long recordedReliefs() { return requiredReliefs; }
    }
    public record OperationalCoverage(LocalDate weekStart, long uncoveredPosts, long evaluatedPosts,
                                      long uncoveredShifts, long evaluatedShifts, Double coveragePct,
                                      long previousUncoveredPosts, long previousEvaluatedPosts) {
        /** Backwards-compatible names retained for existing API consumers. */
        @JsonProperty public long uncoveredPoints() { return uncoveredPosts; }
        @JsonProperty public long evaluatedPoints() { return evaluatedPosts; }
        @JsonProperty public long previousUncoveredPoints() { return previousUncoveredPosts; }
        @JsonProperty public long previousEvaluatedPoints() { return previousEvaluatedPosts; }
    }
    public record Suitability(long pointsBelowIdMinimum, long idEvaluatedPoints, Double idGapPct,
                              long pointsBelowFullCompatibility, long icEvaluatedPoints, Double icGapPct) {
        @JsonProperty public long pointsMeetingIdMinimum() { return idEvaluatedPoints - pointsBelowIdMinimum; }
        @JsonProperty public Double idCoveragePct() { return percentage(pointsMeetingIdMinimum(), idEvaluatedPoints); }
        @JsonProperty public long pointsWithFullCompatibility() { return icEvaluatedPoints - pointsBelowFullCompatibility; }
        @JsonProperty public Double icCoveragePct() { return percentage(pointsWithFullCompatibility(), icEvaluatedPoints); }
    }
    public record ConsignmentAttention(UUID pointId, String clientName, String pointName,
                                       LocalDate date, long nonCompliant) {}
    public record ConsignmentCompliance(long nonCompliant, long activeConsignments, long expectedExecutions, Double nonCompliancePct,
                                        List<ConsignmentAttention> attention) {}
    public record SupervisionRouteCompliance(long missedPointVisits, long expectedPointVisits, Double nonCompliancePct,
            // Dos turnos aislados (sección 3, regla 5, PROVISIONAL): solo en vista semana.
            Long twoShiftMissedPointVisits, Long twoShiftExpectedPointVisits,
            Instant twoShiftWindowFrom, Instant twoShiftWindowTo) {
        @JsonProperty public Double twoShiftNonCompliancePct() {
            return twoShiftMissedPointVisits == null ? null : percentage(twoShiftMissedPointVisits, twoShiftExpectedPointVisits);
        }
    }
    public record MissedReliefs(long missedShifts, long assignedShifts) {}
    /**
     * tprMinutes (COM-15): Tiempo Promedio de Resolución de los faltos del período. Cada falto es una inasistencia
     * efectiva finalizada en Consola; se abre en T−10 (igual que el TPR de relevos tardíos). Promedian todos los faltos
     * del período: los resueltos hasta la ejecución del relevo del reemplazo y los abiertos hasta el corte, que es
     * min(ahora, fin de la ventana). Así una semana cerrada no cambia y un abierto cuenta su espera real. openCases son
     * los faltos sin reemplazo elegido o cuyo reemplazo aún no registró el relevo. Hay datos desde el 30/11/2026.
     */
    public record ConfirmedAbsences(long confirmedAbsences, long assignedAgentShifts, Double tprMinutes,
                                    long resolvedCases, long openCases) {
        public ConfirmedAbsences(long confirmedAbsences, long assignedAgentShifts) { this(confirmedAbsences, assignedAgentShifts, null, 0, 0); }
        public ConfirmedAbsences(long confirmedAbsences) { this(confirmedAbsences, 0); }
        @JsonProperty public Double confirmedAbsenceRatePct() { return percentage(confirmedAbsences, assignedAgentShifts); }
    }
    public record CriticalIncidents(long reportedCriticalIncidents, long activePanicAlarms, long unresolvedCriticalIncidents,
            boolean available,Long previousReportedCriticalIncidents,boolean previousAvailable,Instant cutoff,Instant previousCutoff,Instant historyFrom,
            long openReportedCriticalIncidents,Long previousOpenReportedCriticalIncidents,
            // Dos turnos aislados (sección 3, regla 5, PROVISIONAL): solo en vista semana; null en vista turno,
            // donde la ventana principal ya es de dos turnos.
            Long twoShiftReportedCriticalIncidents,Long twoShiftOpenReportedCriticalIncidents,
            Instant twoShiftWindowFrom,Instant twoShiftWindowTo) {
        public CriticalIncidents(long total,long panics,long incidents){
            this(total,panics,incidents,true,null,false,null,null,null,incidents,null,null,null,null,null);
        }
    }
    public record PersonnelRotation(long resignations, long dismissals, long closures, long otherDepartures,
                                    long totalDepartures, double averagePersonnel, Double rotationPct) {}
    public record RiskTrendPoint(LocalDate date, long scheduledPoints, long uncoveredPoints, Double riskIndex) {}

    @GET @Path("/suitability")
    public Suitability suitability(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        LocalDate week = parseWeek(weekStart);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new Suitability(0, 0, null, 0, 0, null);
        ConsignmentWindow window=selectedWindow(week,null);
        Instant now=Instant.now();
        // Población igual que Puestos sin cobertura (coverageCounts): puestos con turno evaluado.
        // Numerador: puestos con al menos un agente que efectivamente cubrió un turno con ID menor al mínimo de su TIER.
        // Sin relevo o sin ID no hay incumplimiento; el puesto sigue en el denominador.
        Instant idCutoff = now;
        String idSql = """
            with evaluated_shifts as (
                select sh.id, sh.instance_country_id, sh.post_id, sh.starts_at
                from shift_occurrence sh
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                where sh.instance_country_id=:tenant and p.company_id in (:companies) and p.status='ACTIVE'
                  and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to
                  and sh.starts_at+interval '2 hours'<=:cutoff
                  and (p.operational_transition_until is null or sh.starts_at>=p.operational_transition_until)
                  and sv.commercial_status='ACTIVE' and po.commercial_status='ACTIVE'
                  and sv.config_status='CONFIGURED' and po.config_status='CONFIGURED'
                  and p.operational_assignment_status is distinct from 'PENDING'
            """+(clientId==null?"":" and sv.client_id=:client")+"""
            ), post_population as (
                select distinct post_id from evaluated_shifts
            ), covering_below as (
                select distinct es.post_id
                from evaluated_shifts es
                join relief_event r on r.instance_country_id=es.instance_country_id and r.executed_at is not null
                  and r.executed_at>=es.starts_at-interval '59 minutes' and r.executed_at<=:cutoff
                  and r.incoming_employee_id is not null
                  and (r.shift_occurrence_id=es.id or (r.shift_occurrence_id is null and r.post_id=es.post_id and r.planned_at=es.starts_at))
                join post po on po.id=es.post_id
                left join operational_assignment a on a.instance_country_id=es.instance_country_id and a.shift_occurrence_id=es.id
                  and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id)=r.incoming_employee_id
                  and exists (select 1 from assignment_plan ap where ap.id=a.assignment_plan_id and ap.status in ('PUBLISHED','CLOSED'))
                where coalesce(r.incoming_id_score,a.id_score) < case upper(trim(coalesce(po.tier,'')))
                    when 'IV' then 9.5 when 'III' then 8.5 when 'II' then 7.5 else 6.5 end
            )
            select (select count(*) from covering_below), (select count(*) from post_population)
            """;
        Object[] idCounts=(Object[])query(idSql,allowed,clientId,window.from(),window.to())
            .setParameter("cutoff",idCutoff).getSingleResult();
        // IC: denominador = misma población que Puestos sin cobertura. Numerador = puestos con al menos un agente que
        // efectivamente cubrió con IC del relevo menor a 100; sin IC guardado cuenta como 0 (insuficiente).
        String icSql = """
            with evaluated_shifts as (
                select sh.id, sh.instance_country_id, sh.post_id, sh.starts_at
                from shift_occurrence sh
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                where sh.instance_country_id=:tenant and p.company_id in (:companies) and p.status='ACTIVE'
                  and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to
                  and sh.starts_at+interval '2 hours'<=:cutoff
                  and (p.operational_transition_until is null or sh.starts_at>=p.operational_transition_until)
                  and sv.commercial_status='ACTIVE' and po.commercial_status='ACTIVE'
                  and sv.config_status='CONFIGURED' and po.config_status='CONFIGURED'
                  and p.operational_assignment_status is distinct from 'PENDING'
            """+(clientId==null?"":" and sv.client_id=:client")+"""
            ), post_population as (
                select distinct post_id from evaluated_shifts
            ), below_ic as (
                -- Solo el IC guardado en el relevo (vigente al momento del relevo). Sin IC guardado cuenta como 0: insuficiente.
                select distinct es.post_id
                from evaluated_shifts es
                join relief_event r on r.instance_country_id=es.instance_country_id and r.executed_at is not null
                  and r.executed_at>=es.starts_at-interval '59 minutes' and r.executed_at<=:cutoff
                  and r.incoming_employee_id is not null
                  and (r.shift_occurrence_id=es.id or (r.shift_occurrence_id is null and r.post_id=es.post_id and r.planned_at=es.starts_at))
                where coalesce(r.incoming_compatibility_index,0)<100
            )
            select (select count(*) from below_ic b join post_population pp on pp.post_id=b.post_id),
                   (select count(*) from post_population)
            """;
        Object[] icCounts=(Object[])query(icSql,allowed,clientId,window.from(),window.to())
            .setParameter("cutoff",idCutoff).getSingleResult();
        long belowId=((Number)idCounts[0]).longValue(),evaluatedId=((Number)idCounts[1]).longValue();
        long belowIc=((Number)icCounts[0]).longValue(),evaluatedIc=((Number)icCounts[1]).longValue();
        return new Suitability(belowId, evaluatedId, percentage(belowId, evaluatedId),
            belowIc, evaluatedIc, percentage(belowIc, evaluatedIc));
    }

    @GET @Path("/consignment-compliance")
    public ConsignmentCompliance consignmentCompliance(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
            @QueryParam("period") String period) {
        LocalDate week = parseWeek(weekStart);
        ConsignmentWindow window = selectedWindow(week, period);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new ConsignmentCompliance(0, 0, 0, null, List.of());
        Instant now = Instant.now();
        String activeSql = """
            select count(*) from consignment c
            join consignment_protocol cp on cp.id=c.protocol_id and cp.instance_country_id=c.instance_country_id
                and cp.point_id=c.point_id
            join point p on p.id=c.point_id and p.instance_country_id=c.instance_country_id
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where c.instance_country_id=:tenant and p.company_id in (:companies) and p.status='ACTIVE'
              and cp.status='ACTIVO' and c.status='VIGENTE'
              and (c.validity_from is null or c.validity_from<:to)
              and (c.validity_until is null or c.validity_until>=:from)
            """ + (clientId == null ? "" : " and sv.client_id=:client");
        long active = ((Number) query(activeSql, allowed, clientId,
            window.from(), window.to()).getSingleResult()).longValue();

        // An expected execution is one active consignment in one published shift whose own deadline has passed.
        // A missing relief does not cancel consignments configured for that shift.
        // Solo cuentan las consignas que el agente debe registrar (confirmación de cumplimiento o evidencia): una de
        // solo lectura nunca deja registro y saldría siempre como no ejecutada. La app acepta una confirmación por
        // consigna y turno, así que una consigna de calendario con varias ventanas en un turno largo es una sola ejecución.
        // El agente confirma tras su relevo, que se hace antes de la hora: si la ventana abre con el turno, la confirmación
        // de esa asignación vale desde 1 hora antes del inicio (accepted_from).
        String slotsSql = """
            with candidate_slots as (
                select c.id as consignment_id, sh.id as shift_id, sh.instance_country_id,
                       p.id as point_id, p.client_name, p.name as point_name,
                       sh.starts_at as shift_start, sh.ends_at as shift_end,
                       case when c.application_type='CALENDAR'
                           then (d.day::date+c.application_time_from) at time zone 'America/Guayaquil'
                           else sh.starts_at end as window_start,
                       case when c.application_type='CALENDAR'
                           then (d.day::date+c.application_time_to
                               + case when c.application_time_to<=c.application_time_from
                                   then interval '1 day' else interval '0 day' end)
                               at time zone 'America/Guayaquil'
                           else sh.ends_at end as due_at
                from consignment c
                join consignment_protocol cp on cp.id=c.protocol_id and cp.instance_country_id=c.instance_country_id
                    and cp.point_id=c.point_id and cp.status='ACTIVO'
                join point p on p.id=c.point_id and p.instance_country_id=c.instance_country_id and p.status='ACTIVE'
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                join post po on po.point_id=p.id and po.instance_country_id=p.instance_country_id
                join shift_occurrence sh on sh.post_id=po.id and sh.instance_country_id=po.instance_country_id
                    and sh.required=true and sh.starts_at<:to and sh.ends_at>=:from
                cross join lateral generate_series(
                    (sh.starts_at at time zone 'America/Guayaquil')::date,
                    ((sh.ends_at-interval '1 microsecond') at time zone 'America/Guayaquil')::date,
                    interval '1 day') as d(day)
                where c.instance_country_id=:tenant and p.company_id in (:companies) and c.status='VIGENTE'
                  and (c.confirmation_required or c.evidence_required)
                  and (c.scope_type='POINT' or exists (
                      select 1 from consignment_post_scope cps
                      where cps.consignment_id=c.id and cps.instance_country_id=c.instance_country_id
                        and cps.post_id=po.id))
                  and exists (select 1
                      from operational_assignment a
                      join assignment_plan ap on ap.id=a.assignment_plan_id
                          and ap.instance_country_id=a.instance_country_id
                          and ap.status in ('PUBLISHED','CLOSED')
                      where a.shift_occurrence_id=sh.id and a.instance_country_id=sh.instance_country_id
                        and a.status<>'REMOVED')
                  and (c.application_type='ALL_TIME' and d.day::date=(sh.starts_at at time zone 'America/Guayaquil')::date
                    or c.application_type='CALENDAR' and c.application_time_from is not null
                        and c.application_time_to is not null
                        and jsonb_exists(c.application_days_json::jsonb, case extract(isodow from d.day::date)::int
                            when 1 then 'MON' when 2 then 'TUE' when 3 then 'WED' when 4 then 'THU'
                            when 5 then 'FRI' when 6 then 'SAT' else 'SUN' end))
            """ + (clientId == null ? "" : " and sv.client_id=:client\n") + """
            ), due_windows as (
                select * from candidate_slots
                where window_start>=shift_start and due_at<=shift_end and window_start<due_at
                  and due_at>=:from and due_at<:to and due_at<=:now
                  and exists (select 1 from consignment c where c.id=consignment_id
                      and (c.validity_from is null or c.validity_from<=due_at)
                      and (c.validity_until is null or c.validity_until>=window_start))
            ), due_slots as (
                select consignment_id,shift_id,instance_country_id,point_id,client_name,point_name,
                       min(window_start) as window_start,max(due_at) as due_at,
                       case when min(window_start)<=shift_start then min(window_start)-interval '1 hour'
                           else min(window_start) end as accepted_from
                from due_windows
                group by consignment_id,shift_id,instance_country_id,point_id,client_name,point_name,shift_start
            ), assessed as (
                select s.point_id,s.client_name,s.point_name,s.due_at,
                       (coalesce(confirmations.rejected,false) or coalesce(photos.rejected,false)
                           or (confirmations.total=0 and photos.total=0)) as failed
                from due_slots s
                left join lateral (
                    select count(*) as total, bool_or(cc.result='NO_CUMPLIDA') as rejected
                    from consignment_compliance cc
                    join operational_assignment a on a.id=cc.assignment_id
                        and a.instance_country_id=cc.instance_country_id
                    where cc.consignment_id=s.consignment_id and cc.instance_country_id=s.instance_country_id
                      and a.shift_occurrence_id=s.shift_id
                      and coalesce(cc.executed_at,cc.occurred_at,cc.confirmed_at)>=s.accepted_from
                      and coalesce(cc.executed_at,cc.occurred_at,cc.confirmed_at)<=s.due_at
                ) confirmations on true
                left join lateral (
                    select count(*) as total, bool_or(vr.status='FAILED') as rejected
                    from consignment_evidence ce
                    join task_execution te on te.target_id=ce.id and te.instance_country_id=ce.instance_country_id
                        and te.target_type='CONSIGNMENT_EVIDENCE' and te.shift_occurrence_id=s.shift_id
                    left join visual_review vr on vr.task_execution_id=te.id and vr.instance_country_id=te.instance_country_id
                        and coalesce(vr.reviewed_at,vr.created_at)<:to
                    where ce.consignment_id=s.consignment_id and ce.instance_country_id=s.instance_country_id
                      and te.executed_at>=s.accepted_from and te.executed_at<=s.due_at
                ) photos on true
            )
            """;
        // Una sola pasada sobre las ventanas vencidas: por punto se obtienen el total y los fallidos.
        String perPointSql = slotsSql + """
            select point_id,client_name,point_name,
                   to_char(max(due_at) filter (where failed) at time zone 'America/Guayaquil','YYYY-MM-DD'),
                   count(*) filter (where failed),count(*)
            from assessed
            group by point_id,client_name,point_name
            order by count(*) filter (where failed) desc,max(due_at) filter (where failed) desc nulls last,point_id
            """;
        long nonCompliant = 0, expected = 0;
        List<ConsignmentAttention> attention = new ArrayList<>();
        for (Object result : query(perPointSql, allowed, clientId,
                window.from(), window.to()).setParameter("now", now).getResultList()) {
            Object[] row = (Object[]) result;
            long failed = ((Number) row[4]).longValue();
            nonCompliant += failed;
            expected += ((Number) row[5]).longValue();
            if (failed > 0) attention.add(new ConsignmentAttention((UUID) row[0], (String) row[1], (String) row[2],
                LocalDate.parse((String) row[3]), failed));
        }
        // Las ad-hoc pendientes solo entran cuando su horario explícito ya venció.
        // Las que siguen dentro de horario no son incumplimientos ni denominador.
        String adhocSql = """
            with pending_adhoc as (
              select r.instance_country_id,r.point_id,
                     case
                       when r.end_date ~ '^[0-9]{2}/[0-9]{2}/[0-9]{4}$'
                         and to_char(to_date(r.end_date,'DD/MM/YYYY'),'DD/MM/YYYY')=r.end_date
                         and r.end_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
                         then to_date(r.end_date,'DD/MM/YYYY')+r.end_time::time
                       when r.end_date ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
                         and to_char(to_date(r.end_date,'YYYY-MM-DD'),'YYYY-MM-DD')=r.end_date
                         and r.end_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
                         then to_date(r.end_date,'YYYY-MM-DD')+r.end_time::time
                       else null
                     end as due_local
              from operator_consignment_review_request r
              where r.instance_country_id=:tenant and r.status='PENDING'
                and r.schedule='Horario' and r.end_date is not null and r.end_time is not null
                and r.end_time ~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
            )
            select count(*)
            from pending_adhoc r
            join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where p.company_id in (:companies) and p.status='ACTIVE' and r.due_local is not null
              and (r.due_local at time zone 'America/Guayaquil')>=:from
              and (r.due_local at time zone 'America/Guayaquil')<:to
              and (r.due_local at time zone 'America/Guayaquil')<=:now
            """ + (clientId == null ? "" : " and sv.client_id=:client");
        long expiredAdhoc = ((Number) query(adhocSql, allowed, clientId,
            window.from(), window.to()).setParameter("now", now).getSingleResult()).longValue();
        nonCompliant += expiredAdhoc;
        expected += expiredAdhoc;

        // Cada registro de Bitácora es un control de acceso efectuado. Si VISINT rechazó uno o varios campos
        // del mismo registro, el control se cuenta una sola vez como incumplido.
        String accessControlSql = """
            select count(distinct r.id),
                   count(distinct r.id) filter (where exists (
                       select 1
                       from task_execution te
                       join visual_review vr on vr.task_execution_id=te.id
                           and vr.instance_country_id=te.instance_country_id
                       where te.instance_country_id=r.instance_country_id
                         and te.group_id=r.id and te.target_type='LOGBOOK_FIELD'
                         and vr.status='FAILED' and coalesce(vr.reviewed_at,vr.created_at)<=:now
                   ))
            from operator_logbook_record r
            join logbook_protocol lp on lp.id=r.protocol_id and lp.instance_country_id=r.instance_country_id
              and lp.application_type in ('INGRESO','AMBOS')
            join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where r.instance_country_id=:tenant and p.company_id in (:companies)
              and r.captured_at>=:from and r.captured_at<:to and r.captured_at<=:now
            """ + (clientId == null ? "" : " and sv.client_id=:client");
        Object[] accessControlCounts = (Object[]) query(accessControlSql, allowed, clientId,
            window.from(), window.to()).setParameter("now", now).getSingleResult();
        expected += ((Number) accessControlCounts[0]).longValue();
        nonCompliant += ((Number) accessControlCounts[1]).longValue();

        // Una patrulla es una ejecución esperada por ventana programada vencida.
        // Sin ejecución, con INCOMPLETA o NO_EJECUTADA suma una sola vez al incumplimiento.
        String patrolSql = """
            select count(distinct oc.id),
                   count(distinct oc.id) filter (where
                       pe.id is null or pe.result in ('INCOMPLETA','NO_EJECUTADA')
                       or oc.status='NO_EJECUTADA'
                       or exists (
                           select 1 from patrol_execution failed_patrol
                           join task_execution te on te.patrol_execution_id=failed_patrol.id
                             and te.instance_country_id=failed_patrol.instance_country_id
                           join visual_review vr on vr.task_execution_id=te.id
                             and vr.instance_country_id=te.instance_country_id
                           where failed_patrol.instance_country_id=oc.instance_country_id
                             and failed_patrol.occurrence_id=oc.id and vr.status='FAILED'
                       ))
            from patrol_occurrence oc
            join patrol_plan pp on pp.id=oc.patrol_plan_id and pp.instance_country_id=oc.instance_country_id and pp.active=true
            join patrol_definition pd on pd.id=pp.patrol_definition_id and pd.instance_country_id=pp.instance_country_id and pd.status='ACTIVO'
            join post po on po.id=pp.post_id and po.instance_country_id=pp.instance_country_id
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id and p.status='ACTIVE'
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            join shift_occurrence sh on sh.post_id=po.id and sh.instance_country_id=po.instance_country_id
              and oc.window_start>=sh.starts_at and oc.window_end<=sh.ends_at and sh.required=true
            join assignment_plan ap on ap.instance_country_id=sh.instance_country_id and ap.company_id=p.company_id
              and ap.week_start=date_trunc('week',sh.starts_at at time zone 'America/Guayaquil')::date
              and ap.status in ('PUBLISHED','CLOSED')
            join operational_assignment a on a.instance_country_id=sh.instance_country_id
              and a.shift_occurrence_id=sh.id and a.assignment_plan_id=ap.id
              and a.status<>'REMOVED'
            left join patrol_execution pe on pe.instance_country_id=oc.instance_country_id
              and (pe.occurrence_id=oc.id or pe.id=oc.execution_id)
            where oc.instance_country_id=:tenant and oc.window_start is not null and oc.window_end is not null
              and oc.window_end>=:from and oc.window_end<:to and oc.window_end<=:now
              and p.company_id in (:companies)
            """ + (clientId == null ? "" : " and sv.client_id=:client");
        Object[] patrolCounts=(Object[])query(patrolSql,allowed,clientId,window.from(),window.to())
            .setParameter("now",now).getSingleResult();
        expected+=((Number)patrolCounts[0]).longValue();
        nonCompliant+=((Number)patrolCounts[1]).longValue();
        return new ConsignmentCompliance(nonCompliant, active, expected,
            percentage(nonCompliant, expected), attention);
    }

    record ConsignmentWindow(Instant from, Instant to) {}

    static ConsignmentWindow consignmentWindow(LocalDate week, String period, LocalDate today) {
        // Existing API callers without a period retain the weekly contract.
        if (period == null) return new ConsignmentWindow(week.atStartOfDay(OPERATING_ZONE).toInstant(),
            week.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant());
        LocalDate end = week.plusDays(6).isAfter(today) ? today : week.plusDays(6);
        LocalDate start = switch (period) {
            case "7d" -> end.minusDays(6);
            case "30d" -> end.minusDays(29);
            case "6m" -> end.minusMonths(6).plusDays(1);
            default -> throw new BadRequestException("period debe ser 7d, 30d o 6m.");
        };
        return new ConsignmentWindow(start.atStartOfDay(OPERATING_ZONE).toInstant(),
            end.plusDays(1).atStartOfDay(OPERATING_ZONE).toInstant());
    }

    /** Inicio del turno de 12h (07:00 o 19:00 America/Guayaquil) vigente en el instante dado. */
    static Instant shiftStartAt(Instant instant) {
        ZonedDateTime local = instant.atZone(OPERATING_ZONE);
        ZonedDateTime day = local.truncatedTo(ChronoUnit.DAYS);
        if (local.getHour() < 7) return day.minusDays(1).withHour(19).toInstant();
        if (local.getHour() < 19) return day.withHour(7).toInstant();
        return day.withHour(19).toInstant();
    }

    /**
     * KPI07/08, regla 5 (sección 3 del documento de Gerencia): el Word exige dos turnos (24h). En vista turno
     * es el seleccionado y el inmediatamente anterior. En vista semana no hay un criterio aprobado por Gerencia
     * para anclarlos; aquí se usa, PROVISIONALMENTE y pendiente de ratificación, el turno vigente en el instante
     * de corte (now, acotado al fin de la semana) y el inmediatamente anterior. Esta ventana se muestra aislada
     * y rotulada junto al número de la semana completa, nunca en su lugar, para no cambiar en silencio lo que
     * ya ve Gerencia.
     */
    static ConsignmentWindow twoShiftWindow(ConsignmentWindow selected, boolean shiftView, Instant now) {
        Instant anchor = shiftView ? selected.from()
            : shiftStartAt(now.isBefore(selected.to()) ? now : selected.to().minusNanos(1));
        return new ConsignmentWindow(anchor.minus(Duration.ofHours(12)), anchor.plus(Duration.ofHours(12)));
    }

    @GET @Path("/operational-coverage")
    public OperationalCoverage operationalCoverage(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        LocalDate week = parseWeek(weekStart);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new OperationalCoverage(week, 0, 0, 0, 0, null, 0, 0);
        String cacheKey = coverageCacheKey(week, companyId, clientId, allowed);
        CachedCoverage cached = coverageCache.get(cacheKey);
        Instant now = Instant.now();
        if (cached != null && now.isBefore(cached.expiresAt())) return cached.value();
        ConsignmentWindow window = selectedWindow(week, null);
        Duration duration = Duration.between(window.from(), window.to());
        Instant currentCutoff = now;
        ConsignmentWindow previousWindow = new ConsignmentWindow(window.from().minus(duration), window.from());
        Instant previousCutoff = now;
        long[] current = coverageCounts(window, allowed, clientId, currentCutoff);
        long[] previous = coverageCounts(previousWindow, allowed, clientId, previousCutoff);
        OperationalCoverage result = new OperationalCoverage(week, current[0], current[1], current[2], current[3],
            percentage(current[1] - current[0], current[1]), previous[0], previous[1]);
        coverageCache.put(cacheKey, new CachedCoverage(result, now.plus(COVERAGE_CACHE_TTL)));
        if (coverageCache.size() > 256) coverageCache.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
        return result;
    }

    private String coverageCacheKey(LocalDate week, UUID companyId, UUID clientId, Set<UUID> allowed) {
        String companies = allowed.stream().map(UUID::toString).sorted().collect(Collectors.joining(","));
        return tenant.instanceCountryId()+"|"+week+"|"+selection.view+"|"+selection.shiftStart+"|"+companyId+"|"+clientId+"|"+companies;
    }

    private long[] coverageCounts(ConsignmentWindow window, Set<UUID> allowed, UUID clientId, Instant cutoff) {
        String sql = """
            with evaluated_shifts as (
                select sh.id, sh.instance_country_id, sh.post_id, sh.starts_at,
                       exists (select 1 from relief_event r
                           where r.instance_country_id=sh.instance_country_id and r.executed_at is not null
                              and r.executed_at<=:cutoff
                              -- Desde T-59 hasta el corte: un relevo ejecutado después de T+120 también cubre el turno
                              -- y lo saca del conteo, como en la Consola (decisión del usuario, 23/12/2026).
                              and r.executed_at>=sh.starts_at-interval '59 minutes'
                             and (r.shift_occurrence_id=sh.id
                                 or (r.shift_occurrence_id is null and r.post_id=sh.post_id and r.planned_at=sh.starts_at)))
                       as has_relief
                from shift_occurrence sh
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                where sh.instance_country_id=:tenant and p.company_id in (:companies) and p.status='ACTIVE'
                  and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to
                  and sh.starts_at+interval '2 hours'<=:cutoff
                  and (p.operational_transition_until is null or sh.starts_at>=p.operational_transition_until)
                  and sv.commercial_status='ACTIVE' and po.commercial_status='ACTIVE'
                  and sv.config_status='CONFIGURED' and po.config_status='CONFIGURED'
                  and p.operational_assignment_status is distinct from 'PENDING'
            """ + (clientId == null ? "" : " and sv.client_id=:client\n") + """
            ), post_results as (
                select post_id, bool_or(not has_relief) as uncovered from evaluated_shifts group by post_id
            )
            select (select count(*) from post_results where uncovered),
                   (select count(*) from post_results),
                   (select count(*) from evaluated_shifts where not has_relief),
                   (select count(*) from evaluated_shifts)
            """;
        Object[] row = (Object[]) query(sql, allowed, clientId,
            window.from(), window.to())
            .setParameter("cutoff", cutoff).getSingleResult();
        return new long[]{((Number) row[0]).longValue(), ((Number) row[1]).longValue(),
            ((Number) row[2]).longValue(), ((Number) row[3]).longValue()};
    }

    @GET @Path("/supervision-route-compliance")
    public SupervisionRouteCompliance supervisionRouteCompliance(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        LocalDate week = parseWeek(weekStart);
        Instant now = Instant.now();
        ConsignmentWindow window = selection.window(week, null, LocalDate.now(OPERATING_ZONE));
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new SupervisionRouteCompliance(0, 0, null, null, null, null, null);
        long[] counts = supervisionCounts(allowed, clientId, window, now);
        long missed = counts[0], expected = counts[1];
        Long twoShiftMissed = null, twoShiftExpected = null; Instant twoShiftFrom = null, twoShiftTo = null;
        if (!"shift".equals(selection.view)) {
            ConsignmentWindow twoShift = twoShiftWindow(window, false, now);
            long[] twoShiftCounts = supervisionCounts(allowed, clientId, twoShift, now);
            twoShiftMissed = twoShiftCounts[0]; twoShiftExpected = twoShiftCounts[1];
            twoShiftFrom = twoShift.from(); twoShiftTo = twoShift.to();
        }
        return new SupervisionRouteCompliance(missed, expected, percentage(missed, expected),
            twoShiftMissed, twoShiftExpected, twoShiftFrom, twoShiftTo);
    }

    private long[] supervisionCounts(Set<UUID> allowed, UUID clientId, ConsignmentWindow window, Instant now) {
        String sql = """
            with point_obligations as (
            select distinct sh.id as shift_id, sr.id as route_id, rp.point_id,
                   exists (
                     select 1 from supervisor_evaluation e
                     join operational_assignment a on a.id=e.supervisor_assignment_id
                         and a.instance_country_id=e.instance_country_id and a.status<>'REMOVED'
                     where e.instance_country_id=sh.instance_country_id and e.point_id=rp.point_id
                       and e.status='COMPLETED' and e.captured_at<=:now and a.shift_occurrence_id=sh.id
                   ) as visited
            from shift_occurrence sh
            join coordination_post cp on cp.id=sh.coordination_post_id and cp.instance_country_id=sh.instance_country_id
                and cp.post_type='SUPERVISION'
            join assignment_plan ap on ap.instance_country_id=sh.instance_country_id
                and ap.company_id=cp.company_id
                and ap.week_start=date_trunc('week',sh.starts_at at time zone 'America/Guayaquil')::date and ap.status in ('PUBLISHED','CLOSED')
            join supervision_route sr on sr.id=sh.supervision_route_id and sr.instance_country_id=sh.instance_country_id
                and sr.coordination_post_id=cp.id and sr.status in ('ACTIVE','REPLACED')
            join supervision_route_point rp on rp.route_id=sr.id and rp.instance_country_id=sr.instance_country_id
            join point p on p.id=rp.point_id and p.instance_country_id=rp.instance_country_id and p.status='ACTIVE'
                and p.company_id=cp.company_id
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where sh.instance_country_id=:tenant and cp.company_id in (:companies)
              and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to and sh.starts_at<=:now
            """ + (clientId == null ? "" : " and sv.client_id=:client\n") + """
            ), point_results as (
              -- Un punto visitado por cualquiera de sus rutas/turnos en la ventana cuenta una sola vez.
              select point_id, bool_or(visited) as visited from point_obligations group by point_id
            )
            select count(*) filter (where not visited), count(*) from point_results
            """;
        Object[] row = (Object[]) query(sql, allowed, clientId,
            window.from(), window.to())
            .setParameter("now", now).getSingleResult();
        return new long[]{((Number) row[0]).longValue(), ((Number) row[1]).longValue()};
    }

    /** Confirmed effective Console absences per agent-turn, against started assigned agent-turns. */
    @GET @Path("/confirmed-absences")
    public ConfirmedAbsences confirmedAbsences(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
            @QueryParam("period") String period) {
        LocalDate week = parseWeek(weekStart);
        ConsignmentWindow window = selectedWindow(week, period);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new ConfirmedAbsences(0, 0);
        Instant now=Instant.now();
        // Corte del TPR de faltos: min(ahora, fin de la ventana). Un relevo posterior al fin de la ventana no resuelve el falto de esa ventana.
        Instant cutoff=window.to().isBefore(now)?window.to():now;
        String sql = """
            with assigned_agent_turns as (
                select sh.id as shift_id,a.employee_id
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                  and ap.status in ('PUBLISHED','CLOSED')
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id and p.status='ACTIVE'
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                where a.instance_country_id=:tenant and p.company_id in (:companies)
                  and a.status<>'REMOVED' and a.employee_id is not null and sh.required=true
                  and sh.starts_at>=:from and sh.starts_at<:to and sh.starts_at<=:now
            """+(clientId==null?"":" and sv.client_id=:client")+"""
                union
                select sh.id as shift_id,a.actual_employee_id as employee_id
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                  and ap.status in ('PUBLISHED','CLOSED')
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id and p.status='ACTIVE'
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                where a.instance_country_id=:tenant and p.company_id in (:companies)
                  and a.status<>'REMOVED' and a.actual_employee_id is not null and sh.required=true
                  and sh.starts_at>=:from and sh.starts_at<:to and sh.starts_at<=:now
            """+(clientId==null?"":" and sv.client_id=:client")+"""
            ), console_absence_turns as (
                select distinct sh.id as shift_id,person.employee_id::uuid as employee_id
                from incident_notification n
                join point p on p.id=n.point_id and p.instance_country_id=n.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                join shift_occurrence sh on sh.id=(n.payload_json::jsonb->>'targetShiftId')::uuid
                  and sh.instance_country_id=n.instance_country_id and sh.post_id=n.post_id
                cross join lateral jsonb_array_elements_text(
                  coalesce(n.payload_json::jsonb->'collaboratorIds','[]'::jsonb)
                ) as person(employee_id)
                where n.instance_country_id=:tenant and n.company_id in (:companies)
                  and n.status='FINALIZED' and n.payload_json::jsonb->>'absenceMode'='EFFECTIVE'
                  and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to and sh.starts_at<=:now
            """+(clientId==null?"":" and sv.client_id=:client")+"""
            ), absence_cases as (
                select n.id, sh.starts_at, rr.executed_at as resolved_at
                from incident_notification n
                join point p on p.id=n.point_id and p.instance_country_id=n.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                join shift_occurrence sh on sh.id=(n.payload_json::jsonb->>'targetShiftId')::uuid
                  and sh.instance_country_id=n.instance_country_id and sh.post_id=n.post_id
                left join reporting_coverage_event e on e.instance_country_id=n.instance_country_id
                  and e.source_type='INCIDENT_NOTIFICATION' and e.source_event_id=n.id::text
                  and e.shift_occurrence_id=sh.id and e.uncovered_to is not null
                left join relief_event rr on rr.id=e.replacement_relief_event_id and rr.instance_country_id=n.instance_country_id
                  and rr.executed_at is not null and rr.executed_at<=:cutoff
                where n.instance_country_id=:tenant and n.company_id in (:companies)
                  and n.status='FINALIZED' and n.payload_json::jsonb->>'absenceMode'='EFFECTIVE'
                  and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to and sh.starts_at<=:now
            """+(clientId==null?"":" and sv.client_id=:client")+"""
            ), all_agent_turns as (
                select shift_id,employee_id from assigned_agent_turns
                union
                select shift_id,employee_id from console_absence_turns
            )
            select (select count(*) from console_absence_turns),
                   (select count(*) from all_agent_turns),
                   (select avg(greatest(0,extract(epoch from (coalesce(resolved_at,:cutoff)-(starts_at-interval '10 minutes')))/60))
                      from absence_cases),
                   (select count(*) from absence_cases where resolved_at is not null),
                   (select count(*) from absence_cases where resolved_at is null)
            """;
        Object[] counts=(Object[])query(sql,allowed,clientId,window.from(),window.to())
            .setParameter("now",now).setParameter("cutoff",cutoff).getSingleResult();
        return new ConfirmedAbsences(((Number)counts[0]).longValue(),((Number)counts[1]).longValue(),
            counts[2]==null?null:((Number)counts[2]).doubleValue(),((Number)counts[3]).longValue(),((Number)counts[4]).longValue());
    }

    @GET @Path("/missed-reliefs")
    public MissedReliefs missedReliefs(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        LocalDate week = parseWeek(weekStart);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new MissedReliefs(0, 0);
        String sql = """
            select count(*) filter (where not exists (
                     select 1 from relief_event r
                     where r.instance_country_id=sh.instance_country_id and r.executed_at is not null
                       and (r.shift_occurrence_id=sh.id or r.shift_occurrence_id is null
                           and r.post_id=sh.post_id and r.planned_at=sh.starts_at))),
                   count(*)
            from shift_occurrence sh
            join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id and p.status='ACTIVE'
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where sh.instance_country_id=:tenant and p.company_id in (:companies)
              and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to and sh.ends_at<=:now
              and (p.operational_transition_until is null or sh.starts_at>=p.operational_transition_until)
              and exists (select 1 from operational_assignment a
                  join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                  where a.instance_country_id=sh.instance_country_id and a.shift_occurrence_id=sh.id
                    and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
                    and ap.status in ('PUBLISHED','CLOSED'))
            """ + (clientId == null ? "" : " and sv.client_id=:client");
        Object[] counts = (Object[]) query(sql, allowed, clientId,
            selectedWindow(week, null).from(), selectedWindow(week, null).to())
            .setParameter("now", Instant.now()).getSingleResult();
        return new MissedReliefs(((Number) counts[0]).longValue(), ((Number) counts[1]).longValue());
    }

    @GET @Path("/critical-incidents")
    public CriticalIncidents criticalIncidents(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        LocalDate week=parseWeek(weekStart);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new CriticalIncidents(0, 0, 0);
        ConsignmentWindow selected=selectedWindow(week,null);Instant now=Instant.now();
        ConsignmentWindow window="shift".equals(selection.view)
            ? new ConsignmentWindow(selected.from().minus(Duration.between(selected.from(),selected.to())),selected.to())
            : selected;
        Instant cutoff=now;
        CriticalIncidentHistory.PeriodSnapshot current=criticalHistory.during(allowed,clientId,window.from(),window.to(),cutoff,now);
        ConsignmentWindow previousWindow=new ConsignmentWindow(window.from().minus(Duration.between(window.from(),window.to())),window.from());
        Instant previousCutoff=now;
        CriticalIncidentHistory.PeriodSnapshot previous=criticalHistory.during(allowed,clientId,previousWindow.from(),previousWindow.to(),previousCutoff,now);
        Long twoShiftReported=null,twoShiftOpen=null;Instant twoShiftFrom=null,twoShiftTo=null;
        if (!"shift".equals(selection.view)) {
            ConsignmentWindow twoShift=twoShiftWindow(selected,false,now);
            CriticalIncidentHistory.PeriodSnapshot twoShiftSnapshot=criticalHistory.during(allowed,clientId,twoShift.from(),twoShift.to(),now,now);
            twoShiftFrom=twoShift.from();twoShiftTo=twoShift.to();
            if (twoShiftSnapshot.available()) { twoShiftReported=twoShiftSnapshot.reported(); twoShiftOpen=twoShiftSnapshot.open(); }
        }
        return new CriticalIncidents(current.reported(),current.openPanics(),current.openIncidents(),current.available(),
            previous.available()?previous.reported():null,previous.available(),cutoff,previousCutoff,current.historyFrom(),current.open(),
            previous.available()?previous.open():null,twoShiftReported,twoShiftOpen,twoShiftFrom,twoShiftTo);
    }
    @GET @Path("/operational-risk-trend")
    public List<RiskTrendPoint> operationalRiskTrend(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
            @QueryParam("period") @DefaultValue("30d") String period) {
        LocalDate week;
        try {
            week = (weekStart == null ? LocalDate.now(OPERATING_ZONE) : LocalDate.parse(weekStart))
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        } catch (DateTimeException error) { throw new BadRequestException("weekStart debe ser una fecha YYYY-MM-DD."); }
        LocalDate end = week.plusDays(6);
        LocalDate today = LocalDate.now(OPERATING_ZONE);
        if (end.isAfter(today)) end = today;
        LocalDate start = switch (period) {
            case "7d" -> end.minusDays(6);
            case "30d" -> end.minusDays(29);
            case "6m" -> end.minusMonths(6).plusDays(1);
            default -> throw new BadRequestException("period debe ser 7d, 30d o 6m.");
        };
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        List<RiskTrendPoint> trend = new ArrayList<>((int) (end.toEpochDay() - start.toEpochDay() + 1));
        if (allowed.isEmpty()) {
            for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) trend.add(new RiskTrendPoint(day, 0, 0, null));
            return trend;
        }
        String sql = """
            with point_days as (
                select (sh.starts_at at time zone 'America/Guayaquil')::date as day,
                       p.id as point_id,
                       bool_or(not exists (
                           select 1 from operational_assignment a
                           where a.instance_country_id=sh.instance_country_id
                             and a.shift_occurrence_id=sh.id and a.status<>'REMOVED'
                       )) as uncovered
                from shift_occurrence sh
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=sh.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                where sh.instance_country_id=:tenant and p.company_id in (:companies)
                  and sh.required=true and sh.starts_at>=:from and sh.starts_at<:to
            """ + (clientId == null ? "" : " and sv.client_id=:client") + """
                group by day,p.id
            )
            select day,count(*) as scheduled_points,count(*) filter (where uncovered) as uncovered_points
            from point_days group by day order by day
            """;
        NativeQuery<?> query = em.createNativeQuery(sql).unwrap(NativeQuery.class);
        query.setParameter("tenant", tenant.instanceCountryId());
        query.setParameterList("companies", allowed);
        query.setParameter("from", start.atStartOfDay(OPERATING_ZONE).toInstant());
        query.setParameter("to", end.plusDays(1).atStartOfDay(OPERATING_ZONE).toInstant());
        if (clientId != null) query.setParameter("client", clientId);
        java.util.Map<LocalDate, long[]> counts = new java.util.HashMap<>();
        for (Object result : query.getResultList()) {
            Object[] row = (Object[]) result;
            LocalDate day = row[0] instanceof LocalDate local ? local : ((java.sql.Date) row[0]).toLocalDate();
            counts.put(day, new long[]{((Number) row[1]).longValue(), ((Number) row[2]).longValue()});
        }
        for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1)) {
            long[] values = counts.get(day);
            long scheduled = values == null ? 0 : values[0], uncovered = values == null ? 0 : values[1];
            trend.add(new RiskTrendPoint(day, scheduled, uncovered,
                scheduled == 0 ? null : Math.round(1000d * uncovered / scheduled) / 10d));
        }
        return trend;
    }

    @GET @Path("/metrics")
    public Metrics metrics(@QueryParam("weekStart") String weekStart,
                           @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
                           @QueryParam("period") String period) {
        LocalDate week;
        try {
            week = (weekStart == null ? LocalDate.now(OPERATING_ZONE) : LocalDate.parse(weekStart))
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        } catch (DateTimeException error) { throw new BadRequestException("weekStart debe ser una fecha YYYY-MM-DD."); }
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        Instant now = Instant.now();
        ConsignmentWindow reliefWindow = selectedWindow(week, period);
        if (allowed.isEmpty()) return new Metrics(week, now, null, null, 0, 0, 0, 0, null, 0, 0, 0, null);
        Instant from = selectedWindow(week, null).from();
        Instant to = selectedWindow(week, null).to();
        String points = """
            with scoped_points as (
                select p.id from point p join service s on s.id=p.service_id
                    and s.instance_country_id=p.instance_country_id
                where p.instance_country_id=:tenant and p.company_id in (:companies)
            """ + (clientId == null ? "" : " and s.client_id=:client") + ") ";
        Object[] scores = (Object[]) query(points + """
            select sum(a.id_score * greatest(extract(epoch from (s.ends_at-s.starts_at)), 1))
                     / nullif(sum(case when a.id_score is not null then greatest(extract(epoch from (s.ends_at-s.starts_at)), 1) end),0),
                   sum(a.compatibility_index * greatest(extract(epoch from (s.ends_at-s.starts_at)), 1))
                     / nullif(sum(case when a.compatibility_index is not null then greatest(extract(epoch from (s.ends_at-s.starts_at)), 1) end),0),
                   count(a.id_score), count(a.compatibility_index)
            from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join post p on p.id=s.post_id and p.instance_country_id=s.instance_country_id
            where a.instance_country_id=:tenant and p.point_id in (select id from scoped_points)
                and a.status<>'REMOVED' and s.ends_at>=:from and s.ends_at<:to and s.ends_at<=:now
            """, allowed, clientId, from, to).setParameter("now", now).getSingleResult();
        String eligibleAssignments = """
            , eligible_assignments as (
                select a.id as assignment_id, sh.id as shift_id, sh.post_id, sh.starts_at, sh.ends_at,
                       sh.instance_country_id
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                    and ap.status in ('PUBLISHED','CLOSED')
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                    and sh.required=true
                join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
                join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
                join service sv on sv.id=pt.service_id and sv.instance_country_id=pt.instance_country_id
                where a.instance_country_id=:tenant and a.status<>'REMOVED'
                  and ap.company_id=pt.company_id
                  and ap.week_start=date_trunc('week',sh.starts_at at time zone 'America/Guayaquil')::date
                  and p.point_id in (select id from scoped_points)
                  and coalesce(a.actual_employee_id,a.employee_id) is not null
                  and sh.starts_at-interval '10 minutes'<=:now
                  and sh.starts_at>=:from and sh.starts_at<:to
            )
            """;
        // Criterio de Gerencia (respuesta de Rubén, pregunta 05): tardío = relevo ejecutado después de T-10 y hasta T+120
        // inclusive. Un relevo ejecutado exactamente en T-10 es a tiempo. Los pendientes NO cuentan en el numerador hasta
        // que se ejecuten; lo no realizado (sin ejecución válida en T-59..T+120) queda fuera, en su propia tarjeta.
        // D (denominador) conserva todos los exigibles al corte, incluidos los pendientes.
        Object[] currentReliefs = (Object[]) query(points + eligibleAssignments + """
            select (select count(distinct shift_id) from eligible_assignments),
                   (select count(distinct ea.shift_id)
                    from eligible_assignments ea
                    where not exists (
                        select 1 from relief_event r where r.instance_country_id=ea.instance_country_id
                          and (r.shift_occurrence_id=ea.shift_id or (r.shift_occurrence_id is null
                               and r.post_id=ea.post_id and r.planned_at=ea.starts_at))
                          and r.executed_at is not null
                          and r.executed_at>=ea.starts_at-interval '59 minutes'
                          and r.executed_at<=ea.starts_at-interval '10 minutes')
                      and (
                        exists (
                            select 1 from relief_event r where r.instance_country_id=ea.instance_country_id
                              and (r.shift_occurrence_id=ea.shift_id or (r.shift_occurrence_id is null
                                   and r.post_id=ea.post_id and r.planned_at=ea.starts_at))
                              and r.executed_at is not null
                              and r.executed_at>ea.starts_at-interval '10 minutes'
                              and r.executed_at<=ea.starts_at+interval '120 minutes'
                              and r.executed_at<=:now)
                        )),
                   (select count(distinct ea.assignment_id)
                    from eligible_assignments ea
                    join relief_event r on r.instance_country_id=ea.instance_country_id
                      and (r.shift_occurrence_id=ea.shift_id or (r.shift_occurrence_id is null
                           and r.post_id=ea.post_id and r.planned_at=ea.starts_at))
                    where r.executed_at is not null and r.executed_at>ea.ends_at+interval '3 hours'
                      and r.executed_at<=:now)
            """, allowed, clientId, reliefWindow.from(), reliefWindow.to()).setParameter("now",now).getSingleResult();
        Duration reliefDuration = Duration.between(reliefWindow.from(), reliefWindow.to());
        ConsignmentWindow previousReliefWindow = new ConsignmentWindow(reliefWindow.from().minus(reliefDuration), reliefWindow.from());
        // Use separate aggregates so unperformed reliefs stay in the denominator but not in the late numerator.
        Object[] previousCounts = (Object[]) query(points + eligibleAssignments + """
            select count(distinct shift_id),
                   (select count(distinct ea.shift_id)
                    from eligible_assignments ea
                    where not exists (
                        select 1 from relief_event r where r.instance_country_id=ea.instance_country_id
                          and (r.shift_occurrence_id=ea.shift_id or (r.shift_occurrence_id is null
                               and r.post_id=ea.post_id and r.planned_at=ea.starts_at))
                          and r.executed_at is not null
                          and r.executed_at>=ea.starts_at-interval '59 minutes'
                          and r.executed_at<=ea.starts_at-interval '10 minutes')
                      and (
                        exists (
                            select 1 from relief_event r where r.instance_country_id=ea.instance_country_id
                              and (r.shift_occurrence_id=ea.shift_id or (r.shift_occurrence_id is null
                                   and r.post_id=ea.post_id and r.planned_at=ea.starts_at))
                              and r.executed_at is not null
                              and r.executed_at>ea.starts_at-interval '10 minutes'
                              and r.executed_at<=ea.starts_at+interval '120 minutes'
                              and r.executed_at<=:now)
                        ))
            from eligible_assignments
            """, allowed, clientId, previousReliefWindow.from(), previousReliefWindow.to())
            .setParameter("now",now).getSingleResult();
        return new Metrics(week, now, value(scores[0]), value(scores[1]),
            ((Number)scores[2]).longValue(), ((Number)scores[3]).longValue(),
            ((Number)currentReliefs[1]).longValue(), ((Number)currentReliefs[0]).longValue(),
            percentage(((Number)currentReliefs[1]).longValue(),((Number)currentReliefs[0]).longValue()),
            ((Number)currentReliefs[2]).longValue(), ((Number)previousCounts[1]).longValue(),
            ((Number)previousCounts[0]).longValue(),
            percentage(((Number)previousCounts[1]).longValue(),((Number)previousCounts[0]).longValue()));
    }

    /** Minutos de retraso = ejecución − (T−10), solo para relevos tardíos efectivamente ejecutados (no
     * pendientes). Rangos sin solapamiento, límite derecho inclusive, confirmar si existe convención oficial.
     * tprMinutes reutiliza el mismo caso de relevo del Historial de Consola (ConsoleCaseResource.reliefStages):
     * «apertura» = entra a Tardío en T−10, «resolución efectiva» = queda Efectuado al registrarse. Solo casos
     * resueltos cuentan (ver QA05/sección 5: abiertos quedan fuera del promedio, no en N/A si hay al menos uno). */
    public record LateReliefHistogram(long from0to10, long from10to20, long from20to30, long from30to60,
                                      long over60, long total, Double tprMinutes) {}

    @GET @Path("/late-relief-histogram")
    public LateReliefHistogram lateReliefHistogram(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
            @QueryParam("period") String period) {
        LocalDate week;
        try {
            week = (weekStart == null ? LocalDate.now(OPERATING_ZONE) : LocalDate.parse(weekStart))
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        } catch (DateTimeException error) { throw new BadRequestException("weekStart debe ser una fecha YYYY-MM-DD."); }
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        if (allowed.isEmpty()) return new LateReliefHistogram(0, 0, 0, 0, 0, 0, null);
        Instant now = Instant.now();
        ConsignmentWindow window = selectedWindow(week, period);
        String sql = """
            with scoped_points as (
                select p.id from point p join service s on s.id=p.service_id
                    and s.instance_country_id=p.instance_country_id
                where p.instance_country_id=:tenant and p.company_id in (:companies)
            """ + (clientId == null ? "" : " and s.client_id=:client") + """
            ), eligible_assignments as (
                select sh.id as shift_id, sh.post_id, sh.starts_at
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                    and ap.status in ('PUBLISHED','CLOSED')
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                    and sh.required=true
                join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
                join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
                where a.instance_country_id=:tenant and a.status<>'REMOVED'
                  and ap.company_id=pt.company_id
                  and ap.week_start=date_trunc('week',sh.starts_at at time zone 'America/Guayaquil')::date
                  and pt.id in (select id from scoped_points)
                  and coalesce(a.actual_employee_id,a.employee_id) is not null
                  and sh.starts_at-interval '10 minutes'<=:now
                  and sh.starts_at>=:from and sh.starts_at<:to
            ), late_executions as (
                select distinct on (ea.shift_id)
                       ea.shift_id,
                       extract(epoch from (r.executed_at-(ea.starts_at-interval '10 minutes')))/60 as delay_minutes
                from eligible_assignments ea
                join relief_event r on r.instance_country_id=:tenant
                  and (r.shift_occurrence_id=ea.shift_id or (r.shift_occurrence_id is null
                       and r.post_id=ea.post_id and r.planned_at=ea.starts_at))
                where r.executed_at is not null and r.executed_at>ea.starts_at-interval '10 minutes'
                  and r.executed_at<=ea.starts_at+interval '120 minutes' and r.executed_at<=:now
                  and not exists (
                      select 1 from relief_event r2 where r2.instance_country_id=r.instance_country_id
                        and (r2.shift_occurrence_id=ea.shift_id or (r2.shift_occurrence_id is null
                             and r2.post_id=ea.post_id and r2.planned_at=ea.starts_at))
                        and r2.executed_at is not null
                        and r2.executed_at>=ea.starts_at-interval '59 minutes'
                        and r2.executed_at<=ea.starts_at-interval '10 minutes')
                order by ea.shift_id, r.executed_at
            )
            select count(*) filter (where delay_minutes>0 and delay_minutes<=10),
                   count(*) filter (where delay_minutes>10 and delay_minutes<=20),
                   count(*) filter (where delay_minutes>20 and delay_minutes<=30),
                   count(*) filter (where delay_minutes>30 and delay_minutes<=60),
                   count(*) filter (where delay_minutes>60),
                   count(*), avg(delay_minutes)
            from late_executions
            """;
        Object[] row = (Object[]) query(sql, allowed, clientId, window.from(), window.to())
            .setParameter("now", now).getSingleResult();
        return new LateReliefHistogram(((Number)row[0]).longValue(), ((Number)row[1]).longValue(),
            ((Number)row[2]).longValue(), ((Number)row[3]).longValue(), ((Number)row[4]).longValue(),
            ((Number)row[5]).longValue(), row[6] == null ? null : ((Number)row[6]).doubleValue());
    }

    /**
     * Personnel rotation only uses classified SIC:RRHH departures. Inactivations
     * with no reason are deliberately excluded rather than guessed as resignations.
     */
    @GET @Path("/personnel-rotation")
    public PersonnelRotation personnelRotation(@QueryParam("weekStart") String weekStart,
            @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
            @QueryParam("period") String period) {
        LocalDate week = parseWeek(weekStart);
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); allowed = Set.of(companyId); }
        allowed = rotationCompanies(allowed, clientId);
        if (allowed.isEmpty()) return new PersonnelRotation(0, 0, 0, 0, 0, 0, null);

        ConsignmentWindow window = selectedWindow(week, period);
        Instant now = Instant.now();
        Instant cutoff = window.to().isAfter(now) ? now : window.to();
        if (!cutoff.isAfter(window.from())) return new PersonnelRotation(0, 0, 0, 0, 0, 0, null);
        Object[] departures = (Object[]) query("""
            select count(*) filter (where separation_reason='RESIGNATION' and not due_to_point_closure),
                   count(*) filter (where separation_reason='DISMISSAL' and not due_to_point_closure),
                   count(*) filter (where due_to_point_closure or separation_reason='POINT_CLOSURE'),
                   count(*) filter (where separation_reason='OTHER' and not due_to_point_closure),
                   count(*)
            from employee_separation_event
            where instance_country_id=:tenant and company_id in (:companies)
              and effective_at>=:from and effective_at<:to
            """, allowed, null, window.from(), cutoff).getSingleResult();
        NativeQuery<?> averageQuery = em.createNativeQuery("""
            with employee_spells as (
                select e.employee_id, cm.company_id,
                       greatest(:from,cm.starts_at,
                           coalesce(e.employment_start_date::timestamp at time zone 'America/Guayaquil',:from)) as started_at,
                       least(:to,coalesce(cm.ends_at,:to),case when e.employment_status='ACTIVE' then :to else coalesce((
                           select min(se.effective_at)
                           from employee_separation_event se
                           where se.instance_country_id=e.instance_country_id and se.employee_id=e.employee_id
                             and se.company_id=cm.company_id
                             and se.effective_at>=greatest(cm.starts_at,
                                 coalesce(e.employment_start_date::timestamp at time zone 'America/Guayaquil','-infinity'::timestamptz))
                             and se.effective_at<:to
                       ),cm.starts_at) end) as ended_at
                from employee_operational_snapshot e
                join company_membership cm on cm.instance_country_id=e.instance_country_id
                    and cm.employee_id=e.employee_id and cm.membership_type='PRIMARY'
                where e.instance_country_id=:tenant and cm.company_id in (:companies)
                  and e.employment_status in ('ACTIVE','INACTIVE')
                  and cm.starts_at<:to and coalesce(cm.ends_at,:to)>:from
            ), person_days as (
                select greatest(0, extract(epoch from (ended_at-started_at)) / 86400.0) as days
                from employee_spells
            )
            select coalesce(sum(days) / nullif(extract(epoch from (cast(:to as timestamptz)-cast(:from as timestamptz))) / 86400.0,0),0)
            from person_days
            """).unwrap(NativeQuery.class);
        averageQuery.setParameter("tenant", tenant.instanceCountryId());
        averageQuery.setParameterList("companies", allowed);
        averageQuery.setParameter("from", window.from());
        averageQuery.setParameter("to", cutoff);
        double averagePersonnel = ((Number) averageQuery.getSingleResult()).doubleValue();
        long resignations = ((Number) departures[0]).longValue();
        long dismissals = ((Number) departures[1]).longValue();
        long closures = ((Number) departures[2]).longValue();
        long otherDepartures = ((Number) departures[3]).longValue();
        long totalDepartures = ((Number) departures[4]).longValue();
        Double rotationPct = averagePersonnel > 0 ? totalDepartures * 100.0 / averagePersonnel : null;
        return new PersonnelRotation(resignations, dismissals, closures, otherDepartures,
            totalDepartures, averagePersonnel, rotationPct);
    }

    /** Employee records belong to a company. A client filter narrows the companies that serve it. */
    private Set<UUID> rotationCompanies(Set<UUID> allowed, UUID clientId) {
        if (clientId == null || allowed.isEmpty()) return allowed;
        NativeQuery<?> companies = em.createNativeQuery("""
            select distinct p.company_id
            from point p join service s on s.id=p.service_id and s.instance_country_id=p.instance_country_id
            where p.instance_country_id=:tenant and p.company_id in (:companies) and s.client_id=:client
            """).unwrap(NativeQuery.class);
        companies.setParameter("tenant", tenant.instanceCountryId());
        companies.setParameterList("companies", allowed);
        companies.setParameter("client", clientId);
        Set<UUID> filtered = new java.util.HashSet<>();
        for (Object value : companies.getResultList()) filtered.add((UUID) value);
        return filtered;
    }

    private NativeQuery<?> query(String sql, Set<UUID> companies, UUID clientId, Instant from, Instant to) {
        NativeQuery<?> query = em.createNativeQuery(sql).unwrap(NativeQuery.class);
        query.setParameter("tenant", tenant.instanceCountryId());
        query.setParameterList("companies", companies);
        query.setParameter("from", from);
        query.setParameter("to", to);
        if (clientId != null) query.setParameter("client", clientId);
        return query;
    }
    private static LocalDate parseWeek(String weekStart) {
        try {
            return (weekStart == null ? LocalDate.now(OPERATING_ZONE) : LocalDate.parse(weekStart))
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        } catch (DateTimeException error) { throw new BadRequestException("weekStart debe ser una fecha YYYY-MM-DD."); }
    }
    private static Double percentage(long numerator, long denominator) {
        return denominator == 0 ? null : Math.round(1000d * numerator / denominator) / 10d;
    }
    private static Double value(Object value) { return value == null ? null : ((Number)value).doubleValue(); }
}
