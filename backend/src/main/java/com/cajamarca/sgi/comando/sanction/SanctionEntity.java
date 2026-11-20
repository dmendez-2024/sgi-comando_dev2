package com.cajamarca.sgi.comando.sanction;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

/** Una sanción por empleado, sin importar su origen (supervisión, incidente o falta detectada por el sistema). */
@Entity
@Table(name = "sanction")
public class SanctionEntity extends PanacheEntityBase {
    @Id public UUID id;
    @Column(name = "instance_country_id", nullable = false) public UUID instanceCountryId;
    @Column(name = "origin_type", nullable = false, length = 20) public String originType;
    @Column(name = "origin_id", nullable = false) public UUID originId;
    /** Solo origen SYSTEM: PATROL_OMISSION o CONSIGNMENT_NOT_DONE. */
    @Column(name = "origin_detail", length = 40) public String originDetail;
    @Column(name = "employee_id", nullable = false) public UUID employeeId;
    @Column(name = "persona_id") public Long personaId;
    @Column(name = "emitter_employee_id") public UUID emitterEmployeeId;
    @Column(name = "emitter_persona_id") public Long emitterPersonaId;
    @Column(name = "emitter_username", nullable = false, length = 160) public String emitterUsername;
    @Column(name = "point_id", nullable = false) public UUID pointId;
    @Column(name = "post_id") public UUID postId;
    @Column(nullable = false, length = 10) public String severity;
    @Column(nullable = false, length = 500) public String description;
    @Column(name = "occurred_at", nullable = false) public Instant occurredAt;
    @Column(nullable = false, length = 20) public String status;
    @Column(nullable = false) public boolean impugnable;
    @Column(name = "impugnation_due_at") public Instant impugnationDueAt;
    @Column(name = "approved_by", length = 160) public String approvedBy;
    @Column(name = "approved_by_role", length = 48) public String approvedByRole;
    @Column(name = "approved_by_persona_id") public Long approvedByPersonaId;
    @Column(name = "approved_at") public Instant approvedAt;
    @Column(name = "review_comment", length = 1000) public String reviewComment;
    @Column(name = "delivery_status", nullable = false, length = 20) public String deliveryStatus;
    @Column(name = "delivery_event_id") public UUID deliveryEventId;
    @Column(name = "delivery_attempts", nullable = false) public int deliveryAttempts;
    @Column(name = "delivery_next_attempt_at") public Instant deliveryNextAttemptAt;
    @Column(name = "delivery_sent_at") public Instant deliverySentAt;
    @Column(name = "delivery_last_http_status") public Integer deliveryLastHttpStatus;
    @Column(name = "delivery_last_error", length = 500) public String deliveryLastError;
    @Column(name = "firm_at") public Instant firmAt;
    @Column(name = "cm_delivery_status", nullable = false, length = 20) public String cmDeliveryStatus = "NOT_REQUIRED";
    @Column(name = "cm_delivery_event_id") public UUID cmDeliveryEventId;
    @Column(name = "cm_delivery_attempts", nullable = false) public int cmDeliveryAttempts;
    @Column(name = "cm_delivery_next_attempt_at") public Instant cmDeliveryNextAttemptAt;
    @Column(name = "cm_delivery_sent_at") public Instant cmDeliverySentAt;
    @Column(name = "cm_delivery_last_http_status") public Integer cmDeliveryLastHttpStatus;
    @Column(name = "cm_delivery_last_error", length = 500) public String cmDeliveryLastError;
    @Column(name = "cm_task_id", length = 120) public String cmTaskId;
    @Column(name = "dho_sanction_id") public Long dhoSanctionId;
    @Column(name = "dho_status_at") public Instant dhoStatusAt;
    @Column(name = "dho_responsible", length = 160) public String dhoResponsible;
    @Column(name = "dho_observation", length = 4000) public String dhoObservation;
    @Column(name = "last_event_id") public UUID lastEventId;
    @Column(name = "last_event_hash", length = 64) public String lastEventHash;
    @Column(name = "created_at", nullable = false) public Instant createdAt;
    @Column(name = "updated_at", nullable = false) public Instant updatedAt;
}
