package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.*;
import org.jboss.logging.Logger;

/**
 * Reglas de Comunicación: envíos desde la web, conversaciones 1 a 1, respuestas del empleado (solo en turno) y lecturas.
 * Todo método público requiere transacción.
 */
@ApplicationScoped
public class CommunicationService {
    private static final Logger LOG = Logger.getLogger(CommunicationService.class);

    @Inject EntityManager em;
    @Inject CommunicationRecipients recipients;
    @Inject CommunicationShifts shifts;
    @Inject CommunicationAttachments attachments;
    @Inject CommunicationRooms rooms;
    @Inject CommunicationConfig config;
    @Inject CommunicationOfficialPdf officialPdf;
    @Inject Event<CommunicationEvents.Queued> queued;
    @Inject Event<CommunicationEvents.AgentNotice> notices;

    public record SendFilter(UUID clientId, UUID pointId, UUID postId) {}
    /** pdfFields: llenado automático de datos del colaborador en el PDF del Comunicado Oficial (vacío = el PDF va igual a todos). */
    public record SendRequest(UUID clientRequestId, UUID companyId, String target, SendFilter filter, List<UUID> employeeIds,
                              String mode, String text, List<UUID> attachmentIds,
                              Boolean official, Boolean blocking, Boolean signatureRequired, List<PdfFieldFiller.Field> pdfFields) {
        public SendRequest(UUID clientRequestId, UUID companyId, String target, SendFilter filter, List<UUID> employeeIds,
                           String mode, String text, List<UUID> attachmentIds, Boolean official, Boolean blocking, Boolean signatureRequired) {
            this(clientRequestId, companyId, target, filter, employeeIds, mode, text, attachmentIds, official, blocking, signatureRequired, null);
        }
    }
    public record ChatRequest(UUID clientRequestId, String text, List<UUID> attachmentIds) {}
    public record ReplyRequest(UUID clientMessageId, String text, List<UUID> attachmentIds, String createdAt) {}
    public record Unreachable(UUID employeeId, String fullName, String reason) {}
    public record ConversationRef(UUID conversationId, UUID employeeId) {}
    public record SendResult(UUID messageId, String mode, int recipientsTotal, List<Unreachable> unreachable, List<ConversationRef> conversations) {}

