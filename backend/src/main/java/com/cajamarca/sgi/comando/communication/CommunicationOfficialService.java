package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.storage.StorageService;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Acciones explícitas de lectura y constancia electrónica por destinatario. */
@ApplicationScoped
public class CommunicationOfficialService {
    @Inject EntityManager em;
    @Inject CommunicationAttachments attachments;
    @Inject StorageService storage;
    @Inject CommunicationOfficialPdf officialPdf;

    public record Notice(UUID messageId, UUID scopeId, String title, boolean blocking, boolean signatureRequired,
                         UUID documentId, Instant sentAt, Instant openedAt, Instant confirmedAt, Instant signedAt,
                         PdfIdentificationStamp.Placement signaturePosition) {}
    public record ActionResult(UUID messageId, Instant openedAt, Instant confirmedAt, Instant signedAt, UUID signedDocumentId) {}

    public List<Notice> pending(UUID tenant, UUID employee) {
        @SuppressWarnings("unchecked") List<UUID> ids = em.createNativeQuery("""
            select m.id from communication_chat_message m
            left join communication_official_action a on a.chat_message_id=m.id
            where m.instance_country_id=:tenant and m.employee_id=:employee and m.direction='OUT' and m.official
              and exists (select 1 from communication_attachment d where d.message_id=m.message_id
                          and d.instance_country_id=m.instance_country_id and d.content_type='application/pdf' and d.status='LINKED')
              and (case when m.signature_required then a.signed_at is null or (m.blocking and a.confirmed_at is null)
                        when m.blocking then a.confirmed_at is null else a.opened_at is null end)
            order by m.sent_at,m.id limit 50
            """, UUID.class).setParameter("tenant", tenant).setParameter("employee", employee).getResultList();
        if (ids.isEmpty()) return List.of();
        List<CommunicationChatMessage> messages = CommunicationChatMessage.<CommunicationChatMessage>list("id in ?1", ids);
        messages.sort(java.util.Comparator.comparing((CommunicationChatMessage m) -> m.sentAt).thenComparing(m -> m.id));
        List<Notice> result = new ArrayList<>();
        for (CommunicationChatMessage m : messages) {
            CommunicationOfficialAction action = action(m);
            boolean done = m.signatureRequired ? action != null && action.signedAt != null &&
                (!m.blocking || action.confirmedAt != null) : m.blocking ? action != null && action.confirmedAt != null
                : action != null && action.openedAt != null;
            if (!done) result.add(view(m, action));
        }
        return result;
    }

    public Notice notice(UUID tenant, UUID employee, UUID messageId) {
        CommunicationChatMessage m = owned(tenant, employee, messageId);
        return view(m, action(m));
    }

    public ActionResult act(UUID tenant, UUID employee, UUID messageId, String operation) {
        return act(tenant, employee, messageId, operation, null);
    }

