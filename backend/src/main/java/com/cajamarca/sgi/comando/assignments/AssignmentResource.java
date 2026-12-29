package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.smc.SkillProfiles;
import com.cajamarca.sgi.comando.smc.SkillProfiles.EmployeeSkills;
import com.cajamarca.sgi.comando.smc.SkillProfiles.Requirements;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.coordination.SupervisionRoute;
import com.cajamarca.sgi.comando.coordination.SupervisionRoutePoint;
import com.cajamarca.sgi.comando.consignments.Consignment;
import com.cajamarca.sgi.comando.consignments.ConsignmentPostScope;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import com.cajamarca.sgi.comando.operations.ClientEntity;
import com.cajamarca.sgi.comando.outbox.OutboxEvent;
import com.cajamarca.sgi.comando.operation.IncidentCoverageRolePolicy;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.panache.common.Page;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.Operation;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.narayana.jta.runtime.TransactionConfiguration;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;

@Path("/api/assignments")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
public class AssignmentResource {
    private static final ZoneId OPERATING_ZONE = ZoneId.of("America/Guayaquil");

    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject ObjectMapper mapper;
    @Inject AssignmentScopeService scope;
    @Inject AssignmentRolePolicy rolePolicy;
    @Inject PointResponsibilityService pointResponsibilities;
    @Inject AssignmentReleaseService assignmentReleaseService;
    @Inject AssignmentPublicationService publications;
    @Inject OperationalScopeService operationalScope;
    @Inject IncidentCoverageRolePolicy coverageRolePolicy;
    @Inject EntityManager em;
    @Inject SkillProfiles skillProfiles;
    @Inject AssignmentOverlapGuard overlapGuard;

    public record EnsurePlanRequest(UUID companyId, LocalDate weekStart) {}
    /** draft: la pantalla mostraba la semana en Borrador. Si ya se cerró, el cambio se rechaza en lugar de aplicarse sobre lo publicado. */
    public record AssignRequest(UUID planId, UUID shiftOccurrenceId, UUID employeeId, UUID sourceAssignmentId, String reason, Boolean draft) {
        public AssignRequest(UUID planId, UUID shiftOccurrenceId, UUID employeeId, UUID sourceAssignmentId, String reason) {this(planId,shiftOccurrenceId,employeeId,sourceAssignmentId,reason,null);}
    }
    /** Una celda de una herramienta masiva: con employeeId asigna; sin él, retira la asignación assignmentId. */
    public record BatchOperation(UUID planId, UUID shiftOccurrenceId, UUID employeeId, UUID sourceAssignmentId, UUID assignmentId, String reason) {}
    public record BatchRequest(List<BatchOperation> operations) {}
    public record BatchResult(boolean ok, int status, AssignmentDto assignment, Object error) {}
    public record BatchResponse(List<BatchResult> results) {}
    public record PublishResponse(UUID planId, String status, Instant publishedAt, int requiredShifts, int assignedShifts, int unassignedShifts, int publicationVersion, int expiredChanges) {}
    public record PlanDto(UUID id, UUID companyId, LocalDate weekStart, String status, Instant publishedAt, String publishedBy, Instant draftSavedAt, String draftSavedBy,
                          int publicationVersion, UUID revisionId, LocalDate editableFrom, String modifiedBy, Instant modifiedAt, boolean draftStale, int editMarginMinutes, String draftStaleMessage, List<UUID> revisionShiftIds) {}
    public record PointDto(UUID id, String code, String name, UUID clientId, String clientName, String city) {}
    public record PostDto(UUID id, UUID pointId, String code, String name, String format, BigDecimal fhe, String tier,
                          String rotationCode, Integer cycleLengthDays, String cycleSourceVersion,
                          String targetType, String coordinationType, String requiredRoleCode, String routeName,
                          LocalDate cycleAnchorDate) {}
    public record ShiftDto(UUID id, UUID postId, UUID templateId, LocalDate localDate, String shiftCode, String shiftName, Instant startsAt, Instant endsAt, String commercialVersion) {}
    public record AssignmentDto(UUID id, UUID shiftOccurrenceId, UUID originalEmployeeId, UUID effectiveEmployeeId, String employeeName, String identificationNumber, String status,
                                BigDecimal ic, BigDecimal idScore, List<String> warnings, String assignedBy, Instant assignedAt,
                                String reassignedBy, Instant reassignedAt, String reassignmentReason, boolean reliefDone) {}
    public record SummaryDto(int requiredShifts, int assignedShifts, int unassignedShifts, double coveragePct, int warningsCount, double plannedIcAvg,
                             Integer publishedRequiredShifts, Integer publishedAssignedShifts, Double publishedCoveragePct) {}
    public record WeekResponse(PlanDto plan, List<PointDto> points, List<PostDto> posts, List<ShiftDto> shifts, List<AssignmentDto> assignments, SummaryDto summary,
                               List<PointResponsibilityService.ResponsibilityDto> pointResponsibilities, List<ShiftDto> historicalShifts) {}
    public record UnavailabilityDto(String type, Instant startsAt, Instant endsAt, String sourceRef, String sourceReasonLabel) {}
    public record TransferMiniDto(UUID id,String direction,String status,UUID originCompanyId,String originCompanyName,UUID destinationCompanyId,String destinationCompanyName,String reasonCode,String reasonLabel,String observations,String initiatedBy,Instant initiatedAt,Instant effectiveAt,int releasedFutureAssignments) {}
    public record PersonnelDto(UUID employeeId, String fullName, String identificationNumber, String roleCode, String employmentStatus, BigDecimal idScore, String preferredShift,
                               String photoKey, boolean requiredChange, double assignedHours, List<UnavailabilityDto> unavailability, TransferMiniDto transfer) {}
    public record PersonnelPage(List<PersonnelDto> items, long total, int page, int size) {}
    public record PersonnelRoleDto(String code, String label) {}
    public record SkillDto(String code, String label, BigDecimal level) {}
    /** Último ID recibido de SMC en un período (escala /100). */
    public record IdTrendPointDto(String periodId, BigDecimal score) {}
    public record EmployeeDetails(UUID employeeId, String fullName, String roleCode, String employmentStatus, BigDecimal idScore, String preferredShift,
                                  String photoKey, boolean requiredChange, UUID companyId, String companyName, LocalDate employmentStartDate, List<SkillDto> skills, List<UnavailabilityDto> unavailability, List<AssignmentAuditDto> recentAssignments, TransferMiniDto transfer, SkillProfiles.Source skillsSource, List<IdTrendPointDto> idTrend) {}
    public record TransferReasonDto(String code,String label) {}
    public record TransferDestinationDto(UUID id,String code,String name,String companyType,boolean alwaysActive) {}
    public record TransferRequest(UUID employeeId,UUID destinationCompanyId,String reasonCode,String observations) {}
    public record TransferDecisionRequest(String note) {}
    public record CompanyTransferDto(UUID id,UUID employeeId,String employeeName,String roleCode,BigDecimal idScore,UUID originCompanyId,String originCompanyName,UUID destinationCompanyId,String destinationCompanyName,String reasonCode,String reasonLabel,String observations,String status,String initiatedBy,Instant initiatedAt,String decisionBy,Instant decisionAt,String decisionNote,Instant effectiveAt,int releasedFutureAssignments,String rrhhSyncStatus) {}
    /** clientName y pointName: null si es un puesto de Coordinación, que no pertenece a un Punto. */
    public record AssignmentAuditDto(String postCode, String postName, String shiftName, Instant startsAt, String assignmentStatus, String actor, String clientName, String pointName) {}
    public record CoverageCompanyDto(UUID companyId, String companyName, int posts, int uncoveredPoints, int requiredShifts, int assignedShifts, int unassignedShifts, double coveragePct,
                                     Integer publishedRequiredShifts, Integer publishedAssignedShifts, Double publishedCoveragePct, String planStatus) {}
    public record CoverageResponse(LocalDate weekStart, List<CoverageCompanyDto> companies, int totalRequiredShifts, int totalAssignedShifts, int totalUnassignedShifts, int totalUncoveredPoints, double overallCoveragePct) {}
    public record ValidationProblem(String code, String message) {}
    public record EvaluationDto(UUID shiftOccurrenceId, String state, BigDecimal ic, List<ValidationProblem> blockers, List<String> warnings) {}
    record ShiftTarget(PostEntity post, Requirements requirement, CoordinationPost coordinationPost) {}

    static ShiftTarget resolveShiftTarget(ShiftOccurrenceEntity shift, Map<UUID,PostEntity> posts,
                                          Map<UUID,Requirements> requirements,
                                          Map<UUID,CoordinationPost> coordinationPosts) {
        if (shift.postId != null) return new ShiftTarget(posts.get(shift.postId), requirements.get(shift.postId), null);
        if (shift.coordinationPostId != null) return new ShiftTarget(null, null, coordinationPosts.get(shift.coordinationPostId));
        throw new IllegalStateException("El turno no tiene un Puesto asociado.");
    }
    public record DraftSaveResponse(UUID planId, Instant savedAt, String savedBy) {}
    public record CompatibilitySkillDto(String code,String label,BigDecimal actual,BigDecimal required,boolean meets) {}
    public record CompatibilityDetails(UUID assignmentId,UUID employeeId,String employeeName,UUID postId,String postCode,String postName,BigDecimal ic,int skillsMet,int skillsTotal,Double compliancePct,List<CompatibilitySkillDto> skills,BigDecimal recordedIc,SkillProfiles.Source skillsSource,String calculationStatus,List<AssignmentHistory.Step> history) {}
    public record PostRequirementDto(String code,String label,BigDecimal required) {}
    public record ConsignmentMini(String code,String title,String instruction,String priority) {}
    public record PostDetails(UUID postId,String postCode,String postName,String tier,BigDecimal fhe,String clientName,String pointName,String city,List<PostRequirementDto> requirements,List<ConsignmentMini> consignments,List<Map<String,String>> recentNews) {}
    public record AssignmentCompanyDto(UUID id,String code,String name,String companyType,boolean alwaysActive) {}

    @GET
    @Path("/companies")
    public List<AssignmentCompanyDto> companies(){
        Set<UUID> allowed=scope.allowedCompanyIds();
        if(allowed.isEmpty())return List.of();
        return Company.<Company>list("instanceCountryId=?1 and status='ACTIVE' and id in ?2 order by name",tenant.instanceCountryId(),allowed).stream()
                .map(c->new AssignmentCompanyDto(c.id,c.code,c.name,c.companyType,c.alwaysActive)).toList();
    }

    @POST
    @Path("/plans/ensure")
    @Transactional
    @Operation(summary="Materializa el plan semanal y sus Turnos Requeridos desde SIC: COM LOCAL")
    public PlanDto ensure(EnsurePlanRequest req) {
        if(req==null || req.companyId()==null) throw new BadRequestException("companyId obligatorio");
        scope.requireEditorForCompany(req.companyId());
        LocalDate week=normalizeWeek(req.weekStart());
        AssignmentPlanEntity plan=ensurePlan(req.companyId(),week);
        return planDto(plan);
    }

    @POST
    @Path("/plans/{planId}/save-draft")
    @Consumes(MediaType.WILDCARD)
    @Transactional
    public DraftSaveResponse saveDraft(@PathParam("planId") UUID planId) {
        AssignmentPlanEntity plan=plan(planId); scope.requireEditorForCompany(plan.companyId);
        lockPlan(plan);
        if(!"DRAFT".equals(plan.status)&&!("PUBLISHED".equals(plan.status)&&publications.openRevision(plan.id)!=null)) throw conflict("PLAN_NO_BORRADOR","Abra una revisión en Borrador antes de guardar cambios.");
        plan.draftSavedAt=Instant.now(); plan.draftSavedByUsername=identity.getPrincipal().getName();
        recordEvent(plan,null,null,"ASSIGNMENT_DRAFT_SAVED",null,null,plan.draftSavedByUsername,null,Map.of("savedAt",plan.draftSavedAt));
        return new DraftSaveResponse(plan.id,plan.draftSavedAt,plan.draftSavedByUsername);
    }

    /**
     * «Preparar Borrador»: abre la semana elegida y las demás semanas publicadas hasta el día 56, las mismas que publica
     * «Publicar». Con solo la elegida, en las siguientes no se podía quitar a nadie aunque la cabecera dijera Borrador.
     */
    @POST @Path("/plans/{planId}/revision") @Consumes(MediaType.WILDCARD) @Transactional
    public PlanDto openRevision(@PathParam("planId") UUID planId) {
        AssignmentPlanEntity plan=plan(planId);scope.requireEditorForCompany(plan.companyId);
        String actor=identity.getPrincipal().getName();
        for(AssignmentPlanEntity week:horizonWithSelected(plan)){
            lockPlan(week);closeIfExpired(week);
            // La elegida siempre se intenta: si ya no admite cambios, el usuario recibe el motivo.
            if(week.id.equals(plan.id)||publications.revisable(week))publications.begin(week,actor);
        }
        return planDto(plan);
    }
    /**
     * «Descartar Borrador»: descarta los cambios de la semana elegida. Si ninguna otra semana tiene cambios, cierra también
     * las que abrió este mismo usuario con «Preparar Borrador»; si alguna los tiene, todas siguen en Borrador para
     * poder terminar de editarlas (sus cambios se descartan desde su propia semana).
     */
    @DELETE @Path("/plans/{planId}/revision") @Consumes(MediaType.WILDCARD) @Transactional
    public PlanDto discardRevision(@PathParam("planId") UUID planId) {
        AssignmentPlanEntity plan=plan(planId);scope.requireEditorForCompany(plan.companyId);
        String actor=identity.getPrincipal().getName();
        Map<AssignmentPlanEntity,PublicationEntities.Revision> others=new LinkedHashMap<>();
        for(AssignmentPlanEntity week:horizonWithSelected(plan)){
            lockPlan(week);
            PublicationEntities.Revision revision=publications.openRevision(week.id);
            if(revision!=null&&!week.id.equals(plan.id))others.put(week,revision);
        }
        publications.discard(plan,actor);
        if(others.values().stream().allMatch(publications::untouched))
            others.forEach((week,revision)->{if(actor.equals(revision.openedBy))publications.discard(week,actor);});
        return planDto(plan);
    }
    /** La semana elegida y las publicadas desde hoy hasta el día 56, en orden de fecha para que dos usuarios las bloqueen igual. */
    private List<AssignmentPlanEntity> horizonWithSelected(AssignmentPlanEntity selected){
        LocalDate today=publications.now().atZone(OPERATING_ZONE).toLocalDate();
        List<AssignmentPlanEntity> weeks=new ArrayList<>(AssignmentPlanEntity.<AssignmentPlanEntity>list(
            "instanceCountryId=?1 and companyId=?2 and status='PUBLISHED' and weekStart>=?3 and weekStart<=?4 and id<>?5",
            tenant.instanceCountryId(),selected.companyId,normalizeWeek(today),CycleProjection.lastDay(today),selected.id));
        weeks.add(selected);weeks.sort(Comparator.comparing(p->p.weekStart));
        return weeks;
    }
    @GET @Path("/plans/{planId}/publications") @Transactional
    public List<AssignmentPublicationService.PublicationDto> publicationHistory(@PathParam("planId") UUID planId) {
        AssignmentPlanEntity plan=plan(planId);scope.requireCompany(plan.companyId);return publications.history(planId);
    }
    @GET @Path("/plans/{planId}/publications/{version}") @Transactional
    public Response publicationSnapshot(@PathParam("planId") UUID planId,@PathParam("version") int version) {
        AssignmentPlanEntity plan=plan(planId);scope.requireCompany(plan.companyId);return Response.ok(publications.historicalSnapshot(planId,version)).build();
    }

