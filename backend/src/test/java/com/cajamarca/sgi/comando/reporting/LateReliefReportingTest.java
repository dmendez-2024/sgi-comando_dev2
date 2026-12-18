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

/** D05: T es el inicio del turno a cubrir (no su fin); ventana T−59..T+120, tardío después de T−10. */
@QuarkusTest
class LateReliefReportingTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Fixture(UUID post, UUID company, UUID shift, Instant start) {}

    /** Turno previo (otro empleado) termina justo cuando empieza el turno a cubrir: exige relevo. */
    private Fixture fixture(LocalDate day) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Object[] row = (Object[]) em.createNativeQuery(
                "select po.id,p.company_id from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id "
                + "join company c on c.id=p.company_id where c.company_type='SECURITY' limit 1").getSingleResult();
            UUID post = (UUID) row[0], company = (UUID) row[1];
            Instant previousStart = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
            Instant start = previousStart.plusSeconds(12 * 3600), end = start.plusSeconds(12 * 3600);
            UUID previousShift = UUID.randomUUID(), shift = UUID.randomUUID();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:prevId,:tenant,:post,:prevStart,:start,true,:day,'D12','Diurno',:start,:start),
                       (:id,:tenant,:post,:start,:end,true,:day,'N12','Nocturno',:start,:start)
                """).setParameter("prevId", previousShift).setParameter("id", shift).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("post", post).setParameter("prevStart", previousStart).setParameter("start", start)
                .setParameter("end", end).setParameter("day", day).executeUpdate();
            UUID plan = UUID.randomUUID();
            em.createNativeQuery("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values (:id,:tenant,:company,:week,'PUBLISHED',now(),now())
                """).setParameter("id", plan).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("company", company).setParameter("week", day).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                values (:prevAssignment,:tenant,:plan,:prevShift,:prevEmployee,'CONFIRMED',now(),now()),
                       (:assignment,:tenant,:plan,:shift,:employee,'CONFIRMED',now(),now())
                """).setParameter("prevAssignment", UUID.randomUUID()).setParameter("assignment", UUID.randomUUID())
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("plan", plan)
                .setParameter("prevShift", previousShift).setParameter("shift", shift)
                .setParameter("prevEmployee", UUID.randomUUID()).setParameter("employee", UUID.randomUUID()).executeUpdate();
            return new Fixture(post, company, shift, start);
        });
    }

    private void relief(Fixture f, Instant executedAt) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,status,planned_at,executed_at,created_at,updated_at)
            values(:id,:tenant,:post,:shift,'PENDIENTE',:planned,:executed,:executed,:executed)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("post", f.post()).setParameter("shift", f.shift()).setParameter("planned", f.start())
            .setParameter("executed", executedAt).executeUpdate());
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(2000, 4, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset); }
    private JsonNode d05(UUID company, LocalDate day, Instant cutoff) {
        var snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "NIGHT"), company, cutoff));
        for (JsonNode metric : snapshot.path("companies").path(0).path("byType").path("NIGHT").path("metrics"))
            if ("D05".equals(metric.path("id").asText())) return metric;
        throw new AssertionError("D05 not found");
    }
    private Instant closeOf(Fixture f) { return f.start().plusSeconds(13 * 3600); }

    @Test void reliefExactlyAtTMinus10IsOnTime() {
        LocalDate day = freshDay(0);
        Fixture f = fixture(day);
        relief(f, f.start().minusSeconds(600));
        JsonNode m = d05(f.company(), day, closeOf(f));
        assertEquals(0, m.path("value").asInt());
        assertEquals(0, m.path("ausenciaDefinitiva").asInt());
    }

    @Test void reliefAfterTMinus10WithinWindowIsLateExecution() {
        LocalDate day = freshDay(1);
        Fixture f = fixture(day);
        relief(f, f.start().plusSeconds(30 * 60));
        JsonNode m = d05(f.company(), day, closeOf(f));
        assertEquals(1, m.path("value").asInt());
        assertEquals(0, m.path("ausenciaDefinitiva").asInt());
    }

    @Test void noReliefInWindowIsDefinitiveAbsenceNotLate() {
        LocalDate day = freshDay(2);
        Fixture f = fixture(day);
        JsonNode m = d05(f.company(), day, closeOf(f));
        assertEquals(0, m.path("value").asInt());
        assertEquals(1, m.path("ausenciaDefinitiva").asInt());
    }

    @Test void retryAfterLateReliefDoesNotDoubleCount() {
        LocalDate day = freshDay(3);
        Fixture f = fixture(day);
        relief(f, f.start().plusSeconds(50 * 60));
        relief(f, f.start().plusSeconds(80 * 60));
        JsonNode m = d05(f.company(), day, closeOf(f));
        assertEquals(1, m.path("value").asInt());
    }

    @Test void reliefOutsideWindowDoesNotCountAsValid() {
        LocalDate day = freshDay(4);
        Fixture f = fixture(day);
        relief(f, f.start().plusSeconds(130 * 60));
        JsonNode m = d05(f.company(), day, closeOf(f));
        assertEquals(0, m.path("value").asInt());
        assertEquals(1, m.path("ausenciaDefinitiva").asInt());
    }
}
