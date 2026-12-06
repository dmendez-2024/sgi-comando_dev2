package com.cajamarca.sgi.comando.draw;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import org.jboss.logging.Logger;

/**
 * Ejecuta el sorteo de los relevos que ya entraron en la anticipación. Cada punto y relevo va en su propia
 * transacción: un error en uno no afecta a los demás. La exclusión entre nodos la da el bloqueo del punto y el UNIQUE.
 */
@ApplicationScoped
public class PositionDrawScheduler {
    private static final Logger LOG = Logger.getLogger(PositionDrawScheduler.class);
    @Inject PositionDrawService service;

    @Scheduled(every = "1m", delayed = "45s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void runDueDraws() {
        Instant now = Instant.now();
        for (PositionDrawService.Group g : service.dueGroups(now)) {
            try {
                PositionDrawService.Outcome outcome = service.execute(g.pointId(), g.relevoKey(), now);
                if (outcome == PositionDrawService.Outcome.APPLIED || outcome == PositionDrawService.Outcome.SKIPPED)
                    LOG.infof("Sorteo %s punto=%s relevo=%s", outcome, g.pointId(), g.relevoKey());
            } catch (RuntimeException e) {
                LOG.errorf(e, "Sorteo fallido punto=%s relevo=%s; se reintenta en el siguiente ciclo", g.pointId(), g.relevoKey());
            }
        }
    }
}