    /** W06: envío desde "Redactar mensaje". */
    public SendResult send(UUID tenant, CommunicationSender.Sender sender, SendRequest req, String idempotencyKey) {
        if (req == null || req.clientRequestId() == null) throw new BadRequestException("clientRequestId es obligatorio");
        requireKey(idempotencyKey, req.clientRequestId(), "clientRequestId");
        CommunicationMessage previous = previous(tenant, sender.username(), req.clientRequestId());
        if (previous != null) return result(previous);
        if (req.companyId() == null) throw new BadRequestException("companyId es obligatorio");
        String mode = req.mode() == null ? "" : req.mode().trim().toUpperCase(Locale.ROOT);
        if (!Set.of(CommunicationMessage.ONE_WAY, CommunicationMessage.TWO_WAY).contains(mode)) throw new BadRequestException("mode debe ser ONE_WAY o TWO_WAY");
        String target = req.target() == null ? "" : req.target().trim().toUpperCase(Locale.ROOT);
        String text = text(req.text(), req.attachmentIds());
        boolean official = Boolean.TRUE.equals(req.official());
        boolean blocking = official && Boolean.TRUE.equals(req.blocking());
        boolean signature = official && Boolean.TRUE.equals(req.signatureRequired());
        if (!official && (Boolean.TRUE.equals(req.blocking()) || Boolean.TRUE.equals(req.signatureRequired())))
            throw new BadRequestException("Bloqueante y Firma Digital solo aplican a un Comunicado Oficial.");
        boolean personalized = req.pdfFields() != null && !req.pdfFields().isEmpty();
        if (personalized && !official) throw new BadRequestException("El llenado automático solo aplica a un Comunicado Oficial.");
        if (personalized && !signature && req.pdfFields().stream().anyMatch(f -> f != null && PdfFieldFiller.SIGNATURE.equals(f.field())))
            throw new BadRequestException("La posición de la firma requiere activar Firma Digital.");
        if (official) {
            List<UUID> ids = req.attachmentIds() == null ? List.of() : req.attachmentIds();
            long pdfs = ids.stream().distinct().map(id -> CommunicationAttachment.<CommunicationAttachment>find(
                    "id=?1 and instanceCountryId=?2 and uploadedBy=?3 and status=?4", id, tenant, sender.username(), CommunicationAttachment.UPLOADED).<CommunicationAttachment>firstResult())
                .filter(Objects::nonNull).filter(a -> CommunicationConfig.PDF.equals(a.contentType)).count();
            if (pdfs != 1) throw new BadRequestException("Un comunicado oficial requiere exactamente un PDF principal.");
        }
        Instant now = Instant.now();
        List<CommunicationRecipients.Recipient> chosen = switch (target) {
            case CommunicationMessage.TARGET_ALL -> recipients.list(tenant, req.companyId(), CommunicationRecipients.Filter.none(), now);
            case CommunicationMessage.TARGET_FILTER -> {
                SendFilter f = req.filter();
                if (f == null || (f.clientId() == null && f.pointId() == null && f.postId() == null))
                    throw new BadRequestException("Indica al menos un filtro: cliente, punto o puesto.");
                yield recipients.list(tenant, req.companyId(), new CommunicationRecipients.Filter(f.clientId(), f.pointId(), f.postId(),
                    CommunicationRecipients.SHIFT_ALL, null), now);
            }
            case CommunicationMessage.TARGET_AGENTS -> selected(tenant, req.companyId(), req.employeeIds(), now);
            default -> throw new BadRequestException("target debe ser ALL, FILTER o AGENTS");
        };
        if (chosen.isEmpty()) throw new BadRequestException("No hay agentes que cumplan la selección.");
        if (chosen.size() > config.maxRecipients())
            throw new BadRequestException("El envío supera el máximo de " + config.maxRecipients() + " destinatarios. Usa un filtro.");

        CommunicationMessage m = newMessage(tenant, sender, req.companyId(), mode, target, req.clientRequestId(), text, now);
        if (CommunicationMessage.TARGET_FILTER.equals(target)) {
            m.filterClientId = req.filter().clientId(); m.filterPointId = req.filter().pointId(); m.filterPostId = req.filter().postId();
        }
        m.recipientsTotal = chosen.size();
        m.official = official;
        m.blocking = blocking;
        m.signatureRequired = signature;
        m.persist();
        List<CommunicationAttachment> linked = attachments.link(tenant, sender.username(), req.attachmentIds(), m.id, null);
        int files = linked.size();
        if (personalized) {
            // El PDF del envío queda como plantilla; cada destinatario recibe su copia (CommunicationOfficialPdf).
            CommunicationAttachment template = linked.stream().filter(a -> CommunicationConfig.PDF.equals(a.contentType)).findFirst()
                .orElseThrow(() -> new BadRequestException("Un comunicado oficial requiere exactamente un PDF principal."));
            m.pdfTemplateAttachmentId = template.id;
            m.pdfFieldsJson = officialPdf.json(PdfFieldFiller.validate(req.pdfFields(), PdfFieldFiller.pages(officialPdf.read(template))));
        }
        UUID roomId = CommunicationMessage.ONE_WAY.equals(mode) ? rooms.broadcast(tenant).id : null;
        List<String> statuses = new ArrayList<>();
        for (CommunicationRecipients.Recipient r : chosen) {
            CommunicationConversation c = conversation(tenant, req.companyId(), sender, r);
            CommunicationChatMessage row = outgoing(m, c, r, mode, roomId, text, now);
            row.persist();
            statuses.add(row.status);
            afterOutgoing(c, row, files);
        }
        m.deliveryStatus = CommunicationChatMessage.aggregate(statuses);
        if (statuses.contains(CommunicationChatMessage.PENDING)) queued.fire(new CommunicationEvents.Queued(m.id));
        LOG.infof("communication_message id=%s company=%s actor=%s mode=%s target=%s recipients=%d official=%s blocking=%s signature=%s",
            m.id, m.companyId, m.senderUsername, mode, target, chosen.size(), official, blocking, signature);
        em.flush();
        return result(m);
    }

