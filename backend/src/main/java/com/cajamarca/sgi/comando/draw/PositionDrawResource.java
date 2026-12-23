package com.cajamarca.sgi.comando.draw;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import io.quarkus.security.identity.SecurityIdentity;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Configuración de los sorteos por grupo de puestos (Servicios → Puestos) y consulta de resultados (Asignaciones).
 * No existe ningún endpoint para ejecutar, repetir ni deshacer un sorteo: lo hace solo el programador.
 * Un grupo es de una sola Compañía, así que el permiso sobre esa Compañía cubre todos sus puntos.
 */
@Path("/api/position-draws")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
public class PositionDrawResource {
    public record PointGroups(boolean canEdit, List<PositionDrawGroupService.GroupDto> groups,
                              List<PositionDrawGroupService.GroupDto> withoutPosts) {}
    public record CreateRequest(UUID contextPointId, String name, List<UUID> postIds) {}
    public record UpdateRequest(UUID contextPointId, Integer expectedVersion, String name, List<UUID> postIds) {}
    public record EnabledRequest(UUID contextPointId, Integer expectedVersion, Boolean enabled, String reason) {}
    public record EntryDto(UUID employeeId, String employeeName, UUID fromPostId, String fromPostName, UUID toPostId, String toPostName,
                           UUID fromShiftId, UUID toShiftId, UUID assignmentId, Instant fromStartsAt, Instant startsAt, Instant endsAt, String shiftName,
                           String fromPointName, String toPointName) {}
    public record DrawDto(UUID id, UUID pointId, String pointName, String relevoKey, String status, String reason, Instant executedAt,
                          Instant relevoStartsAt, List<EntryDto> entries, UUID groupId, String groupName,
                          List<PositionDrawService.Omission> omitted) {}

    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject AssignmentScopeService scope;
    @Inject PositionDrawGroupService groups;
    @Inject PositionDrawService service;

    /** Sorteos, activos o no, que incluyen al menos un puesto del punto; aparte, los del cliente que quedaron sin puestos. */
    @GET @Path("/points/{pointId}/groups")
    public PointGroups byPoint(@PathParam("pointId") UUID pointId) {
        PointEntity point = readablePoint(pointId);
        return new PointGroups(scope.canEditCompany(point.companyId), groups.forPoint(point), groups.withoutPosts(point));
    }

    /** Puestos de los puntos del mismo cliente y Compañía, con el sorteo que los tiene reservados. */
    @GET @Path("/points/{pointId}/eligible-posts")
    public List<PositionDrawGroupService.EligiblePointDto> eligiblePosts(@PathParam("pointId") UUID pointId) {
        PointEntity point = readablePoint(pointId);
        return validated(() -> groups.eligiblePosts(point));
    }

    @GET @Path("/groups/{groupId}")
    public PositionDrawGroupService.GroupDto group(@PathParam("groupId") UUID groupId, @QueryParam("pointId") UUID pointId) {
        return groups.dto(readableGroup(groupId), pointId);
    }

    @GET @Path("/groups/{groupId}/history")
    public List<PositionDrawGroupService.HistoryDto> history(@PathParam("groupId") UUID groupId) {
        return groups.history(readableGroup(groupId).id);
    }

    /** Resultado de los últimos días, con los puestos que no se intercambiaron y el motivo. */
    @GET @Path("/groups/{groupId}/draws")
    public List<PositionDrawService.RunDto> runs(@PathParam("groupId") UUID groupId) {
        return service.runs(readableGroup(groupId).id);
    }

    @POST @Path("/groups")
    public PositionDrawGroupService.GroupDto create(CreateRequest req) {
        if (req == null || req.contextPointId() == null) throw new BadRequestException("contextPointId es obligatorio");
        PointEntity point = point(req.contextPointId());
        scope.requireEditorForCompany(point.companyId);
        return validated(() -> groups.create(point, req.name(), req.postIds(), actor()));
    }

    @PUT @Path("/groups/{groupId}")
    public PositionDrawGroupService.GroupDto update(@PathParam("groupId") UUID groupId, UpdateRequest req) {
        if (req == null) throw new BadRequestException("Cuerpo obligatorio");
        editableGroup(groupId);
        return validated(() -> groups.update(groupId, req.expectedVersion(), req.name(), req.postIds(), actor(), req.contextPointId()));
    }

    @PATCH @Path("/groups/{groupId}/enabled")
    public PositionDrawGroupService.GroupDto setEnabled(@PathParam("groupId") UUID groupId, EnabledRequest req) {
        if (req == null || req.enabled() == null) throw new BadRequestException("enabled es obligatorio");
        editableGroup(groupId);
        return validated(() -> groups.setEnabled(groupId, req.expectedVersion(), req.enabled(), req.reason(), actor(), req.contextPointId()));
    }

    /** La configuración por punto se reemplazó por los grupos: una pantalla abierta desde antes no puede escribir por esta vía. */
    @PUT @Path("/points/{pointId}/config")
    public void legacySave(@PathParam("pointId") UUID pointId) {
        throw new WebApplicationException(Response.status(Response.Status.GONE)
            .entity(Map.of("message", "La configuración del sorteo cambió. Recarga la página para ver los sorteos del punto.")).type(MediaType.APPLICATION_JSON).build());
    }

