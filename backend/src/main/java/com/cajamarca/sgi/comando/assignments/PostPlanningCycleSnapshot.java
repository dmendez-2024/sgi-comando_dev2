package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name="post_planning_cycle_snapshot")
public class PostPlanningCycleSnapshot extends BaseEntity {
    @Column(name="post_id", nullable=false, unique=true) public UUID postId;
    @Column(name="rotation_code", nullable=false, length=32) public String rotationCode;
    @Column(name="cycle_length_days", nullable=false) public Integer cycleLengthDays;
    @Column(name="source_system", nullable=false, length=32) public String sourceSystem;
    @Column(name="source_version", nullable=false, length=80) public String sourceVersion;
    // Bloque rotation.cca de CRM (Ciclo Completo de Asignación), guardado tal como llega. Es informativo para CRM;
    // SGI solo usa ccaCycleDays y ccaStatus. ccaRoles son roles teóricos de la plantilla, no personas.
    @Column(name="cca_status", length=40) public String ccaStatus;
    @Column(name="cca_cycle_days") public Integer ccaCycleDays;
    @Column(name="cca_restart_day") public Integer ccaRestartDay;
    @Column(name="cca_roles") public Integer ccaRoles;
    @Column(name="cca_policy", length=120) public String ccaPolicy;
    /** Solo llega con status pending: por qué CRM no pudo certificar el ciclo. */
    @Column(name="cca_reason", columnDefinition="text") public String ccaReason;

    /**
     * Ciclo con el que Asignaciones repite lo asignado (respuestas de CRM del 21/12/2026): cca.cycleDays cuando la
     * plantilla está verificada (verified_template o virtual_pool), p. ej. 16 en un 6-2 con alternancia de franjas.
     * Con status pending, con otro estado o sin cca, cycleLengthDays (el ciclo base de la rotación).
     */
    public Integer effectiveCycleDays() {
        return ccaVerified()&&ccaCycleDays!=null&&ccaCycleDays>0?ccaCycleDays:cycleLengthDays;
    }
    private boolean ccaVerified() {
        String status=ccaStatus==null?"":ccaStatus.trim().toLowerCase(java.util.Locale.ROOT);
        return status.equals("verified_template")||status.equals("virtual_pool");
    }
}
