package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Envía a CM Conmigo, en paralelo con DHO, cada sanción aprobada para que el agente reciba el aviso y la
 * tarea de impugnación (72 h). Apagado por defecto (sgi.cm-conmigo.sanction.enabled=false) hasta que
 * CM Conmigo publique SGI_COM_CM_CON_0002 y CORE tenga el binding.
 */
@ApplicationScoped
public class SanctionConmigoWorker {
    private static final Logger LOG = Logger.getLogger(SanctionConmigoWorker.class);

    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject TenantContext tenant;
    @Inject CmConmigoSanctionAdapter conmigo;
    @Inject SanctionDeliveryWorker dhoWorker;

    @ConfigProperty(name = "sgi.cm-conmigo.sanction.enabled", defaultValue = "false") boolean enabled;
    @ConfigProperty(name = "sgi.cm-conmigo.sanction.max-attempts", defaultValue = "10") int maxAttempts;
    @ConfigProperty(name = "sgi.cm-conmigo.sanction.batch-size", defaultValue = "20") int batchSize;

    @Scheduled(every = "${sgi.cm-conmigo.sanction.every:30s}", delayed = "25s",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (!enabled) return;
        try { processDue(); }
        catch (RuntimeException error) { LOG.warnf("sanction_cm_delivery_pending code=%s", SanctionDeliveryWorker.errorCode(error)); }
    }

    public int processDue() {
        if (!enabled) return 0;
        int processed = 0;
        int limit = Math.max(1, Math.min(batchSize, 100));
        while (processed < limit && QuarkusTransaction.requiringNew().call(this::deliverOne)) processed++;
        return processed;
    }

    @SuppressWarnings("unchecked")
    boolean deliverOne() {
        List<Object> due = em.createNativeQuery("""
            select s.id from sanction s
            where s.instance_country_id=:tenant and s.cm_delivery_status='PENDING'
              and s.cm_delivery_next_attempt_at<=current_timestamp
            order by s.cm_delivery_next_attempt_at,s.created_at,s.id
            limit 1 for update skip locked
            """).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (due.isEmpty()) return false;
        UUID id = due.getFirst() instanceof UUID u ? u : UUID.fromString(due.getFirst().toString());
        SanctionEntity s = SanctionEntity.findById(id);

        int attempt = s.cmDeliveryAttempts + 1;
        IntegrationResult result = null;
        SanctionDeliveryOutcome.Conmigo outcome;
        try {
            if (s.personaId == null) s.personaId = personaId(s.instanceCountryId, s.employeeId);
            if (s.personaId == null) {
                outcome = new SanctionDeliveryOutcome.Conmigo(SanctionRules.DELIVERY_PENDING, "AGENT_PERSONA_ID_MISSING", null);
            } else {
                SanctionConmigoPayload payload = SanctionConmigoPayload.of(s, dhoWorker.place(s), Instant.now());
                result = conmigo.send(mapper.valueToTree(payload));
                outcome = SanctionDeliveryOutcome.fromConmigo(result, mapper);
            }
        } catch (IllegalArgumentException error) {
            outcome = new SanctionDeliveryOutcome.Conmigo(SanctionRules.DELIVERY_FAILED, "INVALID_LOCAL_PAYLOAD", null);
        } catch (RuntimeException error) {
            outcome = new SanctionDeliveryOutcome.Conmigo(SanctionRules.DELIVERY_PENDING, SanctionDeliveryWorker.errorCode(error), null);
        }

        Instant now = Instant.now();
        s.cmDeliveryAttempts = attempt;
        s.cmDeliveryLastHttpStatus = result == null ? null : result.statusCode;
        s.cmDeliveryLastError = outcome.errorCode();
        s.updatedAt = now;
        if (SanctionRules.DELIVERY_SENT.equals(outcome.status())) {
            s.cmDeliveryStatus = SanctionRules.DELIVERY_SENT;
            s.cmDeliverySentAt = now;
            s.cmDeliveryNextAttemptAt = null;
            if (outcome.taskId() != null) s.cmTaskId = outcome.taskId();
        } else if (SanctionRules.DELIVERY_FAILED.equals(outcome.status()) || attempt >= Math.max(1, maxAttempts)) {
            s.cmDeliveryStatus = SanctionRules.DELIVERY_FAILED;
            s.cmDeliveryNextAttemptAt = null;
            if (s.cmDeliveryLastError == null) s.cmDeliveryLastError = "MAX_ATTEMPTS_REACHED";
        } else {
            s.cmDeliveryStatus = SanctionRules.DELIVERY_PENDING;
            s.cmDeliveryNextAttemptAt = now.plusSeconds(SanctionDeliveryWorker.backoffSeconds(attempt));
        }
        LOG.infof("sanction_cm_delivery sanction=%s event=%s status=%s http=%s attempt=%d",
            s.id, s.cmDeliveryEventId, s.cmDeliveryStatus, s.cmDeliveryLastHttpStatus, attempt);
        return true;
    }

    private static Long personaId(UUID tenant, UUID employeeId) {
        EmployeeOperationalSnapshot e = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and employeeId=?2", tenant, employeeId).firstResult();
        return e == null ? null : e.personaId;
    }
}
