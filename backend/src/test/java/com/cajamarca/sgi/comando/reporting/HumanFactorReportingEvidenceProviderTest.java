package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class HumanFactorReportingEvidenceProviderTest {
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
    private void snapshot(UUID company, Instant capturedAt, double fhe, long assigned) {
        QuarkusTransaction.requiringNew().run(() -> {
            em.createNativeQuery("""
                insert into dashboard_human_factor_snapshot(instance_country_id,captured_at,company_id,client_id,required_personnel)
                values (:tenant,:capturedAt,:company,:client,:fhe)
                """).setParameter("tenant", tenant.instanceCountryId()).setParameter("capturedAt", capturedAt)
                .setParameter("company", company).setParameter("client", UUID.fromString("00000000-0000-0000-0000-000000000000"))
                .setParameter("fhe", fhe).executeUpdate();
            em.createNativeQuery("""
                insert into dashboard_human_factor_workforce_snapshot(instance_country_id,captured_at,company_id,assigned_personnel,working_personnel)
                values (:tenant,:capturedAt,:company,:assigned,:assigned)
                """).setParameter("tenant", tenant.instanceCountryId()).setParameter("capturedAt", capturedAt)
                .setParameter("company", company).setParameter("assigned", assigned).executeUpdate();
        });
    }
    private JsonNode m09(UUID company, LocalDate day, String type, Instant cutoff) {
        var snapshot = source.capture(new ReportingPeriod(day, type), company, cutoff);
        return snapshot.path("companies").path(0).path("ndoInputs").path("M09");
    }

    @Test void excessWhenAssignedExceedsFheAtDayBoundary() {
        UUID id = company("HF-DAY-" + suffix);
        LocalDate day = LocalDate.of(2000, 2, 1);
        Instant boundary = day.atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant();
        snapshot(id, boundary, 10.0, 13);
        JsonNode m09 = m09(id, day, "DAY", boundary.plusSeconds(3000));
        assertEquals(3.0, m09.path("x").asDouble());
        assertEquals(10.0, m09.path("d").asDouble());
        assertFalse(m09.path("formallyNotApplicable").asBoolean());
    }

    @Test void deficitFloorsAtZeroNotNegative() {
        UUID id = company("HF-DEFICIT-" + suffix);
        LocalDate day = LocalDate.of(2000, 2, 1);
        Instant boundary = day.atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant();
        snapshot(id, boundary, 10.0, 6);
        JsonNode m09 = m09(id, day, "DAY", boundary.plusSeconds(3000));
        assertEquals(0.0, m09.path("x").asDouble());
        assertEquals(10.0, m09.path("d").asDouble());
    }

    @Test void nightBoundaryIsNextMorningSevenAm() {
        UUID id = company("HF-NIGHT-" + suffix);
        LocalDate day = LocalDate.of(2000, 2, 1);
        Instant boundary = day.plusDays(1).atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
        snapshot(id, boundary, 8.0, 9);
        JsonNode m09 = m09(id, day, "NIGHT", boundary.plusSeconds(3000));
        assertEquals(1.0, m09.path("x").asDouble());
        assertEquals(8.0, m09.path("d").asDouble());
    }

    @Test void missingSnapshotLeavesM09AsNdNotZero() {
        UUID id = company("HF-ND-" + suffix);
        LocalDate day = LocalDate.of(2000, 2, 1);
        Instant boundary = day.atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant();
        JsonNode m09 = m09(id, day, "DAY", boundary.plusSeconds(3000));
        assertTrue(m09.path("x").isNull());
        assertTrue(m09.path("d").isNull());
    }

    @Test void boundaryNotYetReachedIsSkipped() {
        UUID id = company("HF-FUTURE-" + suffix);
        LocalDate day = LocalDate.of(2000, 2, 1);
        Instant boundary = day.atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant();
        snapshot(id, boundary, 10.0, 13);
        JsonNode m09 = m09(id, day, "DAY", boundary.minusSeconds(60));
        assertTrue(m09.path("x").isNull());
    }
}
