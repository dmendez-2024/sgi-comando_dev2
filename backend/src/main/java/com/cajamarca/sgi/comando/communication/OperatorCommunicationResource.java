package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operator.OperatorContext;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.*;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;

/**
 * Comunicación en SGI Operador (SGI_OPR_SGI_COM_0040 a 0046). Misma autenticación que el resto de la API del operador:
 * token de IDENT aud=SGI_OPR (o X-Persona-Id donde ese mecanismo aplica) y {@link OperatorContext#employee()}, que acepta
 * al Agente y al Supervisor de Seguridad. Solo se exponen filas del empleado autenticado. Un mensaje de la sala Cajamarca
 * (unidireccional) nunca lleva conversationId ni datos del remitente.
 */
@Path("/api/v1/operator/communication")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class OperatorCommunicationResource {
    static final int SYNC_LIMIT = 500;

    @Inject OperatorContext context;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject CommunicationConfig config;
    @Inject CommunicationRooms rooms;
    @Inject CommunicationShifts shifts;
    @Inject CommunicationService service;
    @Inject CommunicationReceipts receipts;
    @Inject CommunicationAttachments attachments;
    @Inject CommunicationOfficialService official;
    @Inject CommunicationOfficialPdf officialPdf;

    public record RoomView(UUID id, String type, String title, String subtitle, boolean pinned, int sortOrder, boolean readOnly,
                           boolean canReply, String replyBlockedReason, Instant lastMessageAt, String lastMessageFrom,
                           String lastMessageText, int unreadCount, String status) {}
    public record SyncView(String cursor, boolean hasMore, Instant serverTime, List<Map<String, Object>> messages,
                           List<RoomView> conversations, List<CommunicationOfficialService.Notice> officialPending) {}
    public record PageView(List<Map<String, Object>> items, boolean hasMore) {}
    /** stamp (opcional, solo con OFFICIAL_SIGN): dónde estampar la constancia; page desde 0, x/y fracción 0..1 del centro.
     *  Si Comando configuró la posición de la firma (signaturePosition), esa prevalece. */
    public record ReceiptItem(UUID messageId, String status, StampPosition stamp) {
        public ReceiptItem(UUID messageId, String status) { this(messageId, status, null); }
    }
    public record StampPosition(Integer page, Double x, Double y) {}
    public record ReceiptBatch(List<ReceiptItem> items) {}
    public record ReceiptResult(int applied) {}

    /** 0040: sala Cajamarca (fija primero) y conversaciones directas visibles. Monitor Consola sigue en la 0037. */
    @GET @Path("/conversations") @Transactional
    public List<RoomView> conversations() {
        UUID employee = context.employee();
        if (!config.enabled()) return List.of();
        UUID t = tenant.instanceCountryId();
        boolean onShift = shifts.onShift(t, employee, Instant.now());
        List<RoomView> out = new ArrayList<>();
        out.add(broadcastView(t, employee));
        out.addAll(directViews(t, employee, onShift, null));
        return out;
    }

    /** 0041: cambios desde el cursor (change_seq). Sin cursor, los últimos días de sgi.communication.operator-initial-sync-days. */
    @GET @Path("/sync") @Transactional
    @SuppressWarnings("unchecked")
    public SyncView sync(@QueryParam("cursor") String cursor) {
        UUID employee = context.employee();
        Instant now = Instant.now();
        if (!config.enabled()) return new SyncView(cursor == null ? "0" : cursor, false, now, List.of(), List.of(), List.of());
        UUID t = tenant.instanceCountryId();
        Long from = null;
        if (cursor != null && !cursor.isBlank()) {
            try { from = Long.parseLong(cursor.trim()); } catch (NumberFormatException e) { throw new BadRequestException("cursor inválido"); }
        }
        String filter = "m.instance_country_id=:t and m.employee_id=:e and (m.visible_to_agent or m.room_id is not null)";
        String sql = "select m.id,m.change_seq from communication_chat_message m where " + filter
            + (from == null ? " and m.sent_at>=:since" : " and m.change_seq>:cursor") + " order by m.change_seq limit :limit";
        var query = em.createNativeQuery(sql).setParameter("t", t).setParameter("e", employee).setParameter("limit", SYNC_LIMIT + 1);
        if (from == null) query.setParameter("since", now.minus(config.initialSync())); else query.setParameter("cursor", from);
        List<Object[]> rows = query.getResultList();
        boolean more = rows.size() > SYNC_LIMIT;
        if (more) rows = rows.subList(0, SYNC_LIMIT);
        long next = from == null ? 0 : from;
        List<UUID> ids = new ArrayList<>();
        for (Object[] r : rows) { ids.add(CommunicationShifts.uuid(r[0])); next = Math.max(next, ((Number) r[1]).longValue()); }
        if (from == null && rows.isEmpty()) next = currentSeq(t, employee);
        List<CommunicationChatMessage> messages = ids.isEmpty() ? List.of()
            : CommunicationChatMessage.<CommunicationChatMessage>list("id in ?1", ids);
        Map<UUID, CommunicationChatMessage> byId = new HashMap<>();
        messages.forEach(m -> byId.put(m.id, m));
        List<CommunicationChatMessage> ordered = ids.stream().map(byId::get).filter(Objects::nonNull).toList();
        boolean onShift = shifts.onShift(t, employee, now);
        List<Map<String, Object>> payloads = payloads(t, ordered, onShift);
        // Cabeceras solo de conversaciones con mensajes visibles en esta respuesta: un mensaje anónimo no "mueve" la del remitente.
        Set<UUID> touched = new HashSet<>();
        ordered.forEach(m -> { if (!CommunicationChatMessage.ONE_WAY.equals(m.kind)) touched.add(m.conversationId); });
        List<RoomView> headers = touched.isEmpty() ? List.of() : directViews(t, employee, onShift, touched);
        return new SyncView(Long.toString(next), more, now, payloads, headers, official.pending(t, employee));
    }

    /** 0042: historial paginado de una conversación directa o de la sala Cajamarca (por su roomId). */
    @GET @Path("/conversations/{id}/messages") @Transactional
    public PageView messages(@PathParam("id") UUID id, @QueryParam("before") UUID before, @QueryParam("limit") Integer limit) {
        UUID employee = context.employee();
        if (!config.enabled()) throw new NotFoundException();
        UUID t = tenant.instanceCountryId();
        int size = limit == null ? 50 : Math.max(1, Math.min(100, limit));
        CommunicationRoom room = CommunicationRoom.<CommunicationRoom>find("id=?1 and instanceCountryId=?2 and source=?3", id, t,
            CommunicationRoom.SOURCE_COMANDO_BROADCAST).firstResult();
        Map<String, Object> params = new HashMap<>(Map.of("t", t, "e", employee, "scope", id));
        String filter;
        if (room != null) {
            filter = "m.instance_country_id=:t and m.employee_id=:e and m.room_id=:scope";
        } else {
            CommunicationConversation c = visibleConversation(t, employee, id);
            if (c == null) throw new NotFoundException("Conversación no encontrada");
            filter = "m.instance_country_id=:t and m.employee_id=:e and m.conversation_id=:scope and m.visible_to_agent";
        }
        List<CommunicationChatMessage> page = CommunicationResource.page(em, filter, params, before, size + 1);
        boolean more = page.size() > size;
        if (more) page = new ArrayList<>(page.subList(page.size() - size, page.size()));
        return new PageView(payloads(t, page, shifts.onShift(t, employee, Instant.now())), more);
    }

    /** 0043: respuesta del empleado. Idempotency-Key = clientMessageId. 201 nueva, 200 reintento. */
    @POST @Path("/conversations/{id}/messages") @Transactional
    public Response reply(@PathParam("id") UUID id, CommunicationService.ReplyRequest body, @HeaderParam("Idempotency-Key") String key) {
        UUID employee = context.employee();
        if (!config.enabled()) throw new NotFoundException();
        UUID t = tenant.instanceCountryId();
        boolean retry = body != null && body.clientMessageId() != null && CommunicationChatMessage.count(
            "conversationId=?1 and clientMessageId=?2 and employeeId=?3", id, body.clientMessageId(), employee) > 0;
        CommunicationChatMessage row = service.reply(t, employee, context.username(), id, body, key);
        em.flush();
        Map<String, Object> payload = payloads(t, List.of(row), true).getFirst();
        return Response.status(retry ? 200 : 201).entity(payload).build();
    }

    /** 0044: recibos DELIVERED/READ en lote. Los ids que no son del empleado se ignoran sin error. */
    @POST @Path("/receipts") @Transactional
    public ReceiptResult receipts(ReceiptBatch body) {
        UUID employee = context.employee();
        if (!config.enabled()) return new ReceiptResult(0);
        if (body == null || body.items() == null) throw new BadRequestException("items es obligatorio");
        if (body.items().size() > 200) throw new BadRequestException("Se admiten hasta 200 recibos por llamada");
        UUID t = tenant.instanceCountryId();
        int applied = 0;
        for (ReceiptItem item : body.items()) {
            if (item == null || item.messageId() == null) continue;
            if (item.status() != null && item.status().startsWith("OFFICIAL_")) {
                String action = switch (item.status()) {
                    case "OFFICIAL_OPEN" -> "OPEN";
                    case "OFFICIAL_CONFIRM" -> "CONFIRM";
                    case "OFFICIAL_SIGN" -> "SIGN";
                    default -> throw new BadRequestException("Acción oficial inválida");
                };
                PdfIdentificationStamp.Placement placement = null;
                if ("SIGN".equals(action) && item.stamp() != null) {
                    StampPosition s = item.stamp();
                    if (s.page() == null || s.x() == null || s.y() == null)
                        throw new BadRequestException("stamp requiere page, x e y");
                    placement = new PdfIdentificationStamp.Placement(s.page(), s.x(), s.y());
                }
                official.act(t, employee, item.messageId(), action, placement);
                applied++;
                continue;
            }
            if (!"DELIVERED".equals(item.status()) && !"READ".equals(item.status())) throw new BadRequestException("status debe ser DELIVERED o READ");
            CommunicationChatMessage m = CommunicationChatMessage.<CommunicationChatMessage>find(
                "id=?1 and instanceCountryId=?2 and employeeId=?3 and direction=?4", item.messageId(), t, employee, CommunicationChatMessage.OUT).firstResult();
            if (m == null) continue;
            receipts.apply(m, item.status(), CommunicationReceipts.Via.OPERATOR_API, Instant.now());
            applied++;
        }
        return new ReceiptResult(applied);
    }

    /** 0045: adjuntos de una respuesta, a MinIO. Idempotency-Key = uploadBatchId. */
    @POST @Path("/attachments") @Consumes(MediaType.MULTIPART_FORM_DATA) @Transactional
    public List<CommunicationAttachments.View> upload(@RestForm("metadata") String metadata, @RestForm("files") List<FileUpload> files,
                                                      @HeaderParam("Idempotency-Key") String key) {
        context.employee();
        if (!config.enabled()) throw new NotFoundException();
        return attachments.upload(tenant.instanceCountryId(), CommunicationAttachment.OPERATOR, context.username(), attachments.parse(metadata), key, files);
    }

    /** 0046: descarga de un adjunto visible para el empleado. No revela quién lo subió. */
    @GET @Path("/attachments/{id}/content") @Produces(MediaType.WILDCARD) @Transactional
    public Response content(@PathParam("id") UUID id) {
        UUID employee = context.employee();
        UUID t = tenant.instanceCountryId();
        CommunicationAttachment a = CommunicationAttachment.<CommunicationAttachment>find("id=?1 and instanceCountryId=?2", id, t).firstResult();
        if (a == null || !visible(a, t, employee)) throw new NotFoundException("Adjunto no encontrado");
        return Response.ok(attachments.read(a)).type(a.contentType).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    // ---- apoyo ----

    private boolean visible(CommunicationAttachment a, UUID t, UUID employee) {
        if (a.chatMessageId != null)
            return CommunicationChatMessage.count("id=?1 and instanceCountryId=?2 and employeeId=?3 and (visibleToAgent=true or roomId is not null)",
                a.chatMessageId, t, employee) > 0;
        if (a.messageId != null)
            return CommunicationChatMessage.count("messageId=?1 and instanceCountryId=?2 and employeeId=?3", a.messageId, t, employee) > 0;
        return CommunicationAttachment.OPERATOR.equals(a.uploaderSide) && context.username().equals(a.uploadedBy);
    }

    private List<Map<String, Object>> payloads(UUID t, List<CommunicationChatMessage> rows, boolean onShift) {
        if (rows.isEmpty()) return List.of();
        Map<UUID, List<CommunicationAttachments.View>> files = attachments.forChatMessages(rows);
        Map<UUID, PdfIdentificationStamp.Placement> signatures = officialPdf.signaturePositions(rows);
        Map<UUID, CommunicationConversation> conversations = new HashMap<>();
        List<UUID> ids = rows.stream().filter(m -> !CommunicationChatMessage.ONE_WAY.equals(m.kind)).map(m -> m.conversationId).distinct().toList();
        if (!ids.isEmpty()) CommunicationConversation.<CommunicationConversation>list("id in ?1", ids).forEach(c -> conversations.put(c.id, c));
        String roomName = rooms.broadcast(t).name;
        List<Map<String, Object>> out = new ArrayList<>();
        for (CommunicationChatMessage m : rows) {
            boolean broadcast = CommunicationChatMessage.ONE_WAY.equals(m.kind);
            CommunicationConversation c = broadcast ? null : conversations.get(m.conversationId);
            boolean reply = c != null && c.agentVisible && CommunicationConversation.OPEN.equals(c.status) && onShift;
            out.add(CommunicationPayloads.agentMessage(m, c, roomName, reply, files.getOrDefault(m.id, List.of()),
                signatures.get(m.messageId)));
        }
        return out;
    }

    private RoomView broadcastView(UUID t, UUID employee) {
        CommunicationRoom room = rooms.broadcast(t);
        List<?> last = em.createNativeQuery("""
            select m.sent_at,m.text from communication_chat_message m
            where m.instance_country_id=:t and m.employee_id=:e and m.room_id=:room order by m.sent_at desc,m.id desc limit 1""")
            .setParameter("t", t).setParameter("e", employee).setParameter("room", room.id).getResultList();
        Number unread = (Number) em.createNativeQuery("""
            select count(*) from communication_chat_message m
            where m.instance_country_id=:t and m.employee_id=:e and m.room_id=:room and m.status in ('PENDING','SENT','DELIVERED')""")
            .setParameter("t", t).setParameter("e", employee).setParameter("room", room.id).getSingleResult();
        Object[] l = last.isEmpty() ? null : (Object[]) last.getFirst();
        return new RoomView(room.id, CommunicationPayloads.BROADCAST, room.name, null, true, room.sortOrder, true, false, "READ_ONLY",
            l == null ? null : CommunicationShifts.instant(l[0]), l == null ? null : room.name, l == null ? null : (String) l[1],
            unread.intValue(), CommunicationConversation.OPEN);
    }

    /** Conversaciones visibles del empleado; el último mensaje y los no leídos salen solo de mensajes visibles para él. */
    @SuppressWarnings("unchecked")
    private List<RoomView> directViews(UUID t, UUID employee, boolean onShift, Set<UUID> only) {
        String sql = """
            select c.id,c.owner_name,c.owner_role,c.owner_username,c.point_name,c.post_name,c.coordination_post_name,c.status,
                   lm.sent_at,lm.direction,lm.text,coalesce(ur.total,0)
            from communication_conversation c
            left join lateral (select m.sent_at,m.direction,m.text from communication_chat_message m
                               where m.conversation_id=c.id and m.visible_to_agent order by m.sent_at desc,m.id desc limit 1) lm on true
            left join lateral (select count(*) total from communication_chat_message m
                               where m.conversation_id=c.id and m.visible_to_agent and m.direction='OUT'
                                 and m.status in ('PENDING','SENT','DELIVERED')) ur on true
            where c.instance_country_id=:t and c.employee_id=:e and c.agent_visible""" + (only == null ? "" : " and c.id in (:only)")
            + " order by lm.sent_at desc nulls last,c.id";
        var query = em.createNativeQuery(sql).setParameter("t", t).setParameter("e", employee);
        if (only != null) query.setParameter("only", new ArrayList<>(only));
        List<Object[]> rows = query.getResultList();
        List<RoomView> out = new ArrayList<>();
        for (Object[] r : rows) {
            CommunicationConversation c = new CommunicationConversation();
            c.ownerName = (String) r[1]; c.ownerRole = (String) r[2]; c.ownerUsername = (String) r[3];
            String title = c.ownerTitle();
            String subtitle = r[6] != null && r[5] == null ? (String) r[6] : join((String) r[4], (String) r[5]);
            boolean open = CommunicationConversation.OPEN.equals(r[7]);
            String blocked = !open ? "CLOSED" : !onShift ? "FUERA_DE_TURNO" : null;
            String from = r[9] == null ? null : CommunicationChatMessage.IN.equals(r[9]) ? "Tú" : title;
            out.add(new RoomView(CommunicationShifts.uuid(r[0]), CommunicationPayloads.DIRECT, title, subtitle, false, 1000, false,
                blocked == null, blocked, CommunicationShifts.instant(r[8]), from, (String) r[10], ((Number) r[11]).intValue(), (String) r[7]));
        }
        return out;
    }

    private CommunicationConversation visibleConversation(UUID t, UUID employee, UUID id) {
        return CommunicationConversation.<CommunicationConversation>find("id=?1 and instanceCountryId=?2 and employeeId=?3 and agentVisible=true",
            id, t, employee).firstResult();
    }

    private long currentSeq(UUID t, UUID employee) {
        Object v = em.createNativeQuery("select coalesce(max(change_seq),0) from communication_chat_message where instance_country_id=:t and employee_id=:e")
            .setParameter("t", t).setParameter("e", employee).getSingleResult();
        return ((Number) v).longValue();
    }

    private static String join(String a, String b) {
        if (a == null || a.isBlank()) return b;
        if (b == null || b.isBlank()) return a;
        return a + " · " + b;
    }
}
