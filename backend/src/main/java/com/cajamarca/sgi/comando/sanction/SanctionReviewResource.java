package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.console.ConsoleCaseResource;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.operation.ConsolePage;
import com.cajamarca.sgi.comando.operation.DhoSanctionCatalogAdapter;
import com.cajamarca.sgi.comando.operation.IncidentNotificationResource;
import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.*;

/** Sanciones: consulta (Novedades y Consola) y decisión de Coordinador/Asistente sobre las Graves en Novedades. */
@Path("/api/sanctions")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class SanctionReviewResource {
    private static final Logger LOG = Logger.getLogger(SanctionReviewResource.class);
    private static final String REVIEW_ROLES_COORD = "COORDINADOR_COMPANIA";
    private static final String REVIEW_ROLES_ASSIST = "ASISTENTE_COORDINACION";

    @Inject com.cajamarca.sgi.comando.settings.SanctionSettings settings;
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject SecurityIdentity identity;
    @Inject StorageService storage;
    @Inject SanctionService sanctions;
    @Inject SanctionEvidence evidence;
    @Inject CountryZone countryZone;
    @Inject DhoSanctionCatalogAdapter dhoCatalogAdapter;

    public record DecisionRequest(String comment, Long reglamentoId) {}
    public record DhoReglamentoRow(long id, String nombre, String descripcion, String nivelFalta, Integer porcentajeDescuento) {}
    public record DecisionResponse(UUID sanctionId, String status, String message) {}
    public record SanctionRow(UUID id, String originType, UUID originId, String status, String severity, String description,
                              Instant occurredAt, Instant createdAt, UUID employeeId, String employeeName, String emitterName,
                              UUID companyId, String companyName, String clientName, String pointName, String postName,
                              boolean impugnable, Instant impugnationDueAt, String deliveryStatus, String approvedBy, Instant approvedAt,
                              String reviewComment, int imageCount, String deliveryLastError, int deliveryAttempts,
                              Instant deliverySentAt, boolean deliveryIssue, String city, String approvedByRole) {}
    public record HistoryRow(String action, String previousStatus, String resultingStatus, String actor, String actorRole,
                             String comment, Instant createdAt) {}
    public record SanctionDetail(SanctionRow sanction, List<HistoryRow> history) {}

    /** Lugar de la sanción: el Punto y Puesto del cliente o, si es de un supervisor o monitor, su Puesto de Coordinación. */
    private static final String PLACE = """
        left join point pt on pt.id=s.point_id and pt.instance_country_id=s.instance_country_id
        left join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
        left join coordination_post cp on cp.id=s.coordination_post_id and cp.instance_country_id=s.instance_country_id
        join lateral (select coalesce(pt.company_id,cp.company_id) as company_id, pt.city,
            case when cp.id is null then pt.client_name else '%s' end as client_name,
            case when cp.id is null then pt.name else '%s' end as name,
            coalesce(po.name,cp.name) as post_name) p on p.company_id is not null
        left join company co on co.id=p.company_id and co.instance_country_id=s.instance_country_id
        """.formatted(IncidentNotificationResource.COORDINATION_CLIENT, IncidentNotificationResource.COORDINATION_POINT);

    private static final String SELECT = """
        select s.id,s.origin_type,s.origin_id,s.status,s.severity,s.description,s.occurred_at,s.created_at,s.employee_id,
               coalesce(ae.full_name,'Agente sin ficha'),coalesce(se.full_name,s.emitter_username),p.company_id,co.name,p.client_name,p.name,
               p.post_name,s.impugnable,s.impugnation_due_at,s.delivery_status,""" + ConsoleCaseResource.userName("s.approved_by").replace("=:t ", "=:tenant ") + """
               ,s.approved_at,s.review_comment,
               case when s.origin_type='SUPERVISION' then (select count(*) from supervisor_evaluation_sanction_image i where i.evaluation_id=s.origin_id) else -1 end,
               s.delivery_last_error,s.delivery_attempts,s.delivery_sent_at,
               (s.delivery_status='FAILED' or (s.delivery_status='PENDING' and s.delivery_last_error='AGENT_PERSONA_ID_MISSING')),
               p.city,s.approved_by_role
        from sanction s
        """ + PLACE + """
        left join employee_operational_snapshot ae on ae.instance_country_id=s.instance_country_id and ae.employee_id=s.employee_id
        left join employee_operational_snapshot se on se.instance_country_id=s.instance_country_id and se.employee_id=s.emitter_employee_id
        where s.instance_country_id=:tenant
        """;

    private static final String DELIVERY_ISSUE =
        "(s.delivery_status='FAILED' or (s.delivery_status='PENDING' and s.delivery_last_error='AGENT_PERSONA_ID_MISSING'))";

    /** Sanciones dentro del alcance del usuario; por defecto, las pendientes de revisión. */
    @GET
    public List<SanctionRow> list(@QueryParam("status") String status, @QueryParam("origin") String origin,
                                  @QueryParam("delivery") String delivery) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        String filter = status == null || status.isBlank() ? null : status.trim().toUpperCase(Locale.ROOT);
        String originFilter = origin == null || origin.isBlank() ? null : origin.trim().toUpperCase(Locale.ROOT);
        var query = em.createNativeQuery(SELECT + " and p.company_id in (:companies)"
                + (filter == null ? "" : " and s.status=:status") + (originFilter == null ? "" : " and s.origin_type=:origin")
                // delivery=ISSUES: envío a DHO fallido o detenido porque el agente no tiene persona_id.
                + ("ISSUES".equalsIgnoreCase(delivery == null ? "" : delivery.trim()) ? " and " + DELIVERY_ISSUE : "")
                + " order by s.created_at desc limit 500")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies);
        if (filter != null) query.setParameter("status", filter);
        if (originFilter != null) query.setParameter("origin", originFilter);
        @SuppressWarnings("unchecked") List<Object[]> rows = query.getResultList();
        return rows.stream().map(this::withImages).toList();
    }

    /** Valores tal como los muestra la Consola, para la búsqueda de texto de la pestaña Sanciones. */
    /** Como la pantalla: firmes, rechazadas y anuladas al final; dentro de cada grupo, por la fecha del hecho. */
    public static final String CLOSED_LAST = "case when s.status in ('FIRM','REJECTED','ANNULLED') then 1 else 0 end";
    private static final String HAYSTACK = "concat_ws(' ','SAN-'||upper(left(cast(s.id as text),8)),coalesce(ae.full_name,'Agente sin ficha'),s.description,p.client_name,p.name,p.post_name,"
        + "coalesce(se.full_name,s.emitter_username),co.name)";

    /**
     * Página de sanciones de la Consola con el total real (sin el tope de 500 del listado). Filtra por los mismos campos
     * que la pestaña: fecha del hecho en días del país, texto, Compañía, Cliente, Punto, Puesto, Agente y uno o más
     * estados (statuses=REJECTED,ANNULLED para "Descartada"). Orden como la Consola: primero las abiertas y al final firmes, rechazadas y anuladas;
     * dentro de cada grupo, por fecha del hecho (la más reciente primero).
     */
    @GET @Path("/page")
    public ConsolePage<SanctionRow> page(@QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo,
                                         @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                                         @QueryParam("query") String query, @QueryParam("company") String company,
                                         @QueryParam("client") String client, @QueryParam("point") String point,
                                         @QueryParam("post") String post, @QueryParam("agent") String agent,
                                         @QueryParam("statuses") String statuses, @QueryParam("city") String city,
                                         @QueryParam("origins") String origins) {
        ConsolePage.checkWindow(offset, limit);
        CountryDayRange range = CountryDayRange.parse(dateFrom, dateTo, () -> countryZone.zone());
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        StringBuilder where = new StringBuilder(" and p.company_id in (:companies)");
        if (range != null) { where.append(" and s.occurred_at>=:from and s.occurred_at<:to"); params.put("from", range.start()); params.put("to", range.end()); }
        eq(where, params, "fCompany", company, "co.name");
        eq(where, params, "fClient", client, "p.client_name");
        eq(where, params, "fPoint", point, "p.name");
        eq(where, params, "fPost", post, "p.post_name");
        eq(where, params, "fAgent", agent, "coalesce(ae.full_name,'Agente sin ficha')");
        eq(where, params, "fCity", city, "p.city");
        // Consola › Novedades: las sanciones de un incidente ya se ven en el incidente; se piden solo Supervisión y Sistema.
        List<String> originList = origins == null ? List.of() : Arrays.stream(origins.split(",")).map(String::trim)
            .filter(x -> !x.isEmpty()).map(x -> x.toUpperCase(Locale.ROOT)).toList();
        if (!originList.isEmpty()) { where.append(" and s.origin_type in (:fOrigins)"); params.put("fOrigins", originList); }
        List<String> states = statuses == null ? List.of() : Arrays.stream(statuses.split(",")).map(String::trim)
            .filter(x -> !x.isEmpty()).map(x -> x.toUpperCase(Locale.ROOT)).toList();
        if (!states.isEmpty()) { where.append(" and s.status in (:fStatuses)"); params.put("fStatuses", states); }
        if (query != null && !query.isBlank()) { where.append(" and strpos(lower(").append(HAYSTACK).append("), lower(:fQuery))>0"); params.put("fQuery", query.trim()); }
        String from = SELECT.substring(SELECT.indexOf("\nfrom sanction s"));
        var count = em.createNativeQuery("select count(*)" + from + where);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        var pageQuery = em.createNativeQuery(SELECT + where + " order by " + CLOSED_LAST + ", s.occurred_at desc, s.id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        @SuppressWarnings("unchecked") List<Object[]> rows = pageQuery.getResultList();
        return new ConsolePage<>(rows.stream().map(this::withImages).toList(), total);
    }

    public record CatalogRow(String company, String client, String point, String post, String agent, String status) {}

    /** Combinaciones de Compañía, Cliente, Punto, Puesto, Agente y estado del alcance, para las listas de filtros. */
    @GET @Path("/catalog")
    public List<CatalogRow> catalog() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
            select distinct co.name, p.client_name, p.name, p.post_name, coalesce(ae.full_name,'Agente sin ficha'), s.status
            from sanction s
            """ + PLACE + """
            left join employee_operational_snapshot ae on ae.instance_country_id=s.instance_country_id and ae.employee_id=s.employee_id
            where s.instance_country_id=:tenant and p.company_id in (:companies)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies).getResultList();
        return rows.stream().map(r -> new CatalogRow(str(r[0]), str(r[1]), str(r[2]), str(r[3]), str(r[4]), str(r[5]))).toList();
    }

    private static void eq(StringBuilder where, Map<String, Object> params, String name, String value, String column) {
        if (value == null || value.isBlank()) return;
        where.append(" and trim(").append(column).append(")").append("=:").append(name);
        params.put(name, value.trim());
    }

    /** Cada paso con el nombre de la persona; el Supervisor que la registró se guarda con su usuario de IDENT (un UUID) y su nombre sale de su ficha (por empleado o, si no se guardó, por persona). */
    @GET @Path("/{id}")
    public SanctionDetail detail(@PathParam("id") UUID id) {
        SanctionRow row = readable(id);
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
            select h.action,h.previous_status,h.resulting_status,case when h.actor=s.emitter_username and se.full_name is not null then se.full_name else %s end,
                   h.actor_role,h.comment,h.created_at
            from sanction_history h
            join sanction s on s.id=h.sanction_id and s.instance_country_id=h.instance_country_id
            left join employee_operational_snapshot se on se.instance_country_id=s.instance_country_id
                 and (se.employee_id=s.emitter_employee_id or s.emitter_employee_id is null and se.persona_id=s.emitter_persona_id)
            where h.instance_country_id=:t and h.sanction_id=:id order by h.created_at,h.id
            """.formatted(ConsoleCaseResource.userName("h.actor"))).setParameter("t", tenant.instanceCountryId()).setParameter("id", id).getResultList();
        List<HistoryRow> history = rows.stream().map(r -> new HistoryRow(str(r[0]), str(r[1]), str(r[2]), str(r[3]), str(r[4]),
            str(r[5]), instant(r[6]))).toList();
        return new SanctionDetail(row, history);
    }

    /** Imagen de la sanción (1..3): las del paso 6 de la supervisión o las de la descripción del incidente. */
    @GET @Path("/{id}/images/{position}")
    public Response image(@PathParam("id") UUID id, @PathParam("position") int position) {
        SanctionRow row = readable(id);
        List<EvidenceObject> images = evidence.images(tenant.instanceCountryId(), row.originType(), row.originId());
        if (position < 1 || position > images.size()) throw new NotFoundException("Imagen de sanción no encontrada");
        EvidenceObject o = images.get(position - 1);
        return Response.ok(storage.read(o.bucket, o.objectKey)).type(o.contentType)
            .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").build();
    }

    @POST @Path("/{id}/approve")
    @RolesAllowed({REVIEW_ROLES_COORD, REVIEW_ROLES_ASSIST})
    @Transactional
    public DecisionResponse approve(@PathParam("id") UUID id, DecisionRequest body) {
        Long reglamentoId = body == null ? null : body.reglamentoId();
        if ((reglamentoId == null || reglamentoId <= 0) && dhoCatalogAdapter.hasEntries(tenant.instanceCountryId()))
            throw new BadRequestException("Debe elegir el reglamento infringido (catálogo de RRHH) antes de aprobar.");
        if (reglamentoId != null && reglamentoId <= 0) reglamentoId = null;
        SanctionEntity s = lockedForReview(id);
        if (SanctionRules.APPROVED.equals(s.status)) return new DecisionResponse(id, s.status, "La sanción ya había sido aprobada.");
        requirePending(s);
        sanctions.approve(s, scope.username(), actorRole(), IdentIdentity.personaId(identity), reglamentoId,
            clean(body == null ? null : body.comment()));
        return new DecisionResponse(id, s.status, "Sanción aprobada. Se enviará a RRHH; cuando RRHH la registre, el agente tendrá %d h para impugnarla en CM Conmigo."
            .formatted(settings.impugnationWindow(tenant.instanceCountryId()).toHours()));
    }

    /** Catálogo vigente de reglamentos de sanción en DHO, para elegir el infringido antes de aprobar una Grave. */
    @GET @Path("/dho-catalog")
    @RolesAllowed({REVIEW_ROLES_COORD, REVIEW_ROLES_ASSIST})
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

    @POST @Path("/{id}/reject")
    @RolesAllowed({REVIEW_ROLES_COORD, REVIEW_ROLES_ASSIST})
    @Transactional
    public DecisionResponse reject(@PathParam("id") UUID id, DecisionRequest body) {
        String comment = clean(body == null ? null : body.comment());
        if (comment == null) throw new BadRequestException("Para rechazar la sanción debe ingresar un comentario.");
        SanctionEntity s = lockedForReview(id);
        if (SanctionRules.REJECTED.equals(s.status)) return new DecisionResponse(id, s.status, "La sanción ya había sido rechazada.");
        requirePending(s);
        sanctions.reject(s, scope.username(), actorRole(), IdentIdentity.personaId(identity), comment);
        return new DecisionResponse(id, s.status, "Sanción rechazada. No se enviará a RRHH.");
    }

    private SanctionEntity lockedForReview(UUID id) {
        SanctionEntity s = SanctionEntity.find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId())
            .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (s == null) throw new NotFoundException("Sanción no encontrada.");
        scope.requireCompanyForCompanyRoles(companyId(s));
        return s;
    }

    private UUID companyId(SanctionEntity s) {
        if (s.coordinationPostId != null) {
            CoordinationPost post = CoordinationPost.find("id=?1 and instanceCountryId=?2", s.coordinationPostId, tenant.instanceCountryId()).firstResult();
            if (post == null) throw new NotFoundException("Puesto de Coordinación no encontrado.");
            return post.companyId;
        }
        PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", s.pointId, tenant.instanceCountryId()).firstResult();
        if (point == null) throw new NotFoundException("Punto no encontrado.");
        return point.companyId;
    }

    private static void requirePending(SanctionEntity s) {
        if (!SanctionRules.PENDING_APPROVAL.equals(s.status))
            throw new ClientErrorException("Solo una sanción Grave pendiente de revisión puede aprobarse o rechazarse.", 409);
    }

    private SanctionRow readable(UUID id) {
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery(SELECT + " and s.id=:id")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("id", id).getResultList();
        if (rows.isEmpty()) throw new NotFoundException("Sanción no encontrada.");
        SanctionRow row = withImages(rows.get(0));
        if (!scope.canAccessCompanyForCompanyRoles(row.companyId())) throw new ForbiddenException("La sanción está fuera de su alcance.");
        return row;
    }

    /** Las sanciones de incidente cuentan sus imágenes desde el payload del incidente (-1 en la consulta). */
    private SanctionRow withImages(Object[] r) {
        SanctionRow row = row(r);
        if (row.imageCount() >= 0) return row;
        int count = evidence.images(tenant.instanceCountryId(), row.originType(), row.originId()).size();
        return new SanctionRow(row.id(), row.originType(), row.originId(), row.status(), row.severity(), row.description(),
            row.occurredAt(), row.createdAt(), row.employeeId(), row.employeeName(), row.emitterName(), row.companyId(),
            row.companyName(), row.clientName(), row.pointName(), row.postName(), row.impugnable(), row.impugnationDueAt(),
            row.deliveryStatus(), row.approvedBy(), row.approvedAt(), row.reviewComment(), count,
            row.deliveryLastError(), row.deliveryAttempts(), row.deliverySentAt(), row.deliveryIssue(), row.city(), row.approvedByRole());
    }

    private String actorRole() {
        return identity.hasRole(REVIEW_ROLES_COORD) ? REVIEW_ROLES_COORD : REVIEW_ROLES_ASSIST;
    }

    private static SanctionRow row(Object[] r) {
        return new SanctionRow(uuid(r[0]), str(r[1]), uuid(r[2]), str(r[3]), str(r[4]), str(r[5]), instant(r[6]), instant(r[7]),
            uuid(r[8]), str(r[9]), str(r[10]), uuid(r[11]), str(r[12]), str(r[13]), str(r[14]), str(r[15]),
            Boolean.TRUE.equals(r[16]), instant(r[17]), str(r[18]), str(r[19]), instant(r[20]), str(r[21]),
            r[22] == null ? 0 : ((Number) r[22]).intValue(), str(r[23]), r[24] == null ? 0 : ((Number) r[24]).intValue(),
            instant(r[25]), Boolean.TRUE.equals(r[26]), r.length > 27 ? str(r[27]) : null, r.length > 28 ? str(r[28]) : null);
    }

    private static String clean(String value) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        return v.length() > 1000 ? v.substring(0, 1000) : v;
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        return Instant.parse(v.toString());
    }
}
