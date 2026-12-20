package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.rrhh.ShiftUtilization;
import com.cajamarca.sgi.comando.rrhh.UtilizationCutStore;
import com.cajamarca.sgi.comando.rrhh.UtilizationDataService;
import com.cajamarca.sgi.comando.rrhh.UtilizationLevels;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Subutilización: diagnóstico de solo lectura, sin asignar nada. Lee el mismo corte automático que Recurso Humano
 * ({@link UtilizationCutStore}, 02:00 o 14:00, 56 días) y los niveles de {@link UtilizationLevels}. Las horas verificadas
 * por relevos son ejecución y se muestran aparte: no cambian la utilización programada.
 */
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
    @Inject UtilizationCutStore cuts;
    private static final String SIN_CORTE="SIN_CORTE";
    private static final Set<String> ALL_COMPANIES_ROLES=Set.of("PRESIDENTE","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL");

    public record ShiftDetail(UUID shiftId, UUID postId, String postName, Instant startsAt, Instant endsAt,
                              double hours, boolean confirmed) {}
    /**
     * status: estado del período (ShiftUtilization.Status); level: nivel de Gerencia o null sin porcentaje;
     * classification: el nivel cuando el resultado está calculado o sobreasignado, si no el estado (filtro de la pantalla).
     * publishedDays: días del período con plan publicado; emptyDays: jornadas activas sin ningún turno.
     */
    public record EmployeeResult(UUID employeeId, String fullName, String roleCode, UUID companyId,
                                 String companyName, List<String> posts, String rotation,
                                 Double capacityHours, double scheduledHours, Double verifiedHours,
                                 Double unassignedHours, Double utilizationPct, String status, String level, String classification,
                                 int publishedDays, List<LocalDate> emptyDays, List<String> reasons, List<ShiftDetail> shifts) {}
    public record Summary(long evaluated, long underutilized, long inReview, double unassignedHours, double validatedCapacityHours) {}
    /** cut: último corte mostrado o null si todavía no hay ninguno. */
    public record PageResult(LocalDate from, LocalDate to, int page, int size, long total,
                             Summary summary, List<EmployeeResult> items, UtilizationCutStore.CutInfo cut) {}

    @GET
    @Transactional
    public PageResult list(@QueryParam("companyId") UUID companyId,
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
        // Mismo corte y período que Recurso Humano: el último corte OK (de su fecha a 56 días).
        UtilizationCutStore.CutInfo cut = cuts.latest();
        LocalDate start = cut == null ? LocalDate.now(ZONE) : cut.periodStart(), end = start.plusDays(ShiftUtilization.DAYS - 1);
        int safePage = Math.max(0, page), safeSize = Math.min(100, Math.max(1, size));
        Set<UUID> allowedCompanyIds=scope.allowedCompanyIds();
        if(allowedCompanyIds.isEmpty())return new PageResult(start,end,safePage,safeSize,0,new Summary(0,0,0,0,0),List.of(),cut);
        List<Company> companies=companyId==null
            ?Company.list("instanceCountryId=?1 and status='ACTIVE' and id in ?2",tenant.instanceCountryId(),allowedCompanyIds)
            :Company.list("id=?1 and instanceCountryId=?2",companyId,tenant.instanceCountryId());
        if(companyId!=null && companies.isEmpty())throw new NotFoundException();
        if(companies.isEmpty())return new PageResult(start,end,safePage,safeSize,0,new Summary(0,0,0,0,0),List.of(),cut);
        Set<UUID> companyIds=companies.stream().map(c->c.id).collect(Collectors.toSet());
        Map<UUID,Company> companiesById=companies.stream().collect(Collectors.toMap(c->c.id,c->c));

        List<EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.list(
            "instanceCountryId=?1 and companyId in ?2 and employmentStatus='ACTIVE' order by fullName, employeeId",
            tenant.instanceCountryId(), companyIds);
        employees = employees.stream().filter(e -> OPERATIONAL_ROLES.contains(e.roleCode)).toList();
        if (employees.isEmpty()) return new PageResult(start,end,safePage,safeSize,0,new Summary(0,0,0,0,0),List.of(),cut);

        Map<UUID,UtilizationCutStore.AgentSnapshot> snapshots = cut == null ? Map.of()
            : cuts.results(cut.id(), employees.stream().map(e -> e.employeeId).toList());
        List<UtilizationDataService.ShiftRow> allShifts=snapshots.values().stream().flatMap(x->x.shifts().stream()).toList();
        Set<UUID> assignmentIds=allShifts.stream().map(UtilizationDataService.ShiftRow::assignmentId).collect(Collectors.toSet());
        Set<UUID> verifiedAssignments = verifiedAssignmentIds(assignmentIds);
        Set<UUID> postIds=allShifts.stream().map(UtilizationDataService.ShiftRow::postId).collect(Collectors.toSet());
        Map<UUID,PostEntity> posts=postIds.isEmpty()?Map.of():PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),postIds)
            .stream().collect(Collectors.toMap(p -> p.id,p -> p));
        Set<UUID> pointIds=posts.values().stream().map(p->p.pointId).collect(Collectors.toSet());
        Map<UUID,PointEntity> points=pointIds.isEmpty()?Map.of():PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),pointIds)
            .stream().collect(Collectors.toMap(p->p.id,p->p));
        Map<UUID,Set<UUID>> employeePosts=new HashMap<>();
        List<EmployeeResult> results=new ArrayList<>();
        for(EmployeeOperationalSnapshot employee:employees){
            Company company=companiesById.get(employee.companyId);
            UtilizationCutStore.AgentSnapshot snapshot=snapshots.get(employee.employeeId);
            if(snapshot==null){
                // Fuera del último corte (o sin cortes todavía): sin datos, nunca 0 %.
                results.add(new EmployeeResult(employee.employeeId,employee.fullName,employee.roleCode,employee.companyId,company.name,List.of(),
                    null,null,0,null,null,null,SIN_CORTE,null,SIN_CORTE,0,List.of(),List.of(cut==null
                        ?"Todavía no hay un corte de utilización: el primero se calcula al iniciar el sistema y luego a las 02:00 y 14:00."
                        :"No está en el último corte (ingreso o cambio posterior): se calcula en el próximo corte."),List.of()));
                employeePosts.put(employee.employeeId,Set.of());
                continue;
            }
            ShiftUtilization.AgentResult r=snapshot.result();
            ShiftUtilization.Period p=r.p56();
            List<ShiftDetail> rows=snapshot.shifts().stream()
                .map(x->new ShiftDetail(x.shiftId(),x.postId(),x.postName(),x.startsAt(),x.endsAt(),round(x.hours()),verifiedAssignments.contains(x.assignmentId())))
                .toList();
            double verified=rows.stream().filter(ShiftDetail::confirmed).mapToDouble(ShiftDetail::hours).sum();
            Double verifiedHours=rows.stream().anyMatch(ShiftDetail::confirmed)?round(verified):null;
            employeePosts.put(employee.employeeId,rows.stream().map(ShiftDetail::postId).collect(Collectors.toSet()));
            String status=p.status().name(), level=UtilizationLevels.of(p.utilization());
            boolean calculated=p.status()==ShiftUtilization.Status.CALCULADO||p.status()==ShiftUtilization.Status.SOBREASIGNACION;
            List<String> reasons=new ArrayList<>(r.conflicts());reasons.addAll(r.notes());
            List<String> postNames=r.posts().stream().map(ShiftUtilization.PostHours::name).distinct().sorted().toList();
            results.add(new EmployeeResult(employee.employeeId,employee.fullName,employee.roleCode,employee.companyId,company.name,postNames,
                r.rotation(),p.capacity()==null?null:round(p.capacity()),round(p.scheduled()),verifiedHours,
                p.unscheduled()==null?null:round(p.unscheduled()),p.utilization()==null?null:round(p.utilization()),
                status,level,calculated&&level!=null?level:status,p.publishedDays(),r.emptyDays(),List.copyOf(reasons),rows));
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
        // Subutilizados, horas sin programar y capacidad: solo resultados calculados (sin conflictos ni plan incompleto).
        List<EmployeeResult> calculated=filtered.stream().filter(r->Set.of("CALCULADO","SOBREASIGNACION").contains(r.status())).toList();
        Summary summary=new Summary(filtered.size(),calculated.stream().filter(r->UtilizationLevels.underutilized(r.level())).count(),
            filtered.stream().filter(r->Set.of("REVISAR_CONFLICTO","CAPACIDAD_NO_DETERMINADA","PROYECCION_INCOMPLETA",SIN_CORTE).contains(r.status())).count(),
            round(calculated.stream().mapToDouble(r->r.unassignedHours()==null?0:r.unassignedHours()).sum()),
            round(calculated.stream().mapToDouble(r->r.capacityHours()==null?0:r.capacityHours()).sum()));
        return new PageResult(start,end,safePage,safeSize,filtered.size(),summary,slice,cut);
    }

    /** A shift is verified only after its own accepted relief and an accepted end-of-post event. */
    private Set<UUID> verifiedAssignmentIds(Set<UUID> assignmentIds) {
        if(assignmentIds.isEmpty()) return Set.of();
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

    /** Presentación: dos decimales (el cálculo no redondea). */
    private static double round(double value){ return Math.round(value*100.0)/100.0; }

    private static boolean contains(String value,String filter){
        return filter==null||filter.isBlank()||value!=null&&value.toLowerCase(Locale.ROOT).contains(filter.trim().toLowerCase(Locale.ROOT));
    }
}
