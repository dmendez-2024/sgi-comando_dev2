package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.assignments.AssignmentPlanEntity;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.assignments.EmployeeUnavailabilitySnapshot;
import com.cajamarca.sgi.comando.assignments.AssignmentRolePolicy;
import com.cajamarca.sgi.comando.assignments.OperationalAssignmentEntity;
import com.cajamarca.sgi.comando.assignments.ShiftOccurrenceEntity;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.execution.*;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.patrols.*;
import com.cajamarca.sgi.comando.storage.*;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.visint.*;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Vista Operación: tareas con foto ejecutadas en el Punto (Hitos de patrulla, Consignas, Bitácora, fotos del puesto del relevo), sus fotos y el veredicto de VISINT. */
@Path("/api/operation") @Produces(MediaType.APPLICATION_JSON)
public class OperationResource {
    public record ReviewSummary(UUID id, String status, String result, boolean simulated) {}
    /** module: PATRULLA | CONSIGNA | BITACORA | RELEVO. group: patrulla / consigna / acreditación / relevo; task: Hito / evidencia / campo / foto del puesto. */
    public record ExecutionRow(UUID id, Instant executedAt, String module, String postCode, String postName, String protocolCode, int protocolVersion,
                               String groupCode, String groupName, String taskCode, String taskName, String employeeName, int captureNo,
                               List<UUID> evidenceIds, List<String> flags, ReviewSummary review) {}
    public record ExecutionCounts(long total, long passed, long failed, long pending, long errorFinal, long withoutReview) {}
    public record ExecutionPage(List<ExecutionRow> items, long total, int page, int size, ExecutionCounts counts) {}
    /** distanceM / radiusM: distancia de la foto al punto de referencia (Hito o consigna con GPS) y radio esperado; null si falta alguna coordenada. Solo informativo. */
    public record EvidenceView(UUID id, Instant capturedAt, Double latitude, Double longitude, String source, List<String> flags, Integer distanceM, Integer radiusM) {}
    public record ReviewDetail(UUID id, String status, String result, String findings, UUID matchedStandardImageId, String reasonCode, String modelVersion,
                               int standardImageVersion, boolean simulated, int attempts, String lastError,
                               Instant createdAt, Instant requestedAt, Instant reviewedAt, Double matchThreshold, Double matchScore,
                               String validationType, String referenceSha256,
                               /** Porte: bloque "uniform" de VISINT (puntos revisados e incumplimientos); null en lo demás. */
                               com.fasterxml.jackson.databind.JsonNode porte) {}
    public record StandardView(UUID id, int position) {}
    public record ExecutionDetail(ExecutionRow row, String observation, Double latitude, Double longitude, String standardNotes, List<EvidenceView> evidences,
                                  List<StandardView> standards, ReviewDetail review) {}
    public record CollaboratorRow(UUID employeeId, String fullName, String roleCode, String postName, Instant lastAt, String source) {}
    /** Persona efectivamente asignada a un turno que está en curso. Se usa solamente al registrar una inasistencia efectiva. */
    public record EffectiveAbsenceCollaborator(UUID assignmentId, UUID shiftId, UUID employeeId, String fullName, String roleCode,
                                               UUID postId, String postCode, String postName, String shiftName,
                                               Instant startsAt, Instant endsAt) {}
    /** Turno futuro ya asignado al agente: si lo elige para cubrir, ese turno se libera (ADELANTO). */
    public record UpcomingShift(UUID assignmentId, UUID shiftId, Instant startsAt, Instant endsAt, String shiftName,
                                String postCode, String postName) {}
    public record ReplacementCandidate(UUID employeeId, String fullName, String roleCode, String mobilePhone,
                                       int group, String lastPoint, String lastPost, List<UpcomingShift> upcoming) {}
    public record CoverageShift(UUID id, Instant startsAt, Instant endsAt, String shiftName, List<ReplacementCandidate> candidates) {}
    public record CoverageOptions(CoverageShift currentShift, List<CoverageShift> nextShifts, boolean currentShiftAllowed, boolean futureShiftAllowed) {}
    /** Puesto de Coordinación (Supervisión o Monitoreo) que se puede elegir al reasignar desde Consola: no tiene Cliente ni Punto. */
    public record CoordinationPostOption(UUID id, String code, String name, String postType, UUID companyId, String company, String companyCode) {}
    private record CollaboratorActivity(UUID employeeId, UUID postId, Instant lastAt, String source) {}

    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject AssignmentRolePolicy rolePolicy;
    @Inject IncidentCoverageRolePolicy coverageRolePolicy;
    @Inject ProgrammedAbsenceCollaborators programmedAbsenceCollaborators;
    @Inject EntityManager em;
    @Inject StorageService storage;
    @Inject StandardImageStore standardImages;
    @Inject FaceReferenceSource faceReferences;
    @Inject com.cajamarca.sgi.comando.settings.EvidenceLocationSettings locationSettings;

    @GET @Path("/executions")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
    public List<ExecutionRow> list(@QueryParam("pointId") UUID pointId, @QueryParam("limit") @DefaultValue("50") int limit) {
        if (pointId == null) throw new BadRequestException("pointId es obligatorio");
        requirePoint(pointId);
        return TaskExecution.<TaskExecution>find("instanceCountryId=?1 and pointId=?2 and executionType<>'RELIEF_UNIFORM_CAPTURED' order by executedAt desc", tenant.instanceCountryId(), pointId)
            .page(0, Math.max(1, Math.min(200, limit))).list().stream().map(this::row).toList();
    }

    @GET @Path("/executions/paged")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
    public ExecutionPage paged(@QueryParam("pointId") UUID pointId, @QueryParam("page") @DefaultValue("0") int page,
                               @QueryParam("size") @DefaultValue("10") int size, @QueryParam("filter") @DefaultValue("all") String filter) {
        if (pointId == null) throw new BadRequestException("pointId es obligatorio");
        requirePoint(pointId);
        int pageSize = Math.max(1, Math.min(200, size));
        int requestedPage = Math.max(0, page);
        String filterSql = executionFilterSql(filter);
        long total = ((Number) em.createNativeQuery("select count(*) from task_execution t where t.instance_country_id=:tenant and t.point_id=:point" + filterSql)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("point", pointId).getSingleResult()).longValue();
        ExecutionCounts counts = executionCounts(pointId);
        int pageCount = Math.max(1, (int) Math.ceil((double) total / pageSize));
        int currentPage = Math.min(requestedPage, pageCount - 1);
        @SuppressWarnings("unchecked") List<TaskExecution> executions = em.createNativeQuery("select t.* from task_execution t where t.instance_country_id=:tenant and t.point_id=:point" + filterSql +
                " order by t.executed_at desc,t.id desc", TaskExecution.class)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("point", pointId)
            .setFirstResult(currentPage * pageSize).setMaxResults(pageSize).getResultList();
        return new ExecutionPage(executions.stream().map(this::row).toList(), total, currentPage, pageSize, counts);
    }

