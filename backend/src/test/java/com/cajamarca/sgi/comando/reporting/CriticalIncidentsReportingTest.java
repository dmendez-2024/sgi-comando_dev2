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

/**
 * D07 (Anexo B #07): numerador = abiertos al corte; denominador = saldo abierto al inicio del turno previo +
 * incidentes (CRITICAL + alarmas de pánico) generados desde ese inicio hasta el corte, sin importar si ya se
 * resolvieron dentro de la ventana. Severidad HIGH nunca cuenta como crítica.
 */
@QuarkusTest
class CriticalIncidentsReportingTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Fixture(UUID post, UUID point, UUID company) {}
    private record D07(long numerator, long denominator) {}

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
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                values (:id,:tenant,:plan,:shift,:employee,'CONFIRMED',now(),now())
                """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("plan", plan).setParameter("shift", shift).setParameter("employee", UUID.randomUUID()).executeUpdate();
            return new Fixture(post, point, company);
        });
    }

    private void report(Fixture f, Instant at, String severity) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into operator_operational_report(id,instance_country_id,username,point_id,post_id,report_type,category,title,description,
                severity,status,occurred_at,source,created_at,updated_at)
            values(:id,:tenant,'test',:point,:post,'INCIDENT','Test','Test','Test',:severity,'PENDING',:at,'SGI_COMANDO',:at,:at)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("point", f.point()).setParameter("post", f.post()).setParameter("severity", severity)
            .setParameter("at", at).executeUpdate());
    }

    private void panicAlarm(Fixture f, Instant triggeredAt, Instant resolvedAt) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into operator_panic_alarm(id,instance_country_id,assignment_id,employee_id,company_id,point_id,post_id,username,
                triggered_at,status,resolved_at,created_at,updated_at)
            values(:id,:tenant,:assignment,:employee,:company,:point,:post,'test',:at,:status,:resolved,:at,:at)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("assignment", UUID.randomUUID()).setParameter("employee", UUID.randomUUID())
            .setParameter("company", f.company()).setParameter("point", f.point()).setParameter("post", f.post())
            .setParameter("at", triggeredAt)
            .setParameter("status", resolvedAt == null ? "NEW" : "RESOLVED").setParameter("resolved", resolvedAt)
            .executeUpdate());
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(2000, 2, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset * 10L); }
    private D07 d07(UUID company, LocalDate day, Instant cutoff) {
        var snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), company, cutoff));
        for (JsonNode metric : snapshot.path("companies").path(0).path("byType").path("DAY").path("metrics"))
            if ("D07".equals(metric.path("id").asText())) return new D07(metric.path("numerator").asLong(), metric.path("denominator").asLong());
        throw new AssertionError("D07 not found");
    }
    private Instant closeOf(LocalDate day) { return day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant(); }
    // D07(DAY, day): turno actual = day 07:00-19:00; turno previo = NIGHT(day-1) 19:00-07:00.
    private Instant previousShiftStart(LocalDate day) { return day.minusDays(1).atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant(); }

    // D07 es un saldo a nivel de compañía (no por día): todas las pruebas comparten la misma compañía SECURITY,
    // así que miden el delta entre antes y después de insertar su propio hecho, no un total absoluto.
    @Test void criticalCountsButHighDoesNot() {
        LocalDate day = freshDay(0);
        Fixture f = fixture(day);
        Instant cutoff = closeOf(day);
        D07 before = d07(f.company(), day, cutoff);
        report(f, day.atTime(9, 0).atZone(ReportingPeriod.ZONE).toInstant(), "CRITICAL");
        report(f, day.atTime(9, 0).atZone(ReportingPeriod.ZONE).toInstant(), "HIGH");
        D07 after = d07(f.company(), day, cutoff);
        assertEquals(before.numerator() + 1, after.numerator());
        assertEquals(before.denominator() + 1, after.denominator());
    }

    @Test void openPanicAlarmCountsAsOpenIncidentAndAsNew() {
        LocalDate day = freshDay(1);
        Fixture f = fixture(day);
        Instant cutoff = closeOf(day);
        D07 before = d07(f.company(), day, cutoff);
        panicAlarm(f, day.atTime(9, 0).atZone(ReportingPeriod.ZONE).toInstant(), null);
        D07 after = d07(f.company(), day, cutoff);
        assertEquals(before.numerator() + 1, after.numerator());
        assertEquals(before.denominator() + 1, after.denominator());
    }

    @Test void panicAlarmResolvedByCutoffStillCountsAsNewButNotAsOpen() {
        LocalDate day = freshDay(2);
        Fixture f = fixture(day);
        Instant cutoff = closeOf(day);
        D07 before = d07(f.company(), day, cutoff);
        Instant triggered = day.atTime(9, 0).atZone(ReportingPeriod.ZONE).toInstant();
        panicAlarm(f, triggered, triggered.plusSeconds(3600));
        D07 after = d07(f.company(), day, cutoff);
        assertEquals(before.numerator(), after.numerator());
        assertEquals(before.denominator() + 1, after.denominator());
    }

    @Test void stillOpenIncidentFromBeforePreviousShiftCountsOnceViaInitialBalance() {
        LocalDate day = freshDay(3);
        Fixture f = fixture(day);
        Instant cutoff = closeOf(day);
        D07 before = d07(f.company(), day, cutoff);
        Instant longAgo = previousShiftStart(day).minusSeconds(2 * 24 * 3600);
        panicAlarm(f, longAgo, null);
        D07 after = d07(f.company(), day, cutoff);
        assertEquals(before.numerator() + 1, after.numerator());
        assertEquals(before.denominator() + 1, after.denominator());
    }

    @Test void incidentClosedBeforePreviousShiftDoesNotLeakIntoWindow() {
        LocalDate day = freshDay(4);
        Fixture f = fixture(day);
        Instant cutoff = closeOf(day);
        D07 before = d07(f.company(), day, cutoff);
        Instant longAgo = previousShiftStart(day).minusSeconds(2 * 24 * 3600);
        panicAlarm(f, longAgo, longAgo.plusSeconds(3600));
        D07 after = d07(f.company(), day, cutoff);
        assertEquals(before.numerator(), after.numerator());
        assertEquals(before.denominator(), after.denominator());
    }
}
