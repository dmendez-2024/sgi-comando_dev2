package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.audit.AuditLog;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Alta de sanciones, decisiones de Novedades y cola de envío a SIC:DHO.
 * Al aprobarse, toda sanción va solo a DHO; CM Conmigo la lista desde DHO para que el agente impugne.
 * El plazo de impugnación (sanction.impugnation_window_hours) corre desde el aviso REGISTRADA de DHO;
 * sin impugnación queda firme sola
 * (SanctionAutoFirmWorker).
 */
@ApplicationScoped
public class SanctionService {
    @Inject EntityManager em;
    @Inject AuditLog audit;

    /** Datos que la Supervisión de Puesto entrega al registrar la sanción del paso 6. */
    public record SupervisionSanction(
        UUID instanceCountryId, UUID evaluationId, UUID agentEmployeeId, UUID supervisorEmployeeId,
        Long supervisorPersonaId, String supervisorUsername, UUID pointId, UUID postId,
        String severity, String description, Instant occurredAt
    ) {}

    /** Leve/Media queda aprobada y en cola; Grave espera la revisión del Coordinador o Asistente en Novedades. */
    public SanctionEntity createFromSupervision(SupervisionSanction input) {
        Instant now = Instant.now();
        SanctionEntity s = base(input.instanceCountryId(), SanctionRules.ORIGIN_SUPERVISION, input.evaluationId(),
            input.agentEmployeeId(), input.pointId(), input.postId(), input.severity(), input.description(),
            input.occurredAt(), null, now);
        s.emitterEmployeeId = input.supervisorEmployeeId();
        s.emitterPersonaId = input.supervisorPersonaId() != null ? input.supervisorPersonaId()
            : personaId(input.instanceCountryId(), input.supervisorEmployeeId());
        s.emitterUsername = input.supervisorUsername();
        approveIfDirect(s, now);
        s.persist();
        history(s, "REGISTER", null, s.status, input.supervisorUsername(), "SUPERVISOR_SEGURIDAD",
            registerComment(s, "en la supervisión"));
        return s;
    }

    /** Datos de un incidente finalizado en Consola que genera sanción (una por colaborador). Lleva pointId o coordinationPostId. */
    public record IncidentSanction(
        UUID instanceCountryId, UUID incidentId, String incidentCode, List<UUID> employeeIds,
        Long emitterPersonaId, String emitterUsername, String emitterRole, UUID pointId, UUID postId, UUID coordinationPostId,
        String severity, String description, Long reglamentoId, Instant occurredAt
    ) {}

    /**
     * Crea las sanciones del incidente con la misma regla que la supervisión.
     * Es idempotente: si el incidente ya registró sus sanciones, devuelve las existentes.
     */
    public List<SanctionEntity> createFromIncident(IncidentSanction input) {
        List<SanctionEntity> existing = SanctionEntity.list("instanceCountryId=?1 and originType=?2 and originId=?3",
            input.instanceCountryId(), SanctionRules.ORIGIN_INCIDENT, input.incidentId());
        if (!existing.isEmpty()) return existing;
        Instant now = Instant.now();
        List<SanctionEntity> created = new java.util.ArrayList<>();
        for (UUID employeeId : input.employeeIds()) {
            SanctionEntity s = base(input.instanceCountryId(), SanctionRules.ORIGIN_INCIDENT, input.incidentId(),
                employeeId, input.pointId(), input.postId(), input.severity(), input.description(), input.occurredAt(),
                input.reglamentoId(), now);
            s.coordinationPostId = input.coordinationPostId();
            s.emitterPersonaId = input.emitterPersonaId();
            s.emitterUsername = input.emitterUsername();
            approveIfDirect(s, now);
            s.persist();
            history(s, "REGISTER", null, s.status, input.emitterUsername(), input.emitterRole(),
                registerComment(s, "en el incidente " + input.incidentCode()));
            created.add(s);
        }
        return created;
    }

