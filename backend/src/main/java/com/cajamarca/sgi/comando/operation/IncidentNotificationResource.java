package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.assignments.AssignmentResource;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import com.cajamarca.sgi.comando.reporting.ReportingCoverageEvidenceService;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;

@Path("/api/incidents")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class IncidentNotificationResource {
    private static final Logger LOG = Logger.getLogger(IncidentNotificationResource.class);
    /** Cliente y Punto que se muestran para un Puesto de Coordinación: los mismos textos de Asignaciones. */
    public static final String COORDINATION_CLIENT = "Coordinación", COORDINATION_POINT = "Puestos de Coordinación";
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject OperationResource operation;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject IncidentEvidenceResource images;
    @Inject AssignmentResource assignments;
    @Inject IncidentCoverageRolePolicy coverageRolePolicy;
    @Inject IncidentCatalogService catalog;
    @Inject IncidentSanctionDeliveryService sanctionDelivery;
    @Inject DhoSanctionCatalogAdapter dhoCatalogAdapter;
    @Inject SecurityIdentity identity;
    @Inject ReportingCoverageEvidenceService coverageEvidence;

    /**
     * Un 403/404 lanzado con mensaje (alcance de Compañía, permiso de cobertura…) llegaba sin cuerpo y el frontend solo
     * podía mostrar el texto genérico de rol. Se devuelve el motivo; las respuestas que ya traen cuerpo no se tocan.
     */
    @org.jboss.resteasy.reactive.server.ServerExceptionMapper
    public jakarta.ws.rs.core.Response error(WebApplicationException e) {
        jakarta.ws.rs.core.Response r = e.getResponse();
        if (r.hasEntity() || e.getMessage() == null || e.getMessage().isBlank() || e.getMessage().startsWith("HTTP ")) return r;
        return jakarta.ws.rs.core.Response.status(r.getStatus()).entity(Map.of("message", e.getMessage())).type(MediaType.APPLICATION_JSON).build();
    }

    @GET @Path("/catalog")
    public ObjectNode catalog() {
        return catalog.catalog();
    }

    public record DhoReglamentoRow(long id, String nombre, String descripcion, String nivelFalta, Integer porcentajeDescuento) {}

    /** Catálogo de reglamentos de RRHH (SIC:DHO) para elegir el infringido al registrar la sanción del incidente. */
    @GET @Path("/dho-catalog")
    public List<DhoReglamentoRow> dhoCatalog() {
        try {
            return dhoCatalogAdapter.fetch(tenant.instanceCountryId()).stream()
                .map(r -> new DhoReglamentoRow(r.id(), r.nombre(), r.descripcion(), r.nivelFalta(), r.porcentajeDescuento()))
                .toList();
        } catch (InterconnectionException error) {
            LOG.warnf("dho_sanction_catalog_failed code=%s", error.code());
            int status = error.code().startsWith("DHO_SANCTION_CATALOG_HTTP_")
                ? Response.Status.BAD_GATEWAY.getStatusCode()
                : Response.Status.SERVICE_UNAVAILABLE.getStatusCode();
            throw new WebApplicationException(Response.status(status).type(MediaType.APPLICATION_JSON)
                .entity(Map.of("error", "DHO_CATALOG_UNAVAILABLE", "message", "No fue posible consultar el catálogo de reglamentos de RRHH."))
                .build());
        }
    }

    @GET
    public List<ObjectNode> list() throws JsonProcessingException {
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        List<IncidentNotificationEntity> records = allowed.isEmpty()
                ? IncidentNotificationEntity.list("instanceCountryId=?1 and companyId is null and createdBy=?2 order by updatedAt desc",
                    tenant.instanceCountryId(), scope.username())
                : IncidentNotificationEntity.list("instanceCountryId=?1 and (companyId in ?2 or (companyId is null and createdBy=?3)) order by updatedAt desc",
                    tenant.instanceCountryId(), allowed, scope.username());
        return viewAll(records);
    }

    /** Un incidente por id (misma vista y alcance que el listado): la Consola ya no descarga todo el historial para editar uno. */
    @GET @Path("/{id}")
    public ObjectNode get(@PathParam("id") UUID id) throws JsonProcessingException {
        return view(images.visible(id, false));
    }

    public record VisintLink(String reviewId, String id, String code, String status, boolean sanction) {}

    /**
     * Incidente más reciente notificado desde cada excepción de VISINT pedida (ids separados por coma, hasta 500). La Consola ya
     * no lo usa: el incidente viaja en cada fila de /api/visint/exceptions/page. Se conserva para quien aún lo llame.
     */
    @GET @Path("/visint-links")
    public List<VisintLink> visintLinks(@QueryParam("reviewIds") String reviewIds) {
        List<String> ids = reviewIds == null ? List.of() : Arrays.stream(reviewIds.split(",")).map(String::trim).filter(s -> !s.isEmpty()).distinct().limit(500).toList();
        if (ids.isEmpty()) return List.of();
        List<VisintLink> out = new ArrayList<>();
        visintIncidents(em, tenant.instanceCountryId(), scope.allowedCompanyIdsForCompanyRoles(), scope.username(), ids)
            .forEach((id, x) -> out.add(new VisintLink(id, x.id(), x.code(), x.status(), Boolean.TRUE.equals(x.sanction()))));
        return out;
    }

    /** Lote de ids por consulta: lejos del tope de parámetros de Postgres (32 767). */
    private static final int LINK_BATCH = 5000;

    /**
     * Incidente más reciente (cualquier estado, borrador incluido) notificado desde cada excepción de VISINT, con el mismo
     * alcance que la Consola: compañías del usuario, o sin compañía y creado por él. Sin tope de ids (van por lotes).
     */
    @SuppressWarnings("unchecked")
    public static Map<String, LinkedIncident> visintIncidents(EntityManager em, UUID tenant, Set<UUID> companies, String username, Collection<String> reviewIds) {
        Map<String, LinkedIncident> latest = new LinkedHashMap<>();
        List<String> ids = reviewIds.stream().filter(Objects::nonNull).distinct().toList();
        for (int i = 0; i < ids.size(); i += LINK_BATCH) {
            List<Object[]> rows = em.createNativeQuery("""
                select review_id, id, code, status, sanction from (
                  select cast(i.payload_json as jsonb)->>'visintReviewId' as review_id, cast(i.id as text) as id, i.code, i.status,
                         coalesce((cast(i.payload_json as jsonb)->>'sanction')='true', false) as sanction, i.updated_at
                  from incident_notification i
                  where i.instance_country_id=:tenant and (i.company_id in (:companies) or (i.company_id is null and i.created_by=:username))
                    and i.payload_json like '%"visintReviewId"%'
                ) x where review_id in (:ids) order by updated_at
                """).setParameter("tenant", tenant)
                .setParameter("companies", companies.isEmpty() ? Set.of(new UUID(0, 0)) : companies)
                .setParameter("username", username).setParameter("ids", ids.subList(i, Math.min(ids.size(), i + LINK_BATCH))).getResultList();
            // Ordenados por updated_at: el último que se pone es el más reciente.
            for (Object[] r : rows) latest.put(r[0].toString(), new LinkedIncident(r[1].toString(), r[2].toString(), r[3].toString(), null, Boolean.TRUE.equals(r[4])));
        }
        return latest;
    }

    /** sanctionStatus: sanción del incidente (primero la vigente, luego la más reciente); null si no la tiene. */
    public record NonComplianceLink(String nonComplianceId, String id, String code, String status, String sanctionStatus) {}

    /**
     * Incidente más reciente notificado desde cada incumplimiento pedido (ids separados por coma, hasta 500). La Consola ya no lo
     * usa: el incidente viaja en cada fila de /api/console/non-compliance/page. Se conserva para quien aún lo llame.
     */
    @GET @Path("/non-compliance-links")
    public List<NonComplianceLink> nonComplianceLinks(@QueryParam("ids") String ids) {
        List<String> wanted = ids == null ? List.of() : Arrays.stream(ids.split(",")).map(String::trim).filter(s -> !s.isEmpty()).distinct().limit(500).toList();
        if (wanted.isEmpty()) return List.of();
        List<NonComplianceLink> out = new ArrayList<>();
        nonComplianceIncidents(em, tenant.instanceCountryId(), scope.allowedCompanyIdsForCompanyRoles(), scope.username(), wanted)
            .forEach((id, x) -> out.add(new NonComplianceLink(id, x.id(), x.code(), x.status(), x.sanctionStatus())));
        return out;
    }

    /**
     * Incidente más reciente (cualquier estado, borrador incluido) notificado desde cada incumplimiento, con su sanción (primero la
     * vigente, luego la más reciente) para el Estado de resolución. Mismo alcance que {@link #visintIncidents}; sin tope de ids.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, LinkedIncident> nonComplianceIncidents(EntityManager em, UUID tenant, Set<UUID> companies, String username, Collection<String> nonComplianceIds) {
        Map<String, LinkedIncident> latest = new LinkedHashMap<>();
        List<String> ids = nonComplianceIds.stream().filter(Objects::nonNull).distinct().toList();
        for (int i = 0; i < ids.size(); i += LINK_BATCH) {
            List<Object[]> rows = em.createNativeQuery("""
                select nc_id, id, code, status, sanction_status from (
                  select cast(i.payload_json as jsonb)->>'nonComplianceId' as nc_id, cast(i.id as text) as id, i.code, i.status, i.updated_at,
                         (select s.status from sanction s where s.instance_country_id=i.instance_country_id and s.origin_type='INCIDENT' and s.origin_id=i.id
                           order by case when s.status in ('ANNULLED','REJECTED') then 1 else 0 end, s.created_at desc limit 1) as sanction_status
                  from incident_notification i
                  where i.instance_country_id=:tenant and (i.company_id in (:companies) or (i.company_id is null and i.created_by=:username))
                    and i.payload_json like '%"nonComplianceId"%'
                ) x where nc_id in (:ids) order by updated_at
                """).setParameter("tenant", tenant)
                .setParameter("companies", companies.isEmpty() ? Set.of(new UUID(0, 0)) : companies)
                .setParameter("username", username).setParameter("ids", ids.subList(i, Math.min(ids.size(), i + LINK_BATCH))).getResultList();
            for (Object[] r : rows) latest.put(r[0].toString(), new LinkedIncident(r[1].toString(), r[2].toString(), r[3].toString(),
                r[4] == null ? null : r[4].toString(), null));
        }
        return latest;
    }

    @POST @Transactional
    public ObjectNode create(ObjectNode body) throws JsonProcessingException {
        IncidentNotificationEntity record = new IncidentNotificationEntity();
        record.id = UUID.randomUUID();
        record.instanceCountryId = tenant.instanceCountryId();
        record.code = "INC-" + Instant.now().atZone(ZoneId.of("America/Guayaquil")).getYear() + "-"
                + String.format("%06d", ((Number) em.createNativeQuery("select nextval('incident_notification_code_seq')").getSingleResult()).longValue());
        record.createdBy = scope.username();
        record.sanctionDeliveryStatus = "NOT_REQUIRED";
        apply(record, body);
        record.persistAndFlush();
        sanctionDelivery.deliverIfRequired(record, body);
        return view(record);
    }

    @PUT @Path("/{id}") @Transactional
    public ObjectNode update(@PathParam("id") UUID id, ObjectNode body) throws JsonProcessingException {
        IncidentNotificationEntity record = findVisible(id);
        sanctionDelivery.requireNotSanctioned(record);
        apply(record, body);
        record.flush();
        sanctionDelivery.deliverIfRequired(record, body);
        return view(record);
    }

    private IncidentNotificationEntity findVisible(UUID id) {
        return images.visible(id, true);
    }

    private void apply(IncidentNotificationEntity record, ObjectNode body) throws JsonProcessingException {
        if (body == null) throw new BadRequestException("El incidente es obligatorio");
        String status = text(body, "status");
        if (!Set.of("DRAFT", "FINALIZED").contains(status)) throw new BadRequestException("Estado de incidente inválido");
        JsonNode previous = record.payloadJson == null ? mapper.createObjectNode() : mapper.readTree(record.payloadJson);
        sanctionDelivery.requireQueuedSanctionUnchanged(record, previous, body);
        IncidentCatalogService.Selection selection = catalog.canonicalize(body, "FINALIZED".equals(status));
        String appliedAssignmentId = text(previous, "coverageAssignmentId");
        body.remove("coverageAssignmentId");
        body.remove("coverageAppliedAt");
        body.remove("coverageReplacedEmployeeId");
        if (!appliedAssignmentId.isEmpty()) {
            if (!"FINALIZED".equals(status)) throw new BadRequestException("Un incidente con cobertura aplicada no puede volver a borrador.");
            if (!Objects.equals(text(previous,"targetShiftId"),text(body,"targetShiftId"))
                    || !Objects.equals(text(previous,"replacementEmployeeId"),text(body,"replacementEmployeeId"))
                    || !Objects.equals(text(previous,"incidentType"),text(body,"incidentType"))
                    || !Objects.equals(text(previous,"category"),text(body,"category"))
                    || !Objects.equals(text(previous,"subcategory"),text(body,"subcategory"))
                    || !Objects.equals(text(previous,"pointId"),text(body,"pointId"))
                    || !Objects.equals(text(previous,"postId"),text(body,"postId"))
                    || !Objects.equals(text(previous,"coordinationPostId"),text(body,"coordinationPostId")))
                throw new BadRequestException("La cobertura ya aplicada no puede cambiarse desde el incidente; use Asignaciones para otra reasignación.");
            // El colaborador involucrado es la persona reemplazada en Asignaciones.
            if (previous.path("collaboratorIds").size() == 1 && !previous.path("collaboratorIds").equals(body.path("collaboratorIds")))
                throw new BadRequestException("La cobertura ya se aplicó; no se puede cambiar el colaborador involucrado desde el incidente.");
            if (previous.path("sanction").asBoolean(false) != body.path("sanction").asBoolean(false))
                throw new BadRequestException("La cobertura ya se aplicó; no se puede cambiar la decisión de sanción del incidente.");
            body.put("coverageAssignmentId", appliedAssignmentId);
            body.put("coverageAppliedAt", text(previous,"coverageAppliedAt"));
            if (previous.has("coverageReplacedEmployeeId"))
                body.set("coverageReplacedEmployeeId", previous.get("coverageReplacedEmployeeId"));
        }
        UUID pointId = uuid(body, "pointId"), postId = uuid(body, "postId");
        // Puesto de Coordinación (Supervisión o Monitoreo): va en lugar del Punto y del Puesto del cliente, nunca junto a ellos.
        UUID coordinationPostId = pointId == null ? uuid(body, "coordinationPostId") : null;
        if (coordinationPostId == null) body.remove(List.of("coordinationPostId", "coordinationPostCode", "coordinationType"));
        UUID operationalReportId = uuid(body, "operationalReportId");
        if (operationalReportId != null) {
            @SuppressWarnings("unchecked") List<Object> linked = em.createNativeQuery("""
                select id from operator_operational_report
                 where id=:id and instance_country_id=:tenant and report_type='INCIDENT'
                """).setParameter("id", operationalReportId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
            if (linked.isEmpty()) throw new BadRequestException("La novedad relacionada no existe o no es un incidente");
            if (record.operationalReportId != null && !record.operationalReportId.equals(operationalReportId))
                throw new BadRequestException("La novedad relacionada de un incidente existente no puede cambiarse");
            body.put("operationalReportId", operationalReportId.toString());
        } else if (record.operationalReportId != null) {
            operationalReportId = record.operationalReportId;
            body.put("operationalReportId", operationalReportId.toString());
        }
        PointEntity point = null;
        PostEntity post = null;
        CoordinationPost coordination = null;
        if (pointId != null) {
            point = PointEntity.find("id=?1 and instanceCountryId=?2", pointId, tenant.instanceCountryId()).firstResult();
            if (point == null) throw new NotFoundException("Punto no encontrado");
            scope.requireCompanyForCompanyRoles(point.companyId);
            ServiceEntity service = ServiceEntity.find("id=?1 and instanceCountryId=?2", point.serviceId, tenant.instanceCountryId()).firstResult();
            if (service == null) throw new BadRequestException("El Punto no tiene Servicio válido");
            if (uuid(body, "clientId") != null && !service.clientId.equals(uuid(body, "clientId")))
                throw new BadRequestException("El Cliente no corresponde al Punto");
            Company company = Company.find("id=?1 and instanceCountryId=?2", point.companyId, tenant.instanceCountryId()).firstResult();
            body.put("clientId", service.clientId.toString());
            body.put("client", service.clientName);
            body.put("point", point.name);
            body.put("companyId", point.companyId.toString());
            body.put("company", company == null ? "" : company.name);
            body.put("companyCode", company == null ? "" : company.code);
            body.put("city", point.city);
            if (postId != null) {
                post = PostEntity.find("id=?1 and pointId=?2 and instanceCountryId=?3", postId, pointId, tenant.instanceCountryId()).firstResult();
                if (post == null) throw new BadRequestException("El Puesto no corresponde al Punto");
                body.put("post", post.name);
            } else body.put("post", "");
        } else if (coordinationPostId != null) {
            if (postId != null) throw new BadRequestException("Un Puesto de Coordinación no lleva Puesto de cliente.");
            coordination = CoordinationPost.find("id=?1 and instanceCountryId=?2", coordinationPostId, tenant.instanceCountryId()).firstResult();
            if (coordination == null) throw new NotFoundException("Puesto de Coordinación no encontrado");
            scope.requireCompanyForCompanyRoles(coordination.companyId);
            // Un caso de un cliente (novedad, incumplimiento o VISINT) se cierra con su propio incidente, no con la falta de un supervisor.
            if (operationalReportId != null || !text(body, "nonComplianceId").isEmpty() || !text(body, "visintReviewId").isEmpty())
                throw new BadRequestException("Este incidente viene del caso de un cliente; no puede pasarse a un Puesto de Coordinación. Notifique uno nuevo.");
            // No tiene novedad: sin la clave (la pantalla la envía vacía) el tablero lo cuenta como incidente reportado.
            body.remove("operationalReportId");
            Company company = Company.find("id=?1 and instanceCountryId=?2", coordination.companyId, tenant.instanceCountryId()).firstResult();
            body.put("clientId", ""); body.put("client", COORDINATION_CLIENT); body.put("point", COORDINATION_POINT);
            body.put("companyId", coordination.companyId.toString());
            body.put("company", company == null ? "" : company.name);
            body.put("companyCode", company == null ? "" : company.code);
            body.put("city", ""); body.put("post", coordination.name);
            body.put("coordinationPostCode", coordination.code); body.put("coordinationType", coordination.postType);
        } else {
            if (postId != null) throw new BadRequestException("Seleccione el Punto antes del Puesto");
            body.put("clientId", ""); body.put("client", ""); body.put("point", "");
            body.put("companyId", ""); body.put("company", ""); body.put("companyCode", "");
            body.put("city", ""); body.put("post", "");
        }

        body.remove("sanctionRegistry");
        String incidentType = text(body, "incidentType");
        String absenceMode = "Inasistencia programada".equals(incidentType) ? "PROGRAMMED"
                : "Inasistencia efectiva".equals(incidentType) ? "EFFECTIVE" : "";
        body.put("absenceMode", absenceMode);
        if ("FINALIZED".equals(status)) {
            if (text(body, "title").isBlank() || text(body, "category").isBlank()
                    || text(body, "subcategory").isBlank() || incidentType.isBlank()
                    || text(body, "severity").isBlank() || (point == null && coordination == null)
                    || !body.path("collaboratorIds").isArray() || body.path("collaboratorIds").isEmpty()
                    || text(body, "description").isBlank() || text(body, "resolution").isBlank())
                throw new BadRequestException("Complete los campos obligatorios antes de finalizar");
            if (coordination != null && absenceMode.isEmpty())
                throw new BadRequestException("En un Puesto de Coordinación solo se registran inasistencias: elija Inasistencia programada o efectiva.");
            if (body.path("sanction").asBoolean(false) && text(body, "sanctionDescription").isBlank())
                throw new BadRequestException("Describa la sanción");
            if (body.path("sanction").asBoolean(false) && body.path("sanctionReglamentoId").asLong(0) <= 0
                    && dhoCatalogAdapter.hasEntries(tenant.instanceCountryId()))
                throw new BadRequestException("Seleccione el reglamento infringido (catálogo de RRHH)");
        }
        if (!absenceMode.isEmpty() && "FINALIZED".equals(status) && appliedAssignmentId.isEmpty()) {
            if (post == null && coordination == null) throw new BadRequestException("Seleccione el Puesto para la cobertura");
            if ("EFFECTIVE".equals(absenceMode)) coverageRolePolicy.requireCurrentShiftPermission();
            else coverageRolePolicy.requireFutureShiftPermission();
            UUID shiftId = uuid(body, "targetShiftId"), employeeId = uuid(body, "replacementEmployeeId");
            // Con turnos simultáneos en el Puesto, se valida contra los turnos de la persona ausente:
            // la efectiva con su turno en curso (targetShiftId); la programada con sus próximos turnos publicados.
            UUID currentShiftId = "EFFECTIVE".equals(absenceMode) ? shiftId : null;
            UUID programmedAbsentId = "PROGRAMMED".equals(absenceMode) ? onlyCollaboratorId(body) : null;
            OperationResource.CoverageOptions options = coordination == null
                    ? operation.coverageOptions(pointId, postId, currentShiftId, programmedAbsentId)
                    : operation.coordinationCoverageOptions(coordinationPostId, currentShiftId, programmedAbsentId);
            List<OperationResource.CoverageShift> shifts = "EFFECTIVE".equals(absenceMode)
                    ? options.currentShift() == null ? List.of() : List.of(options.currentShift()) : options.nextShifts();
            OperationResource.CoverageShift shift = shifts.stream().filter(s -> s.id().equals(shiftId)).findFirst().orElse(null);
            if (shift == null || (employeeId == null && "PROGRAMMED".equals(absenceMode)))
                throw new BadRequestException("El turno no está disponible o falta el agente de reemplazo");
            if ("EFFECTIVE".equals(absenceMode)) {
                UUID absentEmployeeId = onlyCollaboratorId(body);
                boolean stillAssigned = (coordination == null ? operation.effectiveAbsenceOptions(pointId, postId)
                        : operation.coordinationEffectiveAbsenceOptions(coordinationPostId)).stream()
                        .anyMatch(option -> option.shiftId().equals(shiftId) && option.employeeId().equals(absentEmployeeId));
                if (!stillAssigned) throw new BadRequestException("El colaborador ya no está asignado al turno en curso");
            }
            body.put("targetShiftLabel", shift.startsAt() + " / " + shift.endsAt());
            if (employeeId != null) {
                OperationResource.ReplacementCandidate candidate = shift.candidates().stream()
                        .filter(c -> c.employeeId().equals(employeeId)).findFirst().orElse(null);
                if (candidate == null) throw new BadRequestException("El agente de cobertura ya no está disponible");
                body.put("replacementEmployeeName", candidate.fullName());
            // ADELANTO solo libera el siguiente turno publicado del reemplazante.
            // OperationResource ya devuelve como máximo uno; se conserva la defensa
            // aquí para que el contrato no pueda liberar varios aunque llegue un
            // candidato construido por otra ruta.
            List<OperationResource.UpcomingShift> upcoming = candidate.upcoming() == null || candidate.upcoming().isEmpty()
                    ? List.of() : List.of(candidate.upcoming().getFirst());
            String coverageReason = "Consola · " + incidentType + " · " + record.code;
            if (!upcoming.isEmpty()) coverageReason = "ADELANTO · " + coverageReason + " · se liberó: " + upcoming.stream()
                    .map(u -> u.startsAt() + " " + (u.shiftName() == null ? "" : u.shiftName() + " ") + u.postCode() + " - " + u.postName())
                    .collect(java.util.stream.Collectors.joining("; "));
            // Primero se liberan los turnos futuros: si no, la regla de turnos consecutivos (auto-relevo) bloquearía la cobertura.
            // Todo ocurre en la misma transacción: si la cobertura falla, los turnos futuros no se liberan.
            if (!upcoming.isEmpty()) {
                int released = assignments.releaseUpcomingForAdvance(employeeId,
                        List.of(upcoming.getFirst().assignmentId()), coverageReason);
                body.put("advanceReleasedShifts", released);
            }
            List<?> replacedEmployees = em.createNativeQuery("""
                select coalesce(actual_employee_id,employee_id) from operational_assignment
                where instance_country_id=:tenant and shift_occurrence_id=:shift and status<>'REMOVED'
                """).setParameter("tenant", tenant.instanceCountryId()).setParameter("shift", shiftId).getResultList();
            if (replacedEmployees.size() == 1 && replacedEmployees.getFirst() != null)
                body.put("coverageReplacedEmployeeId", replacedEmployees.getFirst().toString());
            else body.putNull("coverageReplacedEmployeeId");
            AssignmentResource.AssignmentDto assignment=coordination==null
                ?assignments.assignIncidentCoverage(pointId,postId,shiftId,employeeId,coverageReason)
                :assignments.assignCoordinationCoverage(coordinationPostId,shiftId,employeeId,coverageReason);
            Instant coverageAppliedAt = Instant.now();
            body.put("coverageAssignmentId", assignment.id().toString());
            body.put("coverageAppliedAt", coverageAppliedAt.toString());
            // Los indicadores de cobertura solo miden Puestos de clientes: su evidencia exige Punto y Puesto (igual que el relevo).
            if ("EFFECTIVE".equals(absenceMode) && coordination == null) {
                coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(
                    shiftId, assignment.id(), coverageAppliedAt, shift.startsAt(), null, null,
                    false, "INCIDENT_NOTIFICATION", record.id.toString(), null));
            }
            }
        }
        // La falta de un supervisor o de un monitor es interna: queda en Consola y no crea la novedad del Punto de un cliente.
        if ("FINALIZED".equals(status) && coordination == null) {
            operationalReportId = ensureOperationalReport(record, operationalReportId, body, selection, pointId, postId);
            body.put("operationalReportId", operationalReportId.toString());
        } else if (!"FINALIZED".equals(status) && "FINALIZED".equals(record.status) && record.operationalReportId == null && wasCoordination(record)) {
            throw new ClientErrorException("Un incidente finalizado no puede volver a borrador.", 409);
        } else if (operationalReportId != null && isConsoleReport(operationalReportId)) {
            throw new ClientErrorException("Un incidente enviado a Novedades no puede volver a borrador.", 409);
        }
        record.status = status;
        record.pointId = pointId;
        record.postId = postId;
        record.operationalReportId = operationalReportId;
        record.companyId = point != null ? point.companyId : coordination == null ? null : coordination.companyId;
        record.categoryCatalogId = selection.category() == null ? null : selection.category().id();
        record.subcategoryCatalogId = selection.subcategory() == null ? null : selection.subcategory().id();
        record.incidentTypeCatalogId = selection.incidentType() == null ? null : selection.incidentType().id();
        record.severityCatalogId = selection.severity() == null ? null : selection.severity().id();
        record.updatedBy = scope.username();
        try { images.normalize(record, body); }
        catch (java.io.IOException e) { throw new InternalServerErrorException("No se pudieron validar las imágenes", e); }
        record.payloadJson = mapper.writeValueAsString(body);
        if (record.payloadJson.length() > 200_000) throw new BadRequestException("El incidente supera el tamaño permitido");
    }

    private UUID ensureOperationalReport(IncidentNotificationEntity record, UUID reportId, ObjectNode body,
                                         IncidentCatalogService.Selection selection, UUID pointId, UUID postId) {
        Instant occurredAt = incidentDate(record, body);
        String severity = reportSeverity(selection.severity().systemKey());
        String username = scope.username();
        Long personaId = IdentIdentity.personaId(identity);
        UUID employeeId = employeeId(personaId);
        Instant now = Instant.now();

        if (reportId == null) {
            reportId = UUID.randomUUID();
            em.createNativeQuery("""
                insert into operator_operational_report
                  (id,instance_country_id,assignment_id,employee_id,username,point_id,post_id,
                   report_type,category,subcategory,title,description,severity,status,occurred_at,source,
                   created_at,updated_at,routing_target,routing_status,photo_count,reporter_persona_id)
                values
                  (:id,:tenant,null,:employee,:username,:point,:post,
                   'INCIDENT',:category,:subcategory,:title,:description,:severity,'CONFIRMED',:occurred,'SGI_COMANDO',
                   :now,:now,'STC','PENDING_INTEGRATION',0,:persona)
                """).setParameter("id", reportId).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("employee", employeeId).setParameter("username", username)
                .setParameter("point", pointId).setParameter("post", postId)
                .setParameter("category", selection.category().name())
                .setParameter("subcategory", selection.subcategory().name())
                .setParameter("title", reportTitle(body)).setParameter("description", text(body, "description"))
                .setParameter("severity", severity).setParameter("occurred", occurredAt)
                .setParameter("persona", personaId).setParameter("now", now).executeUpdate();
            return reportId;
        }

        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
            select source,status from operator_operational_report
             where id=:id and instance_country_id=:tenant and report_type='INCIDENT'
             for update
            """).setParameter("id", reportId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (rows.isEmpty()) throw new BadRequestException("La novedad relacionada no existe o no es un incidente");
        Object[] linked = rows.get(0);
        if (!"SGI_COMANDO".equals(linked[0].toString())) return reportId;
        if (!"CONFIRMED".equals(linked[1].toString()))
            throw new ClientErrorException("La novedad ya fue procesada y el incidente no puede modificarse.", 409);

        em.createNativeQuery("""
            update operator_operational_report
               set employee_id=:employee,username=:username,point_id=:point,post_id=:post,
                   category=:category,subcategory=:subcategory,title=:title,description=:description,
                   severity=:severity,occurred_at=:occurred,reporter_persona_id=coalesce(reporter_persona_id,:persona),
                   updated_at=:now
             where id=:id and instance_country_id=:tenant and source='SGI_COMANDO' and status='CONFIRMED'
            """).setParameter("employee", employeeId).setParameter("username", username)
            .setParameter("point", pointId).setParameter("post", postId)
            .setParameter("category", selection.category().name())
            .setParameter("subcategory", selection.subcategory().name())
            .setParameter("title", reportTitle(body)).setParameter("description", text(body, "description"))
            .setParameter("severity", severity).setParameter("occurred", occurredAt)
            .setParameter("persona", personaId).setParameter("now", now)
            .setParameter("id", reportId).setParameter("tenant", tenant.instanceCountryId()).executeUpdate();
        return reportId;
    }

    private boolean isConsoleReport(UUID reportId) {
        @SuppressWarnings("unchecked") List<Object> rows = em.createNativeQuery("""
            select source from operator_operational_report
             where id=:id and instance_country_id=:tenant
            """).setParameter("id", reportId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        return !rows.isEmpty() && "SGI_COMANDO".equals(rows.get(0).toString());
    }

    private UUID employeeId(Long personaId) {
        if (personaId == null) return null;
        @SuppressWarnings("unchecked") List<Object> rows = em.createNativeQuery("""
            select employee_id from employee_operational_snapshot
             where instance_country_id=:tenant and persona_id=:persona
             order by updated_at desc limit 1
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("persona", personaId).getResultList();
        if (rows.isEmpty()) return null;
        Object value = rows.get(0);
        return value instanceof UUID id ? id : UUID.fromString(value.toString());
    }

    private static Instant incidentDate(IncidentNotificationEntity record, JsonNode body) {
        String value = text(body, "createdAt");
        if (!value.isEmpty()) {
            try { return Instant.parse(value); }
            catch (Exception e) { throw new BadRequestException("createdAt debe ser una fecha ISO-8601 válida"); }
        }
        return record.createdAt == null ? Instant.now() : record.createdAt;
    }

    private static String reportTitle(JsonNode body) {
        String title = text(body, "title");
        if (title.length() > 200) throw new BadRequestException("El título no puede superar 200 caracteres");
        return title;
    }

    static String reportSeverity(String value) {
        return switch (value == null ? "" : value.trim().toUpperCase(Locale.ROOT)) {
            case "INFORMATIVE", "MINOR", "LOW" -> "LOW";
            case "MODERATE", "MEDIUM" -> "MEDIUM";
            case "MAJOR", "HIGH" -> "HIGH";
            case "CRITICAL" -> "CRITICAL";
            default -> "MEDIUM";
        };
    }

    ObjectNode view(IncidentNotificationEntity record) throws JsonProcessingException {
        List<IncidentSanctionEmployeeEntity> sanctions = IncidentSanctionEmployeeEntity.list(
            "instanceCountryId=?1 and incidentId=?2 order by createdAt", record.instanceCountryId, record.id);
        List<com.cajamarca.sgi.comando.sanction.SanctionEntity> registry = com.cajamarca.sgi.comando.sanction.SanctionEntity.list(
            "instanceCountryId=?1 and originType='INCIDENT' and originId=?2 order by createdAt", record.instanceCountryId, record.id);
        return view(record, sanctions, registry, currentReliefCopies(record.instanceCountryId, List.of(record)).get(record.id));
    }

    /** Vistas de varios incidentes con 2 consultas en total (sanciones y registro), en el orden recibido. */
    List<ObjectNode> viewAll(List<IncidentNotificationEntity> records) throws JsonProcessingException {
        List<ObjectNode> out = new ArrayList<>(records.size());
        if (records.isEmpty()) return out;
        UUID tenantId = records.get(0).instanceCountryId;
        List<UUID> ids = records.stream().map(r -> r.id).toList();
        Map<UUID, List<IncidentSanctionEmployeeEntity>> sanctions = new HashMap<>();
        for (IncidentSanctionEmployeeEntity s : IncidentSanctionEmployeeEntity.<IncidentSanctionEmployeeEntity>list(
                "instanceCountryId=?1 and incidentId in ?2 order by createdAt", tenantId, ids))
            sanctions.computeIfAbsent(s.incidentId, k -> new ArrayList<>()).add(s);
        Map<UUID, List<com.cajamarca.sgi.comando.sanction.SanctionEntity>> registry = new HashMap<>();
        for (var s : com.cajamarca.sgi.comando.sanction.SanctionEntity.<com.cajamarca.sgi.comando.sanction.SanctionEntity>list(
                "instanceCountryId=?1 and originType='INCIDENT' and originId in ?2 order by createdAt", tenantId, ids))
            registry.computeIfAbsent(s.originId, k -> new ArrayList<>()).add(s);
        Map<UUID, ReliefCopy> reliefCopies = currentReliefCopies(tenantId, records);
        for (IncidentNotificationEntity r : records)
            out.add(view(r, sanctions.getOrDefault(r.id, List.of()), registry.getOrDefault(r.id, List.of()), reliefCopies.get(r.id)));
        return out;
    }

    /** Título y etiqueta del relevo: dicen lo mismo, la etiqueta precisa el hecho. */
    record ReliefCopy(String title, String label) {}

    /**
     * Estado actual del relevo de los incidentes que salieron de un incumplimiento RELEVO. El título se guardó al
     * notificar («Relevo no registrado · …») y no vuelve a cambiar solo: aquí se recalcula con el turno y el relevo
     * de hoy. «Registrado» solo si hay relevo; «tardío» sin registro es una asignación fuera de hora.
     */
    @SuppressWarnings("unchecked")
    Map<UUID, ReliefCopy> currentReliefCopies(UUID tenantId, List<IncidentNotificationEntity> records) {
        if (records.isEmpty()) return Map.of();
        List<UUID> ids = records.stream().map(r -> r.id).toList();
        String assigned = NonComplianceResource.ASSIGNED_SINCE;
        String late = "(s.received_at>sh.starts_at-make_interval(mins=>" + NonComplianceResource.RELIEF_LATE_FROM_MINUTES + ") or " + assigned + ">sh.starts_at)";
        List<Object[]> rows = em.createNativeQuery("""
            select i.id,
              case
                when s.received_at is not null and %s then 'Relevo registrado tarde'
                when s.received_at is not null then 'Relevo registrado'
                when %s>sh.starts_at then 'Asignación tardía'
                when sh.ends_at<=now() or %s then 'Relevo no realizado'
                else 'Relevo no registrado'
              end,
              case
                when s.received_at is not null and %s then 'Registrado fuera de hora'
                when s.received_at is not null then 'Registrado a tiempo'
                when %s>sh.starts_at then 'Asignado fuera de hora'
                when sh.ends_at<=now() then 'Cerró sin relevo'
                when %s then 'Puesto sin cobertura'
                else 'Sigue sin registro'
              end
            from incident_notification i
            join operational_assignment a on a.instance_country_id=i.instance_country_id
              and a.id=case when cast(i.payload_json as jsonb)->>'nonComplianceId' ~ '^RELEVO:[0-9a-fA-F-]{36}(:|$)'
                then cast(substring(cast(i.payload_json as jsonb)->>'nonComplianceId' from 8 for 36) as uuid) end
            join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            left join operator_relief_submission s on s.instance_country_id=a.instance_country_id and s.assignment_id=a.id
              and s.employee_id=coalesce(a.actual_employee_id,a.employee_id)
            where i.instance_country_id=:tenant and i.id in (:ids) and %s
            """.formatted(late, assigned, NonComplianceResource.reliefLateExpired("now()"), late, assigned, NonComplianceResource.reliefLateExpired("now()"),
                // Si el turno pasó a otro agente, el estado de hoy es del nuevo: el incidente conserva el título con que se emitió.
                NonComplianceResource.aboutCurrentAgent("(" + NonComplianceResource.INCIDENT_AGENTS + ")")))
            .setParameter("tenant", tenantId).setParameter("ids", ids).getResultList();
        Map<UUID, ReliefCopy> out = new HashMap<>();
        for (Object[] row : rows) {
            UUID id = row[0] instanceof UUID u ? u : UUID.fromString(row[0].toString());
            out.put(id, new ReliefCopy(row[1].toString(), row[2].toString()));
        }
        return out;
    }

    /** Prefijos que la Consola puso al notificar el relevo, del más largo al más corto. «Relevo tardío» es el nombre anterior de «Asignación tardía». */
    static final List<String> RELIEF_TITLE_PREFIXES = List.of(
        "Relevo registrado tarde", "Relevo no registrado", "Relevo no realizado", "Relevo tardío", "Asignación tardía", "Relevo registrado");

    /** Sustituye la etiqueta guardada por el estado actual y conserva el puesto (« · Guardianía»). */
    static String withCurrentReliefStatus(String title, String current) {
        if (title == null || current == null || current.isBlank()) return title;
        for (String prefix : RELIEF_TITLE_PREFIXES) {
            if (title.startsWith(prefix)) return current + title.substring(prefix.length());
        }
        return title;
    }

    private ObjectNode view(IncidentNotificationEntity record, List<IncidentSanctionEmployeeEntity> sanctions,
                            List<com.cajamarca.sgi.comando.sanction.SanctionEntity> registry, ReliefCopy currentRelief) throws JsonProcessingException {
        ObjectNode data = (ObjectNode) mapper.readTree(record.payloadJson);
        if (currentRelief != null) {
            data.put("title", withCurrentReliefStatus(data.path("title").asText(""), currentRelief.title()));
            data.put("reliefLabel", currentRelief.label());
        }
        data.put("id", record.id.toString());
        data.put("code", record.code);
        data.put("status", record.status);
        data.put("companyId", record.companyId == null ? "" : record.companyId.toString());
        data.put("pointId", record.pointId == null ? "" : record.pointId.toString());
        data.put("postId", record.postId == null ? "" : record.postId.toString());
        data.put("operationalReportId", record.operationalReportId == null ? "" : record.operationalReportId.toString());
        data.put("categoryCatalogId", record.categoryCatalogId == null ? "" : record.categoryCatalogId.toString());
        data.put("subcategoryCatalogId", record.subcategoryCatalogId == null ? "" : record.subcategoryCatalogId.toString());
        data.put("incidentTypeCatalogId", record.incidentTypeCatalogId == null ? "" : record.incidentTypeCatalogId.toString());
        data.put("severityCatalogId", record.severityCatalogId == null ? "" : record.severityCatalogId.toString());
        data.put("createdAt", record.createdAt.toString());
        data.put("updatedAt", record.updatedAt.toString());
        data.put("sanctionDeliveryStatus", record.sanctionDeliveryStatus == null ? "NOT_REQUIRED" : record.sanctionDeliveryStatus);
        data.put("sanctionDeliveryAttempts", record.sanctionDeliveryAttempts);
        if (record.sanctionEventId != null) data.put("sanctionEventId", record.sanctionEventId.toString());
        if (record.sanctionSentAt != null) data.put("sanctionSentAt", record.sanctionSentAt.toString());
        var sanctionItems = data.putArray("sanctions");
        for (IncidentSanctionEmployeeEntity sanction : sanctions) {
            ObjectNode item = sanctionItems.addObject();
            item.put("id", sanction.id.toString());
            item.put("employeeId", sanction.employeeId.toString());
            item.put("personaId", sanction.personaId);
            item.put("status", sanction.decisionStatus);
            if (sanction.dhoSanctionId != null) item.put("dhoSanctionId", sanction.dhoSanctionId);
            if (sanction.decisionReason != null) item.put("reason", sanction.decisionReason);
            if (sanction.decidedBy != null) item.put("responsible", sanction.decidedBy);
            if (sanction.decidedAt != null) item.put("decidedAt", sanction.decidedAt.toString());
        }
        if (!sanctions.isEmpty()) data.put("sanctionDecisionStatus", aggregateSanctionStatus(sanctions));
        // Flujo v2: sanciones del registro único (una por colaborador) con su estado actual.
        var registryItems = data.putArray("sanctionRegistry");
        for (var s : registry) registryItems.addObject().put("id", s.id.toString()).put("employeeId", s.employeeId.toString())
            .put("severity", s.severity).put("status", s.status);
        return data;
    }

    private static String aggregateSanctionStatus(List<IncidentSanctionEmployeeEntity> sanctions) {
        Set<String> statuses = new HashSet<>();
        for (IncidentSanctionEmployeeEntity sanction : sanctions) statuses.add(sanction.decisionStatus);
        if (statuses.size() == 1) return statuses.iterator().next();
        return "MIXED";
    }

    /** El incidente guardado era de un Puesto de Coordinación, aunque ahora llegue con otra ubicación. */
    private boolean wasCoordination(IncidentNotificationEntity record) {
        try { return record.payloadJson != null && !text(mapper.readTree(record.payloadJson), "coordinationPostId").isEmpty(); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { return false; }
    }
    private static String text(JsonNode body, String key) { return body.path(key).asText("").trim(); }
    private static UUID uuid(JsonNode body, String key) {
        String value = text(body, key);
        if (value.isEmpty()) return null;
        try { return UUID.fromString(value); }
        catch (IllegalArgumentException e) { throw new BadRequestException(key + " inválido"); }
    }
    private static UUID onlyCollaboratorId(JsonNode body) {
        JsonNode ids = body.path("collaboratorIds");
        if (!ids.isArray() || ids.size() != 1) throw new BadRequestException("Seleccione un único colaborador asignado al turno en curso");
        try { return UUID.fromString(ids.get(0).asText()); }
        catch (IllegalArgumentException e) { throw new BadRequestException("colaboradorIds inválido"); }
    }
}
