package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.util.UUID;

/** Alta de sanciones, decisiones de Novedades y cola de envío a SIC:DHO. */
@ApplicationScoped
public class SanctionService {
    @Inject EntityManager em;

    /** Datos que la Supervisión de Puesto entrega al registrar la sanción del paso 6. */
    public record SupervisionSanction(
        UUID instanceCountryId, UUID evaluationId, UUID agentEmployeeId, UUID supervisorEmployeeId,
        Long supervisorPersonaId, String supervisorUsername, UUID pointId, UUID postId,
        String severity, String description, Instant occurredAt
    ) {}

    /**
     * Crea la sanción de la supervisión. Leve/Media queda aprobada y en cola para DHO;
     * Grave espera la revisión del Coordinador o Asistente en Novedades.
     */
    public SanctionEntity createFromSupervision(SupervisionSanction input) {
        Instant now = Instant.now();
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID();
        s.instanceCountryId = input.instanceCountryId();
        s.originType = SanctionRules.ORIGIN_SUPERVISION;
        s.originId = input.evaluationId();
        s.employeeId = input.agentEmployeeId();
        s.personaId = personaId(input.instanceCountryId(), input.agentEmployeeId());
        s.emitterEmployeeId = input.supervisorEmployeeId();
        s.emitterPersonaId = input.supervisorPersonaId() != null ? input.supervisorPersonaId()
            : personaId(input.instanceCountryId(), input.supervisorEmployeeId());
        s.emitterUsername = input.supervisorUsername();
        s.pointId = input.pointId();
        s.postId = input.postId();
        s.severity = input.severity();
        s.description = input.description();
        s.occurredAt = input.occurredAt();
        s.impugnable = SanctionRules.impugnable(input.severity());
        s.status = SanctionRules.initialStatus(input.severity());
        s.deliveryStatus = SanctionRules.DELIVERY_NOT_REQUIRED;
        s.createdAt = now;
        s.updatedAt = now;
        if (SanctionRules.APPROVED.equals(s.status)) {
            s.approvedAt = now;
            s.impugnationDueAt = SanctionRules.impugnationDueAt(s.severity, now);
            enqueue(s, now);
        }
        s.persist();
        history(s, "REGISTER", null, s.status, input.supervisorUsername(), "SUPERVISOR_SEGURIDAD",
            SanctionRules.APPROVED.equals(s.status)
                ? "Sanción Leve/Media registrada en la supervisión; se envía a RRHH."
                : "Sanción Grave registrada en la supervisión; espera revisión en Novedades.");
        return s;
    }

    /** Coordinador o Asistente aprueba una Grave: queda firme en DHO, sin impugnación. */
    public void approve(SanctionEntity s, String actor, String role, Long actorPersonaId, String comment) {
        Instant now = Instant.now();
        String previous = s.status;
        s.status = SanctionRules.APPROVED;
        s.approvedBy = actor;
        s.approvedByRole = role;
        s.approvedByPersonaId = actorPersonaId;
        s.approvedAt = now;
        s.reviewComment = comment;
        s.impugnationDueAt = SanctionRules.impugnationDueAt(s.severity, now);
        s.updatedAt = now;
        enqueue(s, now);
        history(s, "APPROVE", previous, s.status, actor, role, comment);
    }

    /** Coordinador o Asistente rechaza una Grave: termina aquí y no se envía a DHO. */
    public void reject(SanctionEntity s, String actor, String role, Long actorPersonaId, String comment) {
        Instant now = Instant.now();
        String previous = s.status;
        s.status = SanctionRules.REJECTED;
        s.approvedBy = actor;
        s.approvedByRole = role;
        s.approvedByPersonaId = actorPersonaId;
        s.approvedAt = now;
        s.reviewComment = comment;
        s.updatedAt = now;
        history(s, "REJECT", previous, s.status, actor, role, comment);
    }

    public void history(SanctionEntity s, String action, String previous, String resulting,
                        String actor, String role, String comment) {
        em.flush();
        em.createNativeQuery("""
            insert into sanction_history(id,instance_country_id,sanction_id,action,previous_status,resulting_status,actor,actor_role,comment,created_at)
            values(:id,:tenant,:sanction,:action,:previous,:resulting,:actor,:role,:comment,:at)
            """)
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", s.instanceCountryId)
            .setParameter("sanction", s.id).setParameter("action", action).setParameter("previous", previous)
            .setParameter("resulting", resulting).setParameter("actor", actor).setParameter("role", role)
            .setParameter("comment", comment).setParameter("at", Instant.now()).executeUpdate();
    }

    /** Deja la sanción en cola con un eventId estable que se conserva en cada reintento. */
    private static void enqueue(SanctionEntity s, Instant now) {
        if (s.deliveryEventId != null) return;
        s.deliveryEventId = UUID.randomUUID();
        s.deliveryStatus = SanctionRules.DELIVERY_PENDING;
        s.deliveryAttempts = 0;
        s.deliveryNextAttemptAt = now;
    }

    private static Long personaId(UUID tenant, UUID employeeId) {
        if (employeeId == null) return null;
        EmployeeOperationalSnapshot e = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and employeeId=?2", tenant, employeeId).firstResult();
        return e == null ? null : e.personaId;
    }
}
