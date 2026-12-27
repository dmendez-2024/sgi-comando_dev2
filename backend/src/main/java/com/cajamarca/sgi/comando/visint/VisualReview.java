package com.cajamarca.sgi.comando.visint;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** Revisión visual de una ejecución: qué se envió a VISINT (snapshot de la foto estándar) y qué respondió. */
@Entity
@Table(name="visual_review")
public class VisualReview extends PanacheEntityBase {
    @Id public UUID id;
    @Column(name="instance_country_id", nullable=false) public UUID instanceCountryId;
    @Column(name="task_execution_id", nullable=false) public UUID taskExecutionId;
    @Column(name="status", nullable=false, length=24) public String status;
    @Column(name="standard_target_type", nullable=false, length=40) public String standardTargetType;
    @Column(name="standard_target_id", nullable=false) public UUID standardTargetId;
    @Column(name="standard_image_version", nullable=false) public int standardImageVersion;
    @Column(name="simulated", nullable=false) public boolean simulated;
    @Column(name="visint_external_id", length=120) public String visintExternalId;
    @Column(name="attempts", nullable=false) public int attempts;
    @Column(name="next_attempt_at") public Instant nextAttemptAt;
    @Column(name="last_error", length=500) public String lastError;
    @Column(name="result", length=8) public String result;
    @Column(name="findings", length=1000) public String findings;
    @Column(name="matched_standard_image_id") public UUID matchedStandardImageId;
    @Column(name="reason_code", length=60) public String reasonCode;
    @Column(name="model_version", length=120) public String modelVersion;
    @Column(name="quality_valid") public Boolean qualityValid;
    @Column(name="quality_score") public Double qualityScore;
    @Column(name="match_compatible") public Boolean matchCompatible;
    @Column(name="match_score") public Double matchScore;
    /** Umbral de coincidencia enviado a VISINT (snapshot de la tarea al ejecutar). */
    @Column(name="match_threshold") public Double matchThreshold;
    /** Qué valida VISINT: SITE (fotos estándar), FACE (rostro contra la foto del empleado en DHO) o CREDENTIAL. Se envía a VISINT en domain. */
    @Column(name="validation_type", nullable=false, length=16) public String validationType = ValidationType.SITE;
    /** FACE: empleado cuya foto de DHO es la referencia (la foto no se guarda). */
    @Column(name="reference_employee_id") public UUID referenceEmployeeId;
    /** FACE: huella de la foto de DHO enviada en el último intento. */
    @Column(name="reference_sha256", length=64) public String referenceSha256;
    /** UNIFORM: bloque "uniform" de la respuesta de VISINT (puntos revisados e incumplimientos). */
    @Column(name="detail_json") public String detailJson;
    @Column(name="correlation_id", nullable=false) public UUID correlationId;
    /** Revisión del monitorista en Consola cuando VISINT responde FAILED: CONFIRMED, DISMISSED o null (pendiente). */
    @Column(name="monitor_decision", length=16) public String monitorDecision;
    @Column(name="monitor_comment", length=1000) public String monitorComment;
    @Column(name="monitor_by", length=160) public String monitorBy;
    @Column(name="monitor_role", length=48) public String monitorRole;
    @Column(name="monitor_at") public Instant monitorAt;
    @Column(name="created_at", nullable=false) public Instant createdAt;
    @Column(name="requested_at") public Instant requestedAt;
    @Column(name="reviewed_at") public Instant reviewedAt;
}
