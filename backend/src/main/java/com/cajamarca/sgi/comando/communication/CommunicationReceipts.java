package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.BadRequestException;
import java.time.Instant;
import java.util.List;
import org.jboss.logging.Logger;

/**
 * Recibos DELIVERED/READ de los mensajes salientes (OUT): por el ACK del socket (reenviado por cm-socket) o por la 0044
 * de SGI Operador. Mismas reglas que ObsintMessageReceipts: el estado nunca retrocede, REJECTED solo por el socket y una
 * fecha futura (más de 5 min) se toma como ahora.
 */
@ApplicationScoped
public class CommunicationReceipts {
    private static final Logger LOG = Logger.getLogger(CommunicationReceipts.class);
    /** WEB: el destinatario (Coordinador, Monitor, etc.) leyó el mensaje en Comunicación de la web de SGI: Comando. */
    public enum Via { SOCKET_ACK, OPERATOR_API, WEB }

    @Inject EntityManager em;

    /** Requiere transacción. Bloquea la fila, después el envío (mismo orden que el despacho). */
    public CommunicationChatMessage apply(CommunicationChatMessage m, String status, Via via, Instant at) {
        if (!("READ".equals(status) || "DELIVERED".equals(status) || ("REJECTED".equals(status) && via == Via.SOCKET_ACK)))
            throw new BadRequestException("Recibo no válido");
        if (!m.outgoing()) return m;
        em.refresh(m, LockModeType.PESSIMISTIC_WRITE);
        String before = m.status;
        applyState(m, status, via, at, Instant.now());
        if (!before.equals(m.status)) {
            if (CommunicationChatMessage.READ.equals(m.status) && CommunicationChatMessage.TWO_WAY.equals(m.kind)) {
                CommunicationConversation c = em.find(CommunicationConversation.class, m.conversationId, LockModeType.PESSIMISTIC_WRITE);
                if (c != null && c.agentUnread > 0) c.agentUnread--;
            }
            refreshAggregate(em, m.messageId);
        }
        LOG.infof("communication_receipt chat_message=%s employee=%s status=%s via=%s", m.id, m.employeeId, status, via);
        return m;
    }

    public static void applyState(CommunicationChatMessage m, String status, Via via, Instant at, Instant now) {
        if (at == null || at.isAfter(now.plusSeconds(300))) at = now;
        if ("REJECTED".equals(status)) { m.lastError = "APP_REJECTED"; return; }
        if (CommunicationChatMessage.FAILED.equals(m.status)) return;
        if (m.deliveredAt == null) { m.deliveredAt = at; m.deliveredVia = via.name(); }
        else if (via != Via.SOCKET_ACK) m.deliveredVia = via.name();
        if ("READ".equals(status)) {
            if (m.readAt == null) { m.readAt = at; m.readVia = via.name(); }
            else if (via != Via.SOCKET_ACK) m.readVia = via.name();
        }
        if (CommunicationChatMessage.progress(status) > CommunicationChatMessage.progress(m.status)) {
            m.status = status;
            m.nextAttemptAt = null; // ya llegó: el despacho no debe reintentar
        }
    }

    /** Estado agregado del envío. Bloquea el envío; llamar después de bloquear sus filas. */
    static void refreshAggregate(EntityManager em, java.util.UUID messageId) {
        if (messageId == null) return;
        CommunicationMessage message = em.find(CommunicationMessage.class, messageId, LockModeType.PESSIMISTIC_WRITE);
        if (message == null) return;
        em.flush();
        @SuppressWarnings("unchecked")
        List<String> statuses = em.createNativeQuery("select status from communication_chat_message where message_id=:id")
            .setParameter("id", messageId).getResultList();
        message.deliveryStatus = CommunicationChatMessage.aggregate(statuses);
    }
}