    @GET
    @Path("/week")
    @Transactional
    public WeekResponse week(@QueryParam("companyId") UUID companyId,
                             @QueryParam("weekStart") String weekStart,
                             @QueryParam("pointId") UUID pointId) {
        if(companyId==null) throw new BadRequestException("companyId obligatorio");
        scope.requireCompany(companyId);
        LocalDate week=normalizeWeek(parseDate(weekStart));
        AssignmentPlanEntity plan=planForReading(companyId,week);

        List<PointEntity> allPoints=PointEntity.list("instanceCountryId=?1 and companyId=?2 and status='ACTIVE' order by name",tenant.instanceCountryId(),companyId);
        Set<UUID> serviceIds=allPoints.stream().map(p->p.serviceId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,ServiceEntity> serviceById=serviceIds.isEmpty()?Map.of():ServiceEntity.<ServiceEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),serviceIds)
            .stream().collect(Collectors.toMap(service->service.id,service->service));
        Set<UUID> clientIds=serviceById.values().stream().map(service->service.clientId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,ClientEntity> clientById=clientIds.isEmpty()?Map.of():ClientEntity.<ClientEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),clientIds)
            .stream().collect(Collectors.toMap(client->client.id,client->client));
        List<PointEntity> visiblePoints=pointId==null?allPoints:allPoints.stream().filter(p->p.id.equals(pointId)).toList();
        Set<UUID> pointIds=visiblePoints.stream().map(p->p.id).collect(Collectors.toSet());
        List<PostEntity> allPosts=activeOperationalPosts(pointIds);
        Set<UUID> postIds=allPosts.stream().map(p->p.id).collect(Collectors.toSet());
        List<CoordinationPost> coordinationPosts=pointId==null?assignableCoordinationPosts(companyId):List.of();
        Set<UUID> coordinationPostIds=coordinationPosts.stream().map(p->p.id).collect(Collectors.toSet());
        Instant from=week.atStartOfDay(OPERATING_ZONE).toInstant();
        Instant to=week.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant();
        List<ShiftOccurrenceEntity> operationalShifts=postIds.isEmpty()?List.of():ShiftOccurrenceEntity.list("instanceCountryId=?1 and postId in ?2 and required=true and startsAt>=?3 and startsAt<?4 order by startsAt,shiftName",tenant.instanceCountryId(),postIds,from,to);
        operationalShifts=eligibleShiftsAfterServiceTransition(visiblePoints,allPosts,operationalShifts);
        List<ShiftOccurrenceEntity> coordinationShifts=coordinationPostIds.isEmpty()?List.of():ShiftOccurrenceEntity.list("instanceCountryId=?1 and coordinationPostId in ?2 and startsAt>=?3 and startsAt<?4 order by startsAt,shiftName",tenant.instanceCountryId(),coordinationPostIds,from,to);
        List<ShiftOccurrenceEntity> shifts=new ArrayList<>(operationalShifts.size()+coordinationShifts.size());
        shifts.addAll(operationalShifts);shifts.addAll(coordinationShifts);shifts.sort(Comparator.comparing((ShiftOccurrenceEntity s)->s.startsAt).thenComparing(s->s.shiftName));
        Set<UUID> shiftIds=shifts.stream().map(s->s.id).collect(Collectors.toSet());
        List<OperationalAssignmentEntity> assignments=shiftIds.isEmpty()?List.of():OperationalAssignmentEntity.list("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId in ?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,shiftIds);
        if(canViewDraft(companyId)) assignments=publications.overlay(plan,assignments).stream().filter(a->shiftIds.contains(a.shiftOccurrenceId)).toList();

        Map<UUID,EmployeeOperationalSnapshot> employees=employeeMap(assignments.stream().map(OperationalAssignmentEntity::effectiveEmployeeId).filter(Objects::nonNull).collect(Collectors.toSet()));
        Set<UUID> reliefDone=reliefDoneAssignmentIds(assignments);
        List<AssignmentDto> assignmentDtos=assignments.stream().map(a->toAssignmentDto(a,employees.get(a.effectiveEmployeeId()),reliefDone.contains(a.id))).toList();
        int required=shifts.size();
        int assigned=assignments.size();
        int warnings=(int)assignmentDtos.stream().filter(a->!a.warnings().isEmpty()).count();
        double icAvg=assignmentDtos.stream().filter(a->a.ic()!=null).mapToDouble(a->a.ic().doubleValue()).average().orElse(0d);
        double coverage=required==0?100d:roundPct(100d*assigned/required);

        Map<UUID,PointEntity> pointMap=allPoints.stream().collect(Collectors.toMap(p->p.id,p->p));
        Map<UUID,PostPlanningCycleSnapshot> cycleByPost;
        if(postIds.isEmpty()) cycleByPost=Map.of(); else {
            List<PostPlanningCycleSnapshot> cycleSnapshots=PostPlanningCycleSnapshot.list("instanceCountryId=?1 and postId in ?2",tenant.instanceCountryId(),postIds);
            cycleByPost=cycleSnapshots.stream().collect(Collectors.toMap(x->x.postId,x->x));
        }
        Map<UUID,Requirements> requirementByPost=skillProfiles.requirements(postIds);
        // Ancla del ciclo por Puesto (la primera asignación viva): el frontend enmarca cada ciclo desde ahí.
        Map<UUID,LocalDate> anchorByPost=cycleAnchors(postIds,"post_id");
        Map<UUID,LocalDate> anchorByCoordination=cycleAnchors(coordinationPosts.stream().map(x->x.id).collect(Collectors.toSet()),"coordination_post_id");
        List<PostDto> postDtos=new ArrayList<>();
        for(PostEntity p:allPosts){
            PostPlanningCycleSnapshot c=cycleByPost.get(p.id);
            Requirements r=requirementByPost.get(p.id);
            postDtos.add(new PostDto(p.id,p.pointId,p.code,p.name,p.format,p.fhe,p.tier,
                c==null?null:c.rotationCode,c==null?null:c.effectiveCycleDays(),c==null?null:c.sourceVersion,
                "OPERATIONAL",null,r==null?null:r.requiredRoleCode,null,anchorByPost.get(p.id)));
        }
        for(CoordinationPost p:coordinationPosts){
            SupervisionRoute route="SUPERVISION".equals(p.postType)?activeCoordinationRoute(p.id):null;
            postDtos.add(new PostDto(p.id,null,p.code,p.name,p.format,null,null,p.rotation,cycleLength(p.rotation),"COO",
                "COORDINATION",p.postType,coordinationRequiredRole(p),route==null?null:route.name,anchorByCoordination.get(p.id)));
        }
        return new WeekResponse(
            planDto(plan),
            allPoints.stream().map(p->{
                ServiceEntity service=serviceById.get(p.serviceId);
                ClientEntity client=service==null?null:clientById.get(service.clientId);
                return new PointDto(p.id,p.code,p.name,service==null?null:service.clientId,
                    client!=null?client.name:service!=null?service.clientName:p.clientName,p.city);
            }).toList(),
            postDtos,
            shifts.stream().map(s->new ShiftDto(s.id,s.targetId(),s.templateId,s.localDate,s.shiftCode,s.shiftName,s.startsAt,s.endsAt,s.commercialVersion)).toList(),
            assignmentDtos,
            new SummaryDto(required,assigned,Math.max(required-assigned,0),coverage,warnings,roundPct(icAvg),
                plan.publishedRequiredShifts,plan.publishedAssignedShifts,plan.publishedCoveragePct==null?null:plan.publishedCoveragePct.doubleValue()),
            pointResponsibilities.list(plan.id).stream().filter(r -> pointId == null || pointId.equals(r.pointId())).toList(),
            historicalShifts(postIds,from,to)
        );
    }

    @GET
    @Path("/personnel")
    @Transactional
    public PersonnelPage personnel(@QueryParam("companyId") UUID companyId,
                                   @QueryParam("weekStart") String weekStart,
                                   @QueryParam("q") String q,
                                   @QueryParam("role") String role,
                                   @QueryParam("availability") String availability,
                                   @QueryParam("page") @DefaultValue("0") int page,
                                   @QueryParam("size") @DefaultValue("50") int size) {
        if(companyId==null) throw new BadRequestException("companyId obligatorio");
        reconcileDueTransfers();
        scope.requireCompany(companyId);
        LocalDate week=normalizeWeek(parseDate(weekStart));
        int safePage=Math.max(page,0),safeSize=Math.min(Math.max(size,1),100);
        Instant from=week.atStartOfDay(OPERATING_ZONE).toInstant(),to=week.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant();
        List<String> openTransferStatuses=List.of("PENDING_ACCEPTANCE","ACCEPTED_PENDING_EFFECTIVE");

        List<EmployeeCompanyTransfer> incoming=EmployeeCompanyTransfer.list("instanceCountryId=?1 and destinationCompanyId=?2 and status in ?3 order by initiatedAt desc",tenant.instanceCountryId(),companyId,openTransferStatuses);
        Company viewingCompany=company(companyId);
        if(viewingCompany.alwaysActive||"COORDINATION".equals(viewingCompany.companyType)) incoming=incoming.stream().filter(t->scope.canManageKaibilTransferAgainst(t.originCompanyId)).toList();
        Set<UUID> incomingIds=incoming.stream().map(t->t.employeeId).collect(Collectors.toSet());

        StringBuilder hql=new StringBuilder("instanceCountryId=:tenant and employmentStatus='ACTIVE' and roleCode in :assignableRoles and ");
        Map<String,Object> params=new HashMap<>();params.put("tenant",tenant.instanceCountryId());params.put("companyId",companyId);
        params.put("assignableRoles",rolePolicy.assignableRoleCodes());
        if(incomingIds.isEmpty()) hql.append("companyId=:companyId"); else {hql.append("(companyId=:companyId or employeeId in :incomingIds)");params.put("incomingIds",incomingIds);}
        if(q!=null&&!q.isBlank()){hql.append(" and (lower(fullName) like :q or lower(coalesce(identificationNumber,'')) like :q)");params.put("q","%"+q.trim().toLowerCase(Locale.ROOT)+"%");}
        if(role!=null&&!role.isBlank()){
            if(!rolePolicy.isAssignable(role)) throw new BadRequestException("El cargo seleccionado no participa en Asignaciones.");
            hql.append(" and roleCode in :roleCodes");params.put("roleCodes",rolePolicy.roleCodesForFilter(role));
        }
        // Ausencias vigentes: las que tocan la semana visible y todavía no terminaron. Una que ya acabó (p. ej. vacaciones
        // hasta el miércoles vistas el jueves) no se muestra en la tarjeta ni cuenta para los filtros de disponibilidad.
        Instant nowForAbsences=Instant.now();
        Instant activeFrom=nowForAbsences.isAfter(from)?nowForAbsences:from;
        String availabilityKey=availability==null?"":availability.trim().toUpperCase(Locale.ROOT);
        if("REQUIRED_CHANGE".equals(availabilityKey))hql.append(" and requiredChange=true");
        else if("MEDICAL_LEAVE".equals(availabilityKey)||"VACATION".equals(availabilityKey)||"PERMISSION".equals(availabilityKey)){
            List<EmployeeUnavailabilitySnapshot> matching=EmployeeUnavailabilitySnapshot.list("instanceCountryId=?1 and type=?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4",tenant.instanceCountryId(),availabilityKey,to,activeFrom);
            Set<UUID> ids=matching.stream().map(u->u.employeeId).collect(Collectors.toSet());
            if(ids.isEmpty())return new PersonnelPage(List.of(),0,safePage,safeSize);
            hql.append(" and employeeId in :availabilityIds");params.put("availabilityIds",ids);
        }else if("INCOMING".equals(availabilityKey)){
            if(incomingIds.isEmpty())return new PersonnelPage(List.of(),0,safePage,safeSize);
            hql.append(" and employeeId in :availabilityIds");params.put("availabilityIds",incomingIds);
        }else if("OUTGOING".equals(availabilityKey)){
            Set<UUID> ids=EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list("instanceCountryId=?1 and originCompanyId=?2 and status in ?3",tenant.instanceCountryId(),companyId,openTransferStatuses).stream().map(t->t.employeeId).collect(Collectors.toSet());
            if(ids.isEmpty())return new PersonnelPage(List.of(),0,safePage,safeSize);
            hql.append(" and employeeId in :availabilityIds");params.put("availabilityIds",ids);
        }else if("AVAILABLE".equals(availabilityKey)){
            Set<UUID> blocked=EmployeeUnavailabilitySnapshot.<EmployeeUnavailabilitySnapshot>list("instanceCountryId=?1 and sourceStatus='ACTIVE' and startsAt<?2 and endsAt>?3",tenant.instanceCountryId(),to,activeFrom).stream().map(u->u.employeeId).collect(Collectors.toSet());
            EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list("instanceCountryId=?1 and status in ?2 and (originCompanyId=?3 or destinationCompanyId=?3)",tenant.instanceCountryId(),openTransferStatuses,companyId).stream().map(t->t.employeeId).forEach(blocked::add);
            if(!blocked.isEmpty()){hql.append(" and employeeId not in :blockedIds");params.put("blockedIds",blocked);}
        }
        String where=hql.toString();
        long total=EmployeeOperationalSnapshot.count(where,params);
        List<EmployeeOperationalSnapshot> pageRows=EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>find(where+" order by fullName",params).page(Page.of(safePage,safeSize)).list();
        if(pageRows.isEmpty())return new PersonnelPage(List.of(),total,safePage,safeSize);

        Set<UUID> employeeIds=pageRows.stream().map(e->e.employeeId).collect(Collectors.toSet());
        List<EmployeeUnavailabilitySnapshot> unavs=EmployeeUnavailabilitySnapshot.list("instanceCountryId=?1 and employeeId in ?2 and startsAt<?3 and endsAt>?4 and sourceStatus='ACTIVE' order by startsAt",tenant.instanceCountryId(),employeeIds,to,activeFrom);
        Map<UUID,List<EmployeeUnavailabilitySnapshot>> unavByEmployee=unavs.stream().collect(Collectors.groupingBy(u->u.employeeId));
        AssignmentPlanEntity plan=AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3",tenant.instanceCountryId(),companyId,week).firstResult();
        Map<UUID,Double> assignedHours=plan==null?Map.of():assignedHoursByEmployee(plan.id,from,to,employeeIds);
        Map<UUID,EmployeeCompanyTransfer> openByEmployee=new HashMap<>();
        List<EmployeeCompanyTransfer> open=EmployeeCompanyTransfer.list("instanceCountryId=?1 and employeeId in ?2 and status in ?3",tenant.instanceCountryId(),employeeIds,openTransferStatuses);
        for(EmployeeCompanyTransfer t:open)openByEmployee.put(t.employeeId,t);
        Set<UUID> transferCompanyIds=open.stream().flatMap(t->java.util.stream.Stream.of(t.originCompanyId,t.destinationCompanyId)).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,Company> transferCompanies=companyMap(transferCompanyIds);
        List<PersonnelDto> items=pageRows.stream().map(e->{EmployeeCompanyTransfer t=openByEmployee.get(e.employeeId);TransferMiniDto mini=t==null?null:transferMini(t,Objects.equals(t.destinationCompanyId,companyId)?"INCOMING":"OUTGOING",transferCompanies);return new PersonnelDto(e.employeeId,e.fullName,e.identificationNumber,e.roleCode,e.employmentStatus,e.idScore,e.preferredShift,e.photoKey,e.requiredChange,roundOne(assignedHours.getOrDefault(e.employeeId,0d)),unavByEmployee.getOrDefault(e.employeeId,List.of()).stream().map(this::unavailabilityDto).toList(),mini);}).toList();
        return new PersonnelPage(items,total,safePage,safeSize);
    }

    @GET
    @Path("/personnel-roles")
    @Transactional
    public List<PersonnelRoleDto> personnelRoles(@QueryParam("companyId") UUID companyId) {
        if(companyId==null) throw new BadRequestException("companyId obligatorio");
        scope.requireCompany(companyId);
        List<EmployeeOperationalSnapshot> rows=EmployeeOperationalSnapshot.list(
            "instanceCountryId=?1 and companyId=?2 and employmentStatus='ACTIVE' and roleCode in ?3 order by roleCode",
            tenant.instanceCountryId(),companyId,rolePolicy.assignableRoleCodes());
        return rows.stream().map(e->e.roleCode).filter(Objects::nonNull).map(rolePolicy::personnelFilterRole).distinct()
            .map(code->new PersonnelRoleDto(code,roleLabel(code))).toList();
    }

    @GET
    @Path("/employees/{employeeId}")
    @Transactional
    public EmployeeDetails employee(@PathParam("employeeId") UUID employeeId,@QueryParam("weekStart") String weekStart,@QueryParam("companyId") UUID viewingCompanyId) {
        reconcileDueTransfers();
        EmployeeOperationalSnapshot e=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),employeeId).firstResult();if(e==null)throw new NotFoundException();
        EmployeeCompanyTransfer transfer=openTransfer(employeeId);boolean visible=scope.allowedCompanyIds().contains(e.companyId)||(transfer!=null&&scope.allowedCompanyIds().contains(transfer.destinationCompanyId));if(!visible)throw new ForbiddenException("Colaborador fuera del alcance del usuario.");
        EmployeeSkills skills=skillProfiles.employee(employeeId);List<SkillDto> skillDtos=skills==null?List.of():skillDtos(skills);
        List<EmployeeUnavailabilitySnapshot> unavs=EmployeeUnavailabilitySnapshot.list("instanceCountryId=?1 and employeeId=?2 order by startsAt desc",tenant.instanceCountryId(),employeeId);
        // Los últimos 56 turnos ya iniciados, del más reciente al más antiguo. Tras una reasignación el turno cuenta para quien lo cubrió, no para el agente original.
        List<Object[]> worked=em.createQuery("select a,s from OperationalAssignmentEntity a, ShiftOccurrenceEntity s "
                +"where a.instanceCountryId=:ic and s.instanceCountryId=:ic and s.id=a.shiftOccurrenceId and a.status<>'REMOVED' "
                +"and (a.actualEmployeeId=:emp or (a.actualEmployeeId is null and a.employeeId=:emp)) and s.startsAt<=:now order by s.startsAt desc,a.id",Object[].class)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("emp",employeeId).setParameter("now",Instant.now()).setMaxResults(56).getResultList();
        List<OperationalAssignmentEntity> recent=worked.stream().map(r->(OperationalAssignmentEntity)r[0]).toList();
        Map<UUID,ShiftOccurrenceEntity> shifts=worked.stream().map(r->(ShiftOccurrenceEntity)r[1]).collect(Collectors.toMap(s->s.id,s->s,(x,y)->x));Set<UUID> postIds=shifts.values().stream().map(s->s.postId).filter(Objects::nonNull).collect(Collectors.toSet());Map<UUID,PostEntity> posts=postIds.isEmpty()?Map.of():PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),postIds).stream().collect(Collectors.toMap(x->x.id,x->x));
        Set<UUID> coordinationPostIds=shifts.values().stream().map(s->s.coordinationPostId).filter(Objects::nonNull).collect(Collectors.toSet());Map<UUID,CoordinationPost> coordinationPosts=coordinationPostIds.isEmpty()?Map.of():CoordinationPost.<CoordinationPost>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),coordinationPostIds).stream().collect(Collectors.toMap(x->x.id,x->x));
        Set<UUID> pointIds=posts.values().stream().map(p->p.pointId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,PointEntity> workedPoints=pointIds.isEmpty()?Map.of():PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),pointIds).stream().collect(Collectors.toMap(p->p.id,p->p));
        List<AssignmentAuditDto> audits=recent.stream().map(a->{ShiftOccurrenceEntity sh=shifts.get(a.shiftOccurrenceId);PostEntity post=sh==null||sh.postId==null?null:posts.get(sh.postId);CoordinationPost cp=sh==null||sh.coordinationPostId==null?null:coordinationPosts.get(sh.coordinationPostId);
            PointEntity point=post==null||post.pointId==null?null:workedPoints.get(post.pointId);
            return new AssignmentAuditDto(post!=null?post.code:cp!=null?cp.code:"—",post!=null?post.name:cp!=null?cp.name:"—",sh==null?"—":sh.shiftName,sh==null?null:sh.startsAt,a.status,a.actualAssignedByUsername!=null?a.actualAssignedByUsername:a.assignedByUsername,
                point==null?null:point.clientName,point==null?null:point.name);}).toList();
        Company company=Company.find("id=?1 and instanceCountryId=?2",e.companyId,tenant.instanceCountryId()).firstResult();String direction=transfer==null?null:(viewingCompanyId!=null&&Objects.equals(transfer.destinationCompanyId,viewingCompanyId)?"INCOMING":"OUTGOING");
        return new EmployeeDetails(e.employeeId,e.fullName,e.roleCode,e.employmentStatus,e.idScore,e.preferredShift,e.photoKey,e.requiredChange,e.companyId,company==null?"—":company.name,e.employmentStartDate,skillDtos,unavs.stream().map(this::unavailabilityDto).toList(),audits,transfer==null?null:transferMini(transfer,direction),skills==null?null:skills.source,idTrend(employeeId));
    }

    /** Evolución del ID: el último valor aplicado de cada período SMC, hasta los 3 períodos más recientes, en orden cronológico. */
    private List<IdTrendPointDto> idTrend(UUID employeeId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows=EmployeeOperationalSnapshot.getEntityManager().createNativeQuery("""
            select period_id, score from (
              select distinct on (period_id) period_id, score
              from smc_performance_index_event
              where instance_country_id=:tenant and employee_id=:employee and applied=true
              order by period_id, calculated_at desc) ultimo
            order by period_id desc limit 3
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employeeId).getResultList();
        List<IdTrendPointDto> points=new ArrayList<>(rows.stream().map(r->new IdTrendPointDto((String)r[0],(BigDecimal)r[1])).toList());
        Collections.reverse(points);
        return points;
    }

    @GET @Path("/transfer-reasons")
    public List<TransferReasonDto> transferReasons(){return TransferReasonCatalog.<TransferReasonCatalog>list("instanceCountryId=?1 and active=true order by sortOrder",tenant.instanceCountryId()).stream().map(r->new TransferReasonDto(r.code,r.label)).toList();}

    @GET @Path("/transfer-destinations")
    public List<TransferDestinationDto> transferDestinations(@QueryParam("originCompanyId") UUID originCompanyId){
        if(originCompanyId==null)throw new BadRequestException("originCompanyId obligatorio");scope.requireEditorForCompany(originCompanyId);Company origin=company(originCompanyId);
        return Company.<Company>list("instanceCountryId=?1 and status='ACTIVE' and id<>?2 order by name",tenant.instanceCountryId(),originCompanyId).stream()
                .filter(c->!(origin.alwaysActive||"COORDINATION".equals(origin.companyType))||scope.canManageKaibilTransferAgainst(c.id))
                .map(c->new TransferDestinationDto(c.id,c.code,c.name,c.companyType,c.alwaysActive)).toList();
    }

    @POST @Path("/transfers")
    @Transactional
    public CompanyTransferDto createTransfer(TransferRequest req){
        if(req==null||req.employeeId()==null||req.destinationCompanyId()==null||req.reasonCode()==null||req.reasonCode().isBlank())throw new BadRequestException("Colaborador, Compañía destino y Motivo son obligatorios.");
        if(req.observations()==null||req.observations().isBlank())throw new BadRequestException("Observaciones obligatorias.");if(req.observations().trim().length()>500)throw new BadRequestException("Observaciones: máximo 500 caracteres.");
        EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),req.employeeId()).firstResult();if(employee==null)throw new NotFoundException("Colaborador no encontrado");
        UUID originId=employee.companyId;scope.requireEditorForCompany(originId);requireTransferable(employee);if(Objects.equals(originId,req.destinationCompanyId()))throw new BadRequestException("La Compañía destino debe ser diferente a la actual.");
        Company destination=Company.find("id=?1 and instanceCountryId=?2 and status='ACTIVE'",req.destinationCompanyId(),tenant.instanceCountryId()).firstResult();if(destination==null)throw new BadRequestException("Compañía destino no disponible.");
        Company origin=company(originId);if((origin.alwaysActive||"COORDINATION".equals(origin.companyType))&&!scope.canManageKaibilTransferAgainst(destination.id))throw new ForbiddenException("La Compañía destino está fuera del ámbito territorial del usuario para movimientos desde Kaibil.");
        if(openTransfer(employee.employeeId)!=null)throw conflict("TRANSFERENCIA_ABIERTA","El colaborador ya tiene una transferencia pendiente.");
        TransferReasonCatalog reason=TransferReasonCatalog.find("instanceCountryId=?1 and code=?2 and active=true",tenant.instanceCountryId(),req.reasonCode()).firstResult();if(reason==null)throw new BadRequestException("Motivo inválido.");
        EmployeeCompanyTransfer t=new EmployeeCompanyTransfer();t.instanceCountryId=tenant.instanceCountryId();t.employeeId=employee.employeeId;t.originCompanyId=originId;t.destinationCompanyId=destination.id;t.reasonCode=reason.code;t.reasonLabelSnapshot=reason.label;t.observations=req.observations().trim();t.status="PENDING_ACCEPTANCE";t.initiatedByUsername=identity.getPrincipal().getName();t.initiatedAt=Instant.now();t.releasedFutureAssignments=0;t.rrhhSyncStatus="PENDING";t.persist();
        t.releasedFutureAssignments=assignmentReleaseService.releaseForCompanyTransfer(tenant.instanceCountryId(),employee.employeeId,originId,t.id,identity.getPrincipal().getName());OperationalAssignmentEntity current=currentAssignment(employee.employeeId,originId,Instant.now());if(current!=null)t.currentShiftAssignmentId=current.id;
        OutboxEvent.of(tenant.instanceCountryId(),"EMPLOYEE_COMPANY_TRANSFER",t.id,"TRANSFER_REQUESTED",json(Map.of("employeeId",employee.employeeId,"originCompanyId",originId,"destinationCompanyId",destination.id,"reasonCode",reason.code))).persist();
        return transferDto(t,employee);
    }

    @POST @Path("/transfers/{transferId}/accept")
    @Transactional
    public CompanyTransferDto acceptTransfer(@PathParam("transferId") UUID transferId,TransferDecisionRequest req){EmployeeCompanyTransfer t=transfer(transferId);requireDestinationDecision(t);if(!"PENDING_ACCEPTANCE".equals(t.status))throw conflict("TRANSFERENCIA_CERRADA","La transferencia ya no está pendiente de aceptación.");Instant now=Instant.now();OperationalAssignmentEntity current=currentAssignment(t.employeeId,t.originCompanyId,now);t.decisionByUsername=identity.getPrincipal().getName();t.decisionAt=now;t.decisionNote=req==null?null:blankToNull(req.note());if(current!=null){ShiftOccurrenceEntity sh=ShiftOccurrenceEntity.find("id=?1 and instanceCountryId=?2",current.shiftOccurrenceId,tenant.instanceCountryId()).firstResult();t.status="ACCEPTED_PENDING_EFFECTIVE";t.effectiveAt=sh==null?now:sh.endsAt;t.currentShiftAssignmentId=current.id;t.rrhhSyncStatus="PENDING_EFFECTIVE";}else completeTransfer(t,now);OutboxEvent.of(tenant.instanceCountryId(),"EMPLOYEE_COMPANY_TRANSFER",t.id,"TRANSFER_ACCEPTED",json(Map.of("employeeId",t.employeeId,"effectiveAt",t.effectiveAt))).persist();return transferDto(t,employeeSnapshot(t.employeeId));}

    @POST @Path("/transfers/{transferId}/reject")
    @Transactional
    public CompanyTransferDto rejectTransfer(@PathParam("transferId") UUID transferId,TransferDecisionRequest req){EmployeeCompanyTransfer t=transfer(transferId);requireDestinationDecision(t);if(!"PENDING_ACCEPTANCE".equals(t.status))throw conflict("TRANSFERENCIA_CERRADA","La transferencia ya no está pendiente de aceptación.");t.status="REJECTED";t.decisionByUsername=identity.getPrincipal().getName();t.decisionAt=Instant.now();t.decisionNote=req==null?null:blankToNull(req.note());t.rrhhSyncStatus="NOT_REQUIRED";OutboxEvent.of(tenant.instanceCountryId(),"EMPLOYEE_COMPANY_TRANSFER",t.id,"TRANSFER_REJECTED",json(Map.of("employeeId",t.employeeId))).persist();return transferDto(t,employeeSnapshot(t.employeeId));}

    @POST @Path("/transfers/{transferId}/cancel")
    @Transactional
    public CompanyTransferDto cancelTransfer(@PathParam("transferId") UUID transferId,TransferDecisionRequest req){EmployeeCompanyTransfer t=transfer(transferId);Company origin=company(t.originCompanyId);scope.requireEditorForCompany(t.originCompanyId);if((origin.alwaysActive||"COORDINATION".equals(origin.companyType))&&!scope.canManageKaibilTransferAgainst(t.destinationCompanyId))throw new ForbiddenException("La transferencia está fuera del ámbito territorial del usuario.");if(!"PENDING_ACCEPTANCE".equals(t.status))throw conflict("TRANSFERENCIA_CERRADA","Solo una transferencia pendiente puede anularse.");t.status="CANCELLED";t.decisionByUsername=identity.getPrincipal().getName();t.decisionAt=Instant.now();t.decisionNote=req==null?null:blankToNull(req.note());t.rrhhSyncStatus="NOT_REQUIRED";OutboxEvent.of(tenant.instanceCountryId(),"EMPLOYEE_COMPANY_TRANSFER",t.id,"TRANSFER_CANCELLED",json(Map.of("employeeId",t.employeeId))).persist();return transferDto(t,employeeSnapshot(t.employeeId));}

    @GET @Path("/transfers/employee/{employeeId}")
    public List<CompanyTransferDto> transferHistory(@PathParam("employeeId") UUID employeeId){EmployeeOperationalSnapshot e=employeeSnapshot(employeeId);if(!scope.allowedCompanyIds().contains(e.companyId)){List<EmployeeCompanyTransfer> ts=EmployeeCompanyTransfer.list("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),employeeId);boolean visible=ts.stream().anyMatch(t->scope.allowedCompanyIds().contains(t.originCompanyId)||scope.allowedCompanyIds().contains(t.destinationCompanyId));if(!visible)throw new ForbiddenException();}return EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list("instanceCountryId=?1 and employeeId=?2 order by initiatedAt desc",tenant.instanceCountryId(),employeeId).stream().map(t->transferDto(t,e)).toList();}

    @GET
    @Path("/compatibility/{assignmentId}")
    @Transactional
    public CompatibilityDetails compatibilityDetails(@PathParam("assignmentId") UUID assignmentId) {
        OperationalAssignmentEntity a=OperationalAssignmentEntity.find("id=?1 and instanceCountryId=?2",assignmentId,tenant.instanceCountryId()).firstResult();
        AssignmentPlanEntity plan;
        if(a==null){
            PublicationEntities.Entry e=PublicationEntities.Entry.find("id=?1 and instanceCountryId=?2",assignmentId,tenant.instanceCountryId()).firstResult();
            PublicationEntities.Revision r=e==null?null:PublicationEntities.Revision.find("id=?1 and instanceCountryId=?2 and status='OPEN'",e.revisionId,tenant.instanceCountryId()).firstResult();
            if(r==null)throw new NotFoundException("Asignación no encontrada");plan=plan(r.planId);scope.requireEditorForCompany(plan.companyId);
        }else plan=plan(a.assignmentPlanId);
        scope.requireCompany(plan.companyId);
        OperationalAssignmentEntity stored=a;
        if(canViewDraft(plan.companyId))a=publications.overlay(plan,publications.active(plan)).stream().filter(view->view.id.equals(assignmentId)).findFirst().orElse(a);
        if(a==null)throw new NotFoundException("La propuesta ya no está disponible");
        // Lo que no es la fila guardada es la vista de un cambio del Borrador (overlay).
        List<AssignmentHistory.Step> history=AssignmentHistory.steps(em,tenant.instanceCountryId(),stored,a==stored?null:a);
        ShiftOccurrenceEntity shift=ShiftOccurrenceEntity.find("id=?1 and instanceCountryId=?2",a.shiftOccurrenceId,tenant.instanceCountryId()).firstResult();
        if(shift==null) throw new NotFoundException("Turno no encontrado");
        UUID employeeId=a.effectiveEmployeeId(); EmployeeOperationalSnapshot employee=employeeId==null?null:EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),employeeId).firstResult();
        if(shift.coordinationPostId!=null){
            CoordinationPost post=CoordinationPost.find("id=?1 and instanceCountryId=?2",shift.coordinationPostId,tenant.instanceCountryId()).firstResult();
            if(post==null)throw new NotFoundException("Puesto de Coordinación no encontrado");
            return new CompatibilityDetails(a.id,employeeId,employee==null?"—":employee.fullName,post.id,post.code,post.name,null,0,0,null,List.of(),a.compatibilityIndex,null,"NOT_APPLICABLE",history);
        }
        PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",shift.postId,tenant.instanceCountryId()).firstResult();
        if(post==null) throw new NotFoundException("Puesto no encontrado");
        EmployeeSkills actual=employeeId==null?null:skillProfiles.employee(employeeId);
        Requirements required=skillProfiles.requirement(post.id);
        List<CompatibilitySkillDto> skills=compatibilitySkills(actual,required); int met=(int)skills.stream().filter(CompatibilitySkillDto::meets).count(); double compliance=skills.isEmpty()?0d:roundPct(100d*met/skills.size());
        return new CompatibilityDetails(a.id,employeeId,employee==null?"—":employee.fullName,post.id,post.code,post.name,compatibility(actual,required),met,skills.size(),skills.isEmpty()?null:compliance,skills,a.compatibilityIndex,actual==null?null:actual.source,actual==null?"MISSING_SMC":required==null?"MISSING_POST_CONFIG":"CALCULATED",history);
    }

    @GET
    @Path("/posts/{postId}/details")
    @Transactional
    public PostDetails postDetails(@PathParam("postId") UUID postId) {
        PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",postId,tenant.instanceCountryId()).firstResult(); if(post==null) throw new NotFoundException("Puesto no encontrado");
        PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2",post.pointId,tenant.instanceCountryId()).firstResult(); if(point==null) throw new NotFoundException("Punto no encontrado"); scope.requireCompany(point.companyId);
        Requirements req=skillProfiles.requirement(post.id);
        List<PostRequirementDto> requirements=postRequirementDtos(req);
        List<Consignment> candidates=Consignment.list("instanceCountryId=?1 and pointId=?2 and status='VIGENTE' order by priority desc,code",tenant.instanceCountryId(),point.id);
        List<Consignment> cs=candidates.stream().filter(c->"POINT".equals(c.scopeType)||ConsignmentPostScope.count("instanceCountryId=?1 and consignmentId=?2 and postId=?3",tenant.instanceCountryId(),c.id,post.id)>0).toList();
        List<ConsignmentMini> consignments=cs.stream().map(c->new ConsignmentMini(c.code,c.title,c.instruction,c.priority)).toList();
        return new PostDetails(post.id,post.code,post.name,post.tier,post.fhe,point.clientName,point.name,point.city,requirements,consignments,List.of());
    }

    @GET
    @Path("/evaluate")
    @Transactional
    public List<EvaluationDto> evaluate(@QueryParam("planId") UUID planId, @QueryParam("employeeId") UUID employeeId) {
        if(planId==null||employeeId==null) throw new BadRequestException("planId y employeeId obligatorios");
        AssignmentPlanEntity plan=plan(planId); scope.requireCompany(plan.companyId);
        EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),employeeId).firstResult();
        if(employee==null) throw new NotFoundException("Colaborador no encontrado");
        List<ShiftOccurrenceEntity> shifts=planShifts(plan);if(shifts.isEmpty())return List.of();
        Set<UUID> postIds=shifts.stream().map(x->x.postId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<UUID> coordinationPostIds=shifts.stream().map(x->x.coordinationPostId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,PostEntity> posts=postIds.isEmpty()?Map.of():PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),postIds).stream().collect(Collectors.toMap(x->x.id,x->x));
        Map<UUID,CoordinationPost> coordinationPosts=coordinationPostIds.isEmpty()?Map.of():CoordinationPost.<CoordinationPost>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),coordinationPostIds).stream().collect(Collectors.toMap(x->x.id,x->x));
        Map<UUID,Requirements> requirements=skillProfiles.requirements(postIds);
        EmployeeSkills employeeSkills=skillProfiles.employee(employeeId);
        boolean transferPending=openTransfer(employeeId)!=null;
        Instant minStart=shifts.stream().map(x->x.startsAt).min(Comparator.naturalOrder()).orElse(Instant.now());
        Instant maxEnd=shifts.stream().map(x->x.endsAt).max(Comparator.naturalOrder()).orElse(minStart);
        List<EmployeeUnavailabilitySnapshot> unavailability=EmployeeUnavailabilitySnapshot.list("instanceCountryId=?1 and employeeId=?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4 order by startsAt",tenant.instanceCountryId(),employeeId,maxEnd,minStart);
        // Solo los turnos que ocupa este colaborador y que tocan la ventana del plan. Antes se cargaban todos los turnos
        // del país en esa ventana (incluidos los históricos) para luego filtrar en memoria por colaborador.
        boolean draft=canViewDraft(plan.companyId)&&publications.openRevision(plan.id)!=null;
        List<OperationalAssignmentEntity> overlaid=draft?publications.overlay(plan,publications.active(plan)):List.of();
        List<ShiftOccurrenceEntity> assignedShifts=employeeShiftsInWindow(plan,employeeId,minStart,maxEnd,draft,overlaid);
        boolean companyMismatch=!Objects.equals(employee.companyId,plan.companyId),inactive=!"ACTIVE".equals(employee.employmentStatus);
        boolean unassignableRole=!rolePolicy.isAssignable(employee.roleCode);

        Set<UUID> planShiftIds=shifts.stream().map(s->s.id).collect(Collectors.toSet());
        // Con Borrador abierto, lo ocupado es lo vigente con el Borrador encima (ya calculado arriba); si no, lo activo del plan.
        Set<UUID> occupied=draft?overlaid.stream().map(a->a.shiftOccurrenceId).filter(planShiftIds::contains).collect(Collectors.toSet())
            :OperationalAssignmentEntity.<OperationalAssignmentEntity>list("instanceCountryId=?1 and assignmentPlanId=?2 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id)
                .stream().map(a->a.shiftOccurrenceId).collect(Collectors.toSet());
        // Margen, mensaje y revisión abierta se leen una vez: dentro del ciclo eran 2-3 consultas por turno (miles por semana).
        Instant now=publications.now();Duration margin=publications.margin();String closedMessage=publications.closedMessage();
        boolean revisionRequired=strictDraftRevision(plan)&&"PUBLISHED".equals(plan.status)&&publications.openRevision(plan.id)==null;
        List<EvaluationDto> out=new ArrayList<>(shifts.size());
        for(ShiftOccurrenceEntity shift:shifts){
            ShiftTarget target=resolveShiftTarget(shift,posts,requirements,coordinationPosts);
            PostEntity post=target.post();Requirements req=target.requirement();CoordinationPost coordinationPost=target.coordinationPost();
            List<ValidationProblem> hard=new ArrayList<>();
            if(!AssignmentPublicationService.fillable(shift.startsAt,shift.endsAt,!occupied.contains(shift.id),now,margin)) hard.add(new ValidationProblem("PUBLICACION_HOY",closedMessage));
            if(revisionRequired) hard.add(new ValidationProblem("REVISION_REQUIRED","Abra una revisión en Borrador."));
            if(companyMismatch)hard.add(new ValidationProblem("COMPANY","El colaborador no pertenece a la Compañía del plan."));
            if(inactive)hard.add(new ValidationProblem("EMPLOYMENT_STATUS","El colaborador no está activo en SIC: RRHH."));
            if(unassignableRole)hard.add(new ValidationProblem("ROLE_NOT_ASSIGNABLE","El cargo del colaborador no está habilitado para Asignaciones."));
            if(coordinationPost!=null&&!rolePolicy.matchesRequiredRole(coordinationRequiredRole(coordinationPost),employee.roleCode))hard.add(new ValidationProblem("COORDINATION_ROLE","Este Puesto de Coordinación requiere "+roleLabel(coordinationRequiredRole(coordinationPost))+"."));
            if(transferPending)hard.add(new ValidationProblem("TRANSFER_PENDING","El colaborador tiene una transferencia de Compañía pendiente y no admite nuevas asignaciones futuras."));
            if(unavailability.stream().anyMatch(u->u.startsAt.isBefore(shift.endsAt)&&u.endsAt.isAfter(shift.startsAt)))hard.add(new ValidationProblem("UNAVAILABLE","SIC: RRHH reporta vacaciones, permiso médico u otra indisponibilidad para este intervalo."));
            for(ShiftOccurrenceEntity other:assignedShifts){
                if(other.id.equals(shift.id))continue;
                boolean overlap=other.startsAt.isBefore(shift.endsAt)&&other.endsAt.isAfter(shift.startsAt);
                if(overlap){hard.add(new ValidationProblem("OVERLAP","Existe otra asignación que se solapa con este turno."));break;}
                boolean consecutive=other.endsAt.equals(shift.startsAt)||shift.endsAt.equals(other.startsAt);
                if(consecutive){hard.add(new ValidationProblem("AUTO_RELEVO","La asignación produciría auto-relevo/turnos inmediatamente consecutivos."));break;}
            }
            List<String> soft=post==null?coordinationWarnings(employee):warnings(post,employee,req);
            BigDecimal ic=post==null?null:compatibility(employeeSkills,req);
            if(ic!=null&&ic.compareTo(BigDecimal.valueOf(100))<0)soft.add("IC "+ic.stripTrailingZeros().toPlainString()+"%: compatibilidad inferior a 100% (alerta, no bloqueo).");
            boolean icCompliant=coordinationPost!=null||employeeSkills!=null&&req!=null&&compatibilitySkills(employeeSkills,req).stream().allMatch(CompatibilitySkillDto::meets);
            boolean idCompliant=coordinationPost!=null||post!=null&&employee.idScore!=null&&employee.idScore.doubleValue()>=tierMinimum(post.tier);
            String state=!hard.isEmpty()?"RED":(icCompliant&&idCompliant?"GREEN":"AMBER");
            out.add(new EvaluationDto(shift.id,state,ic,hard,soft));
        }
        return out;
    }

    @POST
    @Path("/assign")
    @Transactional
    public Response assign(AssignRequest req) {
        return assignInternal(req, false);
    }

    static final int BATCH_MAX=200;
    /**
     * Herramientas masivas (pegar, copiar día o ciclo, rellenar, vaciar, deshacer): las celdas llegan en una sola
     * petición y se aplican en orden, cada una en su propia transacción, igual que cuando viajaban de una en una:
     * la que no se puede aplicar no deshace las demás y se informa en su posición.
     */
    @POST
    @Path("/batch")
    public BatchResponse batch(BatchRequest req) {
        if(req==null||req.operations()==null) throw new BadRequestException("operations obligatorio");
        if(req.operations().size()>BATCH_MAX) throw new BadRequestException("Máximo "+BATCH_MAX+" celdas por petición.");
        List<BatchResult> results=new ArrayList<>(req.operations().size());
        for(BatchOperation op:req.operations()){
            try{
                if(op==null||(op.employeeId()==null&&op.assignmentId()==null)) throw new BadRequestException("Cada celda requiere employeeId o assignmentId.");
                Response r=QuarkusTransaction.requiringNew().call(()->op.employeeId()!=null
                    ?assignInternal(new AssignRequest(op.planId(),op.shiftOccurrenceId(),op.employeeId(),op.sourceAssignmentId(),op.reason(),true),false)
                    :remove(op.assignmentId()));
                boolean ok=r.getStatus()<300;
                results.add(new BatchResult(ok,r.getStatus(),ok&&r.getEntity() instanceof AssignmentDto a?a:null,ok?null:r.getEntity()));
            }catch(WebApplicationException e){
                Response r=e.getResponse();
                results.add(new BatchResult(false,r.getStatus(),null,r.getEntity()!=null?r.getEntity():Map.of("message",String.valueOf(e.getMessage()))));
            }catch(RuntimeException e){
                boolean busy=false;
                for(Throwable t=e;t!=null&&!busy;t=t.getCause())busy=t instanceof jakarta.persistence.PessimisticLockException||t instanceof jakarta.persistence.LockTimeoutException
                    ||t instanceof org.hibernate.PessimisticLockException||t instanceof org.hibernate.exception.LockAcquisitionException;
                if(!busy)org.jboss.logging.Logger.getLogger(AssignmentResource.class).error("Celda no aplicada en lote de Asignaciones",e);
                results.add(busy?new BatchResult(false,409,null,conflict("SEMANA_OCUPADA",LOCK_BUSY_MESSAGE).getResponse().getEntity())
                    :new BatchResult(false,500,null,Map.of("message","No se pudo aplicar el cambio en esta celda.")));
            }
        }
        return new BatchResponse(results);
    }

    /** Aplica en el plan publicado la cobertura validada al finalizar una notificación de incidente. */
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","MONITOR"})
    @Transactional
    public AssignmentDto assignIncidentCoverage(UUID pointId, UUID postId, UUID shiftId, UUID employeeId, String reason) {
        ShiftOccurrenceEntity shift=em.find(ShiftOccurrenceEntity.class,shiftId);
        if(shift==null||!tenant.instanceCountryId().equals(shift.instanceCountryId)||!Objects.equals(shift.postId,postId))
            throw new BadRequestException("El turno no corresponde al Puesto seleccionado.");
        requireCoverableNow(shift);
        PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",postId,tenant.instanceCountryId()).firstResult();
        if(post==null||!Objects.equals(post.pointId,pointId))throw new BadRequestException("El Puesto no corresponde al Punto seleccionado.");
        PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2",pointId,tenant.instanceCountryId()).firstResult();
        if(point==null)throw new NotFoundException("Punto no encontrado");
        operationalScope.requireCompanyForCompanyRoles(point.companyId);
        AssignmentPlanEntity plan=coveragePlan(point.companyId,shift);
        if(planShifts(plan).stream().noneMatch(candidate->candidate.id.equals(shiftId))){
            // Se explica por qué el turno quedó fuera del plan, en lugar de un mensaje genérico.
            String why=!"ACTIVE".equalsIgnoreCase(point.status)?"El Punto ya no está activo."
                :!"ACTIVE".equalsIgnoreCase(post.commercialStatus)?"El Puesto ya no está activo comercialmente."
                :!shift.required?"El turno ya no es obligatorio para el Puesto."
                :point.operationalTransitionUntil!=null&&shift.startsAt.isBefore(point.operationalTransitionUntil)?"El Punto está en transición de servicio y este turno es anterior a su fin."
                :"El turno ya no forma parte del plan publicado del Punto (pudo regenerarse). Actualice la lista y elíjalo de nuevo.";
            throw conflict("TURNO_FUERA_DEL_PLAN",why);
        }
        return applyCoverage(plan,shift,employeeId,reason);
    }

    /**
     * Lo mismo que assignIncidentCoverage para un turno de Coordinación (Supervisión o Monitoreo), que no tiene Cliente, Punto
     * ni Puesto de cliente. El estado del Puesto, su Ruta y el cargo del reemplazo los valida assignInternal.
     */
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","MONITOR"})
    @Transactional
    public AssignmentDto assignCoordinationCoverage(UUID coordinationPostId, UUID shiftId, UUID employeeId, String reason) {
        ShiftOccurrenceEntity shift=em.find(ShiftOccurrenceEntity.class,shiftId);
        if(shift==null||coordinationPostId==null||!tenant.instanceCountryId().equals(shift.instanceCountryId)||!Objects.equals(shift.coordinationPostId,coordinationPostId))
            throw new BadRequestException("El turno no corresponde al Puesto de Coordinación seleccionado.");
        requireCoverableNow(shift);
        CoordinationPost post=CoordinationPost.find("id=?1 and instanceCountryId=?2",coordinationPostId,tenant.instanceCountryId()).firstResult();
        if(post==null)throw new NotFoundException("Puesto de Coordinación no encontrado");
        operationalScope.requireCompanyForCompanyRoles(post.companyId);
        return applyCoverage(coveragePlan(post.companyId,shift),shift,employeeId,reason);
    }

    /** El turno no terminó y el perfil puede cubrirlo: en curso o futuro, según ya haya empezado. */
    private void requireCoverableNow(ShiftOccurrenceEntity shift){
        Instant coverageTime=Instant.now();
        if(!shift.endsAt.isAfter(coverageTime))throw conflict("TURNO_FINALIZADO","El turno ya terminó y no admite cobertura.");
        if(shift.startsAt.isAfter(coverageTime))coverageRolePolicy.requireFutureShiftPermission();
        else coverageRolePolicy.requireCurrentShiftPermission();
    }

    private AssignmentPlanEntity coveragePlan(UUID companyId,ShiftOccurrenceEntity shift){
        LocalDate weekStart=shift.startsAt.atZone(OPERATING_ZONE).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        AssignmentPlanEntity plan=AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3",tenant.instanceCountryId(),companyId,weekStart).firstResult();
        if(plan==null||!"PUBLISHED".equals(plan.status))throw conflict("PLAN_NO_PUBLICADO","El turno no tiene un plan publicado que admita cobertura desde Consola.");
        return plan;
    }

    private AssignmentDto applyCoverage(AssignmentPlanEntity plan,ShiftOccurrenceEntity shift,UUID employeeId,String reason){
        OperationalAssignmentEntity current=OperationalAssignmentEntity.find("instanceCountryId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'",tenant.instanceCountryId(),shift.id).firstResult();
        if(current!=null&&Objects.equals(current.effectiveEmployeeId(),employeeId)){
            EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),employeeId).firstResult();
            if(employee!=null)return toAssignmentDto(current,employee);
        }
        Response response=assignInternal(new AssignRequest(plan.id,shift.id,employeeId,null,reason),true);
        if(response.getStatus()!=200)throw new WebApplicationException(response);
        return (AssignmentDto)response.getEntity();
    }

    /**
     * ADELANTO: el agente elegido para cubrir un turno desde Consola queda libre de sus turnos futuros publicados.
     * Los turnos siguen existiendo sin agente (pueden reasignarse) y cada liberación queda en el historial del plan.
     * Mismos roles que assignIncidentCoverage: sin esta anotación heredaba la de la clase (sin MONITOR) y el
     * interceptor de seguridad respondía 403 sin cuerpo al finalizar una cobertura con adelanto desde Consola.
     */
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","MONITOR"})
    @Transactional
    public int releaseUpcomingForAdvance(UUID employeeId, List<UUID> assignmentIds, String reason) {
        int released=0; String actor=identity.getPrincipal().getName();
        for(UUID id:assignmentIds){
            OperationalAssignmentEntity a=OperationalAssignmentEntity.find("id=?1 and instanceCountryId=?2 and status<>'REMOVED'",id,tenant.instanceCountryId()).firstResult();
            if(a==null||!Objects.equals(a.effectiveEmployeeId(),employeeId)) continue;
            AssignmentPlanEntity plan=plan(a.assignmentPlanId);
            lockPlan(plan);
            if(!"PUBLISHED".equals(plan.status)) continue;
            ShiftOccurrenceEntity shift=ShiftOccurrenceEntity.find("id=?1 and instanceCountryId=?2",a.shiftOccurrenceId,tenant.instanceCountryId()).firstResult();
            if(shift==null||!shift.startsAt.isAfter(Instant.now())) continue;
            a.status="REMOVED"; a.reassignmentReason=reason;
            recordEvent(plan,a,shift,"ADELANTO_RELEASED",employeeId,null,actor,reason,Map.of());
            synchronizeShiftPoint(plan,shift,actor);
            publications.capture(plan,actor,"Adelanto de turno operacional",null);
            released++;
        }
        return released;
    }

    private Response assignInternal(AssignRequest req, boolean incidentCoverage) {
        if(req==null||req.planId()==null||req.shiftOccurrenceId()==null||req.employeeId()==null) throw new BadRequestException("planId, shiftOccurrenceId y employeeId obligatorios");
        AssignmentPlanEntity plan=plan(req.planId());
        if(incidentCoverage){
            operationalScope.requireCompanyForCompanyRoles(plan.companyId);
        }else scope.requireEditorForCompany(plan.companyId);
        lockPlan(plan);
        closeIfExpired(plan);
        if(incidentCoverage&&!"PUBLISHED".equals(plan.status))throw conflict("PLAN_NO_PUBLICADO","La cobertura desde Consola requiere un plan publicado.");
        if("CLOSED".equals(plan.status)) throw conflict("PLAN_CERRADO","El plan está cerrado y no admite cambios.");
        ShiftOccurrenceEntity shift=ShiftOccurrenceEntity.find("id=?1 and instanceCountryId=?2",req.shiftOccurrenceId(),tenant.instanceCountryId()).firstResult();
        if(shift!=null) em.refresh(shift,LockModeType.PESSIMISTIC_WRITE);
        if(shift==null || !shift.required) throw new NotFoundException("Turno requerido no encontrado");
        PostEntity post=shift.postId==null?null:PostEntity.find("id=?1 and instanceCountryId=?2",shift.postId,tenant.instanceCountryId()).firstResult();
        CoordinationPost coordinationPost=shift.coordinationPostId==null?null:CoordinationPost.find("id=?1 and instanceCountryId=?2",shift.coordinationPostId,tenant.instanceCountryId()).firstResult();
        if(post==null&&coordinationPost==null) throw new NotFoundException("Puesto no encontrado");
        PointEntity point=null;
        if(post!=null){
            point=PointEntity.find("id=?1 and instanceCountryId=?2",post.pointId,tenant.instanceCountryId()).firstResult();
            if(point==null||!Objects.equals(point.companyId,plan.companyId)) throw conflict("COMPANIA_INVALIDA","El turno no pertenece a la Compañía del plan.");
            if(!"ACTIVE".equalsIgnoreCase(point.status)||!"ACTIVE".equalsIgnoreCase(post.commercialStatus))
                throw conflict("PUESTO_INACTIVO","El Puesto o Punto ya no está activo para nuevas Asignaciones.");
            if(point.operationalTransitionUntil!=null&&shift.startsAt.isBefore(point.operationalTransitionUntil)) throw conflict("SERVICIO_EN_TRANSICION","El Servicio conserva un turno de la Compañía anterior hasta "+point.operationalTransitionUntil+". No puede asignarse personal nuevo antes de ese momento.");
        }else if(!Objects.equals(coordinationPost.companyId,plan.companyId)||!"ACTIVE".equals(coordinationPost.status)||("SUPERVISION".equals(coordinationPost.postType)&&!hasPublishedRoute(coordinationPost.id)))throw conflict("COORDINATION_POST_INVALID","El Puesto de Coordinación no está activo o no pertenece a la Compañía del plan.");
        EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),req.employeeId()).firstResult();
        if(employee==null) throw new NotFoundException("Colaborador no encontrado");

        OperationalAssignmentEntity occupant=OperationalAssignmentEntity.find("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId=?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,shift.id).firstResult();
        if(!incidentCoverage&&!publications.fillable(shift,occupant==null)) throw conflict("PUBLICACION_HOY",publications.closedMessage());
        if(!incidentCoverage&&strictDraftRevision(plan)&&"PUBLISHED".equals(plan.status)&&publications.openRevision(plan.id)==null) throw conflict("REVISION_REQUIRED","Abra una revisión en Borrador antes de cambiar la publicación vigente.");
        // Otra persona publicó o descartó el Borrador que esta pantalla todavía muestra: el cambio no debe llegar a lo publicado sin pulsar Publicar.
        if(!incidentCoverage&&Boolean.TRUE.equals(req.draft())&&proposesInRevision(occupant!=null,publications.editable(shift.startsAt))) requireOpenDraft(plan);
        if(!shiftInPlan(plan,shift,point)) throw conflict("TURNO_FUERA_DEL_PLAN","El turno no pertenece al plan de la semana.");
        overlapGuard.lock(List.of(employee.employeeId)); // otra asignación a la vez para este agente (incluso de otro plan) espera aquí
        // Cobertura desde Consola de un turno en curso: el cruce se mide desde la incorporación del reemplazo (ahora), igual
        // que en OperationResource.coverageOptions (CoverageRestRule). Un turno propio que terminó antes no la bloquea.
        Instant coverFrom=incidentCoverage&&shift.startsAt.isBefore(Instant.now())?Instant.now():shift.startsAt;
        List<ValidationProblem> blockers=blockers(plan,shift,employee,!incidentCoverage,null,coverFrom);
        if(!blockers.isEmpty()) return Response.status(Response.Status.CONFLICT).entity(Map.of("blocking",true,"problems",blockers)).build();
        EmployeeSkills evaluatedSkills=post==null?null:skillProfiles.employee(employee.employeeId);
        Requirements evaluatedRequirements=post==null?null:skillProfiles.requirement(post.id);
        List<String> warnings=post==null?coordinationWarnings(employee):warnings(post,employee,evaluatedRequirements);
        BigDecimal ic=post==null?null:compatibility(evaluatedSkills,evaluatedRequirements);
        if(ic!=null && ic.compareTo(BigDecimal.valueOf(100))<0) warnings.add("IC " + ic.stripTrailingZeros().toPlainString() + "%: compatibilidad inferior a 100% (alerta, no bloqueo).");

        OperationalAssignmentEntity existing=OperationalAssignmentEntity.find("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId=?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,shift.id).firstResult();
        UUID previousEmployee=existing==null?null:existing.effectiveEmployeeId();
        Instant now=Instant.now(); String actor=identity.getPrincipal().getName();
        // Con un Borrador de revisión abierto, todo cambio de un turno que todavía se puede editar se propone en él, también
        // cubrir un turno vacío: así nada cambia en lo publicado hasta "Publicar" y un agente que sale de un turno en el
        // Borrador puede entrar a otro a la misma hora sin cruzarse con lo publicado. Un turno vacío que ya empezó o está
        // dentro del margen se cubre directo (cobertura urgente). Sin Borrador, el cambio se aplica directo sobre lo
        // publicado (POST_PUBLICATION_ASSIGNMENT / REASSIGNMENT_CREATED) y el plan sigue publicado.
        if(!incidentCoverage&&"PUBLISHED".equals(plan.status)&&publications.openRevision(plan.id)!=null&&proposesInRevision(existing!=null,publications.editable(shift.startsAt))) {
            PublicationEntities.Entry change=publications.save(plan,shift,employee.employeeId,ic,employee.idScore,warnings,actor,req.reason());
            OperationalAssignmentEntity proposal=publications.proposal(plan,change);
            return Response.ok(toAssignmentDto(proposal,employee)).build();
        }
        String eventType;
        if("DRAFT".equals(plan.status)) {
            if(existing==null){
                existing=new OperationalAssignmentEntity(); existing.instanceCountryId=tenant.instanceCountryId(); existing.assignmentPlanId=plan.id; existing.shiftOccurrenceId=shift.id;
                existing.employeeId=employee.employeeId; existing.status="DRAFT"; existing.assignedByUsername=actor; existing.assignedAt=now; eventType=req.sourceAssignmentId()!=null?"ASSIGNMENT_COPIED":"ASSIGNMENT_CREATED";
                existing.persist();
            } else {
                UUID before=existing.employeeId;
                existing.employeeId=employee.employeeId; existing.actualEmployeeId=null; existing.status="DRAFT"; existing.assignedByUsername=actor; existing.assignedAt=now; existing.actualAssignedByUsername=null; existing.actualAssignedAt=null; existing.reassignmentReason=null;
                eventType=Objects.equals(before,employee.employeeId)?"ASSIGNMENT_CONFIRMED":"ASSIGNMENT_MOVED";
            }
        } else {
            // El snapshot publicado es inmutable. Los cambios posteriores son eventos explícitos.
            if(existing==null){
                existing=new OperationalAssignmentEntity(); existing.instanceCountryId=tenant.instanceCountryId(); existing.assignmentPlanId=plan.id; existing.shiftOccurrenceId=shift.id; existing.employeeId=null; existing.status="POST_PUBLISH_ASSIGNED";
                existing.actualEmployeeId=employee.employeeId; existing.actualAssignedByUsername=actor; existing.actualAssignedAt=now; existing.reassignmentReason=blankToDefault(req.reason(),"Asignación posterior a publicación"); existing.persist();
                eventType="POST_PUBLICATION_ASSIGNMENT";
            } else {
                UUID before=existing.effectiveEmployeeId();
                existing.actualEmployeeId=employee.employeeId; existing.status="REASSIGNED"; existing.actualAssignedByUsername=actor; existing.actualAssignedAt=now; existing.reassignmentReason=blankToDefault(req.reason(),"Reasignación posterior a publicación");
                eventType="REASSIGNMENT_CREATED";
                recordEvent(plan,existing,shift,eventType,before,employee.employeeId,actor,existing.reassignmentReason,assignmentPayload(warnings,ic,employee.idScore));
            }
        }
        existing.compatibilityEvidenceJson=shift.postId==null?null:evidence(evaluatedSkills,evaluatedRequirements);
        existing.compatibilityIndex=ic; existing.idScore=employee.idScore; existing.warningJson=json(warnings);
        if(!"REASSIGNMENT_CREATED".equals(eventType))
            recordEvent(plan,existing,shift,eventType,previousEmployee,employee.employeeId,actor,req.reason(),assignmentPayload(warnings,ic,employee.idScore));
        synchronizeShiftPoint(plan,shift,actor);
        if(incidentCoverage) publications.capture(plan,actor,"Cobertura operacional extraordinaria",null);
        else if("PUBLISHED".equals(plan.status)&&previousEmployee!=null) publications.capture(plan,actor,"Reasignación posterior a publicación",null);
        overlapGuard.requireNone(List.of(employee.employeeId),shift.startsAt,shift.endsAt);
        return Response.ok(toAssignmentDto(existing,employee)).build();
    }

    @DELETE
    @Path("/{assignmentId}")
    @Consumes(MediaType.WILDCARD)
    @Transactional
    public Response remove(@PathParam("assignmentId") UUID assignmentId) {
        PublicationEntities.Entry proposal=PublicationEntities.Entry.find("id=?1 and instanceCountryId=?2",assignmentId,tenant.instanceCountryId()).firstResult();
        if(proposal!=null){
            PublicationEntities.Revision revision=PublicationEntities.Revision.find("id=?1 and instanceCountryId=?2",proposal.revisionId,tenant.instanceCountryId()).firstResult();
            AssignmentPlanEntity plan=plan(revision.planId);scope.requireEditorForCompany(plan.companyId);lockPlan(plan);
            if(!"OPEN".equals(revision.status)||!"PUBLISHED".equals(plan.status))throw conflict("REVISION_CERRADA",DRAFT_CLOSED_MESSAGE);
            ShiftOccurrenceEntity shift=ShiftOccurrenceEntity.findById(proposal.shiftId);
            publications.save(plan,shift,null,null,null,List.of(),identity.getPrincipal().getName(),"Retirado del Borrador");return Response.noContent().build();
        }
        OperationalAssignmentEntity a=OperationalAssignmentEntity.find("id=?1 and instanceCountryId=?2",assignmentId,tenant.instanceCountryId()).firstResult();
        if(a==null) throw new NotFoundException();
        AssignmentPlanEntity plan=plan(a.assignmentPlanId);
        scope.requireEditorForCompany(plan.companyId);
        lockPlan(plan);
        closeIfExpired(plan);
        ShiftOccurrenceEntity shift=ShiftOccurrenceEntity.findById(a.shiftOccurrenceId);
        if(!publications.editable(shift.startsAt))throw conflict("PUBLICACION_HOY",publications.closedMessage());
        if("PUBLISHED".equals(plan.status)){
            requireOpenDraft(plan);
            publications.save(plan,shift,null,null,null,List.of(),identity.getPrincipal().getName(),"Retirado del Borrador");return Response.noContent().build();
        }
        if(!"DRAFT".equals(plan.status)) throw conflict("PLAN_PUBLICADO","Un plan publicado no se edita silenciosamente; utilice Reasignación.");
        a.status="REMOVED";
        recordEvent(plan,a,null,"ASSIGNMENT_REMOVED",a.employeeId,null,identity.getPrincipal().getName(),null,Map.of());
        return Response.noContent().build();
    }

    /** Verificación final de una publicación: nadie queda en dos turnos que se cruzan, ni con turnos de otros planes. */
    private void requireNoOverlaps(Collection<UUID> employeeIds,Collection<ShiftOccurrenceEntity> planShifts){
        if(planShifts.isEmpty())return;
        Instant from=planShifts.stream().map(x->x.startsAt).min(Comparator.naturalOrder()).orElseThrow();
        Instant to=planShifts.stream().map(x->x.endsAt).max(Comparator.naturalOrder()).orElseThrow();
        overlapGuard.requireNone(employeeIds.stream().filter(Objects::nonNull).distinct().toList(),from,to);
    }

    /** Detección: cruces ya guardados entre los turnos del plan (datos anteriores a la regla o escritos por otro camino). */
    @GET
    @Path("/plans/{planId}/overlaps")
    @Transactional
    public List<AssignmentOverlapGuard.Overlap> overlaps(@PathParam("planId") UUID planId){
        AssignmentPlanEntity plan=plan(planId);scope.requireCompany(plan.companyId);
        List<ShiftOccurrenceEntity> shifts=planShifts(plan);if(shifts.isEmpty())return List.of();
        Set<UUID> shiftIds=shifts.stream().map(s->s.id).collect(Collectors.toSet());
        List<UUID> employees=OperationalAssignmentEntity.<OperationalAssignmentEntity>list("instanceCountryId=?1 and status<>'REMOVED' and shiftOccurrenceId in ?2",tenant.instanceCountryId(),shiftIds)
            .stream().map(OperationalAssignmentEntity::effectiveEmployeeId).filter(Objects::nonNull).distinct().toList();
        Instant from=shifts.stream().map(x->x.startsAt).min(Comparator.naturalOrder()).orElseThrow();
        Instant to=shifts.stream().map(x->x.endsAt).max(Comparator.naturalOrder()).orElseThrow();
        return overlapGuard.find(employees,from,to);
    }

    @POST
    @Path("/plans/{planId}/publish")
    @Consumes(MediaType.WILDCARD)
    @Transactional
    // Publicar una semana grande puede pasar del minuto general; el proxy debe esperar más que esto (ver application.properties).
    @TransactionConfiguration(timeout=120)
    public PublishResponse publish(@PathParam("planId") UUID planId) {
        return publishPlan(planId);
    }

    // Quarkus rechaza @TransactionConfiguration al unirse a una transacción ya abierta (publish-horizon abre una por
    // semana), así que el timeout queda solo en el endpoint y este método es el que se llama dentro de otra transacción.
    @Transactional
    PublishResponse publishPlan(UUID planId) {
        AssignmentPlanEntity plan=plan(planId);
        scope.requireEditorForCompany(plan.companyId);
        lockPlan(plan);
        closeIfExpired(plan);
        if("CLOSED".equals(plan.status)) throw conflict("PLAN_CERRADO","El plan ya está cerrado.");
        if("PUBLISHED".equals(plan.status)) {
            PublicationEntities.Revision revision=publications.openRevision(plan.id);
            if(revision==null)return publishResponse(plan);
            int expired=publishRevision(plan,revision);return publishResponse(plan,expired);
        }
        List<ShiftOccurrenceEntity> shifts=planShifts(plan);
        List<OperationalAssignmentEntity> assignments=OperationalAssignmentEntity.list("instanceCountryId=?1 and assignmentPlanId=?2 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id);
        // Todo lo que la validación y el snapshot consultan por asignación se carga aquí por lote (ver PublishLookups).
        overlapGuard.lock(assignments.stream().map(OperationalAssignmentEntity::effectiveEmployeeId).toList());
        PublishLookups lookups=loadPublishLookups(assignments,shifts);
        pinSupervisionRoutes(shifts,lookups);
        int expired=0;Instant now=publications.now();Map<UUID,ShiftOccurrenceEntity> shiftById=shifts.stream().collect(Collectors.toMap(s->s.id,s->s));
        for(OperationalAssignmentEntity a:assignments){
            ShiftOccurrenceEntity s=shiftById.get(a.shiftOccurrenceId);
            // Un turno que ya no está en el plan no tiene celda: se retira. Uno que ya terminó se publica con quien tenía,
            // sin revalidar disponibilidad: el agente ya no puede registrar ese relevo y la celda queda congelada.
            if(s==null){
                a.status="REMOVED";lookups.release(a);expired++;recordEvent(plan,a,null,"ASSIGNMENT_REVISION_EXPIRED",a.effectiveEmployeeId(),null,identity.getPrincipal().getName(),"El turno ya no pertenece al plan al publicar",Map.of());
                continue;
            }
            if(!s.endsAt.isAfter(now))continue;
            EmployeeOperationalSnapshot employee=lookups.employees.get(a.effectiveEmployeeId());
            if(employee==null)throw conflict("PERSONA_NO_DISPONIBLE","Un colaborador ya no existe.");
            List<ValidationProblem> problems=blockers(plan,s,employee,false,lookups);
            if(!problems.isEmpty())throw new WebApplicationException(Response.status(409).entity(Map.of("message","La publicación no cumple la disponibilidad actual.","problems",problems)).build());
            a.compatibilityIndex=s.postId==null?null:compatibility(lookups.skills.get(employee.employeeId),lookups.requirements.get(s.postId));
            a.compatibilityEvidenceJson=s.postId==null?null:evidence(lookups.skills.get(employee.employeeId),lookups.requirements.get(s.postId));
        }
        assignments=assignments.stream().filter(a->!"REMOVED".equals(a.status)).toList();
        List<ShiftOccurrenceEntity> openShifts=shifts.stream().filter(s->s.endsAt.isAfter(now)).toList();
        Set<UUID> openShiftIds=openShifts.stream().map(s->s.id).collect(Collectors.toSet());
        requireNoOverlaps(assignments.stream().filter(a->openShiftIds.contains(a.shiftOccurrenceId)).map(OperationalAssignmentEntity::effectiveEmployeeId).toList(),openShifts);
        pointResponsibilities.synchronize(plan,shifts,identity.getPrincipal().getName());
        Map<String,Object> snapshot=new LinkedHashMap<>();
        snapshot.put("planId",plan.id); snapshot.put("companyId",plan.companyId); snapshot.put("weekStart",plan.weekStart);
        snapshot.put("publishedAt",Instant.now());
        snapshot.put("shifts",shifts.stream().map(shift->publicationShiftSnapshot(shift,lookups)).toList());
        snapshot.put("assignments",assignments.stream().map(a->publicationAssignmentSnapshot(a,lookups,shiftById)).toList());
        snapshot.put("pointResponsibilities",pointResponsibilities.list(plan.id));
        int requiredAtPublish=shifts.size();
        int assignedAtPublish=assignments.size();
        double coverageAtPublish=requiredAtPublish==0?100d:roundPct(100d*assignedAtPublish/requiredAtPublish);
        snapshot.put("publishedCoverage",Map.of("requiredShifts",requiredAtPublish,"assignedShifts",assignedAtPublish,"unassignedShifts",Math.max(requiredAtPublish-assignedAtPublish,0),"coveragePct",coverageAtPublish));
        plan.status="PUBLISHED"; plan.publishedAt=Instant.now(); plan.publishedByUsername=identity.getPrincipal().getName(); plan.publishedSnapshotJson=json(snapshot);
        plan.publishedRequiredShifts=requiredAtPublish; plan.publishedAssignedShifts=assignedAtPublish; plan.publishedCoveragePct=BigDecimal.valueOf(coverageAtPublish).setScale(2,RoundingMode.HALF_UP);
        assignments.forEach(a->{ if("DRAFT".equals(a.status)) a.status="PUBLISHED"; });
        publications.capture(plan,plan.publishedByUsername,"Publicación inicial",null);
        recordEvent(plan,null,null,"ASSIGNMENT_PLAN_PUBLISHED",null,null,plan.publishedByUsername,null,Map.of("requiredShifts",shifts.size(),"assignedShifts",assignments.size()));
        OutboxEvent.of(tenant.instanceCountryId(),"ASSIGNMENT_PLAN",plan.id,"ASSIGNMENT_PLAN_PUBLISHED",json(Map.of("planId",plan.id,"companyId",plan.companyId,"weekStart",plan.weekStart,"publishedAt",plan.publishedAt))).persist();
        return publishResponse(plan,expired);
    }

    private int publishRevision(AssignmentPlanEntity plan,PublicationEntities.Revision revision) {
        List<UUID> conflicted=publications.conflicts(plan,revision,null);
        if(!conflicted.isEmpty())throw conflict("REVISION_OBSOLETA",publications.staleMessage(conflicted));
        String publisher=identity.getPrincipal().getName();Instant now=publications.now();
        Duration margin=publications.margin(); // una sola lectura: dentro de los ciclos era una consulta por cambio
        Map<UUID,ShiftOccurrenceEntity> shifts=planShifts(plan).stream().collect(Collectors.toMap(s->s.id,s->s));
        List<PublicationEntities.Entry> changes=publications.entries(revision);
        overlapGuard.lock(changes.stream().map(e->e.employeeId).toList());
        Map<UUID,EmployeeOperationalSnapshot> employees=new HashMap<>();
        int expired=0;
        for(PublicationEntities.Entry e:changes){
            ShiftOccurrenceEntity s=ShiftOccurrenceEntity.findById(e.shiftId);
            if(s==null||!AssignmentPublicationService.editable(s.startsAt,now,margin))continue;
            if(!shifts.containsKey(e.shiftId))throw conflict("TURNO_RETIRADO","Un turno del Borrador ya no pertenece al plan vigente.");
            if(e.employeeId==null)continue;
            EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),e.employeeId).firstResult();
            if(employee==null)throw conflict("PERSONA_NO_DISPONIBLE","El colaborador del Borrador ya no existe.");
            List<ValidationProblem> problems=blockers(plan,s,employee,true);
            if(!problems.isEmpty())throw new WebApplicationException(Response.status(409).entity(Map.of("message","El Borrador no cumple la disponibilidad actual.","problems",problems,"shiftId",s.id)).build());
            if(s.postId!=null){
                PostEntity post=PostEntity.findById(s.postId);PointEntity point=post==null?null:PointEntity.findById(post.pointId);
                if(post==null||point==null||!plan.companyId.equals(point.companyId)||!"ACTIVE".equals(point.status)||!"ACTIVE".equals(post.commercialStatus)
                    ||point.operationalTransitionUntil!=null&&s.startsAt.isBefore(point.operationalTransitionUntil))throw conflict("PUESTO_NO_DISPONIBLE","El Punto/Puesto ya no admite esta asignación.");
            }
            employees.put(e.employeeId,employee);
        }
        for(PublicationEntities.Entry e:changes){
            ShiftOccurrenceEntity shift=ShiftOccurrenceEntity.findById(e.shiftId);
            if(shift==null||!AssignmentPublicationService.editable(shift.startsAt,now,margin)){
                expired++;publications.audit(plan,e.shiftId,"ASSIGNMENT_REVISION_EXPIRED",null,e.employeeId,publisher,"Cambio vencido: el turno ya empezó o está dentro del margen previo a su inicio",Map.of("revisionId",revision.id,"entryId",e.id));continue;
            }
            OperationalAssignmentEntity a=OperationalAssignmentEntity.find("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId=?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,e.shiftId).firstResult();
            UUID before=a==null?null:a.effectiveEmployeeId();
            if(e.employeeId==null){if(a!=null){a.status="REMOVED";a.reassignmentReason="Retirado en publicación V"+(plan.publicationVersion+1);}}
            else {
                if(a==null){a=new OperationalAssignmentEntity();a.instanceCountryId=plan.instanceCountryId;a.assignmentPlanId=plan.id;a.shiftOccurrenceId=e.shiftId;
                    a.status="POST_PUBLISH_ASSIGNED";a.persist();}else a.status="REASSIGNED";
                EmployeeOperationalSnapshot employee=employees.get(e.employeeId);
                a.actualEmployeeId=e.employeeId;a.actualAssignedByUsername=e.modifiedBy;a.actualAssignedAt=e.modifiedAt;
                a.reassignmentReason=e.reason;a.idScore=employee.idScore;
                List<String> warnings=shift.postId==null?coordinationWarnings(employee):warnings(PostEntity.findById(shift.postId),employee);
                EmployeeSkills evaluatedSkills=shift.postId==null?null:skillProfiles.employee(e.employeeId);
                Requirements evaluatedRequirements=shift.postId==null?null:skillProfiles.requirement(shift.postId);
                a.compatibilityIndex=shift.postId==null?null:compatibility(evaluatedSkills,evaluatedRequirements);
                a.compatibilityEvidenceJson=shift.postId==null?null:evidence(evaluatedSkills,evaluatedRequirements);
                if(a.compatibilityIndex!=null&&a.compatibilityIndex.compareTo(BigDecimal.valueOf(100))<0)warnings.add("IC "+a.compatibilityIndex+"%: compatibilidad inferior a 100% (alerta, no bloqueo).");
                a.warningJson=json(warnings);
            }
            publications.audit(plan,e.shiftId,"ASSIGNMENT_REVISION_APPLIED",before,e.employeeId,e.modifiedBy,e.reason,
                Map.of("revisionId",revision.id,"entryId",e.id,"publishedBy",publisher,"modifiedAt",e.modifiedAt));
        }
        revision.status="PUBLISHED";em.flush();
        requireNoOverlaps(changes.stream().map(e->e.employeeId).toList(),new ArrayList<>(shifts.values()));
        pointResponsibilities.synchronizeFrom(plan,new ArrayList<>(shifts.values()),publisher,publications.cutoff(now));
        Set<UUID> ids=shifts.keySet();int assigned=(int)publications.active(plan).stream().filter(a->ids.contains(a.shiftOccurrenceId)).count();
        plan.publishedRequiredShifts=shifts.size();plan.publishedAssignedShifts=assigned;
        plan.publishedCoveragePct=BigDecimal.valueOf(shifts.isEmpty()?100d:roundPct(100d*assigned/shifts.size())).setScale(2,RoundingMode.HALF_UP);
        publications.capture(plan,publisher,"Publicación de revisión",revision);
        return expired;
    }

    // ---------- Proyección a 56 días (CycleProjection) ----------

    public record ProjectionProblemDto(LocalDate date,String row,String employeeName,String message) {}
    public record ProjectionSkippedDto(String row,String reason) {}
    public record ProjectionResponse(LocalDate from,LocalDate to,int rows,int assigned,int removed,int failed,
                                     List<ProjectionSkippedDto> skipped,List<ProjectionProblemDto> problems) {}
    /** Días hacia atrás en los que se buscan las ediciones del coordinador (dos horizontes). */
    static final int PROJECTION_LOOKBACK_DAYS=112;
    static final int PROJECTION_PROBLEMS_MAX=200;
    static final String PROJECTION_RUN_EVENT="ASSIGNMENT_PROJECTION_RUN";
    /** Eventos que son ediciones de una celda. Los de Consola (motivo «Consola…» o «ADELANTO…») y los de la propia proyección se excluyen. */
    static final List<String> PROJECTION_EDIT_TYPES=List.of("ASSIGNMENT_CREATED","ASSIGNMENT_MOVED","ASSIGNMENT_CONFIRMED","ASSIGNMENT_COPIED",
        "ASSIGNMENT_REMOVED","ASSIGNMENT_REVISION_CHANGED","POST_PUBLICATION_ASSIGNMENT","REASSIGNMENT_CREATED");
    private record ProjectionInput(UUID triggerPlanId,CycleProjection.Result result,Map<UUID,UUID> planByShift,Map<String,String> labels,Map<UUID,String> names) {}

    /**
     * Proyecta las asignaciones a 56 días desde hoy («Guardar Borrador»). Solo las filas editadas desde la última
     * proyección; cada celda se aplica en su propia transacción con las validaciones de siempre, y la que no se puede
     * llenar queda vacía con su motivo. En una semana publicada el cambio va a su Borrador de revisión.
     */
    @POST
    @Path("/plans/{planId}/project")
    @Consumes(MediaType.WILDCARD)
    public ProjectionResponse project(@PathParam("planId") UUID planId) {
        return runProjection(planId,identity.getPrincipal().getName());
    }

    private ProjectionResponse runProjection(UUID planId,String actor) {
        Instant startedAt=Instant.now();
        ProjectionInput input=QuarkusTransaction.requiringNew().timeout(120).call(()->loadProjection(planId));
        CycleProjection.Result result=input.result();
        List<ProjectionProblemDto> problems=new ArrayList<>();
        Set<UUID> failedShifts=new HashSet<>();
        int assigned=0,removed=0,failed=0;
        // Primero se vacían las celdas que cambian: así un agente que se mueve de turno no choca consigo mismo.
        for(CycleProjection.Op op:result.ops()){
            if(op.before()==null)continue;
            UUID plan=input.planByShift().get(op.shiftId());
            String error=projectionStep(()->{QuarkusTransaction.requiringNew().run(()->projectionRemove(plan,op.shiftId(),actor));return null;});
            if(error!=null){failed++;failedShifts.add(op.shiftId());addProblem(problems,input,op,error);}
            else if(op.action()==CycleProjection.Action.REMOVE)removed++;
        }
        for(CycleProjection.Op op:result.ops()){
            if(op.action()!=CycleProjection.Action.ASSIGN||failedShifts.contains(op.shiftId()))continue;
            UUID plan=input.planByShift().get(op.shiftId());
            String error=projectionStep(()->{
                Response r=QuarkusTransaction.requiringNew().call(()->projectionAssign(plan,op,actor));
                return r.getStatus()<300?null:problemMessage(r.getEntity());
            });
            if(error!=null){failed++;addProblem(problems,input,op,error);}
            else assigned++;
        }
        int a=assigned,r=removed,f=failed;
        QuarkusTransaction.requiringNew().run(()->{
            AssignmentPlanEntity plan=plan(input.triggerPlanId());
            AssignmentEventEntity e=new AssignmentEventEntity();e.instanceCountryId=tenant.instanceCountryId();e.assignmentPlanId=plan.id;
            // Marca de inicio: lo editado mientras corría la proyección se proyecta en la siguiente.
            e.eventType=PROJECTION_RUN_EVENT;e.actorUsername=actor;e.occurredAt=startedAt;e.reason=CycleProjection.REASON;
            e.payloadJson=json(Map.of("from",result.from(),"to",result.to(),"rows",result.rows(),"assigned",a,"removed",r,"failed",f,"skipped",result.skipped().size()));
            e.persist();
        });
        List<ProjectionSkippedDto> skipped=result.skipped().stream().map(s->new ProjectionSkippedDto(s.label(),s.reason())).toList();
        return new ProjectionResponse(result.from(),result.to(),result.rows(),assigned,removed,failed,skipped,problems);
    }

    /** Ejecuta un paso de la proyección; devuelve el motivo si no se pudo aplicar. */
    private String projectionStep(java.util.function.Supplier<String> step){
        try{return step.get();}
        catch(WebApplicationException e){return problemMessage(e.getResponse().getEntity());}
        catch(RuntimeException e){
            for(Throwable t=e;t!=null;t=t.getCause())
                if(t instanceof jakarta.persistence.PessimisticLockException||t instanceof jakarta.persistence.LockTimeoutException
                    ||t instanceof org.hibernate.PessimisticLockException||t instanceof org.hibernate.exception.LockAcquisitionException)return LOCK_BUSY_MESSAGE;
            org.jboss.logging.Logger.getLogger(AssignmentResource.class).error("Celda no aplicada en la proyección de Asignaciones",e);
            return "No se pudo aplicar el cambio en esta celda.";
        }
    }
    private static String problemMessage(Object entity){
        if(entity instanceof Map<?,?> m){
            if(m.get("problems") instanceof List<?> list&&!list.isEmpty())
                return list.stream().map(p->p instanceof ValidationProblem v?v.message():String.valueOf(p)).collect(Collectors.joining(" "));
            if(m.get("message")!=null)return String.valueOf(m.get("message"));
        }
        return entity==null?"No se pudo aplicar el cambio en esta celda.":String.valueOf(entity);
    }
    private static void addProblem(List<ProjectionProblemDto> problems,ProjectionInput input,CycleProjection.Op op,String message){
        if(problems.size()>=PROJECTION_PROBLEMS_MAX)return;
        problems.add(new ProjectionProblemDto(op.date(),input.labels().getOrDefault(op.rowKey(),op.rowKey()),
            op.employee()==null?null:input.names().get(op.employee()),message));
    }

    /** Lee filas, celdas del horizonte y ediciones del coordinador, y calcula los cambios (sin aplicarlos). */
    private ProjectionInput loadProjection(UUID planId){
        AssignmentPlanEntity trigger=plan(planId);
        scope.requireEditorForCompany(trigger.companyId);
        UUID companyId=trigger.companyId,ic=tenant.instanceCountryId();
        Instant now=publications.now();
        // El margen se lee una vez: dentro del ciclo era una consulta por turno (~20.000 en 9 semanas) con los planes bloqueados.
        Duration margin=publications.margin();
        LocalDate from=now.atZone(OPERATING_ZONE).toLocalDate(),to=CycleProjection.lastDay(from);

        // Celdas: los turnos de cada semana del horizonte (se crea el plan y sus turnos si la semana aún no existe).
        record RawCell(String row,LocalDate date,UUID shift,UUID occupant,boolean locked){}
        List<RawCell> raw=new ArrayList<>();
        Map<UUID,UUID> planByShift=new HashMap<>();
        Set<UUID> postIds=new HashSet<>(),coordinationIds=new HashSet<>();
        Map<String,ShiftOccurrenceEntity> rowSample=new LinkedHashMap<>();
        for(LocalDate week=normalizeWeek(from);!week.isAfter(to);week=week.plusDays(7)){
            AssignmentPlanEntity plan=ensurePlan(companyId,week);
            boolean closed="CLOSED".equals(plan.status);
            List<OperationalAssignmentEntity> current=publications.active(plan);
            if("PUBLISHED".equals(plan.status))current=publications.overlay(plan,current);
            Map<UUID,UUID> occupant=new HashMap<>();
            for(OperationalAssignmentEntity a:current)occupant.putIfAbsent(a.shiftOccurrenceId,a.effectiveEmployeeId());
            for(ShiftOccurrenceEntity s:planShifts(plan)){
                LocalDate d=s.localDate!=null?s.localDate:s.startsAt.atZone(OPERATING_ZONE).toLocalDate();
                if(d.isBefore(from)||d.isAfter(to))continue;
                String key=projectionRowKey(s);
                rowSample.putIfAbsent(key,s);
                if(s.postId!=null)postIds.add(s.postId);else coordinationIds.add(s.coordinationPostId);
                raw.add(new RawCell(key,d,s.id,occupant.get(s.id),closed||!AssignmentPublicationService.editable(s.startsAt,now,margin)));
                planByShift.put(s.id,plan.id);
            }
        }
        // Consola solo afecta su turno (y el siguiente que libera un Adelanto): esas celdas no se proyectan.
        // Tampoco un turno que el sorteo de puestos ya resolvió: devolverlo al agente planificado cruzaría turnos y lo dejaría vacío.
        Set<UUID> consola=planByShift.isEmpty()?Set.of():new HashSet<>(em.createQuery("select a.shiftOccurrenceId from OperationalAssignmentEntity a "
                +"where a.instanceCountryId=:ic and a.shiftOccurrenceId in :shifts and (a.reassignmentReason like 'Consola%' or a.reassignmentReason like 'ADELANTO%' or a.reassignmentReason like 'Sorteo automático%')",UUID.class)
            .setParameter("ic",ic).setParameter("shifts",planByShift.keySet()).getResultList());
        List<CycleProjection.Cell> cells=raw.stream().map(c->new CycleProjection.Cell(c.row(),c.date(),c.shift(),c.occupant(),c.locked()||consola.contains(c.shift()))).toList();

        // Filas: ciclo de la rotación del Puesto (ciclo de planificación o, si no lo trae, el formato).
        Map<UUID,PostEntity> posts=postIds.isEmpty()?Map.of():PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2",ic,postIds).stream().collect(Collectors.toMap(p->p.id,p->p));
        Map<UUID,Integer> cycles=postIds.isEmpty()?Map.of():PostPlanningCycleSnapshot.<PostPlanningCycleSnapshot>list("instanceCountryId=?1 and postId in ?2",ic,postIds).stream()
            .filter(c->c.effectiveCycleDays()!=null&&c.effectiveCycleDays()>0).collect(Collectors.toMap(c->c.postId,PostPlanningCycleSnapshot::effectiveCycleDays,(x,y)->x));
        Map<UUID,CoordinationPost> coordination=coordinationIds.isEmpty()?Map.of():CoordinationPost.<CoordinationPost>list("instanceCountryId=?1 and id in ?2",ic,coordinationIds).stream().collect(Collectors.toMap(p->p.id,p->p));
        List<CycleProjection.Row> rows=new ArrayList<>();
        Map<String,String> labels=new HashMap<>();
        rowSample.forEach((key,s)->{
            String label;Integer length;
            if(s.postId!=null){
                PostEntity p=posts.get(s.postId);
                label=(p==null?"Puesto":p.code+" · "+p.name)+" · "+s.shiftName;
                length=cycles.get(s.postId);
                if(length==null&&p!=null)length=cycleLength(com.cajamarca.sgi.comando.rrhh.UtilizationEngine.rotationFromFormat(p.format));
            }else{
                CoordinationPost p=coordination.get(s.coordinationPostId);
                label=(p==null?"Puesto de Coordinación":p.code+" · "+p.name)+" · "+s.shiftName;
                length=p==null?null:cycleLength(p.rotation);
            }
            labels.put(key,label);rows.add(new CycleProjection.Row(key,label,length));
        });

        // Ediciones del coordinador en las filas, y filas editadas desde la última proyección de la Compañía.
        List<Object[]> events=em.createQuery("select e,s from AssignmentEventEntity e, ShiftOccurrenceEntity s, AssignmentPlanEntity p "
                +"where e.instanceCountryId=:ic and s.instanceCountryId=:ic and p.instanceCountryId=:ic and s.id=e.shiftOccurrenceId and p.id=e.assignmentPlanId "
                +"and p.companyId=:company and e.eventType in :types and s.startsAt>=:lookFrom and s.startsAt<:lookTo",Object[].class)
            .setParameter("ic",ic).setParameter("company",companyId).setParameter("types",PROJECTION_EDIT_TYPES)
            .setParameter("lookFrom",from.minusDays(PROJECTION_LOOKBACK_DAYS).atStartOfDay(OPERATING_ZONE).toInstant())
            .setParameter("lookTo",to.plusDays(2).atStartOfDay(OPERATING_ZONE).toInstant()).getResultList();
        Instant lastRun=em.createQuery("select max(e.occurredAt) from AssignmentEventEntity e, AssignmentPlanEntity p where e.instanceCountryId=:ic "
                +"and p.instanceCountryId=:ic and p.id=e.assignmentPlanId and p.companyId=:company and e.eventType=:type",Instant.class)
            .setParameter("ic",ic).setParameter("company",companyId).setParameter("type",PROJECTION_RUN_EVENT).getSingleResult();
        // Un Borrador de revisión descartado no cuenta: sus cambios nunca se publicaron.
        Map<AssignmentEventEntity,UUID> revisionOf=new HashMap<>();
        for(Object[] row:events){
            AssignmentEventEntity e=(AssignmentEventEntity)row[0];
            if(!"ASSIGNMENT_REVISION_CHANGED".equals(e.eventType))continue;
            try{String id=mapper.readTree(e.payloadJson).path("revisionId").asText("");if(!id.isBlank())revisionOf.put(e,UUID.fromString(id));}
            catch(JsonProcessingException|IllegalArgumentException ignored){/* sin revisión legible: cuenta como edición */}
        }
        Set<UUID> discarded=revisionOf.isEmpty()?Set.of():PublicationEntities.Revision.<PublicationEntities.Revision>list("instanceCountryId=?1 and id in ?2 and status='DISCARDED'",ic,new HashSet<>(revisionOf.values()))
            .stream().map(x->x.id).collect(Collectors.toSet());
        List<CycleProjection.Edit> edits=new ArrayList<>();
        Set<String> project=new HashSet<>();
        for(Object[] row:events){
            AssignmentEventEntity e=(AssignmentEventEntity)row[0];ShiftOccurrenceEntity s=(ShiftOccurrenceEntity)row[1];
            UUID revision=revisionOf.get(e);
            if(!isCoordinatorEdit(e)||revision!=null&&discarded.contains(revision))continue;
            String key=projectionRowKey(s);
            if(!labels.containsKey(key))continue;
            edits.add(new CycleProjection.Edit(key,s.localDate!=null?s.localDate:s.startsAt.atZone(OPERATING_ZONE).toLocalDate(),e.newEmployeeId,e.occurredAt));
            if(lastRun==null||e.occurredAt.isAfter(lastRun))project.add(key);
        }
        CycleProjection.Result result=CycleProjection.plan(from,rows,cells,edits,project);
        Set<UUID> people=result.ops().stream().map(CycleProjection.Op::employee).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,String> names=people.isEmpty()?Map.of():EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list("instanceCountryId=?1 and employeeId in ?2",ic,people).stream()
            .collect(Collectors.toMap(x->x.employeeId,x->x.fullName,(x,y)->x));
        return new ProjectionInput(trigger.id,result,planByShift,labels,names);
    }

    /** Ediciones del coordinador: excluye Consola (cobertura y Adelanto) y lo que escribió la propia proyección. */
    static boolean isCoordinatorEdit(AssignmentEventEntity e){
        String reason=e.reason==null?"":e.reason;
        if(reason.equals(CycleProjection.REASON)||reason.startsWith(PUBLISH_REMOVAL_REASON)||reason.startsWith("Consola")||reason.startsWith("ADELANTO"))return false;
        if("ASSIGNMENT_REVISION_CHANGED".equals(e.eventType)||"ASSIGNMENT_REMOVED".equals(e.eventType))return true;
        return e.newEmployeeId!=null;
    }
    /** Fila de la matriz: Puesto + plantilla de turno (Coordinación: Puesto + código de turno). */
    static String projectionRowKey(ShiftOccurrenceEntity s){
        if(s.postId!=null)return "P:"+s.postId+":"+(s.templateId!=null?s.templateId:s.shiftCode);
        return "C:"+s.coordinationPostId+":"+s.shiftCode;
    }

    /** Se llama dentro de una transacción propia por celda (QuarkusTransaction.requiringNew). */
    void projectionRemove(UUID planId,UUID shiftId,String actor){
        AssignmentPlanEntity plan=plan(planId);lockPlan(plan);
        if("CLOSED".equals(plan.status))throw conflict("PLAN_CERRADO","El plan está cerrado y no admite cambios.");
        ShiftOccurrenceEntity shift=ShiftOccurrenceEntity.find("id=?1 and instanceCountryId=?2",shiftId,tenant.instanceCountryId()).firstResult();
        if(shift==null||!publications.editable(shift.startsAt))throw conflict("PUBLICACION_HOY",publications.closedMessage());
        if("PUBLISHED".equals(plan.status)){
            publications.begin(plan,actor);
            publications.save(plan,shift,null,null,null,List.of(),actor,CycleProjection.REASON);
            return;
        }
        OperationalAssignmentEntity a=OperationalAssignmentEntity.find("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId=?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,shiftId).firstResult();
        if(a==null)return;
        a.status="REMOVED";
        recordEvent(plan,a,shift,"ASSIGNMENT_REMOVED",a.employeeId,null,actor,CycleProjection.REASON,Map.of());
    }

    /** Se llama dentro de una transacción propia por celda (QuarkusTransaction.requiringNew). */
    Response projectionAssign(UUID planId,CycleProjection.Op op,String actor){
        // El estado se lee con el plan bloqueado: si otra persona lo publica en ese momento, la celda va a un Borrador y no a lo publicado.
        AssignmentPlanEntity plan=plan(planId);lockPlan(plan);
        if("PUBLISHED".equals(plan.status))publications.begin(plan,actor);
        return assignInternal(new AssignRequest(planId,op.shiftId(),op.employee(),null,CycleProjection.REASON,true),false);
    }

    // ---------- Publicar hasta el día 56 ----------

    /** Motivo de una celda vaciada al publicar porque ya no cumple: no cuenta como edición del coordinador. */
    static final String PUBLISH_REMOVAL_REASON="Retirado al publicar";
    /** Semana del horizonte: PUBLISHED (se publicó), UNCHANGED (ya estaba publicada sin cambios) o ERROR (no se publicó). */
    public record HorizonWeekDto(LocalDate weekStart,String result,Integer publicationVersion,int requiredShifts,int assignedShifts,String error) {}
    public record HorizonPublishResponse(LocalDate from,LocalDate to,ProjectionResponse projection,List<HorizonWeekDto> weeks,List<ProjectionProblemDto> problems) {}
    private record HorizonWeekResult(HorizonWeekDto week,List<ProjectionProblemDto> problems) {}

    /**
     * «Publicar»: toma la última actualización, proyecta y publica cada semana desde hoy hasta el día 56 (la semana del
     * día 56 se publica completa: un plan es semanal). Una celda que ya no cumple las validaciones queda vacía con su
     * motivo en lugar de rechazar la semana. Cada semana se publica en su propia transacción: si una falla, las demás
     * se publican igual y la que falló se informa.
     */
    @POST
    @Path("/plans/{planId}/publish-horizon")
    @Consumes(MediaType.WILDCARD)
    public HorizonPublishResponse publishHorizon(@PathParam("planId") UUID planId) {
        String actor=identity.getPrincipal().getName();
        ProjectionResponse projection=runProjection(planId,actor);
        UUID companyId=QuarkusTransaction.requiringNew().call(()->{AssignmentPlanEntity p=plan(planId);scope.requireEditorForCompany(p.companyId);return p.companyId;});
        List<HorizonWeekDto> weeks=new ArrayList<>();
        List<ProjectionProblemDto> problems=new ArrayList<>(projection.problems());
        for(LocalDate week=normalizeWeek(projection.from());!week.isAfter(projection.to());week=week.plusDays(7)){
            LocalDate w=week;
            try{
                HorizonWeekResult r=QuarkusTransaction.requiringNew().timeout(120).call(()->publishHorizonWeek(companyId,w,actor));
                if(r==null)continue;
                weeks.add(r.week());
                for(ProjectionProblemDto x:r.problems())if(problems.size()<PROJECTION_PROBLEMS_MAX)problems.add(x);
            }catch(RuntimeException e){
                String message=projectionStep(()->{throw e;});
                weeks.add(new HorizonWeekDto(w,"ERROR",null,0,0,message));
            }
        }
        return new HorizonPublishResponse(projection.from(),projection.to(),projection,weeks,problems);
    }

    /** Vacía las celdas de la semana que ya no cumplen y la publica (o publica su Borrador de revisión). null: no hay plan que publicar. */
    private HorizonWeekResult publishHorizonWeek(UUID companyId,LocalDate week,String actor){
        AssignmentPlanEntity plan=AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3",tenant.instanceCountryId(),companyId,week).firstResult();
        if(plan==null)return null;
        lockPlan(plan);closeIfExpired(plan);
        if("CLOSED".equals(plan.status))return null;
        PublicationEntities.Revision revision="PUBLISHED".equals(plan.status)?publications.openRevision(plan.id):null;
        // «Preparar Borrador» abre todas las semanas del horizonte: la que nadie cambió se cierra sin generar otra versión.
        if(revision!=null&&publications.untouched(revision)){publications.discard(plan,actor);revision=null;}
        if("PUBLISHED".equals(plan.status)&&revision==null)
            return new HorizonWeekResult(new HorizonWeekDto(week,"UNCHANGED",plan.publicationVersion,nz(plan.publishedRequiredShifts),nz(plan.publishedAssignedShifts),null),List.of());
        Instant now=publications.now();
        List<ProjectionProblemDto> removed=new ArrayList<>();
        Map<UUID,ShiftOccurrenceEntity> shifts=planShifts(plan).stream().collect(Collectors.toMap(s->s.id,s->s));
        if(revision==null){
            // Borrador inicial: se revisa cada asignación de un turno que no terminó, una a la vez (al vaciar una, la siguiente ya no choca con ella).
            for(OperationalAssignmentEntity a:publications.active(plan)){
                ShiftOccurrenceEntity s=shifts.get(a.shiftOccurrenceId);
                if(s==null||!s.endsAt.isAfter(now))continue;
                EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),a.effectiveEmployeeId()).firstResult();
                List<ValidationProblem> problems=employee==null?List.of(new ValidationProblem("PERSONA_NO_DISPONIBLE","El colaborador ya no existe.")):blockers(plan,s,employee,false);
                if(problems.isEmpty())continue;
                String message=problems.stream().map(ValidationProblem::message).collect(Collectors.joining(" "));
                a.status="REMOVED";a.reassignmentReason=PUBLISH_REMOVAL_REASON+": "+message;
                recordEvent(plan,a,s,"ASSIGNMENT_REMOVED",a.employeeId,null,actor,a.reassignmentReason,Map.of("problems",problems));
                em.flush();
                removed.add(new ProjectionProblemDto(s.localDate,shiftLabel(s),employee==null?null:employee.fullName,message));
            }
        }else{
            // Borrador de revisión: el cambio que ya no cumple se deja vacío (no vuelve a lo publicado antes).
            Duration margin=publications.margin();
            for(PublicationEntities.Entry e:publications.entries(revision)){
                if(e.employeeId==null)continue;
                ShiftOccurrenceEntity s=shifts.get(e.shiftId);
                if(s==null||!AssignmentPublicationService.editable(s.startsAt,now,margin))continue;
                EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),e.employeeId).firstResult();
                List<ValidationProblem> problems=employee==null?List.of(new ValidationProblem("PERSONA_NO_DISPONIBLE","El colaborador ya no existe.")):blockers(plan,s,employee,true);
                if(problems.isEmpty())continue;
                String message=problems.stream().map(ValidationProblem::message).collect(Collectors.joining(" "));
                publications.save(plan,s,null,null,null,List.of(),actor,PUBLISH_REMOVAL_REASON+": "+message);
                em.flush();
                removed.add(new ProjectionProblemDto(s.localDate,shiftLabel(s),employee==null?null:employee.fullName,message));
            }
        }
        PublishResponse r=publishPlan(plan.id);
        return new HorizonWeekResult(new HorizonWeekDto(week,"PUBLISHED",r.publicationVersion(),r.requiredShifts(),r.assignedShifts(),null),removed);
    }
    private static int nz(Integer v){return v==null?0:v;}
    private String shiftLabel(ShiftOccurrenceEntity s){
        if(s.postId!=null){PostEntity p=PostEntity.find("id=?1 and instanceCountryId=?2",s.postId,tenant.instanceCountryId()).firstResult();return (p==null?"Puesto":p.code+" · "+p.name)+" · "+s.shiftName;}
        CoordinationPost p=CoordinationPost.find("id=?1 and instanceCountryId=?2",s.coordinationPostId,tenant.instanceCountryId()).firstResult();
        return (p==null?"Puesto de Coordinación":p.code+" · "+p.name)+" · "+s.shiftName;
    }

    @GET
    @Path("/coverage")
    @Transactional
    public CoverageResponse coverage(@QueryParam("weekStart") String weekStart,
                                     @QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId) {
        LocalDate week=normalizeWeek(parseDate(weekStart));
        Set<UUID> allowedCompanies=scope.allowedCompanyIds();
        if(companyId!=null){scope.requireCompany(companyId);allowedCompanies=Set.of(companyId);}
        List<Company> companies=allowedCompanies.isEmpty()?List.of():Company.list("instanceCountryId=?1 and status='ACTIVE' and id in ?2 order by name",tenant.instanceCountryId(),allowedCompanies);
        Set<UUID> clientServiceIds=clientId==null?Set.of():ServiceEntity.<ServiceEntity>list("instanceCountryId=?1 and clientId=?2",tenant.instanceCountryId(),clientId).stream().map(service->service.id).collect(Collectors.toSet());
        List<CoverageCompanyDto> result=new ArrayList<>();
        int totalReq=0,totalAssigned=0;
        Set<UUID> uncoveredPointIds=new HashSet<>();
        for(Company c:companies){
            AssignmentPlanEntity plan=ensurePlan(c.id,week);
            List<PointEntity> points=PointEntity.list("instanceCountryId=?1 and companyId=?2 and status='ACTIVE'",tenant.instanceCountryId(),c.id);
            if(clientId!=null)points=points.stream().filter(point->clientServiceIds.contains(point.serviceId)).toList();
            Set<UUID> pids=points.stream().map(p->p.id).collect(Collectors.toSet());
            List<PostEntity> posts=activeOperationalPosts(pids);
            List<CoordinationPost> coordinationPosts=clientId==null?assignableCoordinationPosts(c.id):List.of();
            List<ShiftOccurrenceEntity> shifts=planShifts(plan);
            if(clientId!=null){Set<UUID> postIds=posts.stream().map(post->post.id).collect(Collectors.toSet());shifts=shifts.stream().filter(shift->postIds.contains(shift.postId)).toList();}
            Set<UUID> shiftIds=shifts.stream().map(s->s.id).collect(Collectors.toSet());
            Set<UUID> assignedShiftIds=shiftIds.isEmpty()?Set.of():OperationalAssignmentEntity.<OperationalAssignmentEntity>list("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId in ?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,shiftIds).stream().map(assignment->assignment.shiftOccurrenceId).collect(Collectors.toSet());
            Map<UUID,UUID> pointByPost=posts.stream().collect(Collectors.toMap(post->post.id,post->post.pointId));
            Set<UUID> companyUncoveredPoints=uncoveredPointIds(shifts,assignedShiftIds,pointByPost);
            uncoveredPointIds.addAll(companyUncoveredPoints);
            int req=shifts.size(), asg=assignedShiftIds.size(), un=Math.max(req-asg,0); double pct=req==0?100d:roundPct(100d*asg/req);
            result.add(new CoverageCompanyDto(c.id,c.name,posts.size()+coordinationPosts.size(),companyUncoveredPoints.size(),req,asg,un,pct,plan.publishedRequiredShifts,plan.publishedAssignedShifts,plan.publishedCoveragePct==null?null:plan.publishedCoveragePct.doubleValue(),plan.status)); totalReq+=req;totalAssigned+=asg;
        }
        int un=Math.max(totalReq-totalAssigned,0); double pct=totalReq==0?100d:roundPct(100d*totalAssigned/totalReq);
        return new CoverageResponse(week,result,totalReq,totalAssigned,un,uncoveredPointIds.size(),pct);
    }

    static Set<UUID> uncoveredPointIds(List<ShiftOccurrenceEntity> shifts, Set<UUID> assignedShiftIds, Map<UUID,UUID> pointByPost) {
        return shifts.stream().filter(shift->shift.postId!=null && !assignedShiftIds.contains(shift.id))
            .map(shift->pointByPost.get(shift.postId)).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    // Display-only rows: never participate in coverage, assignment, or personnel hours.
    /**
     * Turnos que ocupa el colaborador y que tocan [from,to] (inclusive: también los consecutivos). Con Borrador abierto,
     * los de este plan salen de lo vigente con el Borrador encima (overlaid); los de las demás semanas de la Compañía,
     * de sus asignaciones activas con sus propios Borradores abiertos encima.
     */
    private List<ShiftOccurrenceEntity> employeeShiftsInWindow(AssignmentPlanEntity plan,UUID employeeId,Instant from,Instant to,boolean draft,List<OperationalAssignmentEntity> overlaid){
        UUID ic=tenant.instanceCountryId();
        List<Object[]> rows=em.createQuery("select a.assignmentPlanId,s from OperationalAssignmentEntity a, ShiftOccurrenceEntity s "
                +"where a.instanceCountryId=:ic and s.instanceCountryId=:ic and s.id=a.shiftOccurrenceId and a.status<>'REMOVED' "
                +"and (a.actualEmployeeId=:emp or (a.actualEmployeeId is null and a.employeeId=:emp)) and s.startsAt<=:to and s.endsAt>=:from",Object[].class)
            .setParameter("ic",ic).setParameter("emp",employeeId).setParameter("to",to).setParameter("from",from).getResultList();
        Map<UUID,ShiftOccurrenceEntity> result=new LinkedHashMap<>();
        List<Proposal> proposals=draft?openProposals(plan.companyId,from,to).stream().filter(p->!plan.id.equals(p.planId())).toList():List.of();
        Map<UUID,UUID> replaced=proposals.stream().collect(Collectors.toMap(p->p.shift().id,Proposal::planId,(x,y)->x));
        for(Object[] r:rows){
            ShiftOccurrenceEntity s=(ShiftOccurrenceEntity)r[1];
            if(draft&&(plan.id.equals(r[0])||r[0].equals(replaced.get(s.id))))continue;
            result.put(s.id,s);
        }
        if(draft){
            for(Proposal p:proposals)if(employeeId.equals(p.employeeId()))result.put(p.shift().id,p.shift());
            Set<UUID> mine=overlaid.stream().filter(a->employeeId.equals(a.effectiveEmployeeId())).map(a->a.shiftOccurrenceId).collect(Collectors.toSet());
            if(!mine.isEmpty())for(ShiftOccurrenceEntity s:ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list("instanceCountryId=?1 and id in ?2",ic,mine))
                if(!s.startsAt.isAfter(to)&&!s.endsAt.isBefore(from))result.put(s.id,s);
        }
        return new ArrayList<>(result.values());
    }
    /**
     * Turnos reemplazados por un cambio comercial: solo sirven para que la pantalla conserve la fila del horario anterior.
     * Cada cambio comercial deja una copia más del mismo turno, así que se devuelven como máximo dos por turno idéntico
     * (misma fecha, horario, código y versión): dos y no uno porque la pantalla usa la repetición en una misma fecha
     * para decidir cómo agrupa las filas.
     */
    private List<ShiftDto> historicalShifts(Set<UUID> postIds,Instant from,Instant to) {
        if(postIds.isEmpty())return List.of();
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery(
            "select id,post_id,template_id,local_date,shift_code,shift_name,starts_at,ends_at,commercial_version from ("
            +"select s.*,row_number() over (partition by s.post_id,s.template_id,s.local_date,s.shift_code,s.shift_name,s.starts_at,s.ends_at,s.commercial_version "
            +"order by s.created_at,s.id) copy_no from shift_occurrence s "
            +"where s.instance_country_id=:ic and s.post_id in (:posts) and s.required=false and s.starts_at>=:from and s.starts_at<:to"
            +") h where copy_no<=2 order by created_at,starts_at,id")
            .setParameter("ic",tenant.instanceCountryId()).setParameter("posts",postIds).setParameter("from",from).setParameter("to",to).getResultList();
        return rows.stream().map(r->new ShiftDto((UUID)r[0],(UUID)r[1],(UUID)r[2],localDate(r[3]),(String)r[4],(String)r[5],instant(r[6]),instant(r[7]),(String)r[8])).toList();
    }
    private static LocalDate localDate(Object v){return v==null?null:v instanceof LocalDate d?d:((java.sql.Date)v).toLocalDate();}
    private static Instant instant(Object v){return v instanceof Instant i?i:v instanceof java.time.OffsetDateTime o?o.toInstant():((java.sql.Timestamp)v).toInstant();}

    private AssignmentPlanEntity ensurePlan(UUID companyId, LocalDate week) {
        scope.requireCompany(companyId);
        Company c=Company.find("id=?1 and instanceCountryId=?2",companyId,tenant.instanceCountryId()).firstResult();
        if(c==null) throw new NotFoundException("Compañía no encontrada");
        AssignmentPlanEntity plan=AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3",tenant.instanceCountryId(),companyId,week).firstResult();
        if(plan==null){plan=new AssignmentPlanEntity();plan.instanceCountryId=tenant.instanceCountryId();plan.companyId=companyId;plan.weekStart=week;plan.status="DRAFT";plan.persist();}
        else lockPlan(plan);
        closeIfExpired(plan);
        if("DRAFT".equals(plan.status))materializeShifts(companyId,week);
        return plan;
    }

    /**
     * Plan para mostrar la semana. Solo se bloquea cuando la lectura tiene algo que escribir: crear el plan, cerrarlo
     * porque la semana terminó o, en Borrador inicial, generar los turnos que falten. Una semana publicada se lee sin
     * bloqueo, así quien solo consulta no espera a quien asigna o publica, ni lo hace esperar.
     */
    private AssignmentPlanEntity planForReading(UUID companyId, LocalDate week) {
        AssignmentPlanEntity plan=AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3",tenant.instanceCountryId(),companyId,week).firstResult();
        boolean readOnly=plan!=null&&("CLOSED".equals(plan.status)
            ||"PUBLISHED".equals(plan.status)&&Instant.now().isBefore(plan.weekStart.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant()));
        return readOnly?plan:ensurePlan(companyId,week);
    }

    /**
     * El turno pertenece al plan: mismas condiciones que planShifts, comprobadas sobre este turno en lugar de cargar
     * todos los de la semana. Quien llama ya validó que el turno es obligatorio, que el Puesto está activo y es de la
     * Compañía del plan, la transición de servicio y, en Coordinación, que el Puesto es asignable.
     */
    private boolean shiftInPlan(AssignmentPlanEntity plan,ShiftOccurrenceEntity shift,PointEntity point){
        Instant from=plan.weekStart.atStartOfDay(OPERATING_ZONE).toInstant(),to=plan.weekStart.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant();
        if(shift.startsAt.isBefore(from)||!shift.startsAt.isBefore(to))return false;
        return shift.postId==null||point!=null&&"ACTIVE".equals(point.status);
    }

    private void materializeShifts(UUID companyId, LocalDate week){
        AssignmentPlanEntity existingPlan=AssignmentPlanEntity.find("instanceCountryId=?1 and companyId=?2 and weekStart=?3",tenant.instanceCountryId(),companyId,week).firstResult();
        if(existingPlan!=null && !"DRAFT".equals(existingPlan.status))return;
        List<PointEntity> points=PointEntity.list("instanceCountryId=?1 and companyId=?2 and status='ACTIVE'",tenant.instanceCountryId(),companyId);
        Set<UUID> pointIds=points.stream().map(p->p.id).collect(Collectors.toSet());
        List<PostEntity> posts=activeOperationalPosts(pointIds);
        Set<UUID> postIds=posts.stream().map(p->p.id).collect(Collectors.toSet());
        List<PostShiftTemplate> templates=postIds.isEmpty()?List.of():PostShiftTemplate.list("instanceCountryId=?1 and postId in ?2 and active=true",tenant.instanceCountryId(),postIds);
        Set<UUID> templateIds=templates.stream().map(t->t.id).collect(Collectors.toSet());
        Set<OperationalShiftKey> existingKeys=templateIds.isEmpty()?new HashSet<>():ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and templateId in ?2 and required=true and localDate>=?3 and localDate<?4",
            tenant.instanceCountryId(),templateIds,week,week.plusDays(7)).stream()
            .map(s->new OperationalShiftKey(s.templateId,s.localDate)).collect(Collectors.toCollection(HashSet::new));
        for(PostShiftTemplate t:templates){
            for(int i=0;i<7;i++){
                if((t.dayMask & (1<<i))==0) continue;
                LocalDate d=week.plusDays(i);
                if(d.isBefore(LocalDate.now(OPERATING_ZONE)))continue;
                if(t.effectiveFromDate!=null && d.isBefore(t.effectiveFromDate)) continue;
                if(!existingKeys.add(new OperationalShiftKey(t.id,d))) continue;
                ZonedDateTime start=d.atTime(t.startTime).atZone(OPERATING_ZONE);
                LocalDate endDate=!t.endTime.isAfter(t.startTime)?d.plusDays(1):d;
                ZonedDateTime end=endDate.atTime(t.endTime).atZone(OPERATING_ZONE);
                ShiftOccurrenceEntity s=new ShiftOccurrenceEntity();s.instanceCountryId=tenant.instanceCountryId();s.postId=t.postId;s.templateId=t.id;s.localDate=d;s.shiftCode=t.shiftCode;s.shiftName=t.shiftName;s.startsAt=start.toInstant();s.endsAt=end.toInstant();s.commercialVersion=t.commercialVersion;s.required=true;s.persist();
            }
        }
        materializeCoordinationShifts(companyId,week);
    }

    private List<PostEntity> activeOperationalPosts(Set<UUID> pointIds){
        return pointIds.isEmpty()?List.of():PostEntity.list(
            "instanceCountryId=?1 and pointId in ?2 and upper(commercialStatus)='ACTIVE' order by code",
            tenant.instanceCountryId(),pointIds);
    }

    private record OperationalShiftKey(UUID templateId,LocalDate date) {}
    private record CoordinationShiftKey(UUID coordinationPostId,LocalDate date,String shiftCode) {}
    private record CoordinationShift(String code,String name,LocalTime start,LocalTime end) {}

    private void materializeCoordinationShifts(UUID companyId,LocalDate week){
        List<CoordinationPost> posts=assignableCoordinationPosts(companyId);
        Set<UUID> postIds=posts.stream().map(p->p.id).collect(Collectors.toSet());
        Set<CoordinationShiftKey> existingKeys=postIds.isEmpty()?new HashSet<>():ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "instanceCountryId=?1 and coordinationPostId in ?2 and localDate>=?3 and localDate<?4",
            tenant.instanceCountryId(),postIds,week,week.plusDays(7)).stream()
            .map(s->new CoordinationShiftKey(s.coordinationPostId,s.localDate,s.shiftCode)).collect(Collectors.toCollection(HashSet::new));
        for(CoordinationPost post:posts){
            for(CoordinationShift template:coordinationShifts(post)){
                for(int i=0;i<7;i++){
                    if((post.dayMask&(1<<i))==0)continue;
                    LocalDate date=week.plusDays(i);
                    if(date.isBefore(LocalDate.now(OPERATING_ZONE)))continue;
                    if(!existingKeys.add(new CoordinationShiftKey(post.id,date,template.code())))continue;
                    ZonedDateTime start=date.atTime(template.start()).atZone(OPERATING_ZONE);
                    LocalDate endDate=!template.end().isAfter(template.start())?date.plusDays(1):date;
                    ZonedDateTime end=endDate.atTime(template.end()).atZone(OPERATING_ZONE);
                    ShiftOccurrenceEntity shift=new ShiftOccurrenceEntity();shift.instanceCountryId=tenant.instanceCountryId();shift.postId=null;shift.coordinationPostId=post.id;shift.templateId=null;shift.localDate=date;shift.shiftCode=template.code();shift.shiftName=template.name();shift.startsAt=start.toInstant();shift.endsAt=end.toInstant();shift.commercialVersion="COO:"+post.rotation;shift.required=true;shift.persist();
                }
            }
        }
    }

    private List<CoordinationShift> coordinationShifts(CoordinationPost post){
        LocalTime start=post.shiftStartTime,end=start.plusHours(12);
        if("24/7".equals(post.format))return List.of(new CoordinationShift("T1","Turno 1 (Día)",start,end),new CoordinationShift("T2","Turno 2 (Noche)",end,start));
        return List.of(new CoordinationShift("T1","Turno operativo",start,end));
    }

    private List<CoordinationPost> assignableCoordinationPosts(UUID companyId){
        return CoordinationPost.<CoordinationPost>list("instanceCountryId=?1 and companyId=?2 and status='ACTIVE' order by code",tenant.instanceCountryId(),companyId).stream()
            .filter(p->!"SUPERVISION".equals(p.postType)||hasPublishedRoute(p.id)).toList();
    }

    private boolean hasPublishedRoute(UUID coordinationPostId){
        SupervisionRoute route=activeCoordinationRoute(coordinationPostId);
        return route!=null&&SupervisionRoutePoint.count("instanceCountryId=?1 and routeId=?2",tenant.instanceCountryId(),route.id)>0;
    }

    private SupervisionRoute activeCoordinationRoute(UUID coordinationPostId){
        return SupervisionRoute.find("instanceCountryId=?1 and coordinationPostId=?2 and status='ACTIVE' order by versionNo desc",tenant.instanceCountryId(),coordinationPostId).firstResult();
    }

    private void pinSupervisionRoutes(List<ShiftOccurrenceEntity> shifts,PublishLookups lookups){
        for(ShiftOccurrenceEntity shift:shifts){
            if(shift.coordinationPostId==null)continue;
            CoordinationPost post=lookups.coordinationPosts.get(shift.coordinationPostId);
            if(post==null||!"SUPERVISION".equals(post.postType))continue;
            SupervisionRoute route=lookups.activeRoute(post.id,this::activeCoordinationRoute);
            if(route==null)throw conflict("SUPERVISION_ROUTE_REQUIRED","El Puesto de Supervisión "+post.name+" no tiene una Ruta publicada.");
            shift.supervisionRouteId=route.id;
        }
    }

    private String coordinationRequiredRole(CoordinationPost post){return rolePolicy.coordinationRequiredRole(post.postType);}
    private Integer cycleLength(String rotation){return "6-2".equals(rotation)?8:"6-1".equals(rotation)||"5-2".equals(rotation)?7:null;}

    /** Ancla del ciclo por Puesto: la fecha de su primera asignación viva (regla del 17/12: el ciclo empieza ahí). */
    private Map<UUID,LocalDate> cycleAnchors(Set<UUID> ids,String column){
        if(ids.isEmpty())return Map.of();
        @SuppressWarnings("unchecked")
        List<Object[]> rows=em.createNativeQuery("select so."+column+", min(so.local_date) from operational_assignment oa "
                +"join shift_occurrence so on so.id=oa.shift_occurrence_id "
                +"where so.instance_country_id=:ic and so."+column+" in (:ids) and oa.status<>'REMOVED' group by so."+column)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("ids",ids).getResultList();
        Map<UUID,LocalDate> anchors=new HashMap<>();
        for(Object[] r:rows)anchors.put((UUID)r[0],r[1] instanceof LocalDate d?d:((java.sql.Date)r[1]).toLocalDate());
        return anchors;
    }

    private List<ValidationProblem> blockers(AssignmentPlanEntity plan, ShiftOccurrenceEntity shift, EmployeeOperationalSnapshot employee){return blockers(plan,shift,employee,false);}
    private List<ValidationProblem> blockers(AssignmentPlanEntity plan, ShiftOccurrenceEntity shift, EmployeeOperationalSnapshot employee,boolean draft){
        return blockers(plan,shift,employee,draft,null);
    }
    /** Con lookups (publicación inicial) los datos salen de la carga por lote; sin ellos, de una consulta por dato. Mismas reglas. */
    private List<ValidationProblem> blockers(AssignmentPlanEntity plan, ShiftOccurrenceEntity shift, EmployeeOperationalSnapshot employee,boolean draft,PublishLookups lookups){
        return blockers(plan,shift,employee,draft,lookups,shift.startsAt);
    }
    /** from: desde cuándo se ocupa el turno (su inicio, salvo la cobertura desde Consola de un turno en curso). */
    private List<ValidationProblem> blockers(AssignmentPlanEntity plan, ShiftOccurrenceEntity shift, EmployeeOperationalSnapshot employee,boolean draft,PublishLookups lookups,Instant from){
        List<ValidationProblem> problems=new ArrayList<>();
        if(!Objects.equals(employee.companyId,plan.companyId)) problems.add(new ValidationProblem("COMPANY","El colaborador no pertenece a la Compañía del plan."));
        if(!"ACTIVE".equals(employee.employmentStatus)) problems.add(new ValidationProblem("EMPLOYMENT_STATUS","El colaborador no está activo en SIC: RRHH."));
        if(!rolePolicy.isAssignable(employee.roleCode)) problems.add(new ValidationProblem("ROLE_NOT_ASSIGNABLE","El cargo del colaborador no está habilitado para Asignaciones."));
        if(shift.coordinationPostId!=null){
            CoordinationPost coordinationPost=lookups!=null?lookups.coordinationPosts.get(shift.coordinationPostId):CoordinationPost.find("id=?1 and instanceCountryId=?2",shift.coordinationPostId,tenant.instanceCountryId()).firstResult();
            if(coordinationPost==null)problems.add(new ValidationProblem("COORDINATION_POST","El Puesto de Coordinación ya no existe."));
            else if(!Objects.equals(coordinationPost.companyId,plan.companyId))problems.add(new ValidationProblem("COMPANY","El Puesto de Coordinación pertenece a otra Compañía."));
            else if(!rolePolicy.matchesRequiredRole(coordinationRequiredRole(coordinationPost),employee.roleCode))problems.add(new ValidationProblem("COORDINATION_ROLE","Este Puesto de Coordinación requiere "+roleLabel(coordinationRequiredRole(coordinationPost))+"."));
        }
        if(lookups!=null?lookups.hasOpenTransfer(employee.employeeId):openTransfer(employee.employeeId)!=null) problems.add(new ValidationProblem("TRANSFER_PENDING","El colaborador tiene una transferencia de Compañía pendiente y no admite nuevas asignaciones futuras."));
        boolean unavailable=lookups!=null?!lookups.unavailabilityFor(employee.employeeId,shift).isEmpty()
            :EmployeeUnavailabilitySnapshot.count("instanceCountryId=?1 and employeeId=?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4",tenant.instanceCountryId(),employee.employeeId,shift.endsAt,shift.startsAt)>0;
        if(unavailable) problems.add(new ValidationProblem("UNAVAILABLE","SIC: RRHH reporta vacaciones, permiso médico u otra indisponibilidad para este intervalo."));

        // La planificación puede cruzar semanas calendario (p.ej. ciclo 6-2 = 8 días): se busca por intervalo temporal.
        // Solo se consultan los turnos del propio colaborador. Antes se cargaban todos los turnos del intervalo (de todas
        // las Compañías) por cada asignación, y publicar un plan grande superaba el tiempo de la transacción.
        for(ShiftOccurrenceEntity other:lookups!=null&&!draft?lookups.occupiedAround(employee.employeeId,shift):employeeShiftsAround(plan,employee.employeeId,shift,draft)){
            if(other.id.equals(shift.id)) continue;
            boolean overlap=other.startsAt.isBefore(shift.endsAt)&&other.endsAt.isAfter(from);
            if(overlap){problems.add(new ValidationProblem("OVERLAP","Existe otra asignación que se solapa con este turno."));break;}
            boolean consecutive=other.endsAt.equals(from)||shift.endsAt.equals(other.startsAt);
            if(consecutive){problems.add(new ValidationProblem("AUTO_RELEVO","La asignación produciría auto-relevo/turnos inmediatamente consecutivos."));break;}
        }
        return problems;
    }

    /**
     * Turnos que ocupa el colaborador y que tocan el intervalo del turno (inclusive: también los consecutivos).
     * Con draft y un Borrador abierto, aplica el mismo criterio que AssignmentPublicationService.overlay: una entrada del
     * Borrador sobre un turno obligatorio y editable reemplaza lo vigente de ese turno. Cuentan los Borradores de todas las
     * semanas de la Compañía: el domingo en la noche y el lunes están en semanas distintas y se publican juntos.
     */
    private List<ShiftOccurrenceEntity> employeeShiftsAround(AssignmentPlanEntity plan,UUID employeeId,ShiftOccurrenceEntity shift,boolean draft){
        UUID ic=tenant.instanceCountryId();
        List<Object[]> rows=em.createQuery("select a.assignmentPlanId,s from OperationalAssignmentEntity a, ShiftOccurrenceEntity s "
                +"where a.instanceCountryId=:ic and s.instanceCountryId=:ic and s.id=a.shiftOccurrenceId and a.status<>'REMOVED' "
                +"and (a.actualEmployeeId=:emp or (a.actualEmployeeId is null and a.employeeId=:emp)) and s.startsAt<=:to and s.endsAt>=:from",Object[].class)
            .setParameter("ic",ic).setParameter("emp",employeeId).setParameter("to",shift.endsAt).setParameter("from",shift.startsAt).getResultList();
        if(!draft||publications.openRevision(plan.id)==null) return rows.stream().map(r->(ShiftOccurrenceEntity)r[1]).toList();
        Map<UUID,UUID> replaced=new HashMap<>();List<ShiftOccurrenceEntity> result=new ArrayList<>();
        for(Proposal p:openProposals(plan.companyId,shift.startsAt,shift.endsAt)){
            replaced.put(p.shift().id,p.planId());
            if(employeeId.equals(p.employeeId())) result.add(p.shift());
        }
        for(Object[] r:rows){
            ShiftOccurrenceEntity s=(ShiftOccurrenceEntity)r[1];
            if(!r[0].equals(replaced.get(s.id))) result.add(s);
        }
        return result;
    }
    /** Cambio de un Borrador abierto que se aplicará al publicar; employeeId nulo deja el turno vacío. */
    private record Proposal(UUID planId,UUID employeeId,ShiftOccurrenceEntity shift) {}
    /** Cambios vigentes de los Borradores abiertos de la Compañía (cualquier semana) en turnos que tocan [from,to]. */
    private List<Proposal> openProposals(UUID companyId,Instant from,Instant to){
        Instant now=publications.now();Duration margin=publications.margin();
        return em.createQuery("select r.planId,e.employeeId,s from AssignmentRevisionEntry e, AssignmentRevision r, AssignmentPlanEntity p, ShiftOccurrenceEntity s "
                +"where e.instanceCountryId=:ic and r.instanceCountryId=:ic and p.instanceCountryId=:ic and s.instanceCountryId=:ic and r.id=e.revisionId and r.status='OPEN' "
                +"and p.id=r.planId and p.companyId=:company and s.id=e.shiftId and s.required=true and s.startsAt<=:to and s.endsAt>=:from",Object[].class)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("company",companyId).setParameter("to",to).setParameter("from",from).getResultList().stream()
            .map(r->new Proposal((UUID)r[0],(UUID)r[1],(ShiftOccurrenceEntity)r[2]))
            .filter(p->AssignmentPublicationService.editable(p.shift().startsAt,now,margin)).toList();
    }

    private List<String> warnings(PostEntity post, EmployeeOperationalSnapshot employee){
        Requirements req=skillProfiles.requirement(post.id);
        return warnings(post,employee,req);
    }
    private List<String> warnings(PostEntity post, EmployeeOperationalSnapshot employee, Requirements req){
        List<String> warnings=new ArrayList<>();
        if(req!=null&&req.requiredRoleCode!=null&&!rolePolicy.matchesRequiredRole(req.requiredRoleCode,employee.roleCode)) warnings.add("Rol distinto al perfil preferido del Puesto: alerta de compatibilidad, no bloqueo.");
        if(employee.requiredChange) warnings.add("Colaborador marcado Cambio Requerido: alerta, no bloqueo mientras siga activo.");
        double min=tierMinimum(post.tier);
        if(employee.idScore!=null&&employee.idScore.doubleValue()<min) warnings.add("ID "+employee.idScore.stripTrailingZeros().toPlainString()+" menor al mínimo TIER "+post.tier+" ("+min+"): alerta, no bloqueo.");
        return warnings;
    }
    private List<String> coordinationWarnings(EmployeeOperationalSnapshot employee){
        List<String> warnings=new ArrayList<>();
        if(employee.requiredChange)warnings.add("Colaborador marcado Cambio Requerido: alerta, no bloqueo mientras siga activo.");
        return warnings;
    }

    private String evidence(EmployeeSkills actual,Requirements required){
        Map<String,Object> evidence=new LinkedHashMap<>();
        evidence.put("evaluatedAt",Instant.now());evidence.put("source",actual==null?null:actual.source);
        evidence.put("skills",actual==null?List.of():skillDtos(actual));evidence.put("requirements",postRequirementDtos(required));
        evidence.put("configId",required==null?null:required.configId);evidence.put("configUpdatedAt",required==null?null:required.updatedAt);
        evidence.put("ic",compatibility(actual,required));return json(evidence);
    }

    private BigDecimal compatibility(EmployeeSkills a, Requirements r){
        return SkillProfiles.compatibility(a,r);
    }

    private List<ShiftOccurrenceEntity> planShifts(AssignmentPlanEntity plan){
        List<PointEntity> points=PointEntity.list("instanceCountryId=?1 and companyId=?2 and status='ACTIVE'",tenant.instanceCountryId(),plan.companyId);
        Set<UUID> pids=points.stream().map(p->p.id).collect(Collectors.toSet());
        List<PostEntity> posts=activeOperationalPosts(pids); Set<UUID> postIds=posts.stream().map(p->p.id).collect(Collectors.toSet());
        Set<UUID> coordinationPostIds=assignableCoordinationPosts(plan.companyId).stream().map(p->p.id).collect(Collectors.toSet());
        Instant from=plan.weekStart.atStartOfDay(OPERATING_ZONE).toInstant(),to=plan.weekStart.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant();
        List<ShiftOccurrenceEntity> operational=postIds.isEmpty()?List.of():ShiftOccurrenceEntity.list("instanceCountryId=?1 and postId in ?2 and required=true and startsAt>=?3 and startsAt<?4 order by startsAt",tenant.instanceCountryId(),postIds,from,to);
        operational=eligibleShiftsAfterServiceTransition(points,posts,operational);
        List<ShiftOccurrenceEntity> coordination=coordinationPostIds.isEmpty()?List.of():ShiftOccurrenceEntity.list("instanceCountryId=?1 and coordinationPostId in ?2 and startsAt>=?3 and startsAt<?4 order by startsAt",tenant.instanceCountryId(),coordinationPostIds,from,to);
        List<ShiftOccurrenceEntity> shifts=new ArrayList<>(operational.size()+coordination.size());shifts.addAll(operational);shifts.addAll(coordination);shifts.sort(Comparator.comparing(s->s.startsAt));return shifts;
    }

    /**
     * Un cambio de un turno solo puede mover al responsable de su propio Punto: el sorteo de cada Punto usa únicamente
     * los turnos y asignaciones de ese Punto. Antes se recalculaban todos los Puntos de la Compañía en cada cambio,
     * con el plan bloqueado. Los Puestos de Coordinación no tienen responsable de Punto.
     */
    private void synchronizeShiftPoint(AssignmentPlanEntity plan,ShiftOccurrenceEntity shift,String actor){
        if(!"PUBLISHED".equals(plan.status)||shift.postId==null)return;
        PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",shift.postId,tenant.instanceCountryId()).firstResult();
        if(post==null)return;
        PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2 and companyId=?3 and status='ACTIVE'",post.pointId,tenant.instanceCountryId(),plan.companyId).firstResult();
        if(point==null)return;
        pointResponsibilities.synchronizePoint(plan,point,pointPlanShifts(plan,point),actor);
    }

    /** Los turnos del plan que pertenecen a un Punto: los mismos filtros que planShifts, limitados a ese Punto. */
    private List<ShiftOccurrenceEntity> pointPlanShifts(AssignmentPlanEntity plan,PointEntity point){
        List<PostEntity> posts=activeOperationalPosts(Set.of(point.id));if(posts.isEmpty())return List.of();
        Set<UUID> postIds=posts.stream().map(p->p.id).collect(Collectors.toSet());
        Instant from=plan.weekStart.atStartOfDay(OPERATING_ZONE).toInstant(),to=plan.weekStart.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant();
        List<ShiftOccurrenceEntity> shifts=ShiftOccurrenceEntity.list("instanceCountryId=?1 and postId in ?2 and required=true and startsAt>=?3 and startsAt<?4 order by startsAt",tenant.instanceCountryId(),postIds,from,to);
        return eligibleShiftsAfterServiceTransition(List.of(point),posts,shifts);
    }

    private List<ShiftOccurrenceEntity> eligibleShiftsAfterServiceTransition(List<PointEntity> points,List<PostEntity> posts,List<ShiftOccurrenceEntity> shifts){
        if(shifts.isEmpty()||points.isEmpty()||posts.isEmpty()) return shifts;
        Map<UUID,PointEntity> pointMap=points.stream().collect(Collectors.toMap(p->p.id,p->p));
        Map<UUID,UUID> pointByPost=posts.stream().collect(Collectors.toMap(p->p.id,p->p.pointId));
        return shifts.stream().filter(shift->{UUID pointId=pointByPost.get(shift.postId);PointEntity point=pointId==null?null:pointMap.get(pointId);return point==null||point.operationalTransitionUntil==null||!shift.startsAt.isBefore(point.operationalTransitionUntil);}).toList();
    }

    /**
     * Datos que la publicación inicial necesita por cada asignación (colaborador, habilidades, transferencia abierta,
     * indisponibilidades, turnos que ya ocupa y Puestos de Coordinación), cargados una sola vez para todo el plan.
     * Antes eran ~9 consultas por asignación y, con el contexto de persistencia lleno, cada una provocaba un volcado
     * completo de Hibernate: un plan de 1.500 asignaciones tardaba ~18 s (la base de datos solo ~0,5 s). Las reglas
     * son las mismas que sin lotes; solo cambia de dónde salen los datos.
     */
    private static final class PublishLookups {
        record Occupied(UUID assignmentId,UUID planId,ShiftOccurrenceEntity shift){}
        final Map<UUID,EmployeeOperationalSnapshot> employees=new HashMap<>();
        final Map<UUID,EmployeeSkills> skills=new HashMap<>();
        final Map<UUID,Requirements> requirements=new HashMap<>();
        final Set<UUID> openTransfers=new HashSet<>();
        final Map<UUID,List<EmployeeUnavailabilitySnapshot>> unavailability=new HashMap<>();
        final Map<UUID,CoordinationPost> coordinationPosts=new HashMap<>();
        final Map<UUID,List<Occupied>> occupied=new HashMap<>();
        private final Map<UUID,Optional<SupervisionRoute>> activeRoutes=new HashMap<>(),routesById=new HashMap<>();

        boolean hasOpenTransfer(UUID employeeId){return openTransfers.contains(employeeId);}
        /** Indisponibilidades ACTIVAS que tocan el turno, por inicio. */
        List<EmployeeUnavailabilitySnapshot> unavailabilityFor(UUID employeeId,ShiftOccurrenceEntity shift){
            return unavailability.getOrDefault(employeeId,List.of()).stream().filter(u->u.startsAt.isBefore(shift.endsAt)&&u.endsAt.isAfter(shift.startsAt)).toList();
        }
        /** Turnos del colaborador que tocan el intervalo del turno (inclusive: también los consecutivos). */
        List<ShiftOccurrenceEntity> occupiedAround(UUID employeeId,ShiftOccurrenceEntity shift){
            return occupied.getOrDefault(employeeId,List.of()).stream().map(Occupied::shift)
                .filter(o->!o.startsAt.isAfter(shift.endsAt)&&!o.endsAt.isBefore(shift.startsAt)).toList();
        }
        /** La asignación se marcó REMOVED durante la publicación: deja de contar como turno ocupado. */
        void release(OperationalAssignmentEntity a){
            List<Occupied> list=occupied.get(a.effectiveEmployeeId());
            if(list!=null)list.removeIf(o->o.assignmentId().equals(a.id));
        }
        SupervisionRoute activeRoute(UUID postId,java.util.function.Function<UUID,SupervisionRoute> load){return activeRoutes.computeIfAbsent(postId,id->Optional.ofNullable(load.apply(id))).orElse(null);}
        SupervisionRoute route(UUID routeId,java.util.function.Function<UUID,SupervisionRoute> load){return routesById.computeIfAbsent(routeId,id->Optional.ofNullable(load.apply(id))).orElse(null);}
    }

    private static final int LOOKUP_CHUNK=1000;
    private static <T> List<List<T>> chunks(Collection<T> values){
        List<T> all=new ArrayList<>(values);List<List<T>> out=new ArrayList<>();
        for(int i=0;i<all.size();i+=LOOKUP_CHUNK)out.add(all.subList(i,Math.min(all.size(),i+LOOKUP_CHUNK)));
        return out;
    }

    private PublishLookups loadPublishLookups(List<OperationalAssignmentEntity> assignments,List<ShiftOccurrenceEntity> shifts){
        PublishLookups l=new PublishLookups();UUID ic=tenant.instanceCountryId();
        Set<UUID> employeeIds=new HashSet<>();
        for(OperationalAssignmentEntity a:assignments){
            if(a.employeeId!=null)employeeIds.add(a.employeeId);
            if(a.effectiveEmployeeId()!=null)employeeIds.add(a.effectiveEmployeeId());
        }
        l.requirements.putAll(skillProfiles.requirements(shifts.stream().map(s->s.postId).filter(Objects::nonNull).collect(Collectors.toSet())));
        Set<UUID> coordinationIds=shifts.stream().map(s->s.coordinationPostId).filter(Objects::nonNull).collect(Collectors.toSet());
        for(List<UUID> ids:chunks(employeeIds)){
            for(EmployeeOperationalSnapshot e:EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list("instanceCountryId=?1 and employeeId in ?2",ic,ids))l.employees.putIfAbsent(e.employeeId,e);
            l.skills.putAll(skillProfiles.employees(ids));
            for(EmployeeCompanyTransfer t:EmployeeCompanyTransfer.<EmployeeCompanyTransfer>list("instanceCountryId=?1 and employeeId in ?2 and status in ?3",ic,ids,List.of("PENDING_ACCEPTANCE","ACCEPTED_PENDING_EFFECTIVE")))l.openTransfers.add(t.employeeId);
            for(EmployeeUnavailabilitySnapshot u:EmployeeUnavailabilitySnapshot.<EmployeeUnavailabilitySnapshot>list("instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' order by startsAt",ic,ids))
                l.unavailability.computeIfAbsent(u.employeeId,k->new ArrayList<>()).add(u);
        }
        if(!coordinationIds.isEmpty())for(CoordinationPost p:CoordinationPost.<CoordinationPost>list("id in ?1 and instanceCountryId=?2",coordinationIds,ic))l.coordinationPosts.put(p.id,p);
        if(!shifts.isEmpty()&&!employeeIds.isEmpty()){
            Instant from=shifts.stream().map(s->s.startsAt).min(Comparator.naturalOrder()).get(),to=shifts.stream().map(s->s.endsAt).max(Comparator.naturalOrder()).get();
            for(List<UUID> ids:chunks(employeeIds)){
                List<Object[]> rows=em.createQuery("select a.id,a.assignmentPlanId,coalesce(a.actualEmployeeId,a.employeeId),s from OperationalAssignmentEntity a, ShiftOccurrenceEntity s "
                        +"where a.instanceCountryId=:ic and s.instanceCountryId=:ic and s.id=a.shiftOccurrenceId and a.status<>'REMOVED' "
                        +"and coalesce(a.actualEmployeeId,a.employeeId) in :emps and s.startsAt<=:to and s.endsAt>=:from",Object[].class)
                    .setParameter("ic",ic).setParameter("emps",ids).setParameter("to",to).setParameter("from",from).getResultList();
                for(Object[] r:rows)l.occupied.computeIfAbsent((UUID)r[2],k->new ArrayList<>()).add(new PublishLookups.Occupied((UUID)r[0],(UUID)r[1],(ShiftOccurrenceEntity)r[3]));
            }
        }
        return l;
    }

    private Map<String,Object> publicationAssignmentSnapshot(OperationalAssignmentEntity a,PublishLookups lookups,Map<UUID,ShiftOccurrenceEntity> planShifts){
        Map<String,Object> m=new LinkedHashMap<>();
        m.put("assignmentId",a.id);m.put("shiftOccurrenceId",a.shiftOccurrenceId);m.put("employeeId",a.employeeId);m.put("ic",a.compatibilityIndex);m.put("idScore",a.idScore);m.put("compatibilityEvidence",a.compatibilityEvidenceJson);
        if(a.employeeId!=null){
            EmployeeOperationalSnapshot e=lookups.employees.get(a.employeeId);
            ShiftOccurrenceEntity shift=planShifts.get(a.shiftOccurrenceId);
            if(shift==null)shift=ShiftOccurrenceEntity.find("id=?1 and instanceCountryId=?2",a.shiftOccurrenceId,tenant.instanceCountryId()).firstResult();
            if(e!=null){m.put("roleCode",e.roleCode);m.put("employmentStatus",e.employmentStatus);m.put("requiredChange",e.requiredChange);m.put("rrhhSourceAt",e.updatedFromSourceAt);}
            if(shift!=null){
                List<EmployeeUnavailabilitySnapshot> u=lookups.unavailabilityFor(a.employeeId,shift);
                m.put("unavailability",u.stream().map(this::unavailabilityDto).toList());
            }
        }
        return m;
    }

    private Map<String,Object> publicationShiftSnapshot(ShiftOccurrenceEntity shift,PublishLookups lookups){
        Map<String,Object> snapshot=new LinkedHashMap<>();
        snapshot.put("shiftOccurrenceId",shift.id);snapshot.put("targetType",shift.isCoordination()?"COORDINATION":"OPERATIONAL");snapshot.put("postId",shift.targetId());snapshot.put("startsAt",shift.startsAt);snapshot.put("endsAt",shift.endsAt);snapshot.put("shiftCode",shift.shiftCode);snapshot.put("commercialVersion",shift.commercialVersion);
        if(shift.coordinationPostId!=null){
            CoordinationPost post=lookups.coordinationPosts.get(shift.coordinationPostId);
            if(post!=null){
                snapshot.put("coordinationPostCode",post.code);snapshot.put("coordinationPostName",post.name);snapshot.put("coordinationType",post.postType);
                if("SUPERVISION".equals(post.postType)){
                    SupervisionRoute route=shift.supervisionRouteId==null?lookups.activeRoute(post.id,this::activeCoordinationRoute)
                        :lookups.route(shift.supervisionRouteId,id->SupervisionRoute.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult());
                    if(route!=null){snapshot.put("routeId",route.id);snapshot.put("routeCode",route.code);snapshot.put("routeName",route.name);snapshot.put("routeVersion",route.versionNo);}
                }
            }
        }
        return snapshot;
    }

    private PublishResponse publishResponse(AssignmentPlanEntity plan){return publishResponse(plan,0);}
    private PublishResponse publishResponse(AssignmentPlanEntity plan,int expired){
        List<ShiftOccurrenceEntity> shifts=planShifts(plan); Set<UUID> ids=shifts.stream().map(s->s.id).collect(Collectors.toSet());
        int assigned=ids.isEmpty()?0:(int)OperationalAssignmentEntity.count("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId in ?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,ids);
        return new PublishResponse(plan.id,plan.status,plan.publishedAt,shifts.size(),assigned,Math.max(shifts.size()-assigned,0),plan.publicationVersion,expired);
    }

    private void recordEvent(AssignmentPlanEntity plan, OperationalAssignmentEntity assignment, ShiftOccurrenceEntity shift, String type, UUID original, UUID next, String actor, String reason, Object payload){
        AssignmentEventEntity e=new AssignmentEventEntity();e.instanceCountryId=tenant.instanceCountryId();e.assignmentPlanId=plan.id;e.assignmentId=assignment==null?null:assignment.id;e.shiftOccurrenceId=shift==null?(assignment==null?null:assignment.shiftOccurrenceId):shift.id;e.eventType=type;e.originalEmployeeId=original;e.newEmployeeId=next;e.actorUsername=actor;e.reason=reason;e.payloadJson=json(payload);e.occurredAt=Instant.now();e.persist();
    }

    private AssignmentDto toAssignmentDto(OperationalAssignmentEntity a, EmployeeOperationalSnapshot employee){
        return toAssignmentDto(a,employee,reliefDoneAssignmentIds(List.of(a)).contains(a.id));
    }

    /** Asignaciones cuyo relevo ya confirmó el agente vigente desde SGI Operador (RELIEF_SUBMITTED). Recibir el relevo no basta: debe ser de quien ocupa el turno. */
    private Set<UUID> reliefDoneAssignmentIds(Collection<OperationalAssignmentEntity> assignments){
        if(assignments.isEmpty()) return Set.of();
        Map<UUID,UUID> effective=new HashMap<>();
        for(OperationalAssignmentEntity a:assignments) effective.put(a.id,a.effectiveEmployeeId());
        @SuppressWarnings("unchecked")
        List<Object[]> rows=em.createNativeQuery("select assignment_id, employee_id from operator_relief_submission where instance_country_id=:ic and assignment_id in (:ids)")
            .setParameter("ic",tenant.instanceCountryId()).setParameter("ids",effective.keySet()).getResultList();
        Set<UUID> done=new HashSet<>();
        for(Object[] r:rows){UUID assignmentId=(UUID)r[0];if(Objects.equals(effective.get(assignmentId),(UUID)r[1]))done.add(assignmentId);}
        return done;
    }

    private AssignmentDto toAssignmentDto(OperationalAssignmentEntity a, EmployeeOperationalSnapshot employee, boolean reliefDone){
        return new AssignmentDto(a.id,a.shiftOccurrenceId,a.employeeId,a.effectiveEmployeeId(),employee==null?"—":employee.fullName,employee==null?null:employee.identificationNumber,a.status,a.compatibilityIndex,a.idScore,parseWarnings(a.warningJson),a.assignedByUsername,a.assignedAt,a.actualAssignedByUsername,a.actualAssignedAt,a.reassignmentReason,reliefDone);
    }

    /** Ids de las asignaciones de la semana cuyo relevo ya confirmó el agente vigente. Consulta liviana para refrescar solo el check sin recargar la semana. */
    @GET @Path("/relief-done") @Transactional
    public List<UUID> reliefDone(@QueryParam("companyId") UUID companyId,@QueryParam("weekStart") String weekStart){
        if(companyId==null) throw new BadRequestException("companyId obligatorio");
        scope.requireCompany(companyId);
        LocalDate week=normalizeWeek(parseDate(weekStart));
        @SuppressWarnings("unchecked")
        List<Object> rows=em.createNativeQuery("select s.assignment_id from operator_relief_submission s join operational_assignment a on a.id=s.assignment_id join assignment_plan p on p.id=a.assignment_plan_id "
            +"where s.instance_country_id=:ic and p.instance_country_id=:ic and p.company_id=:company and p.week_start=:week and a.status<>'REMOVED' and s.employee_id=coalesce(a.actual_employee_id,a.employee_id)")
            .setParameter("ic",tenant.instanceCountryId()).setParameter("company",companyId).setParameter("week",week).getResultList();
        return rows.stream().map(r->(UUID)r).toList();
    }

    private Map<UUID,EmployeeOperationalSnapshot> employeeMap(Set<UUID> ids){
        if(ids.isEmpty()) return Map.of();
        List<EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.list(
                "instanceCountryId=?1 and employeeId in ?2", tenant.instanceCountryId(), ids);
        return employees.stream().collect(Collectors.toMap(e -> e.employeeId, e -> e));
    }

    private Map<UUID,ShiftOccurrenceEntity> shiftMap(Set<UUID> ids){
        if(ids.isEmpty()) return Map.of();
        List<ShiftOccurrenceEntity> shifts = ShiftOccurrenceEntity.list(
                "instanceCountryId=?1 and id in ?2", tenant.instanceCountryId(), ids);
        return shifts.stream().collect(Collectors.toMap(s -> s.id, s -> s));
    }

    private Map<UUID,Double> assignedHoursByEmployee(UUID planId, Instant from, Instant to, Set<UUID> employeeIds){
        if(employeeIds==null||employeeIds.isEmpty())return Map.of();
        List<OperationalAssignmentEntity> assignments=OperationalAssignmentEntity.list("instanceCountryId=?1 and assignmentPlanId=?2 and status<>'REMOVED' and coalesce(actualEmployeeId,employeeId) in ?3",tenant.instanceCountryId(),planId,employeeIds);
        AssignmentPlanEntity plan=AssignmentPlanEntity.findById(planId);
        if(plan!=null&&canViewDraft(plan.companyId)) assignments=publications.overlay(plan,publications.active(plan)).stream().filter(a->employeeIds.contains(a.effectiveEmployeeId())).toList();
        Map<UUID,ShiftOccurrenceEntity> shifts=shiftMap(assignments.stream().map(a->a.shiftOccurrenceId).collect(Collectors.toSet()));
        Map<UUID,Double> out=new HashMap<>();
        for(OperationalAssignmentEntity a:assignments){UUID e=a.effectiveEmployeeId();ShiftOccurrenceEntity s=shifts.get(a.shiftOccurrenceId);if(e==null||s==null||s.startsAt.isBefore(from)||!s.startsAt.isBefore(to))continue;double h=Duration.between(s.startsAt,s.endsAt).toMinutes()/60d;out.merge(e,h,Double::sum);}return out;
    }

    private EmployeeCompanyTransfer openTransfer(UUID employeeId){return EmployeeCompanyTransfer.find("instanceCountryId=?1 and employeeId=?2 and status in ?3",tenant.instanceCountryId(),employeeId,List.of("PENDING_ACCEPTANCE","ACCEPTED_PENDING_EFFECTIVE")).firstResult();}
    private EmployeeCompanyTransfer transfer(UUID id){EmployeeCompanyTransfer t=EmployeeCompanyTransfer.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();if(t==null)throw new NotFoundException("Transferencia no encontrada");return t;}
    private EmployeeOperationalSnapshot employeeSnapshot(UUID id){EmployeeOperationalSnapshot e=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),id).firstResult();if(e==null)throw new NotFoundException("Colaborador no encontrado");return e;}
    private Company company(UUID id){Company c=Company.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();if(c==null)throw new NotFoundException("Compañía no encontrada");return c;}
    private String blankToNull(String v){return v==null||v.isBlank()?null:v.trim();}

    private TransferMiniDto transferMini(EmployeeCompanyTransfer t,String direction){Company o=company(t.originCompanyId),d=company(t.destinationCompanyId);return new TransferMiniDto(t.id,direction,t.status,o.id,o.name,d.id,d.name,t.reasonCode,t.reasonLabelSnapshot,t.observations,t.initiatedByUsername,t.initiatedAt,t.effectiveAt,t.releasedFutureAssignments);}
    private TransferMiniDto transferMini(EmployeeCompanyTransfer t,String direction,Map<UUID,Company> companies){Company o=companies.get(t.originCompanyId),d=companies.get(t.destinationCompanyId);if(o==null||d==null)return transferMini(t,direction);return new TransferMiniDto(t.id,direction,t.status,o.id,o.name,d.id,d.name,t.reasonCode,t.reasonLabelSnapshot,t.observations,t.initiatedByUsername,t.initiatedAt,t.effectiveAt,t.releasedFutureAssignments);}
    private Map<UUID,Company> companyMap(Set<UUID> ids){if(ids==null||ids.isEmpty())return Map.of();return Company.<Company>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),ids).stream().collect(Collectors.toMap(c->c.id,c->c));}
    private CompanyTransferDto transferDto(EmployeeCompanyTransfer t,EmployeeOperationalSnapshot e){Company o=company(t.originCompanyId),d=company(t.destinationCompanyId);return new CompanyTransferDto(t.id,t.employeeId,e.fullName,e.roleCode,e.idScore,o.id,o.name,d.id,d.name,t.reasonCode,t.reasonLabelSnapshot,t.observations,t.status,t.initiatedByUsername,t.initiatedAt,t.decisionByUsername,t.decisionAt,t.decisionNote,t.effectiveAt,t.releasedFutureAssignments,t.rrhhSyncStatus);}

    private void requireDestinationDecision(EmployeeCompanyTransfer t){Company destination=company(t.destinationCompanyId);if(destination.alwaysActive||"COORDINATION".equals(destination.companyType)){if(!scope.canManageKaibilTransferAgainst(t.originCompanyId))throw new ForbiddenException("El usuario no puede aceptar transferencias hacia Kaibil desde esta Compañía.");}else scope.requireEditorForCompany(destination.id);}

    private OperationalAssignmentEntity currentAssignment(UUID employeeId,UUID companyId,Instant now){
        List<AssignmentPlanEntity> plans=AssignmentPlanEntity.list("instanceCountryId=?1 and companyId=?2",tenant.instanceCountryId(),companyId);if(plans.isEmpty())return null;Set<UUID> planIds=plans.stream().map(p->p.id).collect(Collectors.toSet());
        List<OperationalAssignmentEntity> rows=OperationalAssignmentEntity.list("instanceCountryId=?1 and assignmentPlanId in ?2 and status<>'REMOVED' and coalesce(actualEmployeeId,employeeId)=?3",tenant.instanceCountryId(),planIds,employeeId);if(rows.isEmpty())return null;Map<UUID,ShiftOccurrenceEntity> shifts=shiftMap(rows.stream().map(a->a.shiftOccurrenceId).collect(Collectors.toSet()));
        return rows.stream().filter(a->{ShiftOccurrenceEntity sh=shifts.get(a.shiftOccurrenceId);return sh!=null&&!now.isBefore(sh.startsAt)&&now.isBefore(sh.endsAt);}).findFirst().orElse(null);
    }

    private void completeTransfer(EmployeeCompanyTransfer t,Instant effectiveAt){
        EmployeeOperationalSnapshot e=employeeSnapshot(t.employeeId);Instant now=Instant.now();
        CompanyMembershipEntity current=CompanyMembershipEntity.find("instanceCountryId=?1 and employeeId=?2 and membershipType='PRIMARY' and endsAt is null",tenant.instanceCountryId(),t.employeeId).firstResult();
        // The active PRIMARY membership is protected by a partial unique index. Flush the
        // closure of the current membership before inserting the destination membership;
        // otherwise Hibernate may schedule the INSERT first and PostgreSQL rejects the
        // transaction as a duplicate active PRIMARY membership.
        if(current!=null){current.endsAt=effectiveAt;current.persistAndFlush();}
        CompanyMembershipEntity next=new CompanyMembershipEntity();next.instanceCountryId=tenant.instanceCountryId();next.companyId=t.destinationCompanyId;next.employeeId=t.employeeId;next.membershipType="PRIMARY";next.roleCode=e.roleCode;next.startsAt=effectiveAt;next.requiredChange=e.requiredChange;next.persist();
        e.companyId=t.destinationCompanyId;e.updatedFromSourceAt=now;t.status="EFFECTIVE";t.effectiveAt=effectiveAt;t.completedAt=now;t.rrhhSyncStatus="ACKNOWLEDGED_UAT";
        OutboxEvent.of(tenant.instanceCountryId(),"EMPLOYEE_COMPANY_TRANSFER",t.id,"RRHH_COMPANY_MEMBERSHIP_CHANGE_REQUESTED",json(Map.of("employeeId",t.employeeId,"originCompanyId",t.originCompanyId,"destinationCompanyId",t.destinationCompanyId,"effectiveAt",effectiveAt))).persist();
    }

    private void reconcileDueTransfers(){List<EmployeeCompanyTransfer> due=EmployeeCompanyTransfer.list("instanceCountryId=?1 and status='ACCEPTED_PENDING_EFFECTIVE' and effectiveAt<=?2",tenant.instanceCountryId(),Instant.now());for(EmployeeCompanyTransfer t:due)completeTransfer(t,t.effectiveAt==null?Instant.now():t.effectiveAt);}

    private List<SkillDto> skillDtos(EmployeeSkills s){
        return List.of(new SkillDto("ATTENDANCE","Asistencia",s.skillDiscipline),new SkillDto("TACTICAL","Condición táctica",s.skillTactical),new SkillDto("ACCESS","Control de acceso",s.skillAccess),new SkillDto("PORTE","Porte Cajamarca",s.skillCommunication),new SkillDto("PATROL","Patrullas operativas",s.skillPatrol),new SkillDto("LEADERSHIP","Liderazgo",s.skillResponse),new SkillDto("CRITERION","Criterio operativo",s.skillObservation),new SkillDto("CUSTOMER","Atención al cliente",s.skillCustomer));
    }
    private List<CompatibilitySkillDto> compatibilitySkills(EmployeeSkills a,Requirements r){ if(a==null||r==null)return List.of(); return List.of(
        cskill("ATTENDANCE","Asistencia",a.skillDiscipline,r.skillDiscipline),cskill("TACTICAL","Condición táctica",a.skillTactical,r.skillTactical),cskill("ACCESS","Control de acceso",a.skillAccess,r.skillAccess),cskill("PORTE","Porte Cajamarca",a.skillCommunication,r.skillCommunication),cskill("PATROL","Patrullas operativas",a.skillPatrol,r.skillPatrol),cskill("LEADERSHIP","Liderazgo",a.skillResponse,r.skillResponse),cskill("CRITERION","Criterio operativo",a.skillObservation,r.skillObservation),cskill("CUSTOMER","Atención al cliente",a.skillCustomer,r.skillCustomer)); }
    private CompatibilitySkillDto cskill(String code,String label,BigDecimal actual,BigDecimal required){return new CompatibilitySkillDto(code,label,actual,required,actual!=null&&required!=null&&actual.compareTo(required)>=0);}
    private List<PostRequirementDto> postRequirementDtos(Requirements r){ if(r==null)return List.of(); return List.of(
        new PostRequirementDto("ATTENDANCE","Asistencia",r.skillDiscipline),new PostRequirementDto("TACTICAL","Condición táctica",r.skillTactical),new PostRequirementDto("ACCESS","Control de acceso",r.skillAccess),new PostRequirementDto("PORTE","Porte Cajamarca",r.skillCommunication),new PostRequirementDto("PATROL","Patrullas operativas",r.skillPatrol),new PostRequirementDto("LEADERSHIP","Liderazgo",r.skillResponse),new PostRequirementDto("CRITERION","Criterio operativo",r.skillObservation),new PostRequirementDto("CUSTOMER","Atención al cliente",r.skillCustomer)); }

    private UnavailabilityDto unavailabilityDto(EmployeeUnavailabilitySnapshot u){return new UnavailabilityDto(u.type,u.startsAt,u.endsAt,u.sourceRef,u.sourceReasonLabel);}
    private boolean canViewDraft(UUID companyId){return scope.canEditCompany(companyId)&&!com.cajamarca.sgi.comando.security.ReadOnlyRole.isReadOnly(identity);}
    /** Con un Borrador de revisión abierto: un turno ocupado siempre se propone en él (ya es editable por fillable); uno vacío, solo si aún se puede editar. */
    static boolean proposesInRevision(boolean occupied,boolean editable){return occupied||editable;}
    static final String DRAFT_CLOSED_MESSAGE="Este Borrador ya se publicó o se descartó. El cambio no se guardó: pulse Preparar Borrador para seguir editando.";
    /** El plan admite cambios en Borrador: el inicial o una revisión abierta. */
    private void requireOpenDraft(AssignmentPlanEntity plan){
        if("PUBLISHED".equals(plan.status)&&publications.openRevision(plan.id)==null)throw conflict("REVISION_CERRADA",DRAFT_CLOSED_MESSAGE);
    }
    private boolean strictDraftRevision(AssignmentPlanEntity plan){
        return plan!=null&&plan.publicationVersion>1&&publications.openRevision(plan.id)!=null;
    }
    private PlanDto planDto(AssignmentPlanEntity p){
        PublicationEntities.Revision r=canViewDraft(p.companyId)&&"PUBLISHED".equals(p.status)?publications.openRevision(p.id):null;
        List<UUID> staleShifts=r==null?null:publications.conflicts(p,r,null);
        List<UUID> revisionShifts=r==null?List.of():revisionShiftIds(r);
        return new PlanDto(p.id,p.companyId,p.weekStart,r==null?p.status:"DRAFT",p.publishedAt,p.publishedByUsername,p.draftSavedAt,p.draftSavedByUsername,
            p.publicationVersion,r==null?null:r.id,publications.editableFrom(),r==null?null:r.modifiedBy,r==null?null:r.modifiedAt,staleShifts!=null&&!staleShifts.isEmpty(),(int)publications.margin().toMinutes(),staleShifts==null||staleShifts.isEmpty()?null:publications.staleMessage(staleShifts),revisionShifts);
    }
    /** Turnos con un cambio pendiente en el Borrador que todavía se aplicarán al publicar (los demás vencen). Omite el turno vacío que se cubrió y luego se retiró del Borrador. */
    private List<UUID> revisionShiftIds(PublicationEntities.Revision r){
        return em.createQuery("select e.shiftId from AssignmentRevisionEntry e, ShiftOccurrenceEntity s where e.instanceCountryId=:ic and s.instanceCountryId=:ic "
                +"and e.revisionId=:revision and s.id=e.shiftId and s.required=true and s.startsAt>=:cutoff and (e.employeeId is not null or e.baseEmployeeId is not null) order by s.startsAt",UUID.class)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("revision",r.id).setParameter("cutoff",publications.cutoff(publications.now())).getResultList();
    }
    private AssignmentPlanEntity plan(UUID id){AssignmentPlanEntity p=AssignmentPlanEntity.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();if(p==null)throw new NotFoundException("Plan no encontrado");closeIfExpired(p);return p;}
    /** Segundos que una operación de Asignaciones espera un bloqueo (plan, persona, punto) antes de desistir. */
    @ConfigProperty(name="sgi.assignments.lock-wait-seconds",defaultValue="10") int lockWaitSeconds=10;
    static final String LOCK_BUSY_MESSAGE="Otra operación está modificando o publicando esta semana. Intente de nuevo en unos segundos.";
    /**
     * Bloquea el plan de la semana sin esperar indefinidamente: desde aquí y hasta el fin de la transacción, cualquier
     * espera de bloqueo (plan, personas, puntos) termina a los lockWaitSeconds y responde 409 en lugar de ocupar
     * un hilo y una conexión del pool mientras otro publica.
     */
    private void lockPlan(AssignmentPlanEntity p){
        if(lockWaitSeconds>0)em.createNativeQuery("select set_config('lock_timeout',:t,true)").setParameter("t",lockWaitSeconds+"s").getSingleResult();
        em.refresh(p,LockModeType.PESSIMISTIC_WRITE);
    }
    /** Espera de bloqueo vencida (lock_timeout) o interbloqueo detectado por PostgreSQL: el usuario reintenta. */
    @ServerExceptionMapper({jakarta.persistence.PessimisticLockException.class,jakarta.persistence.LockTimeoutException.class,
        org.hibernate.PessimisticLockException.class,org.hibernate.exception.LockAcquisitionException.class})
    public Response lockWaitExceeded(RuntimeException e){return conflict("SEMANA_OCUPADA",LOCK_BUSY_MESSAGE).getResponse();}
    private void closeIfExpired(AssignmentPlanEntity p){if(!"PUBLISHED".equals(p.status))return;Instant end=p.weekStart.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant();if(Instant.now().isBefore(end))return;p.status="CLOSED";p.closedAt=Instant.now();recordEvent(p,null,null,"ASSIGNMENT_PLAN_CLOSED",null,null,"SYSTEM","Cierre automático al finalizar la semana operativa",Map.of("reason","WEEK_ENDED"));OutboxEvent.of(p.instanceCountryId,"ASSIGNMENT_PLAN",p.id,"ASSIGNMENT_PLAN_CLOSED",json(Map.of("planId",p.id,"reason","WEEK_ENDED"))).persist();}
    private LocalDate parseDate(String value){try{return value==null||value.isBlank()?LocalDate.now(OPERATING_ZONE):LocalDate.parse(value);}catch(Exception e){throw new BadRequestException("weekStart inválido. Use YYYY-MM-DD");}}
    private LocalDate normalizeWeek(LocalDate d){LocalDate base=d==null?LocalDate.now(OPERATING_ZONE):d;return base.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));}
    private double tierMinimum(String tier){return switch(tier==null?"":tier.toUpperCase(Locale.ROOT)){case "IV"->9.5;case "III"->8.5;case "II"->7.5;default->6.5;};}
    private static double roundPct(double v){return Math.round(v*10d)/10d;}
    private static double roundOne(double v){return Math.round(v*10d)/10d;}
    private static String blankToDefault(String v,String d){return v==null||v.isBlank()?d:v.trim();}
    private static String roleLabel(String code){return switch(code){case "AGENTE_SEGURIDAD"->"Agente de Seguridad";case "SUPERVISOR_SEGURIDAD"->"Supervisor de Seguridad";case "MONITOR"->"Monitor";case "ESCOLTA_SEGURIDAD"->"Escolta";default->code;};}
    private static Map<String,Object> assignmentPayload(List<String> warnings,BigDecimal ic,BigDecimal idScore){Map<String,Object> payload=new LinkedHashMap<>();payload.put("warnings",warnings);payload.put("ic",ic);payload.put("idScore",idScore);return payload;}

    private String json(Object value){try{return mapper.writeValueAsString(value);}catch(JsonProcessingException e){throw new InternalServerErrorException("No se pudo serializar auditoría",e);}}
    private List<String> parseWarnings(String value){if(value==null||value.isBlank())return List.of();try{return mapper.readValue(value,mapper.getTypeFactory().constructCollectionType(List.class,String.class));}catch(Exception e){return List.of();}}
    /** Solo un colaborador activo se transfiere: a uno inactivo nadie puede asignarlo en el destino y la transferencia queda pendiente sin sentido. */
    static void requireTransferable(EmployeeOperationalSnapshot employee){
        if(!"ACTIVE".equalsIgnoreCase(employee.employmentStatus))throw conflict("COLABORADOR_INACTIVO","Solo se puede transferir a un colaborador activo. "+employee.fullName+" figura como inactivo en SIC: RRHH.");
    }
    private static WebApplicationException conflict(String code,String message){return new WebApplicationException(Response.status(Response.Status.CONFLICT).entity(Map.of("blocking",true,"problems",List.of(new ValidationProblem(code,message)))).type(MediaType.APPLICATION_JSON).build());}
}
