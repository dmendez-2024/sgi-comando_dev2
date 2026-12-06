package com.cajamarca.sgi.comando.draw;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import io.quarkus.security.identity.SecurityIdentity;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Configuración del sorteo por punto (Servicios → Puestos) y consulta de resultados (Asignaciones).
 * No existe ningún endpoint para ejecutar, repetir ni deshacer un sorteo: lo hace solo el programador.
 */
@Path("/api/position-draws")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
public class PositionDrawResource {
    public record ConfigRequest(Boolean enabled, List<UUID> postIds, String reason) {}
    public record EntryDto(UUID employeeId, String employeeName, UUID fromPostId, String fromPostName, UUID toPostId, String toPostName,
                           UUID fromShiftId, UUID toShiftId, UUID assignmentId, Instant fromStartsAt, Instant startsAt, Instant endsAt, String shiftName) {}
    public record DrawDto(UUID id, UUID pointId, String pointName, String relevoKey, String status, String reason, Instant executedAt,
                          Instant relevoStartsAt, List<EntryDto> entries) {}

    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject AssignmentScopeService scope;
    @Inject PositionDrawService service;

    @GET @Path("/points/{pointId}/config")
    public PositionDrawService.ConfigDto config(@PathParam("pointId") UUID pointId) {
        PointEntity point = point(pointId);
        scope.requireCompany(point.companyId);
        return service.config(pointId);
    }

    @GET @Path("/points/{pointId}/config/history")
    public List<PositionDrawService.HistoryDto> history(@PathParam("pointId") UUID pointId) {
        PointEntity point = point(pointId);
        scope.requireCompany(point.companyId);
        return service.history(point.id);
    }

    @PUT @Path("/points/{pointId}/config")
    public PositionDrawService.ConfigDto save(@PathParam("pointId") UUID pointId, ConfigRequest req) {
        if (req == null || req.enabled() == null) throw new BadRequestException("enabled es obligatorio");
        PointEntity point = point(pointId);
        scope.requireEditorForCompany(point.companyId);
        try {
            return service.saveConfig(point.id, req.enabled(), req.postIds(), identity.getPrincipal().getName(), req.reason());
        } catch (IllegalArgumentException e) {
            throw new BadRequestException(jakarta.ws.rs.core.Response.status(400)
                .entity(java.util.Map.of("message", String.valueOf(e.getMessage()))).type(MediaType.APPLICATION_JSON).build());
        }
    }

    /** Resultados definitivos de un plan, en modo consulta. */
    @GET @Path("/plans/{planId}")
    public List<DrawDto> byPlan(@PathParam("planId") UUID planId) {
        UUID ic = tenant.instanceCountryId();
        AssignmentPlanEntity plan = AssignmentPlanEntity.find("id=?1 and instanceCountryId=?2", planId, ic).firstResult();
        if (plan == null) throw new NotFoundException("Plan no encontrado");
        scope.requireCompany(plan.companyId);
        List<DrawEntities.Draw> draws = DrawEntities.Draw.list("instanceCountryId=?1 and assignmentPlanId=?2 order by relevoStartsAt,pointId", ic, planId);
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
                shifts.containsKey(e.toShiftId) ? shifts.get(e.toShiftId).shiftName : null));
        Map<UUID, String> pointNames = PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2", ic,
            draws.stream().map(d -> d.pointId).collect(Collectors.toSet())).stream().collect(Collectors.toMap(x -> x.id, x -> x.name, (a, b) -> a));
        return draws.stream().map(d -> new DrawDto(d.id, d.pointId, pointNames.get(d.pointId), d.relevoKey, d.status, d.reason, d.executedAt, d.relevoStartsAt,
            byDraw.getOrDefault(d.id, List.of()))).toList();
    }

    private PointEntity point(UUID id) {
        PointEntity p = PointEntity.find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId()).firstResult();
        if (p == null) throw new NotFoundException("Punto no encontrado");
        return p;
    }
}
