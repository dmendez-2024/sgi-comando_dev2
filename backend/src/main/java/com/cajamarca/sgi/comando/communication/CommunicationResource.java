package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.socket.SocketPresence;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.*;
import java.util.*;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;

/**
 * Pantalla Operaciones › Comunicación de la web de SGI: Comando (W01–W15 de docs/PLAN_COMUNICACION_AGENTES.md).
 * Autenticación de la web, sin cambios: token de IDENT (aud SGI_COM) o usuario UAT; el token de SGI Operador recibe 403 en
 * esta ruta (IdentAccessFilter). Cada usuario ve solo sus conversaciones: lo ajeno responde 404.
 * <p>Sus conversaciones son las que inició (lado OWNER) y, si el usuario también es empleado (p. ej. Coordinador o Monitor),
 * las que otro usuario le envió (lado RECIPIENT) y la sala Cajamarca con sus unidireccionales (lado BROADCAST); ver
 * {@link ReceivedConversations}.
 */
@Path("/api/communication")
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","MONITOR"})
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class CommunicationResource {
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    /** Lado del usuario: la inició, se la enviaron o es la sala Cajamarca (unidireccionales, solo lectura). */
    public static final String OWNER = "OWNER", RECIPIENT = "RECIPIENT", BROADCAST = "BROADCAST";

    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject CommunicationSender sender;
    @Inject CommunicationConfig config;
    @Inject CommunicationRecipients recipients;
    @Inject CommunicationShifts shifts;
    @Inject CommunicationService service;
    @Inject CommunicationAttachments attachments;
    @Inject CommunicationRooms rooms;
    @Inject ReceivedConversations received;
    @Inject SocketPresence presence;
    @Inject com.cajamarca.sgi.comando.rrhh.DhoEmployeePhotoAdapter dho;
    @Inject EntityManager em;
    @Inject CommunicationOfficialPdf officialPdf;

    // ---- DTO ----
    public record Limits(int maxFiles, long maxImageBytes, long maxFileBytes, Set<String> imageTypes, Set<String> fileTypes) {}
    /**
     * canSendOneWay: el usuario puede enviar unidireccionales (anónimos); solo los Roles de sgi.communication.one-way-roles
     * (Presidente y Gerencia General). allowedModes repite lo mismo como lista para el selector de la web.
     * defaultCompanyId: compañía a la que pertenece el usuario (o la única de su alcance); null = todas.
     * canSendOfficial: el usuario puede enviar un Comunicado Oficial (sgi.communication.official-roles).
     */
    public record Access(boolean enabled, boolean canSend, int maxTextLength, String broadcastRoomName, Limits attachments,
                         boolean canSendOneWay, List<String> allowedModes, UUID defaultCompanyId, boolean canSendOfficial) {}
    public record Option(UUID id, String name, UUID parentId) {}
    public record Filters(List<Option> companies, List<Option> clients, List<Option> points, List<Option> posts) {}
    public record Summary(long total, long sent, long read, double readPct, long newReplies, long previousTotal, Double totalDeltaPct) {}
    public record RecipientView(UUID employeeId, String fullName, String role, boolean supervisor, String photoUrl,
                                UUID clientId, UUID pointId, String pointName, UUID postId, String postName, String coordinationPostName,
                                String shiftStatus, String shiftLabel, Instant shiftStartsAt, Instant shiftEndsAt, boolean reachable, Boolean online,
                                UUID companyId, String companyName, boolean hasPhoto) {}
    public record ConversationItem(UUID conversationId, UUID employeeId, String agentName, String agentRole, String photoUrl,
                                   String pointName, String postName, String coordinationPostName, Instant lastMessageAt,
                                   String lastMessagePreview, String lastMessageDirection, String lastMessageKind, String lastMessageStatus,
                                   int unreadReplies, boolean agentVisible, String status, String agentFullName,
                                   UUID companyId, String companyName, boolean hasPhoto, String side) {}
    public record ConversationPage(List<ConversationItem> items, String nextCursor) {}
    public record ConversationDetail(UUID conversationId, UUID employeeId, String agentName, String agentRole, String photoUrl,
                                     String pointName, String postName, String coordinationPostName, String shiftStatus, String shiftLabel,
                                     Boolean online, boolean reachable, String status, boolean agentVisible, int unreadReplies,
                                     String agentFullName, boolean hasPhoto, String side, boolean canReply) {}
    /** Conversación abierta por el usuario: la suya (OWNER), una recibida (RECIPIENT) o la sala Cajamarca (BROADCAST). */
    record Opened(String side, CommunicationConversation conversation, CommunicationRoom room, List<UUID> mine) {}
    public record ChatItem(UUID id, String direction, String kind, String tag, String text, Instant sentAt, String status,
                           Instant deliveredAt, Instant readAt, String authorName, String failureReason,
                           List<CommunicationAttachments.View> attachments, boolean official, boolean blocking, boolean signatureRequired) {}
    public record ChatPage(List<ChatItem> items, boolean hasMore) {}
    public record ReadRequest(UUID upTo) {}
    public record ReadResult(int marked, int unreadReplies) {}
    public record Counts(int total, int sent, int delivered, int read, int failed) {}
    public record RecipientStatus(UUID chatMessageId, UUID conversationId, UUID employeeId, String fullName, String pointName, String postName,
                                  String status, Instant deliveredAt, Instant readAt, String readVia, String failureReason) {}
    public record MessageDetail(UUID messageId, String mode, String target, String text, Instant sentAt, String deliveryStatus,
                                Counts counts, List<RecipientStatus> recipients, List<CommunicationAttachments.View> attachments) {}
    public record Changes(String cursor, List<UUID> conversationIds, long newReplies) {}

    // ---- W01 ----
    @GET @Path("/access") @Transactional
    public Access access() {
        boolean oneWay = config.enabled() && sender.canSendOneWay();
        return new Access(config.enabled(), config.enabled(), CommunicationMessage.TEXT_MAX, broadcastName(),
            new Limits(config.maxFiles(), config.maxImageBytes(), config.maxFileBytes(), CommunicationConfig.IMAGE_TYPES, CommunicationConfig.FILE_TYPES),
            oneWay, oneWay ? List.of(CommunicationMessage.TWO_WAY, CommunicationMessage.ONE_WAY) : List.of(CommunicationMessage.TWO_WAY),
            config.enabled() ? defaultCompany() : null, config.enabled() && sender.canSendOfficial());
    }

    /**
     * Compañía con la que abre la pantalla: la del empleado del usuario si está en su alcance; si no, la única de su
     * alcance cuando tiene una sola; si no, null (la web muestra "Todos").
     */
    private UUID defaultCompany() {
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        UUID own = sender.companyId();
        if (own != null && allowed.contains(own)) return own;
        return allowed.size() == 1 ? allowed.iterator().next() : null;
    }

    // ---- W02 ----
    @GET @Path("/filters") @Transactional
    @SuppressWarnings("unchecked")
    public Filters filters(@QueryParam("companyId") UUID companyId) {
        requireEnabled();
        UUID t = tenant.instanceCountryId();
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        List<Option> companies = allowed.isEmpty() ? List.of() : options(em.createNativeQuery(
            "select id,name,null from company where instance_country_id=:t and id in (:ids) order by name")
            .setParameter("t", t).setParameter("ids", allowed).getResultList());
        if (companyId == null) return new Filters(companies, List.of(), List.of(), List.of());
        scope.requireCompanyForCompanyRoles(companyId);
        List<Option> clients = options(em.createNativeQuery("""
            select distinct c.id,c.name,cast(:company as uuid) from point p
            join service s on s.id=p.service_id and s.instance_country_id=p.instance_country_id
            join client c on c.id=s.client_id and c.instance_country_id=s.instance_country_id
            where p.instance_country_id=:t and p.company_id=:company order by c.name""")
            .setParameter("t", t).setParameter("company", companyId).getResultList());
        List<Option> points = options(em.createNativeQuery("""
            select p.id,p.name,s.client_id from point p
            join service s on s.id=p.service_id and s.instance_country_id=p.instance_country_id
            where p.instance_country_id=:t and p.company_id=:company order by p.name""")
            .setParameter("t", t).setParameter("company", companyId).getResultList());
        List<Option> posts = options(em.createNativeQuery("""
            select po.id,po.name,po.point_id from post po
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
            where po.instance_country_id=:t and p.company_id=:company order by p.name,po.name""")
            .setParameter("t", t).setParameter("company", companyId).getResultList());
        return new Filters(companies, clients, points, posts);
    }

    // ---- W03 ----
    @GET @Path("/summary") @Transactional
    public Summary summary(@QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId, @QueryParam("pointId") UUID pointId,
                           @QueryParam("postId") UUID postId, @QueryParam("from") String from, @QueryParam("to") String to) {
        requireEnabled();
        // Con compañía: solo esa (validada). Sin compañía: todas las compañías del alcance, como /recipients y /conversations.
        Set<UUID> companies;
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); companies = Set.of(companyId); }
        else companies = scope.allowedCompanyIdsForCompanyRoles();
        Instant[] range = range(from, to);
        Instant start = range[0], end = range[1], previous = start.minus(Duration.between(start, end));
        if (companies.isEmpty()) return new Summary(0, 0, 0, 0, 0, 0, null);
        StringBuilder sql = new StringBuilder("""
            select count(*) filter (where m.sent_at>=:start and m.sent_at<:end),
                   count(*) filter (where m.direction='OUT' and m.sent_at>=:start and m.sent_at<:end),
                   count(*) filter (where m.direction='OUT' and m.read_at is not null and m.sent_at>=:start and m.sent_at<:end),
                   count(*) filter (where m.direction='IN' and m.read_by_owner_at is null),
                   count(*) filter (where m.sent_at>=:previous and m.sent_at<:start)
            from communication_chat_message m
            join communication_conversation c on c.id=m.conversation_id
            where c.instance_country_id=:t and c.owner_username=:owner and m.company_id in (:companies)""");
        Map<String, Object> params = new HashMap<>(Map.of("t", tenant.instanceCountryId(), "owner", sender.username(), "companies", new ArrayList<>(companies),
            "start", start, "end", end, "previous", previous));
        rowFilters(sql, params, "m", clientId, pointId, postId);
        var query = em.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        Object[] r = (Object[]) query.getSingleResult();
        long total = n(r[0]), sent = n(r[1]), read = n(r[2]), replies = n(r[3]), before = n(r[4]);
        double pct = sent == 0 ? 0 : Math.round(read * 1000.0 / sent) / 10.0;
        Double delta = before == 0 ? null : Math.round((total - before) * 1000.0 / before) / 10.0;
        return new Summary(total, sent, read, pct, replies, before, delta);
    }

    // ---- W04 ----
    @GET @Path("/recipients") @Transactional
    public List<RecipientView> recipients(@QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
                                          @QueryParam("pointId") UUID pointId, @QueryParam("postId") UUID postId,
                                          @QueryParam("q") String q, @QueryParam("shift") String shift) {
        requireEnabled();
        String s = shift == null ? CommunicationRecipients.SHIFT_ALL : shift.trim().toUpperCase(Locale.ROOT);
        if (!Set.of(CommunicationRecipients.SHIFT_ALL, CommunicationRecipients.SHIFT_ON, CommunicationRecipients.SHIFT_OFF).contains(s))
            throw new BadRequestException("shift debe ser ALL, ON u OFF");
        // Con compañía: solo esa (validada). Sin compañía: todos los agentes y supervisores de las compañías del alcance.
        Set<UUID> companies;
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); companies = Set.of(companyId); }
        else companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        Map<UUID, String> names = companyNames(companies);
        return recipients.list(tenant.instanceCountryId(), companies, new CommunicationRecipients.Filter(clientId, pointId, postId, s, q), Instant.now())
            .stream().map(r -> new RecipientView(r.employeeId(), r.fullName(), r.role(), r.supervisor(), photo(r.employeeId()),
                r.clientId(), r.pointId(), r.pointName(), r.postId(), r.postName(), r.coordinationPostName(),
                r.shiftStatus(), CommunicationShifts.label(r.onShift()), r.shiftStartsAt(), r.shiftEndsAt(), r.reachable(), null,
                r.companyId(), names.get(r.companyId()), r.reachable())).toList();
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, String> companyNames(Set<UUID> companies) {
        Map<UUID, String> out = new HashMap<>();
        List<Object[]> rows = em.createNativeQuery("select id,name from company where instance_country_id=:t and id in (:ids)")
            .setParameter("t", tenant.instanceCountryId()).setParameter("ids", new ArrayList<>(companies)).getResultList();
        for (Object[] r : rows) out.put(CommunicationShifts.uuid(r[0]), (String) r[1]);
        return out;
    }

    // ---- W05 ----
    @POST @Path("/attachments") @Consumes(MediaType.MULTIPART_FORM_DATA) @Transactional
    public List<CommunicationAttachments.View> upload(@RestForm("metadata") String metadata, @RestForm("files") List<FileUpload> files,
                                                      @HeaderParam("Idempotency-Key") String key) {
        requireEnabled();
        var m = attachments.parse(metadata);
        if (m.companyId() != null) scope.requireCompanyForCompanyRoles(m.companyId());
        return attachments.upload(tenant.instanceCountryId(), CommunicationAttachment.COMANDO, sender.username(), m, key, files);
    }

    // ---- W06 ----
    @POST @Path("/messages") @Transactional
    public CommunicationService.SendResult send(CommunicationService.SendRequest body, @HeaderParam("Idempotency-Key") String key) {
        requireEnabled();
        if (body == null) throw new BadRequestException("Cuerpo requerido");
        if (body.companyId() != null) scope.requireCompanyForCompanyRoles(body.companyId());
        if (CommunicationMessage.ONE_WAY.equalsIgnoreCase(body.mode() == null ? "" : body.mode().trim()) && !sender.canSendOneWay())
            throw new WebApplicationException(Response.status(403).type(MediaType.APPLICATION_JSON).entity(Map.of("code", "ONE_WAY_NOT_ALLOWED",
                "message", "Solo Presidencia y Gerencia General pueden enviar mensajes unidireccionales.")).build());
        if (Boolean.TRUE.equals(body.official()) && !sender.canSendOfficial())
            throw new WebApplicationException(Response.status(403).type(MediaType.APPLICATION_JSON).entity(Map.of("code", "OFFICIAL_NOT_ALLOWED",
                "message", "Solo Presidencia, Gerencia General y el Director Nacional de Operaciones pueden enviar Comunicados Oficiales.")).build());
        return service.send(tenant.instanceCountryId(), sender.current(), body, key);
    }

    // ---- W07 ----
    /**
     * Enviadas por el usuario (con compañía, solo esa; sin compañía, todas las del alcance) y recibidas: sus conversaciones
     * bidireccionales y la sala Cajamarca. Las recibidas no dependen del alcance (son del usuario); con compañía, solo las de
     * esa compañía; con filtro de cliente, punto o puesto no se listan.
     */
    @GET @Path("/conversations") @Transactional
    @SuppressWarnings("unchecked")
    public ConversationPage conversations(@QueryParam("companyId") UUID companyId, @QueryParam("clientId") UUID clientId,
                                          @QueryParam("pointId") UUID pointId, @QueryParam("postId") UUID postId,
                                          @QueryParam("from") String from, @QueryParam("to") String to, @QueryParam("q") String q,
                                          @QueryParam("cursor") String cursor, @QueryParam("limit") Integer limit) {
        requireEnabled();
        UUID t = tenant.instanceCountryId();
        Set<UUID> companies;
        if (companyId != null) { scope.requireCompanyForCompanyRoles(companyId); companies = Set.of(companyId); }
        else companies = scope.allowedCompanyIdsForCompanyRoles();
        boolean pointFilter = clientId != null || pointId != null || postId != null;
        List<UUID> mine = pointFilter ? List.of() : received.employees(t, sender.current().personaId());
        if (companies.isEmpty() && mine.isEmpty()) return new ConversationPage(List.of(), null);
        int size = limit == null ? 30 : Math.max(1, Math.min(100, limit));
        Map<String, Object> params = new HashMap<>(Map.of("t", t, "owner", sender.username()));
        List<String> parts = new ArrayList<>();
        if (!companies.isEmpty()) parts.add(ownedConversations(params, companies, clientId, pointId, postId));
        if (!mine.isEmpty()) {
            params.put("mine", mine);
            if (companyId != null) params.put("company", companyId);
            parts.addAll(receivedConversations(companyId != null));
        }
        StringBuilder sql = new StringBuilder("select * from (").append(String.join(" union all ", parts))
            .append(") x(id,employee_id,name,role,username,point_name,post_name,coordination_post_name,last_at,preview,direction,kind,")
            .append("last_status,unread,agent_visible,status,sort_at,company_id,company_name,agent_persona_id,side) where true");
        if (from != null || to != null) {
            Instant[] range = range(from, to);
            sql.append(" and x.last_at>=:start and x.last_at<:end"); params.put("start", range[0]); params.put("end", range[1]);
        }
        if (q != null && !q.isBlank()) {
            sql.append(" and lower(coalesce(x.name,x.username)) like :q"); params.put("q", "%" + q.trim().toLowerCase(Locale.ROOT) + "%");
        }
        if (cursor != null && !cursor.isBlank()) {
            try {
                ConversationCursor boundary = ConversationCursor.decode(cursor);
                params.put("cursorAt", boundary.at()); params.put("cursorId", boundary.id());
            } catch (Exception e) { throw new BadRequestException("cursor inválido"); }
            sql.append(" and (x.sort_at,x.id)<(:cursorAt,:cursorId)");
        }
        sql.append(" order by x.sort_at desc,x.id desc limit :limit");
        params.put("limit", size + 1);
        var query = em.createNativeQuery(sql.toString());
        params.forEach(query::setParameter);
        List<Object[]> rows = query.getResultList();
        boolean more = rows.size() > size;
        List<ConversationItem> items = new ArrayList<>();
        for (Object[] r : rows.subList(0, Math.min(size, rows.size()))) items.add(conversationItem(r));
        String next = null;
        if (more && !rows.isEmpty()) {
            Object[] last = rows.get(size - 1);
            next = new ConversationCursor(CommunicationShifts.instant(last[16]), CommunicationShifts.uuid(last[0])).encode();
        }
        return new ConversationPage(items, next);
    }

    /** Las 21 columnas de la lista para las conversaciones que inició el usuario (lado OWNER). */
    private static String ownedConversations(Map<String, Object> params, Set<UUID> companies, UUID clientId, UUID pointId, UUID postId) {
        StringBuilder sql = new StringBuilder("""
            select c.id,c.employee_id,c.agent_name,c.agent_role,cast(null as varchar),c.point_name,c.post_name,c.coordination_post_name,
                   c.last_message_at,c.last_message_preview,c.last_message_direction,c.last_message_kind,lm.status,c.owner_unread,
                   c.agent_visible,c.status,coalesce(c.last_message_at,c.created_at),c.company_id,co.name,c.agent_persona_id,'OWNER'
            from communication_conversation c
            left join company co on co.id=c.company_id and co.instance_country_id=c.instance_country_id
            left join lateral (select m.status from communication_chat_message m where m.conversation_id=c.id
                               order by m.sent_at desc,m.id desc limit 1) lm on true
            where c.instance_country_id=:t and c.owner_username=:owner and c.company_id in (:companies)""");
        params.put("companies", new ArrayList<>(companies));
        rowFilters(sql, params, "c", clientId, pointId, postId);
        return sql.toString();
    }

    /**
     * Las mismas columnas para lo recibido. Conversaciones (lado RECIPIENT): solo lo visible para el destinatario y con la
     * dirección invertida (lo que envió el dueño le llega). Sala Cajamarca (lado BROADCAST): sus unidireccionales, sin
     * datos del remitente.
     */
    private static List<String> receivedConversations(boolean byCompany) {
        String company = byCompany ? " and %s.company_id=:company" : "";
        String conversations = """
            select c.id,c.employee_id,c.owner_name,c.owner_role,c.owner_username,cast(null as varchar),cast(null as varchar),cast(null as varchar),
                   lm.sent_at,lm.text,case lm.direction when 'OUT' then 'IN' else 'OUT' end,lm.kind,lm.status,
                   (select count(*) from communication_chat_message u where u.conversation_id=c.id and u.visible_to_agent
                      and u.direction='OUT' and u.status in ('PENDING','SENT','DELIVERED')),
                   c.agent_visible,c.status,coalesce(lm.sent_at,c.created_at),c.company_id,co.name,cast(null as bigint),'RECIPIENT'
            from communication_conversation c
            left join company co on co.id=c.company_id and co.instance_country_id=c.instance_country_id
            left join lateral (select m.sent_at,m.text,m.direction,m.kind,m.status from communication_chat_message m
                               where m.conversation_id=c.id and m.visible_to_agent order by m.sent_at desc,m.id desc limit 1) lm on true
            where c.instance_country_id=:t and c.agent_visible and c.employee_id in (:mine) and c.owner_username<>:owner""" + company.formatted("c");
        String room = """
            select r.id,cast(null as uuid),r.name,cast(null as varchar),cast(null as varchar),cast(null as varchar),cast(null as varchar),cast(null as varchar),
                   lm.sent_at,lm.text,'IN',lm.kind,lm.status,
                   (select count(*) from communication_chat_message u where u.room_id=r.id and u.employee_id in (:mine)
                      and u.status in ('PENDING','SENT','DELIVERED')%s),
                   true,'OPEN',lm.sent_at,cast(null as uuid),cast(null as varchar),cast(null as bigint),'BROADCAST'
            from communication_room r
            join lateral (select m.sent_at,m.text,m.kind,m.status from communication_chat_message m
                          where m.room_id=r.id and m.employee_id in (:mine)%s order by m.sent_at desc,m.id desc limit 1) lm on true
            where r.instance_country_id=:t and r.source='COMANDO_BROADCAST'""".formatted(company.formatted("u"), company.formatted("m"));
        return List.of(conversations, room);
    }

    private ConversationItem conversationItem(Object[] r) {
        String side = (String) r[20], name = (String) r[2], role = (String) r[3], username = (String) r[4];
        UUID employee = CommunicationShifts.uuid(r[1]);
        boolean own = OWNER.equals(side);
        // agentName: "Apellido. I • Cargo" del agente (enviadas) o del remitente (recibidas); la sala, por su nombre.
        // agentFullName: el nombre completo.
        String title = BROADCAST.equals(side) ? name : CommunicationNames.display(name, role, own ? name : username);
        String preview = own ? (String) r[9] : CommunicationChatMessage.preview((String) r[9], r[9] == null ? 1 : 0);
        return new ConversationItem(CommunicationShifts.uuid(r[0]), employee, title, role, own ? photo(employee) : null,
            (String) r[5], (String) r[6], (String) r[7], CommunicationShifts.instant(r[8]), preview, (String) r[10], (String) r[11],
            (String) r[12], (int) n(r[13]), Boolean.TRUE.equals(r[14]), (String) r[15], name != null ? name : username,
            CommunicationShifts.uuid(r[17]), (String) r[18], own && r[19] != null, side);
    }

    // ---- W08 ----
    @GET @Path("/conversations/{id}") @Transactional
    public ConversationDetail conversation(@PathParam("id") UUID id) {
        Opened o = open(id);
        if (BROADCAST.equals(o.side())) return new ConversationDetail(o.room().id, null, o.room().name, null, null, null, null, null,
            null, null, null, true, CommunicationConversation.OPEN, true, received.unread(tenant.instanceCountryId(), o.room(), o.mine()),
            o.room().name, false, BROADCAST, false);
        CommunicationConversation c = o.conversation();
        if (RECIPIENT.equals(o.side())) return new ConversationDetail(c.id, c.employeeId, c.ownerTitle(), c.ownerRole, null, null, null, null,
            null, null, null, true, c.status, true, received.unread(c), c.ownerName != null ? c.ownerName : c.ownerUsername, false,
            RECIPIENT, CommunicationConversation.OPEN.equals(c.status));
        var ref = shifts.references(c.instanceCountryId, List.of(c.employeeId), Instant.now()).get(c.employeeId);
        boolean on = ref != null && ref.onShift();
        Boolean online = c.agentPersonaId == null ? null : presence.online(c.agentPersonaId).orElse(null);
        return new ConversationDetail(c.id, c.employeeId, c.agentTitle(), c.agentRole, photo(c.employeeId),
            ref == null ? c.pointName : ref.pointName(), ref == null ? c.postName : ref.postName(),
            ref == null ? c.coordinationPostName : ref.coordinationPostName(),
            on ? CommunicationShifts.ON_SHIFT : CommunicationShifts.OFF_SHIFT, CommunicationShifts.label(on), online,
            c.agentPersonaId != null, c.status, c.agentVisible, c.ownerUnread, c.agentName, c.agentPersonaId != null, OWNER, true);
    }

    // ---- W09 ----
    @GET @Path("/conversations/{id}/messages") @Transactional
    public ChatPage messages(@PathParam("id") UUID id, @QueryParam("before") UUID before, @QueryParam("limit") Integer limit) {
        Opened o = open(id);
        int size = limit == null ? 50 : Math.max(1, Math.min(100, limit));
        List<CommunicationChatMessage> page = switch (o.side()) {
            case BROADCAST -> page(em, "m.room_id=:room and m.employee_id in (:mine)", Map.of("room", o.room().id, "mine", o.mine()), before, size + 1);
            case RECIPIENT -> page(em, "m.conversation_id=:conversation and m.visible_to_agent", Map.of("conversation", o.conversation().id), before, size + 1);
            default -> page(em, "m.conversation_id=:conversation", Map.of("conversation", o.conversation().id), before, size + 1);
        };
        boolean more = page.size() > size;
        if (more) page = new ArrayList<>(page.subList(page.size() - size, page.size()));
        Map<UUID, List<CommunicationAttachments.View>> files = attachments.forChatMessages(page);
        Map<UUID, String> authors = new HashMap<>();
        List<UUID> sends = page.stream().map(m -> m.messageId).filter(Objects::nonNull).distinct().toList();
        // En la sala Cajamarca el remitente nunca se consulta: el unidireccional es anónimo.
        if (!sends.isEmpty() && !BROADCAST.equals(o.side())) for (CommunicationMessage m : CommunicationMessage.<CommunicationMessage>list("id in ?1", sends))
            authors.put(m.id, CommunicationNames.display(m.senderName, m.senderRole, m.senderUsername));
        return new ChatPage(page.stream().map(m -> chatItem(m, o, authors, files)).toList(), more);
    }

    // ---- W10 ----
    @POST @Path("/conversations/{id}/messages") @Transactional
    public ChatItem write(@PathParam("id") UUID id, CommunicationService.ChatRequest body, @HeaderParam("Idempotency-Key") String key) {
        Opened o = open(id);
        if (BROADCAST.equals(o.side())) throw CommunicationService.conflict("READ_ONLY", "En esta sala no se puede responder.");
        if (RECIPIENT.equals(o.side())) {
            // El destinatario responde como desde SGI Operador, pero sin exigir turno: en la web no tiene turno que cumplir.
            if (body == null) throw new BadRequestException("Cuerpo requerido");
            CommunicationChatMessage row = service.reply(tenant.instanceCountryId(), o.conversation().employeeId, sender.username(), id,
                new CommunicationService.ReplyRequest(body.clientRequestId(), body.text(), body.attachmentIds(), null), key, false);
            em.flush();
            return chatItem(row, o, Map.of(), attachments.forChatMessages(List.of(row)));
        }
        CommunicationConversation c = o.conversation();
        CommunicationSender.Sender s = sender.current();
        CommunicationChatMessage row = service.sendInConversation(tenant.instanceCountryId(), s, c, body, key);
        em.flush();
        Map<UUID, String> authors = new HashMap<>();
        if (row.messageId != null) authors.put(row.messageId, CommunicationNames.display(s.name(), s.role(), s.username()));
        return chatItem(row, c, authors, attachments.forChatMessages(List.of(row)));
    }

    // ---- W11 ----
    @POST @Path("/conversations/{id}/read") @Transactional
    public ReadResult read(@PathParam("id") UUID id, ReadRequest body) {
        Opened o = open(id);
        UUID upTo = body == null ? null : body.upTo();
        if (BROADCAST.equals(o.side())) {
            UUID t = tenant.instanceCountryId();
            int marked = received.markRead(t, o.room(), o.mine(), upTo);
            return new ReadResult(marked, received.unread(t, o.room(), o.mine()));
        }
        CommunicationConversation c = o.conversation();
        if (RECIPIENT.equals(o.side())) {
            int marked = received.markRead(c, upTo);
            return new ReadResult(marked, received.unread(c));
        }
        int marked = service.markReadByOwner(c, upTo);
        return new ReadResult(marked, c.ownerUnread);
    }

    // ---- W12 ----
    @GET @Path("/attachments/{id}/content") @Produces(MediaType.WILDCARD) @Transactional
    public Response content(@PathParam("id") UUID id, @QueryParam("download") boolean download) {
        CommunicationAttachment a = CommunicationAttachment.<CommunicationAttachment>find("id=?1 and instanceCountryId=?2", id, tenant.instanceCountryId()).firstResult();
        if (a == null || !ownsAttachment(a)) throw new NotFoundException("Adjunto no encontrado");
        Response.ResponseBuilder r = Response.ok(attachments.read(a)).type(a.contentType).header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (download) r.header("Content-Disposition", "attachment; filename=\"" + a.originalName.replace("\"", "") + "\"");
        return r.build();
    }

    // ---- Llenado automático de datos del colaborador (Comunicado Oficial) ----
    /** pages: cantidad de páginas del PDF subido, para el visor de «Configurar campos». */
    public record PdfPages(int pages) {}
    /** employeeId: colaborador de ejemplo para la vista previa (sin él, se usan textos de ejemplo). */
    public record PdfPreviewRequest(List<PdfFieldFiller.Field> fields, UUID employeeId) {}

    @GET @Path("/attachments/{id}/pages") @Transactional
    public PdfPages pdfPages(@PathParam("id") UUID id) {
        return new PdfPages(PdfFieldFiller.pages(officialPdf.read(ownPdf(id))));
    }

    /** Página del PDF como imagen para el visor (PDFBox; sin librerías nuevas en la pantalla). */
    @GET @Path("/attachments/{id}/pages/{page}") @Produces("image/png") @Transactional
    public Response pdfPage(@PathParam("id") UUID id, @PathParam("page") int page) {
        byte[] png = PdfFieldFiller.renderPage(officialPdf.read(ownPdf(id)), page, 110f);
        return Response.ok(png).type("image/png").header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").build();
    }

    /** Vista previa: el PDF con los datos de un colaborador del alcance del usuario o con textos de ejemplo. */
    @POST @Path("/attachments/{id}/preview") @Produces("application/pdf") @Transactional
    public Response pdfPreview(@PathParam("id") UUID id, PdfPreviewRequest body) {
        byte[] bytes = officialPdf.read(ownPdf(id));
        List<PdfFieldFiller.Field> fields = PdfFieldFiller.validate(body == null ? null : body.fields(), PdfFieldFiller.pages(bytes));
        Map<String, String> values = employeeValues(body == null ? null : body.employeeId());
        byte[] preview = PdfFieldFiller.fill(bytes, fields, values);
        PdfIdentificationStamp.Placement signature = PdfFieldFiller.signature(fields);
        if (signature != null) preview = PdfIdentificationStamp.outline(preview, signature);
        return Response.ok(preview).type("application/pdf").header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    /** Datos de un colaborador del alcance del usuario; sin colaborador, textos de ejemplo. */
    private Map<String, String> employeeValues(UUID employeeId) {
        if (employeeId == null) return CommunicationOfficialPdf.sample(Instant.now());
        EmployeeOperationalSnapshot e = EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>find(
            "instanceCountryId=?1 and employeeId=?2", tenant.instanceCountryId(), employeeId).firstResult();
        if (e == null || !scope.canAccessCompanyForCompanyRoles(e.companyId)) throw new NotFoundException("Colaborador no encontrado");
        return officialPdf.values(tenant.instanceCountryId(), e.employeeId, Instant.now());
    }

    private void requireOfficial() {
        requireEnabled();
        if (!sender.canSendOfficial())
            throw new WebApplicationException(Response.status(403).type(MediaType.APPLICATION_JSON).entity(Map.of("code", "OFFICIAL_NOT_ALLOWED",
                "message", "Solo Presidencia, Gerencia General y el Director Nacional de Operaciones pueden enviar Comunicados Oficiales.")).build());
    }

    /** PDF que el propio usuario subió desde Comando y que puede usar en un Comunicado Oficial. */
    private CommunicationAttachment ownPdf(UUID id) {
        requireOfficial();
        CommunicationAttachment a = CommunicationAttachment.<CommunicationAttachment>find("id=?1 and instanceCountryId=?2 and uploaderSide=?3 and uploadedBy=?4",
            id, tenant.instanceCountryId(), CommunicationAttachment.COMANDO, sender.username()).firstResult();
        if (a == null || !CommunicationConfig.PDF.equals(a.contentType)) throw new NotFoundException("PDF no encontrado");
        return a;
    }

    // ---- W13 ----
    @GET @Path("/messages/{messageId}") @Transactional
    public MessageDetail message(@PathParam("messageId") UUID messageId) {
        CommunicationMessage m = CommunicationMessage.<CommunicationMessage>find("id=?1 and instanceCountryId=?2 and senderUsername=?3",
            messageId, tenant.instanceCountryId(), sender.username()).firstResult();
        if (m == null) throw new NotFoundException("Envío no encontrado");
        scope.requireCompanyForCompanyRoles(m.companyId);
        List<CommunicationChatMessage> rows = CommunicationChatMessage.list("messageId=?1 order by createdAt", m.id);
        Map<UUID, String> names = new HashMap<>();
        List<UUID> conversations = rows.stream().map(r -> r.conversationId).distinct().toList();
        if (!conversations.isEmpty())
            for (CommunicationConversation c : CommunicationConversation.<CommunicationConversation>list("id in ?1", conversations)) names.put(c.id, c.agentName);
        int sent = 0, delivered = 0, read = 0, failed = 0;
        List<RecipientStatus> list = new ArrayList<>();
        for (CommunicationChatMessage r : rows) {
            switch (r.status) {
                case CommunicationChatMessage.SENT -> sent++;
                case CommunicationChatMessage.DELIVERED -> delivered++;
                case CommunicationChatMessage.READ -> read++;
                case CommunicationChatMessage.FAILED -> failed++;
                default -> {}
            }
            list.add(new RecipientStatus(r.id, r.conversationId, r.employeeId, names.get(r.conversationId), r.pointName, r.postName,
                r.status, r.deliveredAt, r.readAt, r.readVia, r.lastError));
        }
        List<CommunicationAttachments.View> files = CommunicationAttachment.<CommunicationAttachment>list("messageId=?1 and status=?2 order by createdAt",
            m.id, CommunicationAttachment.LINKED).stream().map(CommunicationAttachments.View::of).toList();
        return new MessageDetail(m.id, m.mode, m.target, m.text, m.sentAt, m.deliveryStatus,
            new Counts(rows.size(), sent, delivered, read, failed), list, files);
    }

    // ---- W14 ----
    @GET @Path("/changes") @Transactional
    @SuppressWarnings("unchecked")
    public Changes changes(@QueryParam("cursor") Long cursor) {
        requireEnabled();
        List<Object[]> rows = em.createNativeQuery("""
            select c.id,greatest(c.change_seq,coalesce((select max(m.change_seq) from communication_chat_message m where m.conversation_id=c.id),0)),c.owner_unread
            from communication_conversation c where c.instance_country_id=:t and c.owner_username=:owner""")
            .setParameter("t", tenant.instanceCountryId()).setParameter("owner", sender.username()).getResultList();
        List<UUID> mine = received.employees(tenant.instanceCountryId(), sender.current().personaId());
        if (!mine.isEmpty()) {
            // Recibidas y sala Cajamarca: cambian con cada mensaje y recibo; no suman a "Respuestas nuevas".
            rows = new ArrayList<>(rows);
            rows.addAll(em.createNativeQuery("""
                select c.id,greatest(c.change_seq,coalesce((select max(m.change_seq) from communication_chat_message m where m.conversation_id=c.id),0)),0
                from communication_conversation c
                where c.instance_country_id=:t and c.agent_visible and c.employee_id in (:mine) and c.owner_username<>:owner
                union all
                select m.room_id,max(m.change_seq),0 from communication_chat_message m
                where m.instance_country_id=:t and m.room_id is not null and m.employee_id in (:mine) group by m.room_id""")
                .setParameter("t", tenant.instanceCountryId()).setParameter("owner", sender.username()).setParameter("mine", mine).getResultList());
        }
        long max = cursor == null ? 0 : cursor, replies = 0;
        List<UUID> changed = new ArrayList<>();
        for (Object[] r : rows) {
            long seq = n(r[1]);
            replies += n(r[2]);
            if (cursor == null || seq > cursor) changed.add(CommunicationShifts.uuid(r[0]));
            max = Math.max(max, seq);
        }
        return new Changes(Long.toString(max), cursor == null ? List.of() : changed, replies);
    }

    // ---- W16 ----
    /**
     * Foto del agente o supervisor, consultada bajo demanda en DHO (no se guarda), con el alcance de Comunicación: un
     * empleado activo de las compañías del usuario, o alguien con quien el usuario ya tiene una conversación. Lo demás, 404.
     */
    @GET @Path("/employees/{employeeId}/photo") @Produces({"image/jpeg", "image/png", "image/webp"}) @Transactional
    public Response employeePhoto(@PathParam("employeeId") UUID employeeId) {
        requireEnabled();
        UUID t = tenant.instanceCountryId();
        com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot e = com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot
            .<com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot>find("instanceCountryId=?1 and employeeId=?2 order by updatedFromSourceAt desc", t, employeeId)
            .firstResult();
        if (e == null) throw new NotFoundException("Empleado no encontrado.");
        Set<UUID> allowed = scope.allowedCompanyIdsForCompanyRoles();
        boolean visible = allowed.contains(e.companyId) || !allowed.isEmpty() && CommunicationConversation.count(
            "instanceCountryId=?1 and ownerUsername=?2 and employeeId=?3 and companyId in ?4", t, sender.username(), employeeId, allowed) > 0;
        if (!visible) throw new NotFoundException("Empleado no encontrado.");
        if (e.personaId == null || e.personaId <= 0) throw new NotFoundException("El empleado no tiene una persona asociada en DHO.");
        try {
            var photo = dho.fetch(e.personaId);
            if (photo == null) throw new NotFoundException("DHO no devolvió una fotografía para el empleado.");
            return Response.ok(photo.bytes(), photo.contentType())
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").header("X-Content-Type-Options", "nosniff").build();
        } catch (NotFoundException error) {
            throw error;
        } catch (com.cajamarca.sgi.comando.interconnections.InterconnectionException error) {
            int status = error.code().startsWith("DHO_EMPLOYEE_PHOTO_") ? 502 : 503;
            throw new WebApplicationException(Response.status(status).type(MediaType.TEXT_PLAIN_TYPE)
                .entity("No fue posible obtener la fotografía del empleado desde DHO.").build());
        }
    }

    // ---- W15 ----
    @POST @Path("/conversations/{id}/close") @Transactional
    public ConversationDetail close(@PathParam("id") UUID id) {
        CommunicationConversation c = owned(id);
        service.close(c);
        return conversation(id);
    }

    // ---- apoyo ----

    /**
     * Página de mensajes en orden cronológico: los {@code limit} más recientes anteriores a {@code before} (si viene). Lo
     * usan la web (W09) y SGI Operador (0042). {@code filter} usa el alias m de communication_chat_message.
     */
    static List<CommunicationChatMessage> page(EntityManager em, String filter, Map<String, Object> params, UUID before, int limit) {
        StringBuilder sql = new StringBuilder("select m.id from communication_chat_message m where ").append(filter);
        Map<String, Object> all = new HashMap<>(params);
        if (before != null) {
            sql.append(" and (m.sent_at,m.id)<(select p.sent_at,p.id from communication_chat_message p where p.id=:before and ")
                .append(filter.replace("m.", "p.")).append(")");
            all.put("before", before);
        }
        sql.append(" order by m.sent_at desc,m.id desc limit :limit");
        all.put("limit", limit);
        var query = em.createNativeQuery(sql.toString());
        all.forEach(query::setParameter);
        List<?> raw = query.getResultList();
        List<UUID> ids = raw.stream().map(CommunicationShifts::uuid).toList();
        if (ids.isEmpty()) return new ArrayList<>();
        Map<UUID, CommunicationChatMessage> byId = new HashMap<>();
        for (CommunicationChatMessage m : CommunicationChatMessage.<CommunicationChatMessage>list("id in ?1", ids)) byId.put(m.id, m);
        List<CommunicationChatMessage> out = new ArrayList<>();
        for (int i = ids.size() - 1; i >= 0; i--) { var m = byId.get(ids.get(i)); if (m != null) out.add(m); }
        return out;
    }
    /**
     * Mensaje visto desde el lado del usuario. Como destinatario la dirección se invierte: lo que envió el dueño le llega
     * (IN) y su respuesta sale (OUT). En la sala Cajamarca el remitente nunca se muestra: el autor es la sala.
     */
    private ChatItem chatItem(CommunicationChatMessage m, Opened o, Map<UUID, String> authors, Map<UUID, List<CommunicationAttachments.View>> files) {
        if (OWNER.equals(o.side())) return chatItem(m, o.conversation(), authors, files);
        boolean mine = !m.outgoing();
        String tag = switch (m.kind) { case CommunicationChatMessage.ONE_WAY -> "ANONIMO"; case CommunicationChatMessage.TWO_WAY -> "BIDIRECCIONAL"; default -> null; };
        String author = BROADCAST.equals(o.side()) ? o.room().name : mine ? o.conversation().agentTitle()
            : authors.getOrDefault(m.messageId, o.conversation().ownerTitle());
        return new ChatItem(m.id, mine ? CommunicationChatMessage.OUT : CommunicationChatMessage.IN, m.kind, tag, m.text, m.sentAt, m.status,
            m.deliveredAt, mine ? m.readByOwnerAt : m.readAt, author, null, files.getOrDefault(m.id, List.of()),
            m.official, m.blocking, m.signatureRequired);
    }

    private ChatItem chatItem(CommunicationChatMessage m, CommunicationConversation c, Map<UUID, String> authors,
                              Map<UUID, List<CommunicationAttachments.View>> files) {
        String tag = switch (m.kind) { case CommunicationChatMessage.ONE_WAY -> "ANONIMO"; case CommunicationChatMessage.TWO_WAY -> "BIDIRECCIONAL"; default -> null; };
        // Remitente con la nomenclatura "Apellido. I • Cargo": el usuario que envió (OUT) o el empleado que respondió (IN).
        String author = m.outgoing() ? (m.messageId == null ? c.ownerTitle() : authors.getOrDefault(m.messageId, c.ownerTitle())) : c.agentTitle();
        Instant readAt = m.outgoing() ? m.readAt : m.readByOwnerAt;
        return new ChatItem(m.id, m.direction, m.kind, tag, m.text, m.sentAt, m.status, m.deliveredAt, readAt, author,
            CommunicationChatMessage.FAILED.equals(m.status) ? m.lastError : null, files.getOrDefault(m.id, List.of()),
            m.official, m.blocking, m.signatureRequired);
    }

    private boolean ownsAttachment(CommunicationAttachment a) {
        String owner = sender.username();
        if (a.messageId != null) {
            CommunicationMessage m = CommunicationMessage.findById(a.messageId);
            if (m != null && owner.equals(m.senderUsername) && scope.canAccessCompanyForCompanyRoles(m.companyId)) return true;
            return receivedAttachment("messageId", a.messageId);
        }
        if (a.chatMessageId != null) {
            CommunicationChatMessage m = CommunicationChatMessage.findById(a.chatMessageId);
            CommunicationConversation c = m == null ? null : CommunicationConversation.findById(m.conversationId);
            if (c != null && owner.equals(c.ownerUsername) && scope.canAccessCompanyForCompanyRoles(c.companyId)) return true;
            return receivedAttachment("id", a.chatMessageId);
        }
        return CommunicationAttachment.COMANDO.equals(a.uploaderSide) && owner.equals(a.uploadedBy);
    }

    /** Adjunto de un mensaje que el usuario recibió: visible para él como destinatario o en la sala Cajamarca. */
    private boolean receivedAttachment(String field, UUID value) {
        UUID t = tenant.instanceCountryId();
        List<UUID> mine = received.employees(t, sender.current().personaId());
        return !mine.isEmpty() && CommunicationChatMessage.count(
            field + "=?1 and instanceCountryId=?2 and employeeId in ?3 and (visibleToAgent=true or roomId is not null)", value, t, mine) > 0;
    }

    /** Conversación del usuario: la suya como dueño (con su alcance), una recibida o la sala Cajamarca. Lo demás, 404. */
    private Opened open(UUID id) {
        requireEnabled();
        UUID t = tenant.instanceCountryId();
        CommunicationConversation own = CommunicationConversation.<CommunicationConversation>find("id=?1 and instanceCountryId=?2 and ownerUsername=?3",
            id, t, sender.username()).firstResult();
        if (own != null) {
            scope.requireCompanyForCompanyRoles(own.companyId);
            return new Opened(OWNER, own, null, List.of());
        }
        List<UUID> mine = received.employees(t, sender.current().personaId());
        CommunicationConversation c = received.conversation(t, id, sender.username(), mine);
        if (c != null) return new Opened(RECIPIENT, c, null, mine);
        CommunicationRoom room = received.room(t, id, mine);
        if (room != null) return new Opened(BROADCAST, null, room, mine);
        throw new NotFoundException("Conversación no encontrada");
    }

    private CommunicationConversation owned(UUID id) {
        requireEnabled();
        CommunicationConversation c = CommunicationConversation.<CommunicationConversation>find("id=?1 and instanceCountryId=?2 and ownerUsername=?3",
            id, tenant.instanceCountryId(), sender.username()).firstResult();
        if (c == null) throw new NotFoundException("Conversación no encontrada");
        scope.requireCompanyForCompanyRoles(c.companyId);
        return c;
    }

    private void requireEnabled() { if (!config.enabled()) throw new NotFoundException("Comunicación no está habilitada"); }

    private void requireCompany(UUID companyId) {
        requireEnabled();
        if (companyId == null) throw new BadRequestException("companyId es obligatorio");
        scope.requireCompanyForCompanyRoles(companyId);
    }

    private String broadcastName() {
        CommunicationRoom room = CommunicationRoom.<CommunicationRoom>find("instanceCountryId=?1 and code=?2",
            tenant.instanceCountryId(), CommunicationRooms.BROADCAST_CODE).firstResult();
        return room == null ? CommunicationRooms.BROADCAST_DEFAULT_NAME : room.name;
    }

    private static void rowFilters(StringBuilder sql, Map<String, Object> params, String alias, UUID clientId, UUID pointId, UUID postId) {
        if (clientId != null) { sql.append(" and ").append(alias).append(".client_id=:client"); params.put("client", clientId); }
        if (pointId != null) { sql.append(" and ").append(alias).append(".point_id=:point"); params.put("point", pointId); }
        if (postId != null) { sql.append(" and ").append(alias).append(".post_id=:post"); params.put("post", postId); }
    }

    /** Rango [inicio, fin): fechas yyyy-MM-dd en America/Guayaquil (fin inclusivo como día) o instantes ISO-8601. Por defecto, 7 días. */
    static Instant[] range(String from, String to) {
        Instant end = to == null || to.isBlank() ? Instant.now() : parse(to, true);
        Instant start = from == null || from.isBlank() ? end.minus(Duration.ofDays(7)) : parse(from, false);
        if (!start.isBefore(end)) throw new BadRequestException("La fecha inicial debe ser anterior a la final");
        if (Duration.between(start, end).toDays() > 366) throw new BadRequestException("El rango máximo es de un año");
        return new Instant[]{start, end};
    }

    private static Instant parse(String value, boolean end) {
        try {
            if (value.length() == 10) {
                LocalDate d = LocalDate.parse(value);
                return (end ? d.plusDays(1) : d).atStartOfDay(ZONE).toInstant();
            }
            return Instant.parse(value);
        } catch (DateTimeException e) {
            throw new BadRequestException("Fecha inválida: " + value);
        }
    }

    private static List<Option> options(List<Object[]> rows) {
        return rows.stream().map(r -> new Option(CommunicationShifts.uuid(r[0]), (String) r[1], CommunicationShifts.uuid(r[2]))).toList();
    }

    /**
     * Ruta de la foto, relativa a la base de la API (VITE_API_URL, p. ej. /dev.comando). Exige el token: la web debe
     * pedirla con binaryRequest (como Asignaciones) y mostrarla con URL.createObjectURL; un img src directo no envía el token.
     */
    static String photo(UUID employeeId) { return "/api/communication/employees/" + employeeId + "/photo"; }

    private static long n(Object value) { return value == null ? 0 : ((Number) value).longValue(); }
}
