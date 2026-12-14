package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import java.time.Instant;
import java.util.*;

@ApplicationScoped
public class PointThreads {
    /** {@code attachmentIds}: adjuntos ya subidos por el mismo usuario (opcional). Con adjuntos el texto puede ir vacío. */
    public record Send(UUID clientRequestId, String text, List<UUID> attachmentIds) {
        public Send(UUID clientRequestId, String text) { this(clientRequestId, text, null); }
        public List<UUID> files() { return attachmentIds == null ? List.of() : attachmentIds; }
        public boolean valid(String key) {
            boolean hasText = text != null && !text.isBlank();
            return clientRequestId != null && clientRequestId.toString().equals(key)
                    && (hasText || !files().isEmpty()) && (text == null || text.length() <= 500) && files().size() <= 5;
        }
    }
    public record Message(UUID id, String direction, String text, Instant sentAt, List<CommunicationAttachments.View> attachments) {
        public static Message of(CommunicationChatMessage m) { return of(m, List.of()); }
        static Message of(CommunicationChatMessage m, List<CommunicationAttachments.View> files) {
            return new Message(m.id, m.direction, m.text, m.sentAt, files == null ? List.of() : files);
        }
    }
    public record History(List<Message> items, UUID nextBefore) {}

    @Inject EntityManager em;
    @Inject CommunicationService service;
    @Inject CommunicationAttachments attachments;

    History history(UUID conversation, UUID before, boolean recipient) {
        String filter = "m.conversation_id=:id" + (recipient ? " and m.visible_to_agent=true" : "");
        var rows = CommunicationResource.page(em, filter, Map.of("id", conversation), before, 51);
        boolean more = rows.size() > 50;
        if (more) rows.removeFirst();
        Map<UUID, List<CommunicationAttachments.View>> files = attachments.forChatMessages(rows);
        return new History(rows.stream().map(m -> Message.of(m, files.get(m.id))).toList(), more ? rows.getFirst().id : null);
    }

    /**
     * Conversación del usuario del CCC con alguien en un Punto: con quién, su último mensaje (de la conversación, que es
     * una por persona) y los mensajes que el usuario aún no leyó.
     */
    public record Conversation(UUID employeeId, String name, Instant lastMessageAt, String lastMessagePreview,
                               String lastMessageDirection, int unread) {}

    /** Máximo de conversaciones que devuelve {@link #ownerConversations}. */
    public static final int MAX_CONVERSATIONS = 50;

    /**
     * Personas con las que {@code owner} cruzó mensajes en {@code point} desde {@code since}, la más reciente primero.
     * Cuenta solo mensajes de ese Punto: la conversación es una por persona y pudo empezar en otro.
     */
    public List<Conversation> ownerConversations(UUID tenant, String owner, UUID point, Instant since) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
            select c.employee_id, c.agent_name, c.last_message_at, c.last_message_preview, c.last_message_direction, c.owner_unread
            from communication_conversation c
            where c.instance_country_id=:tenant and c.owner_username=:owner and c.last_message_at>=:since
              and exists (select 1 from communication_chat_message m
                          where m.conversation_id=c.id and m.point_id=:point and m.sent_at>=:since)
            order by c.last_message_at desc limit :max
            """).setParameter("tenant", tenant).setParameter("owner", owner).setParameter("point", point)
                .setParameter("since", since).setParameter("max", MAX_CONVERSATIONS).getResultList();
        return rows.stream().map(r -> new Conversation((UUID) r[0], (String) r[1], toInstant(r[2]), (String) r[3],
                (String) r[4], r[5] == null ? 0 : ((Number) r[5]).intValue())).toList();
    }

    private static Instant toInstant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof java.time.OffsetDateTime o) return o.toInstant();
        throw new IllegalStateException("Fecha inesperada: " + v.getClass());
    }

    public History ownerHistory(UUID tenant, String owner, UUID employee, UUID before) {
        var c = CommunicationConversation.<CommunicationConversation>find(
                "instanceCountryId=?1 and ownerUsername=?2 and employeeId=?3", tenant, owner, employee).firstResult();
        return c == null ? new History(List.of(), null) : history(c.id, before, false);
    }

    public Message send(UUID tenant, CommunicationSender.Sender sender, UUID company, UUID client, UUID point,
                        String pointName, UUID employee, boolean web, Send body) {
        // El destinatario ya fue validado como responsable del punto (coordinador, supervisor o monitor) en
        // PointChatActions. Ese responsable puede estar contratado en otra compañía (p. ej. el coordinador de una
        // compañía es empleado de otra): se prefiere su ficha en la compañía del punto y, si no la hay, su ficha
        // activa más reciente. La conversación sigue a nombre de la compañía del punto.
        var rows = em.createNativeQuery("""
            select persona_id, full_name, role_code from employee_operational_snapshot
            where instance_country_id=:tenant and employee_id=:employee
              and employment_status='ACTIVE' and persona_id is not null
            order by (company_id=:company) desc, updated_from_source_at desc limit 1
            """).setParameter("tenant",tenant).setParameter("employee",employee).setParameter("company",company).getResultList();
        if (rows.isEmpty()) throw new NotFoundException();
        Object[] e = (Object[]) rows.getFirst();
        var recipient = new CommunicationRecipients.Recipient(employee, ((Number)e[0]).longValue(),
                (String)e[1], (String)e[2], !web, client, point, pointName, null, null, null, null, false, null, null, company);
        var conversation = service.conversation(tenant, company, sender, recipient);
        var req = new CommunicationService.ChatRequest(body.clientRequestId(), body.text(), body.files());
        var row = service.sendResolved(tenant, sender, conversation, req, body.clientRequestId().toString(), recipient, web);
        return Message.of(row, attachments.forChatMessages(List.of(row)).get(row.id));
    }

    /** Sube adjuntos para un mensaje del chat del Punto; quedan sin vincular hasta que el mensaje los use. */
    public List<CommunicationAttachments.View> upload(UUID tenant, String uploadedBy, String metadata, String key,
                                                      List<org.jboss.resteasy.reactive.multipart.FileUpload> files) {
        return attachments.upload(tenant, CommunicationAttachment.COMANDO, uploadedBy, attachments.parse(metadata), key, files);
    }

    /**
     * Adjunto de la conversación de {@code owner} con {@code employee}: vinculado a uno de sus mensajes, o subido por
     * el propio owner (aún sin enviar). Si no, 404.
     */
    public CommunicationAttachment ownerAttachment(UUID tenant, String owner, UUID employee, UUID attachmentId) {
        CommunicationAttachment a = CommunicationAttachment.<CommunicationAttachment>find("id=?1 and instanceCountryId=?2", attachmentId, tenant).firstResult();
        if (a == null) throw new NotFoundException();
        if (a.chatMessageId == null) {
            if (CommunicationAttachment.UPLOADED.equals(a.status) && owner.equals(a.uploadedBy)) return a;
            throw new NotFoundException();
        }
        Number ok = (Number) em.createNativeQuery("""
            select count(*) from communication_chat_message m
            join communication_conversation c on c.id=m.conversation_id
            where m.id=:m and c.instance_country_id=:t and c.owner_username=:o and c.employee_id=:e
            """).setParameter("m", a.chatMessageId).setParameter("t", tenant).setParameter("o", owner).setParameter("e", employee)
            .getSingleResult();
        if (ok.longValue() == 0) throw new NotFoundException();
        return a;
    }

    public byte[] read(CommunicationAttachment a) { return attachments.read(a); }
}
