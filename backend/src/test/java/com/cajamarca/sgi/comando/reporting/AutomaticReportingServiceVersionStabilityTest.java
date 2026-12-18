package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Reproduce la fuga real observada en DEV (9k+ versiones, 1.7 GB): un turno ya cerrado seguía generando una versión
 * nueva en cada reintento porque los hechos de cobertura (M01) se recalculan contra tablas en vivo y pueden moverse
 * sin que cambie ninguna conclusión reportable. AutomaticReportingService.generate() debe ignorar esa deriva mientras
 * el informe siga INCOMPLETE por el mismo motivo, pero seguir versionando ante un cambio real (p.ej. sourceVersion).
 */
@QuarkusTest
class AutomaticReportingServiceVersionStabilityTest {
    @Inject AutomaticReportingService service;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private UUID job(UUID company, LocalDate day) {
        return QuarkusTransaction.requiringNew().call(() -> {
            AutomaticReportJob j = new AutomaticReportJob(); j.instanceCountryId = tenant.instanceCountryId();
            j.companyId = company; j.scopeKey = company.toString(); j.reportCode = "REP-T-CIA";
            j.operationalDate = day; j.shiftType = "DAY"; j.scheduledAt = new ReportingPeriod(day, "DAY").scheduledAt();
            j.status = "PENDING"; j.nextAttemptAt = Instant.EPOCH; j.persist(); return j.id;
        });
    }
    private UUID versionOf(UUID job) {
        return QuarkusTransaction.requiringNew().call(() ->
            AutomaticReport.<AutomaticReport>find("jobId=?1 order by reportVersion desc", job).firstResult().id);
    }
    private long versionCount(UUID job) {
        return QuarkusTransaction.requiringNew().call(() -> AutomaticReport.count("jobId", job));
    }
    private void addShiftOccurrence(UUID postId, LocalDate day, int hour) {
        QuarkusTransaction.requiringNew().run(() -> {
            Instant start = day.atTime(hour, 0).atZone(ReportingPeriod.ZONE).toInstant();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'D12','Diurno',:start,:start)
                """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("post", postId).setParameter("start", start).setParameter("end", start.plusSeconds(3600))
                .setParameter("day", day).executeUpdate();
        });
    }

    @Test void coverageFactsDriftingOnAnAlreadyClosedShiftDoesNotCreateANewVersion() {
        LocalDate day = LocalDate.of(1985, 3, 1).plusDays(Math.floorMod(suffix.hashCode(), 5000));
        Object[] row = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery(
            "select po.id,p.company_id from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id "
            + "join company c on c.id=p.company_id where c.company_type='SECURITY' limit 1").getSingleResult());
        UUID post = (UUID) row[0], company = (UUID) row[1];
        UUID jobId = job(company, day);
        Instant cutoff = day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant();

        addShiftOccurrence(post, day, 7);
        service.generate(jobId, cutoff);
        UUID v1 = versionOf(jobId);
        assertEquals(1, versionCount(jobId));

        // Un nuevo turno "aparece" retroactivamente para el mismo día ya cerrado: mueve M01 (minutos exigibles) sin
        // cambiar ninguna conclusión del informe (sigue INCOMPLETE por las mismas fuentes faltantes de siempre).
        addShiftOccurrence(post, day, 9);
        service.generate(jobId, cutoff.plusSeconds(1000));
        assertEquals(v1, versionOf(jobId), "la deriva numérica de un turno cerrado no debe versionar de nuevo");
        assertEquals(1, versionCount(jobId));

        // Un cambio real del catálogo oficial de la compañía sí debe versionar, incluso con el informe aún INCOMPLETE.
        QuarkusTransaction.requiringNew().run(() -> { Company c = Company.findById(company); c.sourceVersion = "STABILITY-TEST-" + suffix; });
        service.generate(jobId, cutoff.plusSeconds(2000));
        assertNotEquals(v1, versionOf(jobId), "un cambio real del catálogo de la compañía debe seguir versionando");
        assertEquals(2, versionCount(jobId));
    }
}
