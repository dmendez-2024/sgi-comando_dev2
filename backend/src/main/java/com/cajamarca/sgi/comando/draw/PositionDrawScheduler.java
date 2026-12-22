package com.cajamarca.sgi.comando.draw;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import org.jboss.logging.Logger;

/**
 * Ejecuta el sorteo de los días que ya entraron en la anticipación. Cada grupo y día va en su propia
 * transacción: un error en uno no afecta a los demás. La exclusión entre nodos la da el bloqueo del grupo y el UNIQUE.
 */
@ApplicationScoped
public class PositionDrawScheduler {
    private static final Logger LOG = Logger.getLogger(PositionDrawScheduler.class);
    @Inject PositionDrawService service;

    @Scheduled(every = "1m", delayed = "45s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void runDueDraws() {
        Instant now = Instant.now();
        for (PositionDrawService.Due g : service.dueGroups(now)) {
            try {
                PositionDrawService.Outcome outcome = service.execute(g.groupId(), g.relevoKey(), now);
                if (outcome == PositionDrawService.Outcome.APPLIED || outcome == PositionDrawService.Outcome.SKIPPED)
                    LOG.infof("Sorteo %s grupo=%s relevo=%s", outcome, g.groupId(), g.relevoKey());
            } catch (RuntimeException e) {
                LOG.errorf(e, "Sorteo fallido grupo=%s relevo=%s; se reintenta en el siguiente ciclo", g.groupId(), g.relevoKey());
            }
        }
    }
}
