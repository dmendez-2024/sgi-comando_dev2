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
 * D04 y M04 (faltos): misma regla que /api/dashboard/confirmed-absences. Faltos = personas-turno con incidente de Consola
 * FINALIZADO en modo EFECTIVO; denominador = agentes-turno programados de turnos iniciados.
 */
@QuarkusTest
class AbsenceReportingTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Fixture(UUID post, UUID point, UUID company, UUID shift, UUID employee) {}

    /** Punto activo con un puesto y un turno diurno requerido; con o sin agente programado. */
    private Fixture fixture(LocalDate day, boolean withAgent) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Object[] row = (Object[]) em.createNativeQuery(
                "select po.id,p.id,p.company_id from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id "
                + "join company c on c.id=p.company_id where c.company_type='SECURITY' and p.status='ACTIVE' limit 1").getSingleResult();
            UUID post = (UUID) row[0], point = (UUID) row[1], company = (UUID) row[2];
            Instant start = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant(), end = start.plusSeconds(12 * 3600);
            UUID shift = UUID.randomUUID(), employee = UUID.randomUUID();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'D12','Diurno',:start,:start)
                """).setParameter("id", shift).setParameter("tenant", tenant.instanceCountryId()).setParameter("post", post)
                .setParameter("start", start).setParameter("end", end).setParameter("day", day).executeUpdate();
            if (withAgent) {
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
                    .setParameter("plan", plan).setParameter("shift", shift).setParameter("employee", employee).executeUpdate();
            }
            return new Fixture(post, point, company, shift, employee);
        });
    }

    /** Incidente de Consola sobre el turno, con el agente indicado como colaborador afectado. */
    private void consoleIncident(Fixture f, String status, String absenceMode) {
        String payload = "{\"absenceMode\":\"" + absenceMode + "\",\"targetShiftId\":\"" + f.shift() + "\",\"collaboratorIds\":[\"" + f.employee() + "\"]}";
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into incident_notification(id,instance_country_id,code,status,company_id,point_id,post_id,created_by,updated_by,payload_json,created_at,updated_at)
            values(:id,:tenant,:code,:status,:company,:point,:post,'test','test',:payload,now(),now())
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("code", "ABS-" + UUID.randomUUID()).setParameter("status", status)
            .setParameter("company", f.company()).setParameter("point", f.point()).setParameter("post", f.post())
            .setParameter("payload", payload).executeUpdate());
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(2000, 3, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset); }

    private JsonNode snapshot(Fixture f, LocalDate day) {
        Instant cutoff = day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant();
        return QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), f.company(), cutoff));
    }
    private JsonNode d04(JsonNode snapshot) {
        for (JsonNode metric : snapshot.path("companies").path(0).path("byType").path("DAY").path("metrics"))
            if ("D04".equals(metric.path("id").asText())) return metric;
        throw new AssertionError("D04 not found");
    }
    private JsonNode m04(JsonNode snapshot) { return snapshot.path("companies").path(0).path("ndoInputs").path("M04"); }

    @Test void effectiveConsoleAbsenceOfTheScheduledAgentIsAFalta() {
        LocalDate day = freshDay(0);
        Fixture f = fixture(day, true);
        consoleIncident(f, "FINALIZED", "EFFECTIVE");
        JsonNode s = snapshot(f, day);
        assertEquals(1, d04(s).path("value").asInt());
        assertEquals(1, d04(s).path("denominator").asInt());
        assertEquals(1.0, m04(s).path("x").asDouble());
        assertEquals(1.0, m04(s).path("d").asDouble());
    }

    @Test void scheduledAgentWithoutAbsenceIsARealZeroNotNd() {
        LocalDate day = freshDay(1);
        Fixture f = fixture(day, true);
        JsonNode s = snapshot(f, day);
        assertEquals(0, d04(s).path("value").asInt());
        assertEquals(1, d04(s).path("denominator").asInt());
        assertEquals(0.0, m04(s).path("x").asDouble());
        assertEquals(1.0, m04(s).path("d").asDouble());
    }

    @Test void shiftWithoutScheduledAgentLeavesD04AndM04AsNd() {
        LocalDate day = freshDay(2);
        Fixture f = fixture(day, false);
        JsonNode s = snapshot(f, day);
        assertTrue(d04(s).path("value").isNull());
        assertTrue(m04(s).path("x").isNull());
    }

    @Test void draftOrNonEffectiveIncidentIsNotAFalta() {
        LocalDate day = freshDay(3);
        Fixture f = fixture(day, true);
        consoleIncident(f, "DRAFT", "EFFECTIVE");
        consoleIncident(f, "FINALIZED", "PROGRAMMED");
        JsonNode s = snapshot(f, day);
        assertEquals(0, d04(s).path("value").asInt());
        assertEquals(1, d04(s).path("denominator").asInt());
    }
}
