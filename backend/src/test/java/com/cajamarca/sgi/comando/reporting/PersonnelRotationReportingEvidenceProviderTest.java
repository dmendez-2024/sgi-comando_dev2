package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** M10: 100 × bajas del período / dotación promedio (employee_separation_event, company_membership). */
@QuarkusTest
class PersonnelRotationReportingEvidenceProviderTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private UUID company(String code) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Company c = new Company(); c.instanceCountryId = tenant.instanceCountryId(); c.code = code; c.name = code;
            c.status = "ACTIVE"; c.companyType = "SECURITY"; c.sourceSystem = "CORE"; c.sourceVersion = "TEST"; c.versionNumber = 1;
            c.persist(); return c.id;
        });
    }
    private void membership(UUID company, Instant startsAt, Instant endsAt) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into company_membership(id,instance_country_id,company_id,employee_id,membership_type,role_code,starts_at,ends_at,created_at,updated_at)
            values (:id,:tenant,:company,:employee,'PRIMARY','Agente de Seguridad',:start,:end,:start,:start)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("company", company).setParameter("employee", UUID.randomUUID())
            .setParameter("start", startsAt).setParameter("end", endsAt).executeUpdate());
    }
    private void separation(UUID company, Instant effectiveAt) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into employee_separation_event(id,instance_country_id,employee_id,company_id,separation_reason,effective_at,source_updated_at,source_idempotency_key,created_at,updated_at)
            values (:id,:tenant,:employee,:company,'RESIGNATION',:at,:at,:key,:at,:at)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("employee", UUID.randomUUID()).setParameter("company", company).setParameter("at", effectiveAt)
            .setParameter("key", "TEST-" + UUID.randomUUID()).executeUpdate());
    }
    private LocalDate freshDay(int offset) { return LocalDate.of(1995, 1, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset); }
    private ObjectNode m10(UUID company, LocalDate day, Instant cutoff) {
        ObjectNode snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), company, cutoff));
        return (ObjectNode) snapshot.path("companies").path(0).path("ndoInputs").path("M10");
    }

    @Test void separationDuringPeriodCountsAgainstAverageHeadcount() {
        UUID company = company("ROT-A-" + suffix);
        LocalDate day = freshDay(0);
        Instant before = day.minusDays(10).atStartOfDay(ReportingPeriod.ZONE).toInstant();
        Instant mid = day.atTime(12, 0).atZone(ReportingPeriod.ZONE).toInstant();
        membership(company, before, mid);
        membership(company, before, null);
        separation(company, mid);
        ObjectNode m10 = m10(company, day, day.plusDays(1).atStartOfDay(ReportingPeriod.ZONE).toInstant());
        assertEquals(1.0, m10.path("x").asDouble());
        assertEquals(1.5, m10.path("d").asDouble(), "dotación promedio = (2 al inicio + 1 al cierre) / 2");
    }

    @Test void noSeparationsIsARealZeroNotMissing() {
        UUID company = company("ROT-B-" + suffix);
        LocalDate day = freshDay(1);
        Instant before = day.minusDays(10).atStartOfDay(ReportingPeriod.ZONE).toInstant();
        membership(company, before, null);
        membership(company, before, null);
        ObjectNode m10 = m10(company, day, day.plusDays(1).atStartOfDay(ReportingPeriod.ZONE).toInstant());
        assertEquals(0.0, m10.path("x").asDouble());
        assertEquals(2.0, m10.path("d").asDouble());
    }

    @Test void noWorkforceAtAllLeavesM10AsNd() {
        UUID company = company("ROT-C-" + suffix);
        LocalDate day = freshDay(2);
        ObjectNode m10 = m10(company, day, day.plusDays(1).atStartOfDay(ReportingPeriod.ZONE).toInstant());
        assertTrue(m10.path("x").isNull(), "sin dotación confirmada, no se asume una base de cero");
    }

    @Test void periodNotYetClosedLeavesM10AsNd() {
        UUID company = company("ROT-D-" + suffix);
        LocalDate day = freshDay(3);
        Instant before = day.minusDays(10).atStartOfDay(ReportingPeriod.ZONE).toInstant();
        membership(company, before, null);
        ObjectNode m10 = m10(company, day, day.atTime(12, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertTrue(m10.path("x").isNull(), "el período del día aún no cierra al corte");
    }
}
