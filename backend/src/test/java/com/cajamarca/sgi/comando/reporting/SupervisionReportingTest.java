package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/**
 * D08 (Anexo B #08): un punto de la ruta cuenta como visitado si lo fue al menos una vez entre el turno actual y
 * el previo (visita duplicada no cubre otro punto); el denominador de rutas conserva las planificadas aunque el
 * supervisor no haya registrado relevo (sin evaluaciones, la ruta sigue contando y queda incumplida).
 */
@QuarkusTest
class SupervisionReportingTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Env(UUID company, UUID plan, UUID post, UUID point, UUID coordinationPost, UUID route, UUID agentAssignment) {}

    private Env env(LocalDate day) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Object[] row = (Object[]) em.createNativeQuery(
                "select po.id,p.id,p.company_id from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id "
                + "join company c on c.id=p.company_id where c.company_type='SECURITY' limit 1").getSingleResult();
            UUID post = (UUID) row[0], point = (UUID) row[1], company = (UUID) row[2];
            // fillSupervision requires a PUBLISHED/CLOSED plan whose week_start is the Monday of the shift's week.
            // JUnit gives each @Test method its own instance (its own random suffix), so two tests' freshDay() can
            // coincidentally land in the same ISO week for the shared SECURITY company across repeated runs;
            // reuse whatever plan already exists for that company+week instead of colliding on the unique index.
            LocalDate monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            UUID plan = UUID.randomUUID();
            em.createNativeQuery("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values (:id,:tenant,:company,:week,'PUBLISHED',now(),now())
                on conflict (instance_country_id,company_id,week_start) do nothing
                """).setParameter("id", plan).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("company", company).setParameter("week", monday).executeUpdate();
            plan = (UUID) em.createNativeQuery(
                "select id from assignment_plan where instance_country_id=:tenant and company_id=:company and week_start=:week")
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("company", company).setParameter("week", monday)
                .getSingleResult();
            // Dummy agent shift/assignment, only to satisfy supervisor_evaluation's agent_assignment_id FK.
            UUID agentShift = UUID.randomUUID(), agentAssignment = UUID.randomUUID();
            Instant start = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'D12','Diurno',:start,:start)
                """).setParameter("id", agentShift).setParameter("tenant", tenant.instanceCountryId()).setParameter("post", post)
                .setParameter("start", start).setParameter("end", start.plusSeconds(12 * 3600)).setParameter("day", day).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                values (:id,:tenant,:plan,:shift,:employee,'CONFIRMED',now(),now())
                """).setParameter("id", agentAssignment).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("plan", plan).setParameter("shift", agentShift).setParameter("employee", UUID.randomUUID()).executeUpdate();
            UUID coordinationPost = UUID.randomUUID(), route = UUID.randomUUID();
            em.createNativeQuery("""
                insert into coordination_post(id,instance_country_id,company_id,code,name,post_type,format,rotation,shift_start_time,
                    day_mask,status,updated_by_username,created_at,updated_at)
                values(:id,:tenant,:company,:code,'Test supervision','SUPERVISION','24/7','6-2','00:00:00',127,'ACTIVE','test',now(),now())
                """).setParameter("id", coordinationPost).setParameter("tenant", tenant.instanceCountryId()).setParameter("company", company)
                .setParameter("code", "T-" + coordinationPost.toString().substring(0, 8)).executeUpdate();
            em.createNativeQuery("""
                insert into supervision_route(id,instance_country_id,series_id,coordination_post_id,code,name,version_no,status,
                    published_at,updated_by_username,created_at,updated_at)
                values(:id,:tenant,:id,:post,:code,'Test route',1,'ACTIVE',now(),'test',now(),now())
                """).setParameter("id", route).setParameter("tenant", tenant.instanceCountryId()).setParameter("post", coordinationPost)
                .setParameter("code", "T-" + route.toString().substring(0, 8)).executeUpdate();
            em.createNativeQuery("""
                insert into supervision_route_point(id,instance_country_id,route_id,point_id,sort_order,point_code_snapshot,
                    point_name_snapshot,created_at,updated_at)
                values(:id,:tenant,:route,:point,1,'TEST','Test point',now(),now())
                """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("route", route).setParameter("point", point).executeUpdate();
            return new Env(company, plan, post, point, coordinationPost, route, agentAssignment);
        });
    }

    private UUID shift(Env e, Instant start, Instant end, String shiftCode) {
        return QuarkusTransaction.requiringNew().call(() -> {
            UUID shift = UUID.randomUUID(), assignment = UUID.randomUUID();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,coordination_post_id,supervision_route_id,starts_at,ends_at,required,shift_code,created_at,updated_at)
                values(:id,:tenant,:post,:route,:start,:end,true,:code,now(),now())
                """).setParameter("id", shift).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("post", e.coordinationPost()).setParameter("route", e.route())
                .setParameter("start", start).setParameter("end", end).setParameter("code", shiftCode).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                values(:id,:tenant,:plan,:shift,:employee,'CONFIRMED',now(),now())
                """).setParameter("id", assignment).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("plan", e.plan()).setParameter("shift", shift).setParameter("employee", UUID.randomUUID()).executeUpdate();
            return shift;
        });
    }

    private void visit(Env e, UUID shift, Instant capturedAt) {
        QuarkusTransaction.requiringNew().run(() -> {
            UUID supervisorAssignment = (UUID) em.createNativeQuery(
                "select id from operational_assignment where instance_country_id=:t and shift_occurrence_id=:s")
                .setParameter("t", tenant.instanceCountryId()).setParameter("s", shift).getSingleResult();
            UUID evaluation = UUID.randomUUID(), evidence = UUID.randomUUID(), supervisor = UUID.randomUUID();
            em.createNativeQuery("""
                insert into evidence_object(id,instance_country_id,client_evidence_id,upload_batch_id,event_id,assignment_id,
                    employee_id,username,target_type,target_id,bucket,object_key,content_type,size_bytes,sha256,captured_at,
                    source,status,received_at)
                values(:id,:tenant,:client,:batch,:event,:assignment,:employee,'test','SUPERVISOR_AGENT_PHOTO',:post,
                    'test-evidence','test/photo.jpg','image/jpeg',1,:hash,:capturedAt,'CAMERA','STORED',now())
                """).setParameter("id", evidence).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("client", UUID.randomUUID()).setParameter("batch", evaluation).setParameter("event", evaluation)
                .setParameter("assignment", supervisorAssignment).setParameter("employee", supervisor).setParameter("post", e.post())
                .setParameter("hash", "a".repeat(64)).setParameter("capturedAt", capturedAt).executeUpdate();
            em.createNativeQuery("""
                insert into supervisor_evaluation(id,instance_country_id,supervisor_assignment_id,agent_assignment_id,
                    supervisor_employee_id,agent_employee_id,point_id,post_id,captured_at,vigilance_level,cleanliness_level,
                    consignment_knowledge_level,situational_level,agent_photo_evidence_id,inventory_overall_state,status,
                    correlation_id,created_by,created_at,payload_hash)
                values(:id,:tenant,:supervisorAssignment,:agentAssignment,:supervisor,:agent,:point,:post,:capturedAt,
                    'LOW','LOW','LOW','LOW',:evidence,'COMPLETE','COMPLETED',:correlation,'test',:capturedAt,:hash)
                """).setParameter("id", evaluation).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("supervisorAssignment", supervisorAssignment).setParameter("agentAssignment", e.agentAssignment())
                .setParameter("supervisor", supervisor).setParameter("agent", UUID.randomUUID())
                .setParameter("point", e.point()).setParameter("post", e.post()).setParameter("capturedAt", capturedAt)
                .setParameter("evidence", evidence)
                .setParameter("correlation", UUID.randomUUID()).setParameter("hash", UUID.randomUUID().toString().replace("-", ""))
                .executeUpdate();
        });
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(2000, 2, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset * 10L); }
    private record D08(long numerator, long denominator) {}
    private D08 d08(UUID company, LocalDate day, Instant cutoff) {
        var snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), company, cutoff));
        for (JsonNode metric : snapshot.path("companies").path(0).path("byType").path("DAY").path("metrics"))
            if ("D08".equals(metric.path("id").asText())) return new D08(metric.path("numerator").asLong(), metric.path("denominator").asLong());
        throw new AssertionError("D08 not found");
    }
    private Instant closeOf(LocalDate day) { return day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant(); }

    @Test void visitInCurrentShiftAloneFulfillsTheRoute() {
        LocalDate day = freshDay(0);
        Env e = env(day);
        Instant start = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
        UUID current = shift(e, start, start.plusSeconds(12 * 3600), "T1");
        visit(e, current, start.plusSeconds(3600));
        D08 result = d08(e.company(), day, closeOf(day));
        assertEquals(0, result.numerator());
        assertEquals(1, result.denominator());
    }

    @Test void visitOnlyInPreviousShiftStillFulfillsCurrentCard() {
        LocalDate day = freshDay(1);
        Env e = env(day);
        Instant previousStart = day.minusDays(1).atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant();
        Instant currentStart = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
        UUID previous = shift(e, previousStart, currentStart, "T2");
        UUID current = shift(e, currentStart, currentStart.plusSeconds(12 * 3600), "T1");
        visit(e, previous, previousStart.plusSeconds(3600));
        D08 result = d08(e.company(), day, closeOf(day));
        assertEquals(0, result.numerator());
        assertEquals(1, result.denominator());
    }

    @Test void noVisitInEitherShiftFailsAndStillCountsInDenominator() {
        LocalDate day = freshDay(2);
        Env e = env(day);
        Instant start = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
        shift(e, start, start.plusSeconds(12 * 3600), "T1");
        D08 result = d08(e.company(), day, closeOf(day));
        assertEquals(1, result.numerator());
        assertEquals(1, result.denominator());
    }
}