    /** Falta que el sistema detectó al cerrar el turno del agente. */
    public record SystemSanction(
        UUID instanceCountryId, String detail, UUID sourceId, UUID employeeId, UUID pointId, UUID postId,
        String severity, String description, Instant occurredAt
    ) {}

    /**
     * Crea la sanción de una falta detectada por el sistema, con la misma regla de criticidad.
     * Idempotente por (SYSTEM, sourceId, empleado): devuelve null si ya existía.
     */
    public SanctionEntity createFromSystem(SystemSanction input) {
        if (!SanctionRules.DETAIL_PATROL_OMISSION.equals(input.detail())
            && !SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE.equals(input.detail()))
            throw new IllegalArgumentException("Falta del sistema desconocida: " + input.detail());
        if (SanctionEntity.count("instanceCountryId=?1 and originType=?2 and originId=?3 and employeeId=?4",
            input.instanceCountryId(), SanctionRules.ORIGIN_SYSTEM, input.sourceId(), input.employeeId()) > 0) return null;
        Instant now = Instant.now();
        SanctionEntity s = base(input.instanceCountryId(), SanctionRules.ORIGIN_SYSTEM, input.sourceId(),
            input.employeeId(), input.pointId(), input.postId(), input.severity(), input.description(), input.occurredAt(), null, now);
        s.originDetail = input.detail();
        s.emitterUsername = SanctionRules.SYSTEM_ACTOR;
        approveIfDirect(s, now);
        s.persist();
        history(s, "SYSTEM_DETECT", null, s.status, SanctionRules.SYSTEM_ACTOR, SanctionRules.SYSTEM_ROLE,
            registerComment(s, "por el sistema"));
        return s;
    }

    /** Sanción de prueba del simulador (/api/internal/sanctions/simulator). */
    public record SimulatedSanction(
        UUID instanceCountryId, String originType, String originDetail, UUID employeeId, Long emitterPersonaId,
        UUID pointId, UUID postId, String severity, String description, Instant occurredAt
    ) {}

    /**
     * Crea una sanción de prueba por el mismo camino que las reales (regla de criticidad, cola hacia DHO,
     * historial y auditoría). El origen apunta a un id nuevo: no hay supervisión ni incidente detrás.
     */
    public SanctionEntity createForSimulation(SimulatedSanction input) {
        Instant now = Instant.now();
        SanctionEntity s = base(input.instanceCountryId(), input.originType(), UUID.randomUUID(), input.employeeId(),
            input.pointId(), input.postId(), input.severity(), input.description(), input.occurredAt(), null, now);
        s.originDetail = SanctionRules.ORIGIN_SYSTEM.equals(input.originType()) ? input.originDetail() : null;
        s.emitterPersonaId = SanctionRules.ORIGIN_SYSTEM.equals(input.originType()) ? null : input.emitterPersonaId();
        s.emitterUsername = SanctionRules.SIMULATOR_ACTOR;
        approveIfDirect(s, now);
        s.persist();
        history(s, "SIMULATE", null, s.status, SanctionRules.SIMULATOR_ACTOR, SanctionRules.SIMULATOR_ROLE,
            registerComment(s, "por el simulador de pruebas"));
        return s;
    }

