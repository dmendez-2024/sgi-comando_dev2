package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.operation.IncidentCatalogService;
import com.cajamarca.sgi.comando.operator.GeoDistance;
import com.cajamarca.sgi.comando.settings.EvidenceLocationSettings;
import com.cajamarca.sgi.comando.storage.Digests;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@ApplicationScoped
public class ClientIncidentActions {
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject IncidentCatalogService catalogs;
    @Inject ClientPointQueries points;
    @Inject EvidenceLocationSettings settings;
    @Inject ClientMediaSigner signer;
    @Inject ClientEvidenceQueries evidence;
    @ConfigProperty(name="sgi.client-api.incidents.enabled") boolean enabled;
    @ConfigProperty(name="sgi.client-api.incidents.roles") Set<String> roles;
    @ConfigProperty(name="sgi.client-api.incidents.max-age-days") int maxAgeDays;

    void access(ClientRequest r, boolean write) {
        if (!enabled) throw ClientApiException.unavailable("Los servicios de incidentes del CCC están desactivados.", 300);
        if (!roles.contains(r.role())) throw new ClientApiException(403, "ROLE_NOT_ENABLED", "El rol no está habilitado para incidentes.");
        if (write && r.email() == null) throw ClientApiException.invalidParameter("X-User-Email", "Es obligatorio.");
    }

    @Transactional
    public JsonNode catalog(ClientRequest r) {
        access(r, false);
        return catalogs.clientCatalog();
    }

    // FOR UPDATE sobre una fila inexistente no serializa dos primeros envíos simultáneos.
    void lockKey(UUID tenant, String kind, UUID id) {
        em.createNativeQuery("select 1 from pg_advisory_xact_lock(hashtextextended(:key,0))")
            .setParameter("key", tenant + "/" + kind + "/" + id).getSingleResult();
    }

