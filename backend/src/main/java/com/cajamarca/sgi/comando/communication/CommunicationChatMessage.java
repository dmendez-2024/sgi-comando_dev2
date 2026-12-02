package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.*;

/**
 * Mensaje de la línea de tiempo de una conversación y, para los salientes (OUT), su cola de entrega al socket y al push.
 * Un envío a N empleados genera N filas. Un ONE_WAY no es visible al empleado en la conversación: le llega por la sala
 * Cajamarca ({@link #roomId}), sin datos del remitente.
 */
@Entity
@Table(name = "communication_chat_message")
public class CommunicationChatMessage extends BaseEntity {
    public static final String OUT = "OUT", IN = "IN";
    public static final String ONE_WAY = "ONE_WAY", TWO_WAY = "TWO_WAY", REPLY = "REPLY";
    public static final String PENDING = "PENDING", SENT = "SENT", DELIVERED = "DELIVERED", READ = "READ", FAILED = "FAILED";

    @Column(name = "conversation_id", nullable = false) public UUID conversationId;
    @Column(name = "message_id") public UUID messageId;
    @Column(name = "room_id") public UUID roomId;
    @Column(nullable = false, length = 3) public String direction;
    @Column(nullable = false, length = 10) public String kind;
    @Column(name = "visible_to_agent", nullable = false) public boolean visibleToAgent;
    @Column(length = CommunicationMessage.TEXT_MAX) public String text;
    @Column(name = "client_message_id") public UUID clientMessageId;
    @Column(name = "employee_id", nullable = false) public UUID employeeId;
    @Column(name = "persona_id") public Long personaId;
    @Column(name = "assignment_id") public UUID assignmentId;
    @Column(name = "company_id", nullable = false) public UUID companyId;
    @Column(name = "client_id") public UUID clientId;
    @Column(name = "point_id") public UUID pointId;
    @Column(name = "post_id") public UUID postId;
    @Column(name = "point_name", length = 200) public String pointName;
    @Column(name = "post_name", length = 200) public String postName;
    @Column(name = "shift_status", length = 15) public String shiftStatus;
    @Column(nullable = false, length = 20) public String status;
    @Column(nullable = false) public int attempts;
    @Column(name = "next_attempt_at") public Instant nextAttemptAt;
    @Column(name = "last_error", length = 200) public String lastError;
    @Column(name = "local_recipients") public Integer localRecipients;
    @Column(name = "sent_at", nullable = false) public Instant sentAt;
    @Column(name = "delivered_at") public Instant deliveredAt;
    @Column(name = "delivered_via", length = 20) public String deliveredVia;
    @Column(name = "read_at") public Instant readAt;
    @Column(name = "read_via", length = 20) public String readVia;
    @Column(name = "push_sent_at") public Instant pushSentAt;
    @Column(name = "push_error", length = 120) public String pushError;
    @Column(name = "read_by_owner_at") public Instant readByOwnerAt;
    /** Copia de las banderas del Comunicado Oficial de su envío (V197); en respuestas y mensajes del chat, false. */
    @Column(nullable = false) public boolean official;
    @Column(nullable = false) public boolean blocking;
    @Column(name = "signature_required", nullable = false) public boolean signatureRequired;
    /** Lo asigna el trigger de V152 en cada alta o modificación: cursor de la 0041. */
    @Column(name = "change_seq", insertable = false, updatable = false) public Long changeSeq;

    public boolean outgoing() { return OUT.equals(direction); }

    /** Orden de avance del estado; los recibos nunca lo hacen retroceder. */
    public static int progress(String status) {
        return switch (status) { case PENDING -> 0; case SENT -> 1; case DELIVERED -> 2; case READ -> 3; default -> -1; };
    }

    /** Estado agregado de un envío: el menos avanzado de sus destinatarios entregables, o FAILED si ninguno lo es. */
    public static String aggregate(Collection<String> statuses) {
        return statuses.stream().filter(s -> progress(s) >= 0)
            .min(Comparator.comparingInt(CommunicationChatMessage::progress)).orElse(FAILED);
    }

    /** Texto corto para la lista de conversaciones. */
    public static String preview(String text, int attachments) {
        String value = text == null ? "" : text.strip().replaceAll("\\s+", " ");
        if (value.isEmpty()) return attachments > 0 ? "Adjunto" : "";
        return value.length() <= 160 ? value : value.substring(0, 157) + "...";
    }
}