    /** W10: mensaje escrito en el chat abierto (siempre bidireccional). Reabre la conversación si estaba cerrada. */
    public CommunicationChatMessage sendInConversation(UUID tenant, CommunicationSender.Sender sender, CommunicationConversation c,
                                                       ChatRequest req, String idempotencyKey) {
        return sendResolved(tenant, sender, c, req, idempotencyKey, null, false);
    }

    CommunicationChatMessage sendResolved(UUID tenant, CommunicationSender.Sender sender, CommunicationConversation c,
            ChatRequest req, String idempotencyKey, CommunicationRecipients.Recipient assigned, boolean web) {
        if (req == null || req.clientRequestId() == null) throw new BadRequestException("clientRequestId es obligatorio");
        requireKey(idempotencyKey, req.clientRequestId(), "clientRequestId");
        CommunicationMessage previous = previous(tenant, sender.username(), req.clientRequestId());
        if (previous != null) {
            var original = CommunicationChatMessage.<CommunicationChatMessage>find("messageId=?1", previous.id).firstResultOptional()
                .orElseThrow(NotFoundException::new);
            if (assigned != null && !c.id.equals(original.conversationId)) throw new NotFoundException();
            return original;
        }
        String text = text(req.text(), req.attachmentIds());
        Instant now = Instant.now();
        CommunicationRecipients.Recipient r = assigned == null ? recipients.one(tenant, c.companyId, c.employeeId, now) : assigned;
        if (r == null) throw conflict("INACTIVE", "El colaborador ya no está activo en la compañía.");
        em.lock(c, LockModeType.PESSIMISTIC_WRITE);
        CommunicationMessage m = newMessage(tenant, sender, c.companyId, CommunicationMessage.TWO_WAY, CommunicationMessage.TARGET_CONVERSATION,
            req.clientRequestId(), text, now);
        m.recipientsTotal = 1;
        m.persist();
        if (CommunicationConversation.CLOSED.equals(c.status)) c.status = CommunicationConversation.OPEN;
        updateOwner(c, sender, r);
        CommunicationChatMessage row = outgoing(m, c, r, CommunicationMessage.TWO_WAY, null, text, now);
        if (web) {
            row.status = CommunicationChatMessage.SENT;
            row.nextAttemptAt = null;
        }
        row.persist();
        int files = attachments.link(tenant, sender.username(), req.attachmentIds(), null, row.id).size();
        afterOutgoing(c, row, files);
        m.deliveryStatus = row.status;
        if (CommunicationChatMessage.PENDING.equals(row.status)) queued.fire(new CommunicationEvents.Queued(m.id));
        return row;
    }

    /** 0043: respuesta del empleado. Solo en una conversación visible, abierta y con turno vigente. Idempotente. */
    public CommunicationChatMessage reply(UUID tenant, UUID employee, String uploadedBy, UUID conversationId, ReplyRequest req, String idempotencyKey) {
        return reply(tenant, employee, uploadedBy, conversationId, req, idempotencyKey, true);
    }

