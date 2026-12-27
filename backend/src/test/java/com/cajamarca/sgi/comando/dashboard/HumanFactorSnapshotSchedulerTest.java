package com.cajamarca.sgi.comando.dashboard;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** La captura de las 00:00, 07:00 y 19:00 debe ejecutarse sin error y guardar una fila por compañía (cero si la base de prueba no tiene compañías). */
@QuarkusTest
class HumanFactorSnapshotSchedulerTest {
    @Inject HumanFactorSnapshotScheduler scheduler;
    @Inject EntityManager em;
    @Inject TenantContext tenant;

    @Test void captureBoundaryStoresOneWorkforceRowPerCompanyAtTheCurrentBoundary() {
        Instant boundary = ZonedDateTime.now(ZoneId.of("America/Guayaquil")).withMinute(0).withSecond(0).withNano(0).toInstant();
        QuarkusTransaction.requiringNew().run(scheduler::captureBoundary);
        QuarkusTransaction.requiringNew().run(() -> {
            long companies = ((Number) em.createNativeQuery("select count(*) from company where instance_country_id=?1")
                .setParameter(1, tenant.instanceCountryId()).getSingleResult()).longValue();
            long rows = ((Number) em.createNativeQuery("select count(*) from dashboard_human_factor_workforce_snapshot where instance_country_id=?1 and captured_at=?2")
                .setParameter(1, tenant.instanceCountryId()).setParameter(2, boundary).getSingleResult()).longValue();
            assertEquals(companies, rows);
        });
    }
}
