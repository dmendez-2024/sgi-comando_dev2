package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Conversación 1 a 1 entre un usuario de Comando (dueño) y un empleado (agente o supervisor). Se crea en el primer envío
 * de cualquier modo; el empleado solo la ve desde el primer mensaje bidireccional ({@link #agentVisible}).
 */
@Entity
@Table(name = "communication_conversation")
public class CommunicationConversation extends BaseEntity {
    public static final String OPEN = "OPEN", CLOSED = "CLOSED";

    @Column(name = "company_id", nullable = false) public UUID companyId;
    @Column(name = "owner_username", nullable = false, length = 254) public String ownerUsername;
    @Column(name = "owner_persona_id") public Long ownerPersonaId;
    @Column(name = "owner_name", length = 200) public String ownerName;
    @Column(name = "owner_role", length = 120) public String ownerRole;
    @Column(name = "employee_id", nullable = false) public UUID employeeId;
    @Column(name = "agent_persona_id") public Long agentPersonaId;
    @Column(name = "agent_name", length = 200) public String agentName;
    @Column(name = "agent_role", length = 120) public String agentRole;
    @Column(name = "client_id") public UUID clientId;
    @Column(name = "point_id") public UUID pointId;
    @Column(name = "point_name", length = 200) public String pointName;
    @Column(name = "post_id") public UUID postId;
    @Column(name = "post_name", length = 200) public String postName;
    @Column(name = "coordination_post_name", length = 200) public String coordinationPostName;
    @Column(name = "agent_visible", nullable = false) public boolean agentVisible;
    @Column(nullable = false, length = 10) public String status = OPEN;
    @Column(name = "last_message_at") public Instant lastMessageAt;
    @Column(name = "last_message_preview", length = 160) public String lastMessagePreview;
    @Column(name = "last_message_kind", length = 10) public String lastMessageKind;
    @Column(name = "last_message_direction", length = 3) public String lastMessageDirection;
    @Column(name = "owner_unread", nullable = false) public int ownerUnread;
    @Column(name = "agent_unread", nullable = false) public int agentUnread;
    /** Lo asigna el trigger de V152 en cada alta o modificación. */
    @Column(name = "change_seq", insertable = false, updatable = false) public Long changeSeq;

    /** "Apellido. I • Cargo" del dueño: cabecera de la conversación y remitente que ve el empleado. */
    public String ownerTitle() {
        return CommunicationNames.display(ownerName, ownerRole, ownerUsername);
    }

    /** "Apellido. I • Cargo" del empleado: cabecera de la conversación y remitente de sus respuestas en la web. */
    public String agentTitle() {
        return CommunicationNames.display(agentName, agentRole, agentName);
    }

    /** Actualiza el resumen del último mensaje (lista de conversaciones de los dos lados). */
    public void touch(CommunicationChatMessage m, String preview) {
        lastMessageAt = m.sentAt;
        lastMessagePreview = preview;
        lastMessageKind = m.kind;
        lastMessageDirection = m.direction;
    }
}
