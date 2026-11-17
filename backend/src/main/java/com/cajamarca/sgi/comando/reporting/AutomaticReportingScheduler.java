package com.cajamarca.sgi.comando.reporting;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import java.time.Instant;
import java.util.UUID;

@ApplicationScoped
public class AutomaticReportingScheduler {
    private static final Logger LOG=Logger.getLogger(AutomaticReportingScheduler.class);
    @Inject AutomaticReportingService reports;
    @ConfigProperty(name="sgi.reporting.enabled",defaultValue="true") boolean enabled;
    @Scheduled(every="60s",delayed="45s",concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if(!enabled)return;Instant now=Instant.now();
        try {
            reports.enqueue(now);
            for(UUID id:reports.due(now))try{reports.generate(id,now);}
                catch(jakarta.persistence.LockTimeoutException|jakarta.persistence.PessimisticLockException e){LOG.debugf("automatic_report_owned_by_other_worker job=%s",id);}
                catch(RuntimeException e){LOG.errorf(e,"automatic_report_failed job=%s",id);reports.failed(id,now);}
        }catch(RuntimeException e){LOG.error("automatic_reporting_dispatch_failed",e);}
    }
}
