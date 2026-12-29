package com.cajamarca.sgi.comando.communication;

import java.util.*;

/**
 * Lo que recibe SGI Operador de cada mensaje (socket com.mensaje, push FCM y 0041/0042). Un BROADCAST (unidireccional,
 * sala Cajamarca) nunca lleva conversationId ni datos del remitente: solo el nombre de la sala.
 */
public final class CommunicationPayloads {
    public static final String DIRECT = "DIRECT", BROADCAST = "BROADCAST";

    private CommunicationPayloads() {}

    /**
     * @param conversation conversación de la fila; se ignora en un ONE_WAY
     * @param roomName     nombre de la sala Cajamarca (solo ONE_WAY)
     * @param replyAllowed si el empleado puede responder ahora (DIRECT, en turno, conversación abierta)
     * @param signaturePosition lugar de la firma configurado en Comando (null = no se configuró)
     */
    public static Map<String, Object> agentMessage(CommunicationChatMessage m, CommunicationConversation conversation, String roomName,
                                                   boolean replyAllowed, List<CommunicationAttachments.View> attachments,
                                                   PdfIdentificationStamp.Placement signaturePosition) {
        boolean broadcast = CommunicationChatMessage.ONE_WAY.equals(m.kind);
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("messageId", m.id);
        p.put("type", broadcast ? BROADCAST : DIRECT);
        if (broadcast) p.put("roomId", m.roomId);
        else p.put("conversationId", m.conversationId);
        p.put("direction", m.direction);
        if (CommunicationChatMessage.IN.equals(m.direction)) {
            p.put("from", conversation == null ? null : conversation.agentTitle());
            p.put("clientMessageId", m.clientMessageId);
        } else {
            p.put("from", broadcast ? roomName : conversation == null ? null : conversation.ownerTitle());
        }
        p.put("text", m.text);
        p.put("sentAt", m.sentAt.toString());
        p.put("status", m.status);
        p.put("deliveredAt", m.deliveredAt == null ? null : m.deliveredAt.toString());
        p.put("readAt", (m.outgoing() ? m.readAt : m.readByOwnerAt) == null ? null : (m.outgoing() ? m.readAt : m.readByOwnerAt).toString());
        p.put("replyAllowed", !broadcast && replyAllowed);
        p.put("pointName", m.pointName);
        p.put("postName", m.postName);
        p.put("attachments", attachments == null ? List.of() : attachments.stream().map(CommunicationPayloads::attachment).toList());
        // Comunicado Oficial (V198). SGI Operador:
        //  - blocking=true          → bloquea toda la app hasta que el empleado abra el comunicado (su PDF, si trae).
        //  - signatureRequired=true → al abrir el PDF ofrece la firma digital.
        //  - ambos                  → bloquea hasta abrir el PDF Y firmarlo.
        //  - signaturePosition      → {page, x, y} donde va la firma: page desde 0; x, y = centro, fracción 0..1 de la página
        //                             desde la esquina superior izquierda (igual que «stamp» de la 0044). null = sin definir.
        // officialDocumentId: primer PDF adjunto (null si no es comunicado o no trae PDF).
        p.put("official", m.official);
        p.put("blocking", m.blocking);
        p.put("signatureRequired", m.signatureRequired);
        p.put("signaturePosition", m.signatureRequired ? signaturePosition : null);
        p.put("officialDocumentId", !m.official || attachments == null ? null : attachments.stream()
            .filter(a -> CommunicationConfig.PDF.equals(a.contentType())).map(CommunicationAttachments.View::attachmentId).findFirst().orElse(null));
        return p;
    }

    static Map<String, Object> attachment(CommunicationAttachments.View a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("attachmentId", a.attachmentId());
        m.put("kind", a.kind());
        m.put("originalName", a.originalName());
        m.put("contentType", a.contentType());
        m.put("size", a.size());
        return m;
    }
}
