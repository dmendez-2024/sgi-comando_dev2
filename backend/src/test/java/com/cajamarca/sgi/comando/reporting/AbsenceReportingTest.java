package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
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

/** D04: ausencias confirmadas en reporting_coverage_event; un relevo posterior no borra la ausencia original. */
@QuarkusTest
class AbsenceReportingTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Fixture(UUID post, UUID point, UUID company, UUID shift, UUID assignment) {}

    private Fixture fixture(LocalDate day) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Object[] row = (Object[]) em.createNativeQuery(
                "select po.id,p.id,p.company_id from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id "
                + "join company c on c.id=p.company_id where c.company_type='SECURITY' limit 1").getSingleResult();
            UUID post = (UUID) row[0], point = (UUID) row[1], company = (UUID) row[2];
            Instant start = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant(), end = start.plusSeconds(12 * 3600);
            UUID shift = UUID.randomUUID();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'D12','Diurno',:start,:start)
                """).setParameter("id", shift).setParameter("tenant", tenant.instanceCountryId()).setParameter("post", post)
                .setParameter("start", start).setParameter("end", end).setParameter("day", day).executeUpdate();
            UUID plan = UUID.randomUUID();
            em.createNativeQuery("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values (:id,:tenant,:company,:week,'PUBLISHED',now(),now())
                """).setParameter("id", plan).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("company", company).setParameter("week", day).executeUpdate();
            UUID assignment = UUID.randomUUID();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                values (:id,:tenant,:plan,:shift,:employee,'CONFIRMED',now(),now())
                """).setParameter("id", assignment).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("plan", plan).setParameter("shift", shift).setParameter("employee", UUID.randomUUID()).executeUpdate();
            return new Fixture(post, point, company, shift, assignment);
        });
    }

    private void coverageEvent(Fixture f, LocalDate day, boolean confirmed, UUID replacementRelief) {
        Instant at = day.atTime(9, 0).atZone(ReportingPeriod.ZONE).toInstant();
        if (replacementRelief != null) QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into relief_event(id,instance_country_id,post_id,status,created_at,updated_at) values(:id,:tenant,:post,'PENDIENTE',:at,:at)
            """).setParameter("id", replacementRelief).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("post", f.post()).setParameter("at", at).executeUpdate());
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into reporting_coverage_event(id,instance_country_id,company_id,point_id,post_id,shift_occurrence_id,assignment_id,
                absence_confirmed,absence_confirmed_at,uncovered_from,replacement_relief_event_id,source_type,source_event_id,created_at,updated_at)
            values(:id,:tenant,:company,:point,:post,:shift,:assignment,:confirmed,:confirmedAt,:at,:replacement,'TEST',:eventId,:at,:at)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("company", f.company()).setParameter("point", f.point()).setParameter("post", f.post())
            .setParameter("shift", f.shift()).setParameter("assignment", f.assignment())
            .setParameter("confirmed", confirmed).setParameter("confirmedAt", confirmed ? at : null).setParameter("at", at)
            .setParameter("replacement", replacementRelief).setParameter("eventId", "EVT-" + UUID.randomUUID())
            .executeUpdate());
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(2000, 3, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset); }
    private JsonNode d04(UUID company, LocalDate day, Instant cutoff) {
        var snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), company, cutoff));
        for (JsonNode metric : snapshot.path("companies").path(0).path("byType").path("DAY").path("metrics"))
            if ("D04".equals(metric.path("id").asText())) return metric;
        throw new AssertionError("D04 not found");
    }
    private Instant closeOf(LocalDate day) { return day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant(); }

    @Test void confirmedAbsenceCountsEvenWithLaterReplacement() {
        LocalDate day = freshDay(0);
        Fixture f = fixture(day);
        coverageEvent(f, day, true, UUID.randomUUID());
        assertEquals(1, d04(f.company(), day, closeOf(day)).path("value").asInt());
    }

    @Test void noCoverageEventAtAllLeavesD04AsNd() {
        LocalDate day = freshDay(1);
        Fixture f = fixture(day);
        assertTrue(d04(f.company(), day, closeOf(day)).path("value").isNull());
    }

    @Test void investigatedGapNotConfirmedAsAbsenceIsARealZero() {
        LocalDate day = freshDay(2);
        Fixture f = fixture(day);
        coverageEvent(f, day, false, null);
        assertEquals(0, d04(f.company(), day, closeOf(day)).path("value").asInt());
    }
}