    CommunicationChatMessage reply(UUID tenant, UUID employee, String uploadedBy, UUID conversationId, ReplyRequest req,
                                   String idempotencyKey, boolean operatorShiftRequired) {
        if (req == null || req.clientMessageId() == null) throw new BadRequestException("clientMessageId es obligatorio");
        requireKey(idempotencyKey, req.clientMessageId(), "clientMessageId");
        CommunicationRoom room = CommunicationRoom.<CommunicationRoom>find("id=?1 and instanceCountryId=?2", conversationId, tenant).firstResult();
        if (room != null) throw conflict("READ_ONLY", "En esta sala no se puede responder.");
        CommunicationConversation c = CommunicationConversation.<CommunicationConversation>find(
            "id=?1 and instanceCountryId=?2 and employeeId=?3 and agentVisible=true", conversationId, tenant, employee).firstResult();
        if (c == null) throw new NotFoundException("Conversación no encontrada");
        em.lock(c, LockModeType.PESSIMISTIC_WRITE);
        CommunicationChatMessage existing = CommunicationChatMessage.<CommunicationChatMessage>find(
            "conversationId=?1 and clientMessageId=?2", c.id, req.clientMessageId()).firstResult();
        if (existing != null) return existing;
        if (CommunicationConversation.CLOSED.equals(c.status)) throw conflict("CLOSED", "La conversación está cerrada.");
        Instant now = Instant.now();
        if (operatorShiftRequired && !shifts.onShift(tenant, employee, now)) throw conflict("FUERA_DE_TURNO", "Podrás responder cuando estés en turno.");
        String text = text(req.text(), req.attachmentIds());
        CommunicationChatMessage row = new CommunicationChatMessage();
        row.id = UUID.randomUUID();
        row.instanceCountryId = tenant;
        row.conversationId = c.id;
        row.direction = CommunicationChatMessage.IN;
        row.kind = CommunicationChatMessage.REPLY;
        row.visibleToAgent = true;
        row.text = text;
        row.clientMessageId = req.clientMessageId();
        row.employeeId = employee;
        row.personaId = c.agentPersonaId;
        row.companyId = c.companyId;
        row.clientId = c.clientId;
        row.pointId = c.pointId;
        row.postId = c.postId;
        row.pointName = c.pointName;
        row.postName = c.postName != null ? c.postName : c.coordinationPostName;
        row.shiftStatus = CommunicationShifts.ON_SHIFT;
        row.status = CommunicationChatMessage.SENT;
        row.sentAt = now;
        row.persist();
        int files = attachments.link(tenant, uploadedBy, req.attachmentIds(), null, row.id).size();
        c.ownerUnread++;
        c.touch(row, CommunicationChatMessage.preview(text, files));
        LOG.infof("communication_reply conversation=%s employee=%s", c.id, employee);
        return row;
    }

    /** W11: el dueño leyó las respuestas hasta upTo (o todas). Avisa al empleado con com.leido. */
    public int markReadByOwner(CommunicationConversation c, UUID upTo) {
        Instant now = Instant.now();
        Instant limit = null;
        if (upTo != null) {
            CommunicationChatMessage last = CommunicationChatMessage.<CommunicationChatMessage>find("id=?1 and conversationId=?2", upTo, c.id).firstResult();
            if (last == null) throw new BadRequestException("upTo no pertenece a la conversación");
            limit = last.sentAt;
        }
        em.lock(c, LockModeType.PESSIMISTIC_WRITE);
        em.flush();
        String sql = """
            update communication_chat_message set read_by_owner_at=:now,status='READ',read_at=coalesce(read_at,:now),updated_at=:now
            where conversation_id=:conversation and direction='IN' and read_by_owner_at is null""" + (limit == null ? "" : " and sent_at<=:limit");
        var update = em.createNativeQuery(sql).setParameter("now", now).setParameter("conversation", c.id);
        if (limit != null) update.setParameter("limit", limit);
        int updated = update.executeUpdate();
        Number remaining = (Number) em.createNativeQuery(
            "select count(*) from communication_chat_message where conversation_id=:conversation and direction='IN' and read_by_owner_at is null")
            .setParameter("conversation", c.id).getSingleResult();
        c.ownerUnread = remaining.intValue();
        if (updated > 0 && c.agentPersonaId != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("conversationId", c.id);
            payload.put("upTo", upTo);
            payload.put("readAt", now.toString());
            notices.fire(new CommunicationEvents.AgentNotice(c.agentPersonaId, config.readEvent(), payload));
        }
        return updated;
    }

