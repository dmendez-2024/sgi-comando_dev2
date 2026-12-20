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

/** D06/M06 funnel: Proyectadas/Ejecutadas/Evaluadas-Rechazadas VISINT, COMANDO solo 0 cuando rechazadas VISINT=0. */
@QuarkusTest
class ConsignmentFunnelReportingEvidenceProviderTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Fixture(UUID post, UUID point, UUID company, UUID shift, UUID consignmentId) {}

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
            UUID employee = UUID.randomUUID();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                values (:id,:tenant,:plan,:shift,:employee,'CONFIRMED',now(),now())
                """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("plan", plan).setParameter("shift", shift).setParameter("employee", employee).executeUpdate();
            em.createNativeQuery("update consignment_protocol set status='INACTIVO' where instance_country_id=:tenant and point_id=:point and status='ACTIVO'")
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("point", point).executeUpdate();
            UUID protocol = UUID.randomUUID();
            em.createNativeQuery("""
                insert into consignment_protocol(id,instance_country_id,series_id,point_id,code,name,status,version_no,updated_by_username,created_at,updated_at)
                values(:id,:tenant,:id,:point,:code,'Test funnel','ACTIVO',1,'test',now(),now())
                """).setParameter("id", protocol).setParameter("tenant", tenant.instanceCountryId()).setParameter("point", point)
                .setParameter("code", "TEST-" + protocol.toString().substring(0, 8)).executeUpdate();
            UUID consignmentId = UUID.randomUUID();
            em.createNativeQuery("""
                insert into consignment(id,instance_country_id,protocol_id,code,point_id,title,instruction,priority,status,validity_type,application_type,created_at,updated_at)
                values(:id,:tenant,:protocol,:code,:point,'Test funnel','Test funnel','LOW','VIGENTE','PERMANENT','ALL_TIME',now(),now())
                """).setParameter("id", consignmentId).setParameter("tenant", tenant.instanceCountryId()).setParameter("protocol", protocol)
                .setParameter("code", "TEST-" + consignmentId.toString().substring(0, 8)).setParameter("point", point).executeUpdate();
            UUID evidence = UUID.randomUUID();
            em.createNativeQuery("""
                insert into consignment_evidence(id,instance_country_id,consignment_id,sort_order,name,evidence_type,required,visint_enabled,created_at,updated_at)
                values(:id,:tenant,:consignment,1,'Foto','PHOTO',true,true,now(),now())
                """).setParameter("id", evidence).setParameter("tenant", tenant.instanceCountryId()).setParameter("consignment", consignmentId).executeUpdate();
            return new Fixture(post, point, company, shift, evidence);
        });
    }

    private void execute(Fixture f, LocalDate day, String visintResult, boolean simulated) {
        QuarkusTransaction.requiringNew().run(() -> {
            Instant executedAt = day.atTime(9, 0).atZone(ReportingPeriod.ZONE).toInstant();
            UUID execution = UUID.randomUUID();
            em.createNativeQuery("""
                insert into task_execution(id,instance_country_id,execution_type,assignment_id,shift_occurrence_id,point_id,post_id,employee_id,username,
                    target_type,target_id,protocol_id,protocol_version_no,executed_at,received_at,batch_id,correlation_id,device_id,payload_hash,payload_json,status)
                values(:id,:tenant,'TASK_EVIDENCE_SUBMITTED',
                    (select id from operational_assignment where shift_occurrence_id=:shift and instance_country_id=:tenant),
                    :shift,:point,:post,'00000000-0000-0000-0000-000000000001','test',
                    'CONSIGNMENT_EVIDENCE',:evidence,'00000000-0000-0000-0000-000000000002',1,:at,:at,
                    :batch,:batch,'test-device','0000000000000000000000000000000000000000000000000000000000000000'::varchar,'{}','RECEIVED')
                """).setParameter("id", execution).setParameter("tenant", tenant.instanceCountryId()).setParameter("shift", f.shift())
                .setParameter("point", f.point()).setParameter("post", f.post()).setParameter("evidence", f.consignmentId())
                .setParameter("at", executedAt).setParameter("batch", UUID.randomUUID()).executeUpdate();
            if (visintResult != null) em.createNativeQuery("""
                insert into visual_review(id,instance_country_id,task_execution_id,status,standard_target_type,standard_target_id,
                    standard_image_version,simulated,result,correlation_id,created_at,reviewed_at)
                values(:id,:tenant,:execution,:status,'CONSIGNMENT_EVIDENCE',:evidence,1,:simulated,:result,:correlation,:at,:at)
                """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId()).setParameter("execution", execution)
                .setParameter("status", "FAIL".equals(visintResult) ? "FAILED" : "ERROR".equals(visintResult) ? "ERROR_FINAL" : "PASSED")
                .setParameter("evidence", f.consignmentId()).setParameter("simulated", simulated).setParameter("result", visintResult)
                .setParameter("correlation", UUID.randomUUID()).setParameter("at", executedAt).executeUpdate();
        });
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(2000, 1, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset); }
    private ObjectNode consignments(UUID company, LocalDate day, Instant cutoff) {
        ObjectNode snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), company, cutoff));
        return (ObjectNode) snapshot.path("companies").path(0).path("consignments");
    }
    private Instant closeOf(LocalDate day) { return day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant(); }

    @Test void approvedByVisintLeavesComandoAsRealZero() {
        LocalDate day = freshDay(0);
        Fixture f = fixture(day);
        execute(f, day, "PASS", false);
        ObjectNode c = consignments(f.company(), day, closeOf(day));
        assertEquals(1, c.path("Consignas proyectadas").asInt());
        assertEquals(1, c.path("Consignas ejecutadas").asInt());
        assertEquals(0, c.path("Consignas no ejecutadas").asInt());
        assertEquals(1, c.path("Evaluadas por VISINT").asInt());
        assertEquals(0, c.path("Rechazadas por VISINT").asInt());
        assertEquals(0, c.path("Evaluadas por COMANDO").asInt(), "universo COMANDO vacío cuando rechazadas VISINT=0");
        assertEquals(0, c.path("Rechazadas por COMANDO").asInt());
    }

    @Test void rejectedByVisintLeavesComandoAsNd() {
        LocalDate day = freshDay(1);
        Fixture f = fixture(day);
        execute(f, day, "FAIL", false);
        ObjectNode c = consignments(f.company(), day, closeOf(day));
        assertEquals(1, c.path("Rechazadas por VISINT").asInt());
        assertTrue(c.path("Evaluadas por COMANDO").isNull(), "no existe mecanismo de revisión de COMANDO todavía");
        assertTrue(c.path("Rechazadas por COMANDO").isNull());
    }

    @Test void neverExecutedCountsAsNotExecutedNotRejected() {
        LocalDate day = freshDay(2);
        Fixture f = fixture(day);
        ObjectNode c = consignments(f.company(), day, closeOf(day));
        assertEquals(1, c.path("Consignas proyectadas").asInt());
        assertEquals(0, c.path("Consignas ejecutadas").asInt());
        assertEquals(1, c.path("Consignas no ejecutadas").asInt());
        assertEquals(0, c.path("Evaluadas por VISINT").asInt());
    }

    @Test void errorResultIsNeitherEvaluatedNorRejected() {
        LocalDate day = freshDay(3);
        Fixture f = fixture(day);
        execute(f, day, "ERROR", false);
        ObjectNode c = consignments(f.company(), day, closeOf(day));
        assertEquals(1, c.path("Consignas ejecutadas").asInt());
        assertEquals(0, c.path("Evaluadas por VISINT").asInt(), "ERROR no es decisión final de negocio");
        assertEquals(0, c.path("Rechazadas por VISINT").asInt());
    }

    @Test void simulatedVisintReviewVoidsTheWholeFunnel() {
        LocalDate day = freshDay(4);
        Fixture f = fixture(day);
        execute(f, day, "FAIL", true);
        ObjectNode c = consignments(f.company(), day, closeOf(day));
        assertTrue(c.path("Consignas proyectadas").isNull(), "una revisión simulada no debe contaminar cifras productivas");
    }
}
