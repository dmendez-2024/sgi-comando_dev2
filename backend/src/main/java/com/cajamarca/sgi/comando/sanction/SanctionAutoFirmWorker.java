package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Deja FIRME la sanción registrada por DHO cuyo plazo de impugnación (sanction.impugnation_window_hours,
 * contado desde REGISTRADA) venció sin que el agente impugnara.
 * RRHH no tiene que aprobarla: solo interviene si hay impugnación (aviso IMPUGNADA de DHO).
 * Encendido, frecuencia y tamaño del lote salen de la base (SanctionSettings, sanction.auto_firm.*).
 */
@ApplicationScoped
public class SanctionAutoFirmWorker {
    private static final Logger LOG = Logger.getLogger(SanctionAutoFirmWorker.class);

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject SanctionService sanctions;
    @Inject SanctionSettings settings;

    private volatile Instant lastRun = Instant.EPOCH;

    /** Latido fijo; el intervalo real (sanction.auto_firm.interval_seconds) se decide con la base en cada latido. */
    @Scheduled(every = "30s", delayed = "60s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        try {
            SanctionSettings.AutoFirm config = QuarkusTransaction.requiringNew()
                .call(() -> settings.autoFirm(tenant.instanceCountryId()));
            Instant now = Instant.now();
            if (!config.enabled() || now.isBefore(lastRun.plus(config.interval()))) return;
            lastRun = now;
            processDue(config.batchSize());
        } catch (RuntimeException error) {
            LOG.warnf("sanction_auto_firm_pending error=%s", error.getClass().getSimpleName());
        }
    }

    public int processDue(int batchSize) {
        int processed = 0;
        while (processed < batchSize && QuarkusTransaction.requiringNew().call(this::firmOne)) processed++;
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