    /** W15: cerrar la conversación. El empleado ya no puede responder hasta que el dueño vuelva a escribir. */
    public void close(CommunicationConversation c) {
        if (CommunicationConversation.CLOSED.equals(c.status)) return;
        c.status = CommunicationConversation.CLOSED;
        if (c.agentVisible && c.agentPersonaId != null)
            notices.fire(new CommunicationEvents.AgentNotice(c.agentPersonaId, config.conversationEvent(),
                Map.of("conversationId", c.id, "status", CommunicationConversation.CLOSED)));
    }

    private List<CommunicationRecipients.Recipient> selected(UUID tenant, UUID companyId, List<UUID> ids, Instant now) {
        if (ids == null || ids.isEmpty()) throw new BadRequestException("Selecciona al menos un agente.");
        if (ids.stream().anyMatch(Objects::isNull)) throw new BadRequestException("Agente no válido.");
        Set<UUID> wanted = new LinkedHashSet<>(ids);
        Map<UUID, CommunicationRecipients.Recipient> available = new HashMap<>();
        for (var r : recipients.list(tenant, companyId, CommunicationRecipients.Filter.none(), now)) available.put(r.employeeId(), r);
        List<CommunicationRecipients.Recipient> out = new ArrayList<>();
        for (UUID id : wanted) {
            var r = available.get(id);
            if (r == null) throw new BadRequestException(id + " no es un agente o supervisor activo de la compañía.");
            out.add(r);
        }
        return out;
    }

    private CommunicationMessage newMessage(UUID tenant, CommunicationSender.Sender sender, UUID companyId, String mode, String target,
                                            UUID clientRequestId, String text, Instant now) {
        CommunicationMessage m = new CommunicationMessage();
        m.id = UUID.randomUUID();
        m.instanceCountryId = tenant;
        m.companyId = companyId;
        m.mode = mode;
        m.target = target;
        m.text = text;
        m.senderUsername = sender.username();
        m.senderPersonaId = sender.personaId();
        m.senderName = sender.name();
        m.senderRole = sender.role();
        m.clientRequestId = clientRequestId;
        m.deliveryStatus = CommunicationChatMessage.PENDING;
        m.sentAt = now;
        return m;
    }

    private CommunicationChatMessage outgoing(CommunicationMessage m, CommunicationConversation c, CommunicationRecipients.Recipient r,
                                              String mode, UUID roomId, String text, Instant now) {
        boolean oneWay = CommunicationMessage.ONE_WAY.equals(mode);
        CommunicationChatMessage row = new CommunicationChatMessage();
        row.id = UUID.randomUUID();
        row.instanceCountryId = m.instanceCountryId;
        row.conversationId = c.id;
        row.messageId = m.id;
        row.roomId = oneWay ? roomId : null;
        row.direction = CommunicationChatMessage.OUT;
        row.kind = oneWay ? CommunicationChatMessage.ONE_WAY : CommunicationChatMessage.TWO_WAY;
        row.visibleToAgent = !oneWay;
        row.text = text;
        row.employeeId = r.employeeId();
        row.personaId = r.personaId();
        row.assignmentId = r.assignmentId();
        row.companyId = m.companyId;
        row.clientId = r.clientId();
        row.pointId = r.pointId();
        row.postId = r.postId();
        row.pointName = r.pointName();
        row.postName = r.postName() != null ? r.postName() : r.coordinationPostName();
        row.shiftStatus = r.shiftStatus();
        row.official = m.official;
        row.blocking = m.blocking;
        row.signatureRequired = m.signatureRequired;
        row.sentAt = now;
        if (r.personaId() == null) { row.status = CommunicationChatMessage.FAILED; row.lastError = "NO_PERSONA_LINK"; }
        else { row.status = CommunicationChatMessage.PENDING; row.nextAttemptAt = now; }
        return row;
    }

    private void afterOutgoing(CommunicationConversation c, CommunicationChatMessage row, int files) {
        if (CommunicationChatMessage.TWO_WAY.equals(row.kind)) {
            c.agentVisible = true;
            if (!CommunicationChatMessage.FAILED.equals(row.status)) c.agentUnread++;
            if (CommunicationConversation.CLOSED.equals(c.status)) c.status = CommunicationConversation.OPEN;
        }
        c.touch(row, CommunicationChatMessage.preview(row.text, files));
    }