    /**
     * Coordinador o Asistente aprueba una Grave: no va directo a descuento, sigue el mismo camino que
     * Leve/Media (DHO la registra y el agente tiene el plazo de impugnación para impugnarla en CM Conmigo).
     * reglamentoId es el elegido del catálogo de DHO (reglamentosComando); null para supervisión/simulador.
     */
    public void approve(SanctionEntity s, String actor, String role, Long actorPersonaId, Long reglamentoId, String comment) {
        Instant now = Instant.now();
        String previous = s.status;
        s.status = SanctionRules.APPROVED;
        s.approvedBy = actor;
        s.approvedByRole = role;
        s.approvedByPersonaId = actorPersonaId;
        s.approvedAt = now;
        s.reglamentoId = reglamentoId;
        s.reviewComment = comment;
        s.impugnable = SanctionRules.impugnable(s.severity);
        s.impugnationDueAt = null; // corre desde el aviso REGISTRADA de DHO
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

    /** Vence el plazo sin impugnación: queda firme sin esperar a RRHH. */
    public void autoFirm(SanctionEntity s, Instant now) {
        String previous = s.status;
        s.status = SanctionRules.FIRM;
        s.firmAt = now;
        s.updatedAt = now;
        history(s, "AUTO_FIRM", previous, s.status, SanctionRules.SYSTEM_ACTOR, SanctionRules.SYSTEM_ROLE,
            "Venció el plazo de impugnación (%s) sin impugnación; la sanción queda firme.".formatted(s.impugnationDueAt));
    }

    /**
     * Historial de la sanción y, en paralelo, el módulo de auditoría (audit_event): cada decisión humana
     * o automática queda con quién la tomó, su rol y el cambio de estado.
     */
    public void history(SanctionEntity s, String action, String previous, String resulting,
                        String actor, String role, String comment) {
        em.flush();
        Instant at = Instant.now();
        em.createNativeQuery("""
            insert into sanction_history(id,instance_country_id,sanction_id,action,previous_status,resulting_status,actor,actor_role,comment,created_at)
            values(:id,:tenant,:sanction,:action,:previous,:resulting,:actor,:role,:comment,:at)
            """)
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", s.instanceCountryId)
            .setParameter("sanction", s.id).setParameter("action", action).setParameter("previous", previous)
            .setParameter("resulting", resulting).setParameter("actor", actor).setParameter("role", role)
            .setParameter("comment", comment).setParameter("at", at).executeUpdate();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("originType", s.originType);
        details.put("originId", s.originId);
        details.put("employeeId", s.employeeId);
        details.put("severity", s.severity);
        // RRHH resolviendo una impugnación llega con su responsable: también es decisión humana.
        boolean human = !SanctionRules.SYSTEM_ACTOR.equals(actor) && !SanctionRules.SIMULATOR_ACTOR.equals(actor)
            && !"SIC:DHO".equals(actor);
        audit.record(s.instanceCountryId, AuditLog.ENTITY_SANCTION, s.id, "SANCTION_" + action, action, actor, role,
            human, previous, resulting, comment, details);
    }

    private SanctionEntity base(UUID tenant, String originType, UUID originId, UUID employeeId, UUID pointId, UUID postId,
                                String severity, String description, Instant occurredAt, Long reglamentoId, Instant now) {
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID();
        s.instanceCountryId = tenant;
        s.originType = originType;
        s.originId = originId;
        s.employeeId = employeeId;
        s.personaId = personaId(tenant, employeeId);
        s.pointId = pointId;
        s.postId = postId;
        s.severity = severity;
        s.description = description;
        s.occurredAt = occurredAt;
        s.reglamentoId = reglamentoId;
        s.impugnable = SanctionRules.impugnable(severity);
        s.status = SanctionRules.initialStatus(severity);
        s.deliveryStatus = SanctionRules.DELIVERY_NOT_REQUIRED;
        s.createdAt = now;
        s.updatedAt = now;
        return s;
    }

    private static void approveIfDirect(SanctionEntity s, Instant now) {
        if (!SanctionRules.APPROVED.equals(s.status)) return;
        s.approvedAt = now;
        s.impugnationDueAt = null; // corre desde el aviso REGISTRADA de DHO
        enqueue(s, now);
    }

    private static String registerComment(SanctionEntity s, String where) {
        return SanctionRules.APPROVED.equals(s.status)
            ? "Sanción %s registrada %s; se envía a RRHH (el plazo para impugnar en CM Conmigo corre desde que RRHH la registra).".formatted(label(s.severity), where)
            : "Sanción Grave registrada %s; espera revisión en Novedades.".formatted(where);
    }

    private static String label(String severity) {
        return switch (severity) { case "LOW" -> "Leve"; case "MEDIUM" -> "Media"; default -> "Grave"; };
    }

    /** Deja la sanción en cola para DHO con un eventId estable que se conserva en cada reintento. */
    static void enqueue(SanctionEntity s, Instant now) {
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
