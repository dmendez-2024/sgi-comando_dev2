package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.TenantContext;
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
 * Deja FIRME la sanción registrada por DHO cuyo plazo de impugnación (72 h desde REGISTRADA) venció
 * sin que el agente impugnara.
 * RRHH no tiene que aprobarla: solo interviene si hay impugnación (aviso IMPUGNADA de DHO).
 */
@ApplicationScoped
public class SanctionAutoFirmWorker {
    private static final Logger LOG = Logger.getLogger(SanctionAutoFirmWorker.class);

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject SanctionService sanctions;

    @ConfigProperty(name = "sgi.sanction.auto-firm.enabled", defaultValue = "true") boolean enabled;
    @ConfigProperty(name = "sgi.sanction.auto-firm.batch-size", defaultValue = "50") int batchSize;

    @Scheduled(every = "${sgi.sanction.auto-firm.every:5m}", delayed = "60s",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (!enabled) return;
        try { processDue(); }
        catch (RuntimeException error) { LOG.warnf("sanction_auto_firm_pending error=%s", error.getClass().getSimpleName()); }
    }

    public int processDue() {
        int processed = 0;
        int limit = Math.max(1, Math.min(batchSize, 500));
        while (processed < limit && QuarkusTransaction.requiringNew().call(this::firmOne)) processed++;
        return processed;
    }

    @SuppressWarnings("unchecked")
    boolean firmOne() {
        List<Object> due = em.createNativeQuery("""
            select s.id from sanction s
            where s.instance_country_id=:tenant and s.status='REGISTERED'
              and s.impugnation_due_at is not null and s.impugnation_due_at<=current_timestamp
            order by s.impugnation_due_at,s.id
            limit 1 for update skip locked
            """).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (due.isEmpty()) return false;
        UUID id = due.getFirst() instanceof UUID u ? u : UUID.fromString(due.getFirst().toString());
        SanctionEntity s = SanctionEntity.findById(id);
        Instant now = Instant.now();
        if (!SanctionRules.dueForAutoFirm(s.status, s.impugnationDueAt, now)) return false;
        sanctions.autoFirm(s, now);
        LOG.infof("sanction_auto_firm sanction=%s due=%s", s.id, s.impugnationDueAt);
        return true;
    }
}
