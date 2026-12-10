package com.cajamarca.sgi.comando.obsint;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import org.jboss.logging.Logger;

/** Revisa cortes ya cerrados. Por defecto está encendido; se apaga con operational_setting obsint.reporting.enabled = false. */
@ApplicationScoped
public class ObsintManagerialScheduler {
    private static final Logger LOG = Logger.getLogger(ObsintManagerialScheduler.class);
    @Inject ObsintManagerialService reports;

    @Scheduled(every = "1h", delayed = "90s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        try {
            if (!QuarkusTransaction.requiringNew().call(reports::scheduleEnabled)) return;
            reports.publishDue(Instant.now());
        } catch (RuntimeException e) { LOG.error("obsint_managerial_report_failed", e); }
    }
}