    private ExecutionCounts executionCounts(UUID pointId) {
        Object[] row = (Object[]) em.createNativeQuery("""
            select count(distinct t.id),
                   count(distinct t.id) filter (where r.status='PASSED'),
                   count(distinct t.id) filter (where r.status='FAILED'),
                   count(distinct t.id) filter (where r.status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE')),
                   count(distinct t.id) filter (where r.status='ERROR_FINAL'),
                   count(distinct t.id) filter (where r.id is null)
            from task_execution t
            left join visual_review r on r.task_execution_id=t.id and r.instance_country_id=t.instance_country_id
            where t.instance_country_id=:tenant and t.point_id=:point and t.execution_type<>'RELIEF_UNIFORM_CAPTURED'
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("point", pointId).getSingleResult();
        return new ExecutionCounts(number(row[0]), number(row[1]), number(row[2]), number(row[3]), number(row[4]), number(row[5]));
    }

    private static long number(Object value) { return value == null ? 0L : ((Number) value).longValue(); }

    /** Porte oculto por ahora: sus fotos no salen en Operación. */
    private static final String HIDE_PORTE = " and t.execution_type<>'RELIEF_UNIFORM_CAPTURED'";

    private static String executionFilterSql(String filter) {
        return HIDE_PORTE + switch (filter == null ? "all" : filter.toUpperCase(Locale.ROOT)) {
            case "ALL" -> "";
            case "PASSED", "FAILED", "ERROR_FINAL" -> " and exists (select 1 from visual_review r where r.task_execution_id=t.id and r.instance_country_id=t.instance_country_id and r.status='" + filter.toUpperCase(Locale.ROOT) + "')";
            case "PENDING" -> " and exists (select 1 from visual_review r where r.task_execution_id=t.id and r.instance_country_id=t.instance_country_id and r.status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE'))";
            case "NONE" -> " and not exists (select 1 from visual_review r where r.task_execution_id=t.id and r.instance_country_id=t.instance_country_id)";
            default -> throw new BadRequestException("Filtro de Operación inválido");
        };
    }

    @GET @Path("/points/{pointId}/collaborators")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public List<CollaboratorRow> collaborators(@PathParam("pointId") UUID pointId) {
        requirePoint(pointId);
        Instant now = Instant.now(), from = now.minus(Duration.ofDays(14)), upcomingUntil = now.plus(Duration.ofDays(14));
        List<PostEntity> posts = PostEntity.list("instanceCountryId=?1 and pointId=?2", tenant.instanceCountryId(), pointId);
        if (posts.isEmpty()) return List.of();
        Map<UUID,String> postNames = new HashMap<>();
        for (PostEntity post : posts) postNames.put(post.id, post.name);
        Map<UUID,CollaboratorActivity> latest = new LinkedHashMap<>();

        List<TaskExecution> executions = TaskExecution.list("instanceCountryId=?1 and pointId=?2 and executedAt>=?3 and executedAt<=?4 order by executedAt desc",
                tenant.instanceCountryId(), pointId, from, now);
        for (TaskExecution execution : executions) {
            latest.putIfAbsent(execution.employeeId,
                    new CollaboratorActivity(execution.employeeId, execution.postId, execution.executedAt, "EXECUTION"));
        }

        Set<UUID> postIds = postNames.keySet();
        List<ShiftOccurrenceEntity> shifts = ShiftOccurrenceEntity.list(
                "instanceCountryId=?1 and postId in ?2 and endsAt>=?3 and startsAt<=?4 order by endsAt desc",
                tenant.instanceCountryId(), postIds, from, upcomingUntil);
        if (!shifts.isEmpty()) {
            Map<UUID,ShiftOccurrenceEntity> shiftById = new HashMap<>();
            for (ShiftOccurrenceEntity shift : shifts) shiftById.put(shift.id, shift);
            List<OperationalAssignmentEntity> assignments = OperationalAssignmentEntity.list(
                    "instanceCountryId=?1 and shiftOccurrenceId in ?2 and status<>'REMOVED'",
                    tenant.instanceCountryId(), shiftById.keySet());
            Set<UUID> planIds = new HashSet<>();
            for (OperationalAssignmentEntity assignment : assignments) planIds.add(assignment.assignmentPlanId);
            Set<UUID> publishedPlanIds = new HashSet<>();
            if (!planIds.isEmpty()) {
                List<AssignmentPlanEntity> plans = AssignmentPlanEntity.list("instanceCountryId=?1 and id in ?2", tenant.instanceCountryId(), planIds);
                for (AssignmentPlanEntity plan : plans) if ("PUBLISHED".equals(plan.status) || "CLOSED".equals(plan.status)) publishedPlanIds.add(plan.id);
            }
            assignments.sort(Comparator.comparing((OperationalAssignmentEntity assignment) -> shiftById.get(assignment.shiftOccurrenceId).endsAt).reversed());
            for (OperationalAssignmentEntity assignment : assignments) {
                UUID employeeId = assignment.effectiveEmployeeId();
                if (employeeId == null || !publishedPlanIds.contains(assignment.assignmentPlanId)) continue;
                ShiftOccurrenceEntity shift = shiftById.get(assignment.shiftOccurrenceId);
                String source = shift.startsAt.isAfter(now) ? "UPCOMING_SHIFT" : shift.endsAt.isAfter(now) ? "CURRENT_SHIFT" : "PUBLISHED_SHIFT";
                latest.putIfAbsent(employeeId, new CollaboratorActivity(employeeId, shift.postId, shift.startsAt, source));
            }
        }
        if (latest.isEmpty()) return List.of();
        Map<UUID,EmployeeOperationalSnapshot> people = new HashMap<>();
        List<EmployeeOperationalSnapshot> snapshots = EmployeeOperationalSnapshot.list(
                "instanceCountryId=?1 and employeeId in ?2 order by updatedFromSourceAt desc", tenant.instanceCountryId(), latest.keySet());
        for (EmployeeOperationalSnapshot person : snapshots) people.putIfAbsent(person.employeeId, person);
        return latest.values().stream().map(activity -> {
            EmployeeOperationalSnapshot person = people.get(activity.employeeId);
            String name = person == null ? "Empleado " + activity.employeeId.toString().substring(0, 8) : person.fullName;
            String role = person == null ? "" : person.roleCode;
            return new CollaboratorRow(activity.employeeId, name, role, postNames.getOrDefault(activity.postId, "Puesto"), activity.lastAt, activity.source);
        }).sorted(Comparator.comparing(CollaboratorRow::lastAt).reversed().thenComparing(CollaboratorRow::fullName)).toList();
    }

    /** Solo Inasistencia Programada: un empleado por su turno publicado más próximo en los siguientes 14 días. */
    @GET @Path("/points/{pointId}/programmed-absence-options")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public List<CollaboratorRow> programmedAbsenceOptions(@PathParam("pointId") UUID pointId) {
        requirePoint(pointId);
        return programmedAbsenceCollaborators.list(tenant.instanceCountryId(), pointId, Instant.now());
    }

    /**
     * Lista cerrada para Inasistencia efectiva: no reutiliza el catálogo histórico de colaboradores del Punto.
     * Solo expone la persona efectiva (actual_employee_id si existe) de una asignación publicada cuyo turno está
     * en curso en este instante. El Puesto es obligatorio para evitar atribuir la ausencia a otra cobertura del Punto.
     */
    @GET @Path("/points/{pointId}/effective-absence-options")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public List<EffectiveAbsenceCollaborator> effectiveAbsenceOptions(@PathParam("pointId") UUID pointId, @QueryParam("postId") UUID postId) {
        requirePoint(pointId);
        if (postId == null) throw new BadRequestException("Seleccione un Puesto para consultar la inasistencia efectiva");
        PostEntity post = PostEntity.find("id=?1 and pointId=?2 and instanceCountryId=?3", postId, pointId, tenant.instanceCountryId()).firstResult();
        if (post == null) throw new NotFoundException("Puesto no encontrado en el Punto");
        return effectiveHolders(ShiftOccurrenceEntity.list(
                "instanceCountryId=?1 and postId=?2 and startsAt<=?3 and endsAt>?3 order by startsAt",
                tenant.instanceCountryId(), postId, Instant.now()), post.id, post.code, post.name);
    }

    /** Persona efectiva de cada turno en curso recibido, solo si su plan está publicado. */
    private List<EffectiveAbsenceCollaborator> effectiveHolders(List<ShiftOccurrenceEntity> shifts, UUID postId, String postCode, String postName) {
        if (shifts.isEmpty()) return List.of();
        Map<UUID, ShiftOccurrenceEntity> shiftById = new HashMap<>();
        for (ShiftOccurrenceEntity shift : shifts) shiftById.put(shift.id, shift);

        List<OperationalAssignmentEntity> assignments = OperationalAssignmentEntity.list(
                "instanceCountryId=?1 and shiftOccurrenceId in ?2 and status<>'REMOVED'",
                tenant.instanceCountryId(), shiftById.keySet());
        if (assignments.isEmpty()) return List.of();
        Set<UUID> planIds = new HashSet<>();
        for (OperationalAssignmentEntity assignment : assignments) planIds.add(assignment.assignmentPlanId);
        Set<UUID> publishedPlanIds = new HashSet<>();
        for (AssignmentPlanEntity plan : AssignmentPlanEntity.<AssignmentPlanEntity>list("instanceCountryId=?1 and id in ?2", tenant.instanceCountryId(), planIds))
            if ("PUBLISHED".equals(plan.status) || "CLOSED".equals(plan.status)) publishedPlanIds.add(plan.id);

        Set<UUID> employeeIds = new HashSet<>();
        for (OperationalAssignmentEntity assignment : assignments)
            if (publishedPlanIds.contains(assignment.assignmentPlanId) && assignment.effectiveEmployeeId() != null) employeeIds.add(assignment.effectiveEmployeeId());
        Map<UUID, EmployeeOperationalSnapshot> people = new HashMap<>();
        if (!employeeIds.isEmpty()) for (EmployeeOperationalSnapshot person : EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list(
                "instanceCountryId=?1 and employeeId in ?2 order by updatedFromSourceAt desc", tenant.instanceCountryId(), employeeIds))
            people.putIfAbsent(person.employeeId, person);

        return assignments.stream()
                .filter(assignment -> publishedPlanIds.contains(assignment.assignmentPlanId) && assignment.effectiveEmployeeId() != null)
                .map(assignment -> {
                    ShiftOccurrenceEntity shift = shiftById.get(assignment.shiftOccurrenceId);
                    EmployeeOperationalSnapshot person = people.get(assignment.effectiveEmployeeId());
                    String name = person == null ? "Empleado " + assignment.effectiveEmployeeId().toString().substring(0, 8) : person.fullName;
                    String role = person == null ? "" : person.roleCode;
                    return new EffectiveAbsenceCollaborator(assignment.id, shift.id, assignment.effectiveEmployeeId(), name, role,
                            postId, postCode, postName, shift.shiftName, shift.startsAt, shift.endsAt);
                })
                .sorted(Comparator.comparing(EffectiveAbsenceCollaborator::startsAt).thenComparing(EffectiveAbsenceCollaborator::fullName))
                .toList();
    }

    @GET @Path("/points/{pointId}/coverage-options")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public CoverageOptions coverageOptions(@PathParam("pointId") UUID pointId, @QueryParam("postId") UUID postId,
                                           @QueryParam("shiftId") UUID currentShiftId,
                                           @QueryParam("employeeId") UUID absentEmployeeId) {
        requirePoint(pointId);
        if (postId == null) throw new BadRequestException("Seleccione un Puesto para consultar la cobertura");
        PostEntity post = PostEntity.find("id=?1 and pointId=?2 and instanceCountryId=?3", postId, pointId, tenant.instanceCountryId()).firstResult();
        if (post == null) throw new NotFoundException("Puesto no encontrado en el Punto");
        PointEntity point = PointEntity.findById(pointId);
        Instant now = Instant.now();
        return coverage(ShiftOccurrenceEntity.list(
                "instanceCountryId=?1 and postId=?2 and endsAt>?3 and startsAt<?4 order by startsAt, id",
                tenant.instanceCountryId(), postId, now, now.plus(Duration.ofDays(30))), now, currentShiftId, absentEmployeeId,
                point.companyId, pointId, postId, null);
    }

    /**
     * Puestos de Coordinación activos de las Compañías del usuario, para reasignar a un supervisor o a un monitor. Un Puesto
     * de Supervisión sin Ruta publicada no se ofrece: Asignaciones tampoco lo deja cubrir.
     */
    @GET @Path("/coordination-posts")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    @SuppressWarnings("unchecked")
    public List<CoordinationPostOption> coordinationPosts() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        List<Object[]> rows = em.createNativeQuery("""
                select cp.id, cp.code, cp.name, cp.post_type, cp.company_id, c.name company, c.code company_code
                from coordination_post cp
                join company c on c.id=cp.company_id and c.instance_country_id=cp.instance_country_id
                where cp.instance_country_id=:tenant and cp.status='ACTIVE' and cp.company_id in (:companies)
                  and (cp.post_type<>'SUPERVISION' or exists(select 1 from supervision_route r
                    join supervision_route_point rp on rp.route_id=r.id and rp.instance_country_id=r.instance_country_id
                    where r.instance_country_id=cp.instance_country_id and r.coordination_post_id=cp.id and r.status='ACTIVE'))
                order by c.name, cp.code, cp.id""")
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies).getResultList();
        return rows.stream().map(r -> new CoordinationPostOption(asUuid(r[0]), (String) r[1], (String) r[2], (String) r[3],
                asUuid(r[4]), (String) r[5], (String) r[6])).toList();
    }

    /** Inasistencia programada en un Puesto de Coordinación: sus personas con turno publicado en los siguientes 14 días. */
    @GET @Path("/coordination-posts/{id}/programmed-absence-options")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public List<CollaboratorRow> coordinationProgrammedAbsenceOptions(@PathParam("id") UUID id) {
        coordinationPost(id);
        return programmedAbsenceCollaborators.listCoordination(tenant.instanceCountryId(), id, Instant.now());
    }

    /** Inasistencia efectiva en un Puesto de Coordinación: quien está asignado ahora al turno en curso. */
    @GET @Path("/coordination-posts/{id}/effective-absence-options")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public List<EffectiveAbsenceCollaborator> coordinationEffectiveAbsenceOptions(@PathParam("id") UUID id) {
        CoordinationPost post = coordinationPost(id);
        return effectiveHolders(ShiftOccurrenceEntity.list(
                "instanceCountryId=?1 and coordinationPostId=?2 and startsAt<=?3 and endsAt>?3 order by startsAt",
                tenant.instanceCountryId(), id, Instant.now()), post.id, post.code, post.name);
    }

    /** Turnos y reemplazos de un Puesto de Coordinación. Solo ofrece el cargo del Puesto: supervisores o monitores. */
    @GET @Path("/coordination-posts/{id}/coverage-options")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public CoverageOptions coordinationCoverageOptions(@PathParam("id") UUID id, @QueryParam("shiftId") UUID currentShiftId,
                                                       @QueryParam("employeeId") UUID absentEmployeeId) {
        CoordinationPost post = coordinationPost(id);
        Instant now = Instant.now();
        return coverage(ShiftOccurrenceEntity.list(
                "instanceCountryId=?1 and coordinationPostId=?2 and required=true and endsAt>?3 and startsAt<?4 order by startsAt, id",
                tenant.instanceCountryId(), id, now, now.plus(Duration.ofDays(30))), now, currentShiftId, absentEmployeeId,
                post.companyId, null, null, rolePolicy.coordinationRequiredRole(post.postType));
    }

    private CoordinationPost coordinationPost(UUID id) {
        CoordinationPost post = CoordinationPost.find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId()).firstResult();
        if (post == null) throw new NotFoundException("Puesto de Coordinación no encontrado");
        scope.requireCompanyForCompanyRoles(post.companyId);
        return post;
    }

    /**
     * Turno en curso y próximos turnos de un Puesto, con quienes los pueden cubrir. En Coordinación no hay Punto ni Puesto de
     * cliente ({@code pointId} y {@code postId} nulos) y solo se ofrece el cargo que pide el Puesto ({@code requiredRole}).
     */
    private CoverageOptions coverage(List<ShiftOccurrenceEntity> targetShifts, Instant now, UUID currentShiftId, UUID absentEmployeeId,
                                     UUID companyId, UUID pointId, UUID postId, String requiredRole) {
        ShiftOccurrenceEntity current = currentShift(targetShifts, now, currentShiftId);
        boolean currentShiftAllowed=coverageRolePolicy.canCoverCurrentShift();
        boolean futureShiftAllowed=coverageRolePolicy.canCoverFutureShift();
        List<ShiftOccurrenceEntity> upcomingShifts = targetShifts.stream().filter(s -> s.startsAt.isAfter(now)).toList();
        // Inasistencia programada: con turnos simultáneos en el Puesto, los "próximos dos" son los de la persona ausente.
        if (absentEmployeeId != null) {
            Set<UUID> own = publishedShiftsOf(absentEmployeeId, upcomingShifts);
            upcomingShifts = upcomingShifts.stream().filter(s -> own.contains(s.id)).toList();
        }
        List<ShiftOccurrenceEntity> next = futureShiftAllowed ? upcomingShifts.stream().limit(2).toList() : List.of();
        List<ShiftOccurrenceEntity> targets = new ArrayList<>();
        if (current != null && currentShiftAllowed) targets.add(current);
        targets.addAll(next);
        if (targets.isEmpty()) return new CoverageOptions(null, List.of(), currentShiftAllowed, futureShiftAllowed);

        Instant windowStart = targets.stream().map(s -> s.startsAt).min(Instant::compareTo).orElse(now).minus(Duration.ofDays(7));
        Instant windowEnd = targets.stream().map(s -> s.endsAt).max(Instant::compareTo).orElse(now).plus(Duration.ofDays(7));
        List<ShiftOccurrenceEntity> windowShifts = ShiftOccurrenceEntity.list(
                "instanceCountryId=?1 and startsAt<?2 and endsAt>?3",
                tenant.instanceCountryId(), windowEnd, windowStart);
        Map<UUID,ShiftOccurrenceEntity> shiftById = new HashMap<>();
        for (ShiftOccurrenceEntity shift : windowShifts) shiftById.put(shift.id, shift);
        List<OperationalAssignmentEntity> assignments = windowShifts.isEmpty() ? List.of() : OperationalAssignmentEntity.list(
                "instanceCountryId=?1 and shiftOccurrenceId in ?2 and status<>'REMOVED'",
                tenant.instanceCountryId(), shiftById.keySet());
        Set<UUID> planIds = new HashSet<>();
        for (OperationalAssignmentEntity a : assignments) planIds.add(a.assignmentPlanId);
        Set<UUID> published = new HashSet<>();
        Set<UUID> releasable = new HashSet<>();
        if (!planIds.isEmpty()) for (AssignmentPlanEntity p : AssignmentPlanEntity.<AssignmentPlanEntity>list(
                "instanceCountryId=?1 and id in ?2", tenant.instanceCountryId(), planIds))
            if ("PUBLISHED".equals(p.status) || "CLOSED".equals(p.status)) {
                published.add(p.id);
                if ("PUBLISHED".equals(p.status)) releasable.add(p.id);
            }

        List<EmployeeOperationalSnapshot> snapshots = EmployeeOperationalSnapshot.list(
                "instanceCountryId=?1 and companyId=?2 and employmentStatus='ACTIVE' order by updatedFromSourceAt desc",
                tenant.instanceCountryId(), companyId);
        Map<UUID,EmployeeOperationalSnapshot> employees = new LinkedHashMap<>();
        for (EmployeeOperationalSnapshot employee : snapshots)
            if (rolePolicy.isAssignable(employee.roleCode) && (requiredRole == null || rolePolicy.matchesRequiredRole(requiredRole, employee.roleCode)))
                employees.putIfAbsent(employee.employeeId, employee);
        List<EmployeeUnavailabilitySnapshot> unavailable = employees.isEmpty() ? List.of() : EmployeeUnavailabilitySnapshot.list(
                "instanceCountryId=?1 and employeeId in ?2 and sourceStatus='ACTIVE' and startsAt<?3 and endsAt>?4",
                tenant.instanceCountryId(), employees.keySet(), windowEnd, windowStart);

        // La prelación se basa en la última asignación publicada, no en personas DEMO. Los turnos de Puestos de
        // Coordinación no tienen post_id: no forman parte de la prelación de cobertura de un Puesto operativo.
        @SuppressWarnings("unchecked")
        List<Object[]> lastPostRows = employees.isEmpty() ? List.of() : em.createNativeQuery("""
                select distinct on (coalesce(a.actual_employee_id,a.employee_id)) coalesce(a.actual_employee_id,a.employee_id), sh.post_id
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                     and ap.status in ('PUBLISHED','CLOSED')
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                where a.instance_country_id=:tenant and a.status<>'REMOVED' and sh.post_id is not null
                  and coalesce(a.actual_employee_id,a.employee_id) is not null
                order by coalesce(a.actual_employee_id,a.employee_id), a.assigned_at desc
                """).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        Map<UUID,UUID> lastPostIds = new HashMap<>();
        for (Object[] row : lastPostRows) {
            UUID employeeId = asUuid(row[0]);
            if (employees.containsKey(employeeId)) lastPostIds.put(employeeId, asUuid(row[1]));
        }
        Map<UUID,PostEntity> posts = new HashMap<>();
        if (!lastPostIds.isEmpty())
            for (PostEntity p : PostEntity.<PostEntity>list("id in ?1", new HashSet<>(lastPostIds.values()))) posts.put(p.id, p);
        Map<UUID,PostEntity> lastPost = new HashMap<>();
        lastPostIds.forEach((employeeId, id) -> { PostEntity p = posts.get(id); if (p != null) lastPost.put(employeeId, p); });
        Map<UUID,PointEntity> points = new HashMap<>();
        Set<UUID> pointIds = new HashSet<>();
        for (PostEntity p : lastPost.values()) pointIds.add(p.pointId);
        if (!pointIds.isEmpty()) for (PointEntity p : PointEntity.<PointEntity>list("id in ?1", pointIds)) points.put(p.id, p);

        Map<UUID,List<EmployeeUnavailabilitySnapshot>> unavailableByEmployee = new HashMap<>();
        for (EmployeeUnavailabilitySnapshot u : unavailable) unavailableByEmployee.computeIfAbsent(u.employeeId, k -> new ArrayList<>()).add(u);
        Map<UUID,List<OperationalAssignmentEntity>> assignmentsByEmployee = new HashMap<>();
        for (OperationalAssignmentEntity a : assignments)
            if (a.effectiveEmployeeId() != null) assignmentsByEmployee.computeIfAbsent(a.effectiveEmployeeId(), k -> new ArrayList<>()).add(a);

        Map<UUID,CoverageShift> options = new HashMap<>();
        for (ShiftOccurrenceEntity target : targets) {
            // Regla de descanso para cualquier horario y duración (CoverageRestRule): sin cruce con la jornada cubierta, con
            // descanso previo igual a la duración de su último turno y descanso posterior igual a la duración de la jornada
            // cubierta. En la efectiva la jornada cubierta va desde ahora (incorporación del reemplazo) hasta el fin.
            Instant incorporation = CoverageRestRule.incorporation(target.startsAt, now);
            List<ReplacementCandidate> candidates = new ArrayList<>();
            for (EmployeeOperationalSnapshot employee : employees.values()) {
                UUID employeeId = employee.employeeId;
                if (unavailableByEmployee.getOrDefault(employeeId, List.of()).stream().anyMatch(u ->
                        overlaps(u.startsAt, u.endsAt, target.startsAt, target.endsAt))) continue;
                List<CoverageRestRule.Shift> ownShifts = new ArrayList<>();
                Map<UUID,ShiftOccurrenceEntity> shiftOfAssignment = new HashMap<>();
                for (OperationalAssignmentEntity a : assignmentsByEmployee.getOrDefault(employeeId, List.of())) {
                    ShiftOccurrenceEntity s = shiftById.get(a.shiftOccurrenceId);
                    if (s == null || !published.contains(a.assignmentPlanId)) continue;
                    shiftOfAssignment.put(a.id, s);
                    ownShifts.add(new CoverageRestRule.Shift(a.id, s.startsAt, s.endsAt,
                            releasable.contains(a.assignmentPlanId) && s.postId != null));
                }
                CoverageRestRule.Result rest = CoverageRestRule.evaluate(incorporation, target.endsAt, ownShifts);
                if (!rest.selectable()) continue;
                PostEntity prior = lastPost.get(employeeId);
                PointEntity priorPoint = prior == null ? null : points.get(prior.pointId);
                int group = prior != null && prior.id.equals(postId) ? 1 : prior != null && prior.pointId.equals(pointId) ? 2 : 3;
                // ADELANTO: el único turno suyo dentro del descanso posterior; queda liberado si se le elige.
                List<UpcomingShift> upcoming = List.of();
                if (rest.released() != null) {
                    ShiftOccurrenceEntity s = shiftOfAssignment.get(rest.released().assignmentId());
                    PostEntity p = posts.computeIfAbsent(s.postId, id -> PostEntity.findById(id));
                    upcoming = List.of(new UpcomingShift(rest.released().assignmentId(), s.id, s.startsAt, s.endsAt, s.shiftName,
                            p == null ? "" : p.code, p == null ? "" : p.name));
                }
                candidates.add(new ReplacementCandidate(employeeId, employee.fullName, employee.roleCode, employee.mobilePhone, group,
                        priorPoint == null ? "" : priorPoint.name, prior == null ? "" : prior.name, upcoming));
            }
            // Mismo orden de siempre (Puesto, Punto, Compañía); dentro de cada grupo primero los libres y luego los ADELANTO.
            candidates.sort(Comparator.comparingInt(ReplacementCandidate::group)
                    .thenComparingInt(c -> c.upcoming().isEmpty() ? 0 : 1).thenComparing(ReplacementCandidate::fullName));
            options.put(target.id, new CoverageShift(target.id, target.startsAt, target.endsAt, target.shiftName, candidates));
        }
        return new CoverageOptions(current == null || !currentShiftAllowed ? null : options.get(current.id), next.stream().map(s -> options.get(s.id)).toList(), currentShiftAllowed, futureShiftAllowed);
    }

    /**
     * Turno en curso a cubrir. Un Puesto puede tener varios turnos simultáneos (uno por guardia): con shiftId se usa
     * exactamente el turno de la persona ausente (null si ya no está en curso); sin él, se prefiere el que tiene una
     * asignación vigente en vez de tomar uno al azar entre los que empezaron a la misma hora.
     */
    private ShiftOccurrenceEntity currentShift(List<ShiftOccurrenceEntity> shifts, Instant now, UUID shiftId) {
        List<ShiftOccurrenceEntity> inProgress = shifts.stream().filter(s -> !s.startsAt.isAfter(now)).toList();
        if (shiftId != null) return inProgress.stream().filter(s -> s.id.equals(shiftId)).findFirst().orElse(null);
        if (inProgress.size() <= 1) return inProgress.isEmpty() ? null : inProgress.getFirst();
        Set<UUID> staffed = new HashSet<>(OperationalAssignmentEntity.<OperationalAssignmentEntity>list(
                "instanceCountryId=?1 and shiftOccurrenceId in ?2 and status<>'REMOVED'",
                tenant.instanceCountryId(), inProgress.stream().map(s -> s.id).toList())
                .stream().map(a -> a.shiftOccurrenceId).toList());
        return inProgress.stream().filter(s -> staffed.contains(s.id)).findFirst().orElse(inProgress.getFirst());
    }

    /** Turnos (de la lista dada) en los que la persona figura como asignada en un plan PUBLICADO, igual que en programmed-absence-options. */
    private Set<UUID> publishedShiftsOf(UUID employeeId, List<ShiftOccurrenceEntity> shifts) {
        if (shifts.isEmpty()) return Set.of();
        List<OperationalAssignmentEntity> own = OperationalAssignmentEntity.<OperationalAssignmentEntity>list(
                "instanceCountryId=?1 and shiftOccurrenceId in ?2 and status<>'REMOVED'",
                tenant.instanceCountryId(), shifts.stream().map(s -> s.id).toList())
                .stream().filter(a -> employeeId.equals(a.effectiveEmployeeId())).toList();
        if (own.isEmpty()) return Set.of();
        Set<UUID> publishedPlans = new HashSet<>(AssignmentPlanEntity.<AssignmentPlanEntity>list(
                "instanceCountryId=?1 and id in ?2 and status='PUBLISHED'",
                tenant.instanceCountryId(), own.stream().map(a -> a.assignmentPlanId).collect(java.util.stream.Collectors.toSet()))
                .stream().map(p -> p.id).toList());
        return own.stream().filter(a -> publishedPlans.contains(a.assignmentPlanId))
                .map(a -> a.shiftOccurrenceId).collect(java.util.stream.Collectors.toSet());
    }

    /** VISINT Porte: puntos revisados e incumplimientos de la revisión; también lo consulta el monitorista en Consola. */
    @GET @Path("/executions/{id}/porte")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public com.fasterxml.jackson.databind.JsonNode porteDetail(@PathParam("id") UUID id) {
        TaskExecution x = execution(id);
        VisualReview r = VisualReview.find("taskExecutionId", x.id).firstResult();
        com.fasterxml.jackson.databind.JsonNode detail = r == null ? null : porte(r);
        if (detail == null) throw new NotFoundException("La ejecución no tiene detalle de porte");
        return detail;
    }

    @GET @Path("/executions/{id}")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
    public ExecutionDetail detail(@PathParam("id") UUID id) {
        TaskExecution x = execution(id);
        VisualReview r = VisualReview.find("taskExecutionId", x.id).firstResult();
        double[] ref = reference(x);
        // Distancia y radio con que se evaluó la foto al recibirla; si no quedaron guardados (fotos anteriores), se calculan con la referencia actual.
        List<EvidenceView> photos = photos(x.id).stream().map(o -> new EvidenceView(o.id, o.capturedAt, o.latitude, o.longitude, o.source, flags(o.flags),
            o.referenceDistanceM != null ? o.referenceDistanceM
                : ref == null || o.latitude == null || o.longitude == null ? null : (Integer) (int) Math.round(com.cajamarca.sgi.comando.operator.GeoDistance.meters(o.latitude, o.longitude, ref[0], ref[1])),
            o.referenceRadiusM != null ? o.referenceRadiusM : ref == null ? null : (Integer) (int) ref[2])).toList();
        List<StandardView> standards = r != null ? VisualReviewStandard.of(r.id).stream().map(s -> new StandardView(s.standardImageId, s.position)).toList()
            : StandardReferenceImage.of(x.targetType, x.targetId).stream().map(i -> new StandardView(i.id, i.position)).toList();
        return new ExecutionDetail(row(x), x.observation, x.latitude, x.longitude, standardNotes(x), photos, standards, r == null ? null : detail(r));
    }

    @GET @Path("/evidences/{id}/content")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
    public Response evidence(@PathParam("id") UUID id) {
        EvidenceObject o = EvidenceObject.find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId()).firstResult();
        if (o == null) throw new NotFoundException("Foto no encontrada");
        List<?> exec = em.createNativeQuery("select task_execution_id from task_execution_evidence where evidence_id=:e").setParameter("e", id).getResultList();
        if (exec.isEmpty()) throw new NotFoundException("Foto no asociada a una ejecución");
        execution((UUID) exec.get(0));
        return Response.ok(storage.read(o.bucket, o.objectKey)).type(o.contentType).header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").build();
    }

    /** Foto estándar enviada a VISINT (snapshot de la revisión); si el Hito no tenía VISINT, la actual del Hito. */
    @GET @Path("/executions/{id}/standards/{standardId}")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
    public Response standard(@PathParam("id") UUID id, @PathParam("standardId") UUID standardId) {
        TaskExecution x = execution(id);
        VisualReview r = VisualReview.find("taskExecutionId", x.id).firstResult();
        if (r != null) {
            VisualReviewStandard s = VisualReviewStandard.find("reviewId=?1 and standardImageId=?2", r.id, standardId).firstResult();
            if (s == null) throw new NotFoundException("Foto estándar no encontrada");
            return Response.ok(storage.read(s.bucket, s.objectKey)).type(s.contentType).build();
        }
        StandardReferenceImage i = StandardReferenceImage.find("id=?1 and targetType=?2 and targetId=?3", standardId, x.targetType, x.targetId).firstResult();
        if (i == null) throw new NotFoundException("Foto estándar no encontrada");
        return Response.ok(standardImages.read(i.objectKey, null)).type(i.contentType).build();
    }

    /**
     * Rostro del agente (VISINT FACE): su foto en DHO, que es la referencia de la comparación. No se guarda en SGI Comando:
     * se consulta a DHO en cada apertura y no se cachea. La revisión conserva la huella (referenceSha256) de la foto que se envió,
     * para saber si la de hoy es la misma.
     */
    @GET @Path("/executions/{id}/face-reference")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public Response faceReference(@PathParam("id") UUID id) {
        TaskExecution x = execution(id);
        VisualReview r = VisualReview.find("taskExecutionId", x.id).firstResult();
        if (r == null || !ValidationType.FACE.equals(r.validationType) || r.referenceEmployeeId == null)
            throw new NotFoundException("La ejecución no tiene validación de rostro");
        VisintPort.InlineRef ref;
        try { ref = faceReferences.reference(tenant.instanceCountryId(), r.referenceEmployeeId); }
        catch (FaceReferenceSource.MissingReferenceException e) { throw new NotFoundException(e.getMessage()); }
        catch (VisintUnavailableException e) { throw new ServiceUnavailableException(e.getMessage()); }
        return Response.ok(ref.content()).type(ref.contentType())
            .header(HttpHeaders.CACHE_CONTROL, "private, no-store").header("X-Content-Type-Options", "nosniff").build();
    }

    @POST @Path("/visual-reviews/{id}/retry") @Transactional
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
    public ReviewDetail retry(@PathParam("id") UUID id) {
        VisualReview r = VisualReview.find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId()).firstResult();
        if (r == null) throw new NotFoundException("Revisión no encontrada");
        execution(r.taskExecutionId);
        if (!Set.of("ERROR_RETRYABLE", "ERROR_FINAL").contains(r.status)) throw new ClientErrorException("Solo se reintentan revisiones con error", 409);
        // FACE no usa fotos estándar: su referencia (foto de DHO) se vuelve a consultar al reintentar.
        if (!Set.of(ValidationType.FACE, ValidationType.UNIFORM).contains(r.validationType) && VisualReviewStandard.count("reviewId", r.id) == 0)
            throw new ClientErrorException("La revisión no tiene fotos estándar", 409);
        r.status = "QUEUED_FOR_VISINT";
        r.attempts = 0;
        r.nextAttemptAt = Instant.now();
        r.lastError = null;
        r.result = null;
        r.matchedStandardImageId = null;
        r.reasonCode = null;
        r.qualityValid = null; r.qualityScore = null; r.matchCompatible = null; r.matchScore = null;
        return detail(r);
    }

    /** Etiquetas por módulo: protocolo (código, versión), grupo (código, nombre) y tarea (código, nombre). */
    private static final Map<String,String[]> LABELS = Map.of(
        StandardReferenceImage.PATROL_CHECKPOINT, new String[]{"PATRULLA", """
            select pp.code, pp.version_no, pd.code, pd.name, pc.code, pc.name from patrol_checkpoint pc
            join patrol_definition pd on pd.id=pc.patrol_definition_id join patrol_protocol pp on pp.id=pd.protocol_id where pc.id=:t"""},
        StandardReferenceImage.CONSIGNMENT_EVIDENCE, new String[]{"CONSIGNA", """
            select cp.code, cp.version_no, c.code, c.title, 'E' || ce.sort_order, ce.name from consignment_evidence ce
            join consignment c on c.id=ce.consignment_id join consignment_protocol cp on cp.id=c.protocol_id where ce.id=:t"""},
        StandardReferenceImage.LOGBOOK_FIELD, new String[]{"BITACORA", """
            select lp.code, lp.version_no, a.code, lp.name, f.section, f.name from logbook_protocol_field f
            join logbook_protocol lp on lp.id=f.protocol_id left join logbook_accreditation a on a.id=f.accreditation_id where f.id=:t"""});

    @SuppressWarnings("unchecked")
    /** Fila de la ejecución (módulo, Puesto, tarea, agente y revisión); también la usa Consola para las excepciones de VISINT. */
    public ExecutionRow row(TaskExecution x) {
        Object[] who = (Object[]) em.createNativeQuery("""
            select po.code, po.name, e.full_name from task_execution t join post po on po.id=t.post_id
            left join employee_operational_snapshot e on e.employee_id=t.employee_id and e.instance_country_id=t.instance_country_id where t.id=:id""")
            .setParameter("id", x.id).getSingleResult();
        boolean face = com.cajamarca.sgi.comando.operator.ReliefFaceReviews.TYPE.equals(x.executionType);
        boolean uniform = com.cajamarca.sgi.comando.operator.ReliefUniformReviews.TYPE.equals(x.executionType);
        boolean relief = face || uniform || com.cajamarca.sgi.comando.operator.ReliefStationReviews.TYPE.equals(x.executionType);
        String[] label = relief ? new String[]{"RELEVO", null} : LABELS.get(x.targetType);
        List<Object[]> found = label == null || relief ? List.of() : em.createNativeQuery(label[1]).setParameter("t", x.targetId).getResultList();
        Object[] m = found.isEmpty() ? new Object[6] : found.get(0);
        if (face) {
            m = new Object[]{"Relevo", 0, null, "Rostro del agente", "R", "Rostro del agente entrante"};
        } else if (uniform) {
            m = new Object[]{"Relevo", 0, null, "Porte del agente", "P", "Uniforme del agente entrante"};
        } else if (relief) {
            String[] station = com.cajamarca.sgi.comando.operator.ReliefStationReviews.station(x, em);
            m = new Object[]{"Relevo", 0, null, "Fotos del puesto", station[0], station[1]};
        }
        List<EvidenceObject> photos = photos(x.id);
        Set<String> flags = new TreeSet<>();
        photos.forEach(o -> flags.addAll(flags(o.flags)));
        VisualReview r = VisualReview.find("taskExecutionId", x.id).firstResult();
        return new ExecutionRow(x.id, x.executedAt, label == null ? x.targetType : label[0], (String) who[0], (String) who[1],
            (String) m[0], m[1] == null ? x.protocolVersionNo : ((Number) m[1]).intValue(), (String) m[2], (String) m[3], (String) m[4], (String) m[5],
            who[2] == null ? x.username : (String) who[2], x.captureNo, photos.stream().map(o -> o.id).toList(), List.copyOf(flags),
            r == null ? null : new ReviewSummary(r.id, r.status, r.result, r.simulated));
    }

    private static String standardNotes(TaskExecution x) {
        return switch (x.targetType) {
            case StandardReferenceImage.PATROL_CHECKPOINT -> { PatrolCheckpoint cp = PatrolCheckpoint.findById(x.targetId); yield cp == null ? null : cp.standardImageNotes; }
            case StandardReferenceImage.CONSIGNMENT_EVIDENCE -> {
                com.cajamarca.sgi.comando.consignments.ConsignmentEvidence e = com.cajamarca.sgi.comando.consignments.ConsignmentEvidence.findById(x.targetId);
                yield e == null ? null : e.standardImageNotes;
            }
            case StandardReferenceImage.LOGBOOK_FIELD -> {
                com.cajamarca.sgi.comando.bitacora.LogbookProtocolField f = com.cajamarca.sgi.comando.bitacora.LogbookProtocolField.findById(x.targetId);
                yield f == null ? null : f.standardImageNotes;
            }
            case StandardReferenceImage.POST_CONFIG -> {
                com.cajamarca.sgi.comando.postconfig.PostOperationalConfig c = com.cajamarca.sgi.comando.postconfig.PostOperationalConfig.find("postId=?1 and instanceCountryId=?2", x.postId, x.instanceCountryId).firstResult();
                yield c == null ? null : c.visualTitle;
            }
            default -> null;
        };
    }

    /** Punto de referencia de la tarea: [latitud, longitud, radio en m] del Hito, de la consigna en modo GPS o del Puesto (Bitácora, Relevo); null si no tiene. */
    private double[] reference(TaskExecution x) {
        if (StandardReferenceImage.PATROL_CHECKPOINT.equals(x.targetType)) {
            PatrolCheckpoint cp = PatrolCheckpoint.findById(x.targetId);
            return cp == null || cp.latitude == null || cp.longitude == null ? null : new double[]{cp.latitude, cp.longitude, locationSettings.radiusFor(cp.radiusM, x.instanceCountryId)};
        }
        if (StandardReferenceImage.CONSIGNMENT_EVIDENCE.equals(x.targetType)) {
            com.cajamarca.sgi.comando.consignments.ConsignmentEvidence e = com.cajamarca.sgi.comando.consignments.ConsignmentEvidence.findById(x.targetId);
            com.cajamarca.sgi.comando.consignments.Consignment c = e == null ? null : com.cajamarca.sgi.comando.consignments.Consignment.findById(e.consignmentId);
            return c == null || !"GPS".equals(c.expectedLocationMode) || c.expectedLatitude == null || c.expectedLongitude == null ? null : new double[]{c.expectedLatitude, c.expectedLongitude, locationSettings.radiusFor(c.expectedRadiusM, x.instanceCountryId)};
        }
        // Bitácora y fotos del puesto del relevo: la referencia es la ubicación del Puesto.
        if (StandardReferenceImage.LOGBOOK_FIELD.equals(x.targetType) || StandardReferenceImage.POST_CONFIG.equals(x.targetType)) {
            return locationSettings.postReference(x.instanceCountryId, x.postId);
        }
        return null;
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    static com.fasterxml.jackson.databind.JsonNode porte(VisualReview r) {
        if (r.detailJson == null || r.detailJson.isBlank()) return null;
        try { return JSON.readTree(r.detailJson); } catch (Exception e) { return null; }
    }

    private ReviewDetail detail(VisualReview r) {
        return new ReviewDetail(r.id, r.status, r.result, r.findings, r.matchedStandardImageId, r.reasonCode, r.modelVersion, r.standardImageVersion, r.simulated, r.attempts, r.lastError, r.createdAt, r.requestedAt, r.reviewedAt, r.matchThreshold, r.matchScore,
            ValidationType.of(r.validationType), r.referenceSha256 == null ? null : r.referenceSha256.trim(), porte(r));
    }

    @SuppressWarnings("unchecked")
    private List<EvidenceObject> photos(UUID executionId) {
        List<UUID> ids = em.createNativeQuery("select evidence_id from task_execution_evidence where task_execution_id=:t order by sort_order")
            .setParameter("t", executionId).getResultList();
        return ids.stream().map(eid -> (EvidenceObject) EvidenceObject.findById(eid)).toList();
    }

    private TaskExecution execution(UUID id) {
        TaskExecution x = TaskExecution.find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId()).firstResult();
        if (x == null) throw new NotFoundException("Ejecución no encontrada");
        requirePoint(x.pointId);
        return x;
    }

    private void requirePoint(UUID pointId) {
        PointEntity p = PointEntity.find("id=?1 and instanceCountryId=?2", pointId, tenant.instanceCountryId()).firstResult();
        if (p == null) throw new NotFoundException("Punto no encontrado");
        scope.requireCompany(p.companyId);
    }

    private static UUID asUuid(Object value) {
        return value == null ? null : value instanceof UUID u ? u : UUID.fromString(value.toString());
    }

    private static boolean overlaps(Instant start, Instant end, Instant otherStart, Instant otherEnd) {
        return start.isBefore(otherEnd) && end.isAfter(otherStart);
    }

    private static List<String> flags(String csv) { return csv == null || csv.isBlank() ? List.of() : List.of(csv.split(",")); }
}
