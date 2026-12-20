package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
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

/** M03: 100 × puestos con IC &lt; 100 / puestos evaluados (operational_assignment.compatibility_index). */
@QuarkusTest
class CompatibilityIndexReportingEvidenceProviderTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private Object[] post() {
        return QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery(
            "select po.id,p.company_id from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id "
            + "join company c on c.id=p.company_id where c.company_type='SECURITY' limit 1").getSingleResult());
    }
    private UUID shift(UUID post, LocalDate day, int startHour, int endHour) {
        return QuarkusTransaction.requiringNew().call(() -> {
            UUID id = UUID.randomUUID();
            Instant start = day.atTime(startHour, 0).atZone(ReportingPeriod.ZONE).toInstant();
            Instant end = day.atTime(endHour, 0).atZone(ReportingPeriod.ZONE).toInstant();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'D12','Diurno',:start,:start)
                """).setParameter("id", id).setParameter("tenant", tenant.instanceCountryId()).setParameter("post", post)
                .setParameter("start", start).setParameter("end", end).setParameter("day", day).executeUpdate();
            return id;
        });
    }
    private void assignment(UUID company, UUID shift, LocalDate day, Double compatibilityIndex, String status) {
        QuarkusTransaction.requiringNew().run(() -> {
            UUID plan = UUID.randomUUID();
            em.createNativeQuery("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values (:id,:tenant,:company,:week,'PUBLISHED',now(),now())
                """).setParameter("id", plan).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("company", company).setParameter("week", day).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,compatibility_index,status,created_at,updated_at)
                values (:id,:tenant,:plan,:shift,null,:ic,:status,now(),now())
                """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("plan", plan).setParameter("shift", shift).setParameter("ic", compatibilityIndex).setParameter("status", status).executeUpdate();
        });
    }
    private LocalDate freshDay(int offset) {
        return LocalDate.of(1990, 1, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset);
    }
    private ObjectNode m03(UUID company, LocalDate day, Instant cutoff) {
        ObjectNode snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), company, cutoff));
        return (ObjectNode) snapshot.path("companies").path(0).path("ndoInputs").path("M03");
    }

    @Test void belowHundredCompatibilityIndexCountsAsGap() {
        Object[] row = post(); UUID postId = (UUID) row[0], company = (UUID) row[1];
        LocalDate day = freshDay(0);
        UUID shift = shift(postId, day, 7, 19);
        assignment(company, shift, day, 85.0, "CONFIRMED");
        ObjectNode m03 = m03(company, day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertEquals(1.0, m03.path("x").asDouble()); assertEquals(1.0, m03.path("d").asDouble());
    }

    @Test void hundredCompatibilityIndexIsNotAGap() {
        Object[] row = post(); UUID postId = (UUID) row[0], company = (UUID) row[1];
        LocalDate day = freshDay(1);
        UUID shift = shift(postId, day, 7, 19);
        assignment(company, shift, day, 100.0, "CONFIRMED");
        ObjectNode m03 = m03(company, day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertEquals(0.0, m03.path("x").asDouble()); assertEquals(1.0, m03.path("d").asDouble());
    }

    @Test void missingCompatibilityIndexIsExcludedNotCountedAsZero() {
        Object[] row = post(); UUID postId = (UUID) row[0], company = (UUID) row[1];
        LocalDate day = freshDay(2);
        UUID shift = shift(postId, day, 7, 19);
        assignment(company, shift, day, null, "CONFIRMED");
        ObjectNode m03 = m03(company, day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertTrue(m03.path("x").isNull(), "sin índice calculado, no hay universo evaluado: debe seguir ND, no 0/0");
    }

    @Test void removedAssignmentIsExcluded() {
        Object[] row = post(); UUID postId = (UUID) row[0], company = (UUID) row[1];
        LocalDate day = freshDay(3);
        UUID shift = shift(postId, day, 7, 19);
        assignment(company, shift, day, 50.0, "REMOVED");
        ObjectNode m03 = m03(company, day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertTrue(m03.path("x").isNull());
    }

    @Test void pendingShiftStillOpenAtCutoffLeavesM03AsNd() {
        Object[] row = post(); UUID postId = (UUID) row[0], company = (UUID) row[1];
        LocalDate day = freshDay(4);
        UUID shift = shift(postId, day, 7, 19);
        assignment(company, shift, day, 50.0, "CONFIRMED");
        ObjectNode m03 = m03(company, day, day.atTime(12, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertTrue(m03.path("x").isNull(), "el turno sigue abierto al corte; no se adelanta una conclusión parcial");
    }
}
