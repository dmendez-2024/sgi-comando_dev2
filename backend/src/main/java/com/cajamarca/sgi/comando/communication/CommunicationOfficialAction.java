package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Estado explícito del comunicado para un destinatario; READ del chat no lo sustituye. */
@Entity
@Table(name = "communication_official_action")
public class CommunicationOfficialAction extends BaseEntity {
    @Column(name = "chat_message_id", nullable = false, unique = true) public UUID chatMessageId;
    @Column(name = "employee_id", nullable = false) public UUID employeeId;
    @Column(name = "opened_at") public Instant openedAt;
    @Column(name = "confirmed_at") public Instant confirmedAt;
    @Column(name = "signed_at") public Instant signedAt;
    @Column(name = "read_event_id") public UUID readEventId;
    @Column(name = "signed_event_id") public UUID signedEventId;
}
