package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.PointEntity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Read-only, auditable diagnostic. No assignment is made by this resource. */
@Path("/api/operations/utilization")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
public class UtilizationResource {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    private static final Set<String> OPERATIONAL_ROLES = Set.of("AGENTE_SEGURIDAD", "Agente de Seguridad", "Responsable de Punto", "RESPONSABLE_PUNTO", "SUPERVISOR_SEGURIDAD", "Supervisor de Seguridad", "ESCOLTA_LIDER", "Escolta Líder");
    @Inject TenantContext tenant;
    @Inject AssignmentScopeService scope;
    @Inject EntityManager em;
    @Inject SecurityIdentity identity;
    private static final Set<String> ALL_COMPANIES_ROLES=Set.of("PRESIDENTE","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL");

    public record ShiftDetail(UUID shiftId, UUID postId, String postName, Instant startsAt, Instant endsAt,
                              double hours, boolean confirmed) {}
    public record EmployeeResult(UUID employeeId, String fullName, String roleCode, UUID companyId,
                                 String companyName, List<String> posts, String rotation,
                                 Double capacityHours, double scheduledHours, Double verifiedHours,
                                 Double unassignedHours, Double utilizationPct, String classification,
                                 List<String> reasons, List<ShiftDetail> shifts) {}
    public record Summary(long evaluated, long underutilized, long inReview, double unassignedHours, double validatedCapacityHours) {}
    public record PageResult(LocalDate from, LocalDate to, int page, int size, long total,
                             Summary summary, List<EmployeeResult> items) {}

