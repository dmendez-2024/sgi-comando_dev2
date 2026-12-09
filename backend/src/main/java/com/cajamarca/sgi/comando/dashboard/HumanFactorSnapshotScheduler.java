package com.cajamarca.sgi.comando.dashboard;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.UUID;

/** Captures the required FHT at coverage-shift and weekly boundaries. */
@ApplicationScoped
public class HumanFactorSnapshotScheduler {
    private static final Logger LOG = Logger.getLogger(HumanFactorSnapshotScheduler.class);
    private static final ZoneId OPERATING_ZONE = ZoneId.of("America/Guayaquil");
    private static final UUID NO_CLIENT = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Inject EntityManager em;
    @Inject TenantContext tenant;

    @Scheduled(cron = "0 0 0,7,19 * * ?", timeZone = "America/Guayaquil",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    void captureBoundary() {
        UUID instanceCountryId = tenant.instanceCountryId();
        ZonedDateTime localNow = ZonedDateTime.now(OPERATING_ZONE);
        Instant capturedAt = localNow.withMinute(0).withSecond(0).withNano(0).toInstant();
        em.createNativeQuery("delete from dashboard_human_factor_snapshot where instance_country_id=:tenant and captured_at=:capturedAt")
            .setParameter("tenant", instanceCountryId).setParameter("capturedAt", capturedAt).executeUpdate();
        int rows = em.createNativeQuery("""
            insert into dashboard_human_factor_snapshot(instance_country_id,captured_at,company_id,client_id,required_personnel)
            select po.instance_country_id,:capturedAt,p.company_id,coalesce(sv.client_id,:noClient),sum(po.fhe)
            from post po
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
            join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
            where po.instance_country_id=:tenant and p.company_id is not null
              and p.status='ACTIVE' and po.commercial_status='ACTIVE' and sv.commercial_status='ACTIVE'
            group by po.instance_country_id,p.company_id,coalesce(sv.client_id,:noClient)
            """)
            .setParameter("capturedAt", capturedAt).setParameter("tenant", instanceCountryId)
            .setParameter("noClient", NO_CLIENT).executeUpdate();
        LOG.infof("dashboard_human_factor_snapshot tenant=%s captured_at=%s scopes=%d", instanceCountryId, capturedAt, rows);
    }
}
