package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import java.time.Instant;
import java.util.*;

/**
 * Lado del destinatario en la web de SGI: Comando. Un usuario de la web (p. ej. Coordinador o Monitor) también es
 * empleado: lo que otro usuario le envía desde Comunicación queda en una conversación cuyo destinatario es su ficha de DHO.
 * Se le reconoce por su persona_id (el mismo que usa CommunicationSender) y sus fichas activas.
 * <p>Ve lo mismo que vería en SGI Operador: las conversaciones bidireccionales (agent_visible, solo mensajes
 * visible_to_agent) y la sala Cajamarca con los unidireccionales, sin datos del remitente.
 * <p>Las consultas usan el alias c para communication_conversation y m para communication_chat_message.
 */
@ApplicationScoped
public class ReceivedConversations {
    static final List<String> UNREAD = List.of(CommunicationChatMessage.PENDING, CommunicationChatMessage.SENT, CommunicationChatMessage.DELIVERED);

    @Inject EntityManager em;
    @Inject CommunicationReceipts receipts;

    /** Fichas activas de la persona en el país. Vacío sin persona: el usuario no recibe mensajes. */
    @SuppressWarnings("unchecked")
    public List<UUID> employees(UUID tenant, Long persona) {
        if (persona == null) return List.of();
        List<Object> rows = em.createNativeQuery("""
            select distinct employee_id from employee_operational_snapshot
            where instance_country_id=:t and persona_id=:p and employment_status='ACTIVE'""")
            .setParameter("t", tenant).setParameter("p", persona).getResultList();
        return rows.stream().map(CommunicationShifts::uuid).filter(Objects::nonNull).toList();
    }

    /**
     * Conversación bidireccional recibida por el usuario. Si él mismo la inició (se escribió a sí mismo) es suya como
     * dueño, no como destinatario.
     */
    public CommunicationConversation conversation(UUID tenant, UUID id, String owner, List<UUID> mine) {
        if (mine.isEmpty()) return null;
        return CommunicationConversation.<CommunicationConversation>find(
            "id=?1 and instanceCountryId=?2 and agentVisible=true and employeeId in ?3 and ownerUsername<>?4", id, tenant, mine, owner).firstResult();
    }

    /** Sala Cajamarca, si el usuario tiene al menos un unidireccional en ella. */
    public CommunicationRoom room(UUID tenant, UUID id, List<UUID> mine) {
        if (mine.isEmpty()) return null;
        CommunicationRoom room = CommunicationRoom.<CommunicationRoom>find("id=?1 and instanceCountryId=?2 and source=?3",
            id, tenant, CommunicationRoom.SOURCE_COMANDO_BROADCAST).firstResult();
        if (room == null) return null;
        return CommunicationChatMessage.count("roomId=?1 and instanceCountryId=?2 and employeeId in ?3", room.id, tenant, mine) > 0 ? room : null;
    }

    /** Mensajes del dueño que el destinatario aún no lee. */
    public int unread(CommunicationConversation c) {
        return (int) CommunicationChatMessage.count("conversationId=?1 and visibleToAgent=true and direction=?2 and status in ?3",
            c.id, CommunicationChatMessage.OUT, UNREAD);
    }

    public int unread(UUID tenant, CommunicationRoom room, List<UUID> mine) {
        return (int) CommunicationChatMessage.count("roomId=?1 and instanceCountryId=?2 and employeeId in ?3 and status in ?4",
            room.id, tenant, mine, UNREAD);
    }

    /** El destinatario leyó en la web hasta upTo (o todo): recibo READ, igual que la 0044 de SGI Operador. */
    public int markRead(CommunicationConversation c, UUID upTo) {
        Instant limit = limit(upTo, "conversationId", c.id);
        return mark(CommunicationChatMessage.list("conversationId=?1 and visibleToAgent=true and direction=?2 and status in ?3",
            c.id, CommunicationChatMessage.OUT, UNREAD), limit);
    }

    public int markRead(UUID tenant, CommunicationRoom room, List<UUID> mine, UUID upTo) {
        Instant limit = limit(upTo, "roomId", room.id);
        return mark(CommunicationChatMessage.list("roomId=?1 and instanceCountryId=?2 and employeeId in ?3 and status in ?4",
            room.id, tenant, mine, UNREAD), limit);
    }

    private int mark(List<CommunicationChatMessage> rows, Instant limit) {
        Instant now = Instant.now();
        int marked = 0;
        for (CommunicationChatMessage m : rows) {
            if (limit != null && m.sentAt.isAfter(limit)) continue;
            receipts.apply(m, CommunicationChatMessage.READ, CommunicationReceipts.Via.WEB, now);
            marked++;
        }
        return marked;
    }

    private static Instant limit(UUID upTo, String field, UUID scope) {
        if (upTo == null) return null;
        CommunicationChatMessage last = CommunicationChatMessage.<CommunicationChatMessage>find("id=?1 and " + field + "=?2", upTo, scope).firstResult();
        if (last == null) throw new BadRequestException("upTo no pertenece a la conversación");
        return last.sentAt;
    }
}