    @GET
    @Transactional
    public PageResult list(@QueryParam("companyId") UUID companyId,
                           @QueryParam("from") LocalDate from,
                           @QueryParam("to") LocalDate to,
                           @QueryParam("q") String query,
                           @QueryParam("role") String role,
                           @QueryParam("rotation") String rotation,
                           @QueryParam("province") String province,
                           @QueryParam("city") String city,
                           @QueryParam("client") String client,
                           @QueryParam("point") String point,
                           @QueryParam("minUtilization") Double minUtilization,
                           @QueryParam("maxUtilization") Double maxUtilization,
                           @QueryParam("classification") String classification,
                           @QueryParam("page") @DefaultValue("0") int page,
                           @QueryParam("size") @DefaultValue("20") int size) {
        if (companyId == null && identity.getRoles().stream().noneMatch(ALL_COMPANIES_ROLES::contains))
            throw new BadRequestException("Seleccione una compañía.");
        if (companyId != null) scope.requireCompany(companyId);
        LocalDate end = to == null ? LocalDate.now(ZONE).minusDays(1) : to;
        LocalDate start = from == null ? end.minusDays(55) : from;
        if (start.isAfter(end) || start.plusDays(56).isBefore(end.plusDays(1)))
            throw new BadRequestException("El intervalo debe contener entre 1 y 56 días.");
        int safePage = Math.max(0, page), safeSize = Math.min(100, Math.max(1, size));
        Instant fromInstant = start.atStartOfDay(ZONE).toInstant();
        Instant toInstant = end.plusDays(1).atStartOfDay(ZONE).toInstant();
        Set<UUID> allowedCompanyIds=scope.allowedCompanyIds();
        if(allowedCompanyIds.isEmpty())return new PageResult(start,end,safePage,safeSize,0,new Summary(0,0,0,0,0),List.of());
        List<Company> companies=companyId==null
            ?Company.list("instanceCountryId=?1 and status='ACTIVE' and id in ?2",tenant.instanceCountryId(),allowedCompanyIds)
            :Company.list("id=?1 and instanceCountryId=?2",companyId,tenant.instanceCountryId());
        if(companyId!=null && companies.isEmpty())throw new NotFoundException();
        if(companies.isEmpty())return new PageResult(start,end,safePage,safeSize,0,new Summary(0,0,0,0,0),List.of());
        Set<UUID> companyIds=companies.stream().map(c->c.id).collect(Collectors.toSet());
        Map<UUID,Company> companiesById=companies.stream().collect(Collectors.toMap(c->c.id,c->c));

        List<EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.list(
            "instanceCountryId=?1 and companyId in ?2 and employmentStatus='ACTIVE' order by fullName, employeeId",
            tenant.instanceCountryId(), companyIds);
        employees = employees.stream().filter(e -> OPERATIONAL_ROLES.contains(e.roleCode)).toList();
        if (employees.isEmpty()) return new PageResult(start,end,safePage,safeSize,0,new Summary(0,0,0,0,0),List.of());
        Set<UUID> ids = employees.stream().map(e -> e.employeeId).collect(Collectors.toSet());

        List<AssignmentPlanEntity> plans = AssignmentPlanEntity.list(
            "instanceCountryId=?1 and companyId in ?2 and weekStart>=?3 and weekStart<=?4",
            tenant.instanceCountryId(),companyIds,start.minusDays(7),end);
        Set<UUID> publishedPlans = plans.stream().filter(p -> Set.of("PUBLISHED","CLOSED").contains(p.status))
            .map(p -> p.id).collect(Collectors.toSet());
        Map<UUID,Set<LocalDate>> publishedWeeks=new HashMap<>();
        plans.stream().filter(p->Set.of("PUBLISHED","CLOSED").contains(p.status))
            .forEach(p->publishedWeeks.computeIfAbsent(p.companyId,ignored->new HashSet<>()).add(p.weekStart));
        Map<UUID,Boolean> completeByCompany=new HashMap<>();
        for(UUID id:companyIds){
            boolean complete=true;
            for(LocalDate week=start.minusDays(start.getDayOfWeek().getValue()-1);!week.isAfter(end);week=week.plusWeeks(1))
                if(!publishedWeeks.getOrDefault(id,Set.of()).contains(week))complete=false;
            completeByCompany.put(id,complete);
        }
        List<OperationalAssignmentEntity> assignments = publishedPlans.isEmpty() ? List.of() :
            OperationalAssignmentEntity.list("instanceCountryId=?1 and assignmentPlanId in ?2 and status<>'REMOVED' and (employeeId in ?3 or actualEmployeeId in ?3)",
                tenant.instanceCountryId(),publishedPlans,ids);
        Set<UUID> verifiedAssignments = verifiedAssignmentIds(assignments);
        Set<UUID> shiftIds=assignments.stream().map(a -> a.shiftOccurrenceId).collect(Collectors.toSet());
        Map<UUID,ShiftOccurrenceEntity> shifts = shiftIds.isEmpty() ? Map.of() :
            ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list("instanceCountryId=?1 and id in ?2 and startsAt<?3 and endsAt>?4",
                tenant.instanceCountryId(),shiftIds,toInstant,fromInstant).stream().collect(Collectors.toMap(s -> s.id,s -> s));
        Set<UUID> postIds=shifts.values().stream().map(s -> s.postId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,PostEntity> posts=postIds.isEmpty()?Map.of():PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),postIds)
            .stream().collect(Collectors.toMap(p -> p.id,p -> p));
        Map<UUID,PostPlanningCycleSnapshot> cycles=postIds.isEmpty()?Map.of():PostPlanningCycleSnapshot.<PostPlanningCycleSnapshot>list("instanceCountryId=?1 and postId in ?2",tenant.instanceCountryId(),postIds)
            .stream().collect(Collectors.toMap(c -> c.postId,c -> c,(a,b)->a));
        Set<UUID> pointIds=posts.values().stream().map(p->p.pointId).collect(Collectors.toSet());
        Map<UUID,PointEntity> points=pointIds.isEmpty()?Map.of():PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),pointIds)
            .stream().collect(Collectors.toMap(p->p.id,p->p));
        List<EmployeeUnavailabilitySnapshot> absences=EmployeeUnavailabilitySnapshot.list(
            "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4",
            tenant.instanceCountryId(),ids,toInstant,fromInstant);
        Map<UUID,List<EmployeeUnavailabilitySnapshot>> absencesById=absences.stream().collect(Collectors.groupingBy(a -> a.employeeId));
        Map<UUID,List<ShiftDetail>> details=new HashMap<>();
        Map<UUID,Set<UUID>> employeePosts=new HashMap<>();
        for (OperationalAssignmentEntity assignment:assignments) {
            ShiftOccurrenceEntity shift=shifts.get(assignment.shiftOccurrenceId);
            if(shift==null || shift.postId==null) continue;
            UUID employeeId=assignment.effectiveEmployeeId();
            if(employeeId==null || !ids.contains(employeeId)) continue;
            PostEntity post=posts.get(shift.postId);
            if(post==null) continue;
            Instant fromPart=shift.startsAt.isAfter(fromInstant)?shift.startsAt:fromInstant;
            Instant toPart=shift.endsAt.isBefore(toInstant)?shift.endsAt:toInstant;
            double hours=Duration.between(fromPart,toPart).toMinutes()/60.0;
            if(hours<=0)continue;
            details.computeIfAbsent(employeeId,ignored->new ArrayList<>()).add(new ShiftDetail(shift.id,post.id,post.name,shift.startsAt,shift.endsAt,hours,verifiedAssignments.contains(assignment.id)));
            employeePosts.computeIfAbsent(employeeId,ignored->new HashSet<>()).add(post.id);
        }
        List<EmployeeResult> results=new ArrayList<>();
        for(EmployeeOperationalSnapshot employee:employees){
            boolean complete=completeByCompany.getOrDefault(employee.companyId,false);
            Company company=companiesById.get(employee.companyId);
            List<ShiftDetail> rows=details.getOrDefault(employee.employeeId,List.of()).stream()
                .collect(Collectors.toMap(ShiftDetail::shiftId,s->s,(a,b)->a.confirmed()?a:b,LinkedHashMap::new)).values().stream()
                .sorted(Comparator.comparing(ShiftDetail::startsAt)).toList();
            double scheduled=rows.stream().mapToDouble(ShiftDetail::hours).sum();
            double verified=rows.stream().filter(ShiftDetail::confirmed).mapToDouble(ShiftDetail::hours).sum();
            Double verifiedHours=rows.stream().anyMatch(ShiftDetail::confirmed)?Math.round(verified*100.0)/100.0:null;
            Set<UUID> ownPosts=employeePosts.getOrDefault(employee.employeeId,Set.of());
            List<String> reasons=new ArrayList<>();
            if(!complete)reasons.add("Hay semanas sin plan publicado en el intervalo.");
            if(ownPosts.isEmpty())reasons.add("No hay un puesto de referencia publicado para determinar la capacidad.");
            Set<String> rotations=ownPosts.stream().map(cycles::get).map(c->c==null?null:c.rotationCode).collect(Collectors.toSet());
            if(rotations.size()!=1 || !rotations.contains("6-2"))reasons.add("La rotación de los puestos no es 6–2 o no es uniforme.");
            if(!absencesById.getOrDefault(employee.employeeId,List.of()).isEmpty())reasons.add("La capacidad requiere ajustar una indisponibilidad de RR. HH.");
            if(ChronoUnit.DAYS.between(start,end)!=55)reasons.add("El cálculo nominal 6–2 requiere 56 días completos.");
            Double capacity=null;
            if(reasons.isEmpty()){
                // Seven complete 6–2 cycles have 42 active dates, independent of cycle phase.
                Set<Long> durations=rows.stream().map(s->Duration.between(s.startsAt,s.endsAt).toMinutes()).collect(Collectors.toSet());
                if(durations.size()==1)capacity=42*durations.iterator().next()/60.0;
                else reasons.add("Los turnos del puesto tienen duraciones distintas; requiere calendario individual.");
            }
            Double pct=capacity==null||capacity==0?null:Math.round(scheduled/capacity*10000.0)/100.0;
            Double free=capacity==null?null:Math.max(0,Math.round((capacity-scheduled)*100.0)/100.0);
            String state=!complete?"SIN_PLAN_COMPLETO":!reasons.isEmpty()?"REVISAR_DATOS_O_REGLAS":pct>100?"SOBREASIGNADO":pct<85?"SUBUTILIZADO":"NORMAL";
            List<String> postNames=ownPosts.stream().map(posts::get).filter(Objects::nonNull).map(p->p.name).distinct().sorted().toList();
            results.add(new EmployeeResult(employee.employeeId,employee.fullName,employee.roleCode,employee.companyId,company.name,postNames,
                rotations.size()==1?rotations.iterator().next():null,capacity,Math.round(scheduled*100.0)/100.0,verifiedHours,free,pct,state,List.copyOf(reasons),rows));
        }
        String needle=query==null?"":query.trim().toLowerCase(Locale.ROOT);
        List<EmployeeResult> filtered=results.stream()
            .filter(r->needle.isEmpty()||r.fullName().toLowerCase(Locale.ROOT).contains(needle))
            .filter(r->classification==null||classification.isBlank()||classification.equals(r.classification()))
            .filter(r->role==null||role.isBlank()||role.equals(r.roleCode())||switch (role) {
                case "AGENTE_SEGURIDAD" -> "Agente de Seguridad".equals(r.roleCode());
                case "RESPONSABLE_PUNTO" -> "Responsable de Punto".equals(r.roleCode());
                case "SUPERVISOR_SEGURIDAD" -> "Supervisor de Seguridad".equals(r.roleCode());
                case "ESCOLTA_LIDER" -> "Escolta Líder".equals(r.roleCode());
                default -> false;
            })
            .filter(r->rotation==null||rotation.isBlank()||rotation.equals(r.rotation()))
            .filter(r->minUtilization==null||r.utilizationPct()!=null&&r.utilizationPct()>=minUtilization)
            .filter(r->maxUtilization==null||r.utilizationPct()!=null&&r.utilizationPct()<=maxUtilization)
            .filter(r->matchesLocation(r.employeeId(),employeePosts,posts,points,province,city,client,point))
            .sorted(Comparator.comparing((EmployeeResult r)->r.utilizationPct()==null?Double.POSITIVE_INFINITY:r.utilizationPct()).thenComparing(EmployeeResult::fullName))
            .toList();
        int offset=(int)Math.min(filtered.size(),(long)safePage*safeSize);
        List<EmployeeResult> slice=filtered.subList(offset,Math.min(filtered.size(),offset+safeSize));
        Summary summary=new Summary(filtered.size(),filtered.stream().filter(r->"SUBUTILIZADO".equals(r.classification())).count(),
            filtered.stream().filter(r->Set.of("REVISAR_DATOS_O_REGLAS","SIN_PLAN_COMPLETO").contains(r.classification())).count(),
            Math.round(filtered.stream().mapToDouble(r->r.unassignedHours()==null?0:r.unassignedHours()).sum()*100.0)/100.0,
            Math.round(filtered.stream().mapToDouble(r->r.capacityHours()==null?0:r.capacityHours()).sum()*100.0)/100.0);
        return new PageResult(start,end,safePage,safeSize,filtered.size(),summary,slice);
    }

    /** A shift is verified only after its own accepted relief and an accepted end-of-post event. */
    private Set<UUID> verifiedAssignmentIds(List<OperationalAssignmentEntity> assignments) {
        if(assignments.isEmpty()) return Set.of();
        Set<UUID> assignmentIds=assignments.stream().map(a->a.id).collect(Collectors.toSet());
        @SuppressWarnings("unchecked")
        List<UUID> rows=em.createNativeQuery("""
            select a.id from operational_assignment a
            join shift_occurrence current_shift on current_shift.id=a.shift_occurrence_id
              and current_shift.instance_country_id=a.instance_country_id
            join operator_relief_submission start_relief on start_relief.assignment_id=a.id
              and start_relief.instance_country_id=a.instance_country_id
              and start_relief.employee_id=coalesce(a.actual_employee_id,a.employee_id)
            where a.instance_country_id=:tenant and a.id in (:ids) and a.status<>'REMOVED'
              and (
                exists (select 1 from operator_post_closure closure
                  where closure.instance_country_id=a.instance_country_id and closure.assignment_id=a.id
                    and closure.shift_occurrence_id=current_shift.id
                    and closure.employee_id=coalesce(a.actual_employee_id,a.employee_id))
                or exists (select 1 from shift_occurrence next_shift
                  join relief_event next_relief on next_relief.shift_occurrence_id=next_shift.id
                    and next_relief.instance_country_id=next_shift.instance_country_id
                  join operator_relief_submission next_submission on next_submission.id=next_relief.id
                    and next_submission.instance_country_id=next_relief.instance_country_id
                    and next_submission.employee_id=next_relief.incoming_employee_id
                  where next_shift.instance_country_id=current_shift.instance_country_id
                    and next_shift.post_id=current_shift.post_id
                    and next_shift.starts_at=current_shift.ends_at
                    and next_relief.outgoing_employee_id=coalesce(a.actual_employee_id,a.employee_id)
                    and next_relief.executed_at is not null)
              )
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",assignmentIds).getResultList();
        return Set.copyOf(rows);
    }

    private static boolean matchesLocation(UUID employeeId,Map<UUID,Set<UUID>> employeePosts,
            Map<UUID,PostEntity> posts,Map<UUID,PointEntity> points,
            String province,String city,String client,String point){
        if(Stream.of(province,city,client,point).allMatch(v->v==null||v.isBlank()))return true;
        return employeePosts.getOrDefault(employeeId,Set.of()).stream().map(posts::get).filter(Objects::nonNull)
            .map(post->points.get(post.pointId)).filter(Objects::nonNull)
            .anyMatch(p->contains(p.province,province)&&contains(p.city,city)&&contains(p.clientName,client)&&contains(p.name,point));
    }

    private static boolean contains(String value,String filter){
        return filter==null||filter.isBlank()||value!=null&&value.toLowerCase(Locale.ROOT).contains(filter.trim().toLowerCase(Locale.ROOT));
    }
}