    /** Resultados definitivos de un plan, en modo consulta. */
    @GET @Path("/plans/{planId}")
    public List<DrawDto> byPlan(@PathParam("planId") UUID planId) {
        UUID ic = tenant.instanceCountryId();
        AssignmentPlanEntity plan = AssignmentPlanEntity.find("id=?1 and instanceCountryId=?2", planId, ic).firstResult();
        if (plan == null) throw new NotFoundException("Plan no encontrado");
        scope.requireCompany(plan.companyId);
        List<DrawEntities.Draw> draws = DrawEntities.Draw.list("instanceCountryId=?1 and assignmentPlanId=?2 order by relevoStartsAt,pointId,drawGroupId", ic, planId);
        if (draws.isEmpty()) return List.of();
        List<UUID> drawIds = draws.stream().map(d -> d.id).toList();
        List<DrawEntities.Entry> entries = DrawEntities.Entry.list("instanceCountryId=?1 and drawId in ?2", ic, drawIds);
        Set<UUID> employeeIds = entries.stream().map(e -> e.employeeId).collect(Collectors.toSet());
        Set<UUID> postIds = new HashSet<>();
        entries.forEach(e -> { postIds.add(e.fromPostId); postIds.add(e.toPostId); });
        Map<UUID, String> names = employeeIds.isEmpty() ? Map.of() : EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list(
            "instanceCountryId=?1 and employeeId in ?2", ic, employeeIds).stream().collect(Collectors.toMap(e -> e.employeeId, e -> e.fullName, (a, b) -> a));
        Map<UUID, String> posts = postIds.isEmpty() ? Map.of() : PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2", ic, postIds)
            .stream().collect(Collectors.toMap(p -> p.id, p -> p.code + " · " + p.name));
        Set<UUID> shiftIds = new HashSet<>();
        entries.forEach(e -> { shiftIds.add(e.toShiftId); shiftIds.add(e.fromShiftId); });
        Set<UUID> pointIds = new HashSet<>();
        draws.forEach(d -> { if (d.pointId != null) pointIds.add(d.pointId); });
        entries.forEach(e -> { pointIds.add(e.fromPointId); pointIds.add(e.toPointId); });
        Map<UUID, String> pointNames = pointIds.isEmpty() ? Map.of() : PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2", ic, pointIds)
            .stream().collect(Collectors.toMap(x -> x.id, x -> x.name, (a, b) -> a));
        Map<UUID, ShiftOccurrenceEntity> shifts = shiftIds.isEmpty() ? Map.of()
            : ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
                "instanceCountryId=?1 and id in ?2", ic, shiftIds).stream().collect(Collectors.toMap(x -> x.id, x -> x));
        Map<UUID, List<EntryDto>> byDraw = new HashMap<>();
        for (DrawEntities.Entry e : entries)
            byDraw.computeIfAbsent(e.drawId, k -> new ArrayList<>()).add(new EntryDto(e.employeeId, names.getOrDefault(e.employeeId, "—"),
                e.fromPostId, posts.get(e.fromPostId), e.toPostId, posts.get(e.toPostId), e.fromShiftId, e.toShiftId, e.assignmentId,
                shifts.containsKey(e.fromShiftId) ? shifts.get(e.fromShiftId).startsAt : null,
                shifts.containsKey(e.toShiftId) ? shifts.get(e.toShiftId).startsAt : null,
                shifts.containsKey(e.toShiftId) ? shifts.get(e.toShiftId).endsAt : null,
                shifts.containsKey(e.toShiftId) ? shifts.get(e.toShiftId).shiftName : null,
                pointNames.get(e.fromPointId), pointNames.get(e.toPointId)));
        return draws.stream().map(d -> new DrawDto(d.id, d.pointId, d.pointId == null ? null : pointNames.get(d.pointId), d.relevoKey, d.status, d.reason, d.executedAt, d.relevoStartsAt,
            byDraw.getOrDefault(d.id, List.of()), d.drawGroupId, d.groupName, service.omittedOf(d))).toList();
    }

    private PointEntity readablePoint(UUID id) {
        PointEntity p = point(id);
        scope.requireCompany(p.companyId);
        return p;
    }

    private DrawEntities.Group readableGroup(UUID id) {
        DrawEntities.Group g = groups.require(id);
        scope.requireCompany(g.companyId);
        return g;
    }

    private void editableGroup(UUID id) { scope.requireEditorForCompany(groups.require(id).companyId); }

    private String actor() { return identity.getPrincipal().getName(); }

    private static <T> T validated(Supplier<T> action) {
        try { return action.get(); }
        catch (IllegalArgumentException e) {
            throw new BadRequestException(Response.status(400).entity(Map.of("message", String.valueOf(e.getMessage()))).type(MediaType.APPLICATION_JSON).build());
        }
    }

    private PointEntity point(UUID id) {
        PointEntity p = PointEntity.find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId()).firstResult();
        if (p == null) throw new NotFoundException("Punto no encontrado");
        return p;
    }
}