    /**
     * placement: dónde pidió firmar SGI Operador. Prevalece la posición configurada en Comando; sin ninguna de las dos, la
     * constancia va en la esquina inferior derecha de la última hoja, como antes.
     */
    public ActionResult act(UUID tenant, UUID employee, UUID messageId, String operation, PdfIdentificationStamp.Placement placement) {
        CommunicationChatMessage m = owned(tenant, employee, messageId);
        if (!List.of("OPEN", "CONFIRM", "SIGN").contains(operation)) throw new BadRequestException("Acción inválida");
        if ("SIGN".equals(operation) && !m.signatureRequired) throw new BadRequestException("Este comunicado no requiere constancia electrónica");
        if ("CONFIRM".equals(operation) && !m.blocking) throw new BadRequestException("Este comunicado no exige confirmación de lectura");
        if ("SIGN".equals(operation) && m.blocking) {
            CommunicationOfficialAction before = action(m);
            if (before == null || before.confirmedAt == null) throw new BadRequestException("Confirme primero la lectura del comunicado");
        }
        em.createNativeQuery("""
            insert into communication_official_action(id,instance_country_id,chat_message_id,employee_id,created_at,updated_at)
            values (:id,:tenant,:message,:employee,now(),now()) on conflict (chat_message_id) do nothing
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant)
            .setParameter("message", messageId).setParameter("employee", employee).executeUpdate();
        CommunicationOfficialAction action = CommunicationOfficialAction.<CommunicationOfficialAction>find(
            "chatMessageId=?1 and instanceCountryId=?2 and employeeId=?3", messageId, tenant, employee).firstResult();
        em.lock(action, LockModeType.PESSIMISTIC_WRITE);
        Instant now = Instant.now();
        if (action.openedAt == null) action.openedAt = now;
        if ("CONFIRM".equals(operation) && action.confirmedAt == null) {
            action.confirmedAt = now;
            action.readEventId = event(m, "Lectura confirmada", now).id;
        }
        UUID signedId = null;
        if ("SIGN".equals(operation)) {
            if (action.signedAt == null) {
                CommunicationAttachment original = pdf(m);
                EmployeeOperationalSnapshot person = EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>find(
                    "instanceCountryId=?1 and employeeId=?2", tenant, employee).firstResult();
                if (person == null || person.fullName == null || person.identificationNumber == null || person.identificationNumber.isBlank())
                    throw new BadRequestException("Faltan el nombre o la C.I. del empleado para generar la constancia");
                PdfIdentificationStamp.Placement configured = officialPdf.signaturePosition(send(m));
                byte[] signed = PdfIdentificationStamp.apply(attachments.read(original), person.fullName,
                    person.identificationNumber, now, configured != null ? configured : placement);
                CommunicationChatMessage receipt = event(m, "Documento confirmado con constancia electrónica", now);
                action.signedAt = now;
                action.signedEventId = receipt.id;
                signedId = signedAttachment(m, receipt, signed, now).id;
                // La constancia también va a SIC:DHO (por persona_id); la envía CommunicationDhoSignedWorker.
                CommunicationDhoSignedWorker.queue(action, now);
            } else signedId = signedAttachmentId(action.signedEventId);
        }
        return new ActionResult(messageId, action.openedAt, action.confirmedAt, action.signedAt, signedId);
    }

    private CommunicationChatMessage owned(UUID tenant, UUID employee, UUID id) {
        CommunicationChatMessage m = CommunicationChatMessage.<CommunicationChatMessage>find(
            "id=?1 and instanceCountryId=?2 and employeeId=?3 and direction=?4 and official=true",
            id, tenant, employee, CommunicationChatMessage.OUT).firstResult();
        if (m == null) throw new NotFoundException("Comunicado no encontrado");
        return m;
    }

    private CommunicationOfficialAction action(CommunicationChatMessage m) {
        return CommunicationOfficialAction.<CommunicationOfficialAction>find("chatMessageId=?1", m.id).firstResult();
    }

    private Notice view(CommunicationChatMessage m, CommunicationOfficialAction a) {
        return new Notice(m.id, m.roomId != null ? m.roomId : m.conversationId, m.text, m.blocking,
            m.signatureRequired, pdf(m).id, m.sentAt, a == null ? null : a.openedAt,
            a == null ? null : a.confirmedAt, a == null ? null : a.signedAt,
            m.signatureRequired ? officialPdf.signaturePosition(send(m)) : null);
    }

    private CommunicationMessage send(CommunicationChatMessage m) {
        return m.messageId == null ? null : CommunicationMessage.findById(m.messageId);
    }

    /** PDF del comunicado para este destinatario: su copia personalizada si el envío la tiene; si no, el PDF del envío. */
    private CommunicationAttachment pdf(CommunicationChatMessage m) {
        CommunicationMessage send = send(m);
        if (send != null && send.pdfFieldsJson != null && send.pdfTemplateAttachmentId != null) return officialPdf.ensure(m, send);
        return CommunicationAttachment.<CommunicationAttachment>find(
            "messageId=?1 and contentType=?2 and status=?3 order by createdAt", m.messageId,
            CommunicationConfig.PDF, CommunicationAttachment.LINKED).firstResultOptional()
            .orElseThrow(() -> new BadRequestException("El comunicado no tiene PDF principal"));
    }

    private CommunicationChatMessage event(CommunicationChatMessage source, String text, Instant at) {
        CommunicationChatMessage row = new CommunicationChatMessage();
        row.instanceCountryId = source.instanceCountryId;
        row.conversationId = source.conversationId;
        row.roomId = source.roomId;
        row.direction = CommunicationChatMessage.IN;
        row.kind = source.roomId == null ? CommunicationChatMessage.REPLY : CommunicationChatMessage.ONE_WAY;
        row.visibleToAgent = true;
        row.text = text;
        row.employeeId = source.employeeId;
        row.personaId = source.personaId;
        row.assignmentId = source.assignmentId;
        row.companyId = source.companyId;
        row.clientId = source.clientId;
        row.pointId = source.pointId;
        row.postId = source.postId;
        row.pointName = source.pointName;
        row.postName = source.postName;
        row.shiftStatus = source.shiftStatus;
        row.status = CommunicationChatMessage.READ;
        row.sentAt = at;
        row.persist();
        CommunicationConversation conversation = CommunicationConversation.findById(source.conversationId);
        if (conversation != null) {
            conversation.ownerUnread++;
            conversation.touch(row, CommunicationChatMessage.preview(text, 0));
        }
        return row;
    }

    private CommunicationAttachment signedAttachment(CommunicationChatMessage source, CommunicationChatMessage receipt,
                                                     byte[] bytes, Instant at) {
        CommunicationAttachment a = new CommunicationAttachment();
        a.id = UUID.randomUUID();
        a.instanceCountryId = source.instanceCountryId;
        a.clientAttachmentId = UUID.randomUUID();
        a.uploadedBy = "SGI_COM";
        a.uploaderSide = CommunicationAttachment.COMANDO;
        a.chatMessageId = receipt.id;
        a.kind = CommunicationAttachment.FILE;
        a.originalName = "comunicado-confirmado-" + source.id + ".pdf";
        a.contentType = CommunicationConfig.PDF;
        a.sizeBytes = bytes.length;
        a.sha256 = sha(bytes);
        a.bucket = storage.communicationBucket();
        a.objectKey = "communication/official/" + source.instanceCountryId + "/" + source.id + "/" + source.employeeId + ".pdf";
        a.status = CommunicationAttachment.LINKED;
        storage.put(a.bucket, a.objectKey, bytes, a.contentType);
        a.persist();
        return a;
    }

    private UUID signedAttachmentId(UUID eventId) {
        if (eventId == null) return null;
        CommunicationAttachment a = CommunicationAttachment.<CommunicationAttachment>find("chatMessageId=?1", eventId).firstResult();
        return a == null ? null : a.id;
    }

    private String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception e) { throw new IllegalStateException("SHA-256 no disponible", e); }
    }
}