    @Transactional
    public Response create(ClientRequest r, String key, JsonNode body) {
        access(r, true);
        var input = ClientIncidentInput.create(body, key);
        String hash;
        try { hash = Digests.sha256Hex(mapper.writeValueAsBytes(input.forHash())); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        lockKey(r.tenant(), "incident", input.clientRequestId());
        var existing = ClientSql.rows(em.createNativeQuery("""
            select q.user_subject,q.payload_hash,cast(q.creation_receipt as text),o.point_id
            from client_incident_request q join operator_operational_report o on o.id=q.report_id
            where q.instance_country_id=:t and q.client_request_id=:key
            """).setParameter("t", r.tenant()).setParameter("key", input.clientRequestId()));
        if (!existing.isEmpty()) {
            Object[] row = existing.getFirst();
            if (!r.subject().equals(row[0])) throw ClientApiException.notFound();
            ClientSql.requireVisiblePoint(em, r, Rows.uuid(row[3]));
            if (!hash.equals(row[1])) throw new ClientApiException(409, "IDEMPOTENCY_CONFLICT", "La llave ya identifica otro contenido.");
            try { return reply(r, 200, mapper.readTree((String)row[2])); }
            catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        }
        if (input.occurredAt().isAfter(r.now().plus(5, ChronoUnit.MINUTES))
                || input.occurredAt().isBefore(r.now().minus(maxAgeDays, ChronoUnit.DAYS)))
            throw ClientApiException.invalidParameter("occurredAt", "Fecha fuera del intervalo permitido.");
        var visible = points.points(r, null, input.pointId(), new ClientParams.Paging(0, 1)).items();
        if (visible.isEmpty()) throw ClientApiException.notFound();
        var point = visible.getFirst();
        if (input.postId() != null && point.posts().stream().noneMatch(p -> p.id().equals(input.postId())))
            throw ClientApiException.invalidParameter("postId", "El puesto debe pertenecer al punto.");
        var loc = input.location();
        var center = point.location();
        String flag = center.latitude() != null && GeoDistance.meters(loc.latitude(), loc.longitude(),
            center.latitude(), center.longitude()) > settings.defaultRadius(r.tenant()) ? "OUT_OF_RADIUS" : null;
        IncidentCatalogService.ReportCategories categories;
        try {
            categories = catalogs.reportCategories(input.categoryId(), input.subcategoryId(), input.incidentTypeId(), input.severity());
        } catch (IncidentCatalogService.InvalidSelection e) {
            throw ClientApiException.invalidParameter(e.field(), e.getMessage());
        }
        UUID id = UUID.randomUUID();
        Instant now = r.now().truncatedTo(ChronoUnit.MICROS);
        Long persona = r.personaId() == null ? null : Long.valueOf(r.personaId());
        String email = r.email().toLowerCase(Locale.ROOT);
        // Mismo formato y secuencia que los incidentes registrados en Comando (IncidentNotificationResource).
        String code = "INC-" + now.atZone(java.time.ZoneId.of("America/Guayaquil")).getYear() + "-" + String.format("%06d",
            ((Number)em.createNativeQuery("select nextval('incident_notification_code_seq')").getSingleResult()).longValue());
        em.createNativeQuery("""
            insert into operator_operational_report
              (id,instance_country_id,username,point_id,post_id,report_type,category,subcategory,title,description,severity,
               occurred_at,latitude,longitude,accuracy_m,location_source,location_flag,status,source,routing_target,
               routing_status,photo_count,payload_hash,reporter_persona_id,reporter_name,plan_x,plan_y,code,created_at,updated_at)
            values (:id,:t,:email,:point,:post,'INCIDENT',:category,:sub,:title,:description,:severity,:occurred,
                    :lat,:lon,:accuracy,:source,:flag,'CONFIRMED','SGI_CCC','STC','PENDING_INTEGRATION',:photos,:hash,:persona,:reporterName,:planX,:planY,:code,:now,:now)
            """).setParameter("id", id).setParameter("t", r.tenant()).setParameter("email", email)
            .setParameter("point", point.id()).setParameter("post", input.postId()).setParameter("category", categories.category())
            .setParameter("sub", categories.subcategory()).setParameter("title", input.title()).setParameter("description", input.description())
            .setParameter("severity", input.severity()).setParameter("occurred", input.occurredAt()).setParameter("lat", loc.latitude())
            .setParameter("lon", loc.longitude()).setParameter("accuracy", loc.accuracyM()).setParameter("source", loc.source())
            .setParameter("flag", flag).setParameter("photos", input.photoCount()).setParameter("hash", hash)
            .setParameter("persona", persona).setParameter("reporterName", input.reporterName())
            .setParameter("planX", input.planPosition() == null ? null : input.planPosition().x())
            .setParameter("planY", input.planPosition() == null ? null : input.planPosition().y())
            .setParameter("code", code).setParameter("now", now).executeUpdate();
        ObjectNode receipt = mapper.createObjectNode().put("id", id.toString()).put("clientRequestId", key.toLowerCase(Locale.ROOT))
            .put("pointId", point.id().toString()).put("code", code).put("status", "CONFIRMED").put("source", "SGI_CCC")
            .put("photoCount", input.photoCount()).put("photoStatus", input.photoCount() == 1 ? "MISSING" : "NONE")
            .put("createdAt", now.toString());
        ObjectNode location = mapper.valueToTree(loc);
        receipt.set("location", location.put("flag", flag));
        em.createNativeQuery("""
            insert into client_incident_request
                (id,instance_country_id,client_request_id,report_id,service_client_id,user_subject,user_email,user_role,
                 user_persona_id,correlation_id,payload_hash,category_id,subcategory_id,incident_type_id,creation_receipt,created_at)
            values (:id,:t,:key,:report,:client,:subject,:email,:role,:persona,:corr,:hash,:category,:sub,:type,cast(:receipt as jsonb),:now)
            """).setParameter("id", UUID.randomUUID()).setParameter("t", r.tenant()).setParameter("key", input.clientRequestId())
            .setParameter("report", id).setParameter("client", r.serviceClientId()).setParameter("subject", r.subject())
            .setParameter("email", email).setParameter("role", r.role()).setParameter("persona", persona)
            .setParameter("corr", r.correlationId()).setParameter("hash", hash).setParameter("category", input.categoryId())
            .setParameter("sub", input.subcategoryId()).setParameter("type", input.incidentTypeId()).setParameter("receipt", receipt.toString())
            .setParameter("now", now).executeUpdate();
        return reply(r, 201, receipt);
    }

    static Response reply(ClientRequest r, int status, Object body) {
        return ClientApiGuard.common(Response.status(status).entity(body), r.correlationId()).build();
    }

    static final String OWNED = """
        from client_incident_request q join operator_operational_report o on o.id=q.report_id and o.instance_country_id=q.instance_country_id
        join point pt on pt.id=o.point_id and pt.instance_country_id=o.instance_country_id
        where q.instance_country_id=:t and q.user_subject=:subject and o.source='SGI_CCC' and
        """;

    Query owned(ClientRequest r, String select, String suffix) {
        return ClientSql.scoped(em.createNativeQuery(select + OWNED + r.scope().points("pt") + suffix), r)
            .setParameter("subject", r.subject());
    }

    private static final String DETAIL = """
        select cast(q.creation_receipt as text),o.status,o.title,o.description,o.severity,o.occurred_at,o.post_id,
               q.category_id,q.subcategory_id,q.incident_type_id,
               (select e.id from evidence_object e where e.instance_country_id=q.instance_country_id and e.event_id=o.id
                  and e.target_type='OPERATIONAL_REPORT' and e.target_id=o.id and e.status in ('STORED','ATTACHED') limit 1),
               o.plan_x,o.plan_y
        """;

    record Page(int page, int size, long total, List<ObjectNode> items) implements ClientApiDto.Paged {}

    @Transactional
    public Page mine(ClientRequest r, String page, String size) {
        access(r, false);
        var p = ClientParams.paging(page, size);
        if (r.scope().empty()) return new Page(p.page(), p.size(), 0, List.of());
        long total = ClientSql.count(owned(r, "select count(*) ", ""));
        var rows = ClientSql.rows(owned(r, DETAIL, " order by q.created_at desc,q.id")
            .setFirstResult(p.offset()).setMaxResults(p.size()));
        return new Page(p.page(), p.size(), total, rows.stream().map(row -> detail(r, row)).toList());
    }

    @Transactional
    public ObjectNode one(ClientRequest r, String key) {
        access(r, false);
        UUID id = ClientParams.requiredUuid("clientRequestId", key);
        if (r.scope().empty()) throw ClientApiException.notFound();
        var rows = ClientSql.rows(owned(r, DETAIL, " and q.client_request_id=:id").setParameter("id", id));
        if (rows.isEmpty()) throw ClientApiException.notFound();
        return detail(r, rows.getFirst());
    }

    private ObjectNode detail(ClientRequest r, Object[] row) {
        ObjectNode item;
        try { item = (ObjectNode)mapper.readTree((String)row[0]); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        item.put("status", Rows.str(row[1])).put("title", Rows.str(row[2])).put("description", Rows.str(row[3]))
            .put("severity", Rows.str(row[4])).put("occurredAt", Rows.instant(row[5]).toString()).put("postId", Rows.str(row[6]))
            .put("categoryId", Rows.str(row[7])).put("subcategoryId", Rows.str(row[8])).put("incidentTypeId", Rows.str(row[9]));
        if (row[11] != null && row[12] != null)
            item.putArray("planPosition").add(((Number)row[11]).doubleValue()).add(((Number)row[12]).doubleValue());
        UUID photo = Rows.uuid(row[10]);
        if (photo != null) {
            Instant expires = r.now().plus(evidence.effectiveTtl()).truncatedTo(ChronoUnit.SECONDS);
            item.put("photoStatus", "STORED").put("photoUrl", signer.url(ClientMediaSigner.EVIDENCE, photo, r.subject(), expires))
                .put("photoExpiresAt", expires.toString());
        }
        return item;
    }
}