    /** Busca o crea la conversación (dueño, empleado) sin duplicarla aunque dos envíos coincidan, y la bloquea. */
    CommunicationConversation conversation(UUID tenant, UUID companyId, CommunicationSender.Sender sender, CommunicationRecipients.Recipient r) {
        em.flush();
        em.createNativeQuery("""
            insert into communication_conversation(id,instance_country_id,company_id,owner_username,employee_id,agent_visible,status,
                owner_unread,agent_unread,created_at,updated_at)
            values (:id,:tenant,:company,:owner,:employee,false,'OPEN',0,0,now(),now())
            on conflict (instance_country_id,owner_username,employee_id) do nothing""")
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant).setParameter("company", companyId)
            .setParameter("owner", sender.username()).setParameter("employee", r.employeeId()).executeUpdate();
        CommunicationConversation c = CommunicationConversation.<CommunicationConversation>find(
            "instanceCountryId=?1 and ownerUsername=?2 and employeeId=?3", tenant, sender.username(), r.employeeId())
            .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (c == null) throw new IllegalStateException("No fue posible abrir la conversación");
        c.companyId = companyId;
        updateOwner(c, sender, r);
        return c;
    }

    private static void updateOwner(CommunicationConversation c, CommunicationSender.Sender sender, CommunicationRecipients.Recipient r) {
        c.ownerPersonaId = sender.personaId();
        c.ownerName = sender.name();
        c.ownerRole = sender.role();
        c.agentPersonaId = r.personaId();
        c.agentName = r.fullName();
        c.agentRole = r.role();
        c.clientId = r.clientId();
        c.pointId = r.pointId();
        c.pointName = r.pointName();
        c.postId = r.postId();
        c.postName = r.postName();
        c.coordinationPostName = r.coordinationPostName();
    }

    private CommunicationMessage previous(UUID tenant, String username, UUID clientRequestId) {
        return CommunicationMessage.<CommunicationMessage>find("instanceCountryId=?1 and senderUsername=?2 and clientRequestId=?3",
            tenant, username, clientRequestId).firstResult();
    }

    /** Resultado de un envío, también para reintentos idempotentes. */
    SendResult result(CommunicationMessage m) {
        List<CommunicationChatMessage> rows = CommunicationChatMessage.list("messageId=?1 order by createdAt", m.id);
        Map<UUID, String> names = new HashMap<>();
        List<UUID> conversationIds = rows.stream().map(r -> r.conversationId).distinct().toList();
        if (!conversationIds.isEmpty())
            for (CommunicationConversation c : CommunicationConversation.<CommunicationConversation>list("id in ?1", conversationIds))
                names.put(c.id, c.agentName);
        List<Unreachable> unreachable = rows.stream().filter(r -> CommunicationChatMessage.FAILED.equals(r.status))
            .map(r -> new Unreachable(r.employeeId, names.get(r.conversationId), r.lastError)).toList();
        List<ConversationRef> conversations = rows.stream().map(r -> new ConversationRef(r.conversationId, r.employeeId)).toList();
        return new SendResult(m.id, m.mode, m.recipientsTotal, unreachable, conversations);
    }

    private static void requireKey(String key, UUID id, String field) {
        if (key == null || !id.toString().equals(key.trim())) throw new BadRequestException("Idempotency-Key debe coincidir con " + field);
    }

    private static String text(String raw, List<UUID> attachmentIds) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() && (attachmentIds == null || attachmentIds.isEmpty())) throw new BadRequestException("Escribe un mensaje o adjunta un archivo.");
        if (value.length() > CommunicationMessage.TEXT_MAX) throw new BadRequestException("El mensaje admite hasta 500 caracteres.");
        return value.isEmpty() ? null : value;
    }

    /** 409 con código legible por la app y la web. */
    public static WebApplicationException conflict(String code, String message) {
        return new WebApplicationException(Response.status(409).type(MediaType.APPLICATION_JSON)
            .entity(Map.of("code", code, "message", message)).build());
    }
}
