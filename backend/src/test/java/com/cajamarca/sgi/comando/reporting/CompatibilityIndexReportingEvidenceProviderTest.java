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

/**
 * M03 (puntos con cobertura no idónea por IC): 100 × puntos con algún agente que cubrió con IC del relevo &lt; 100 /
 * puntos evaluados. Misma población y regla que /api/dashboard/suitability; el IC de la asignación no interviene.
 */
@QuarkusTest
class CompatibilityIndexReportingEvidenceProviderTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Fixture(UUID post, UUID company, UUID shift, Instant start) {}

    /** Puesto evaluable (servicio y puesto activos y configurados, punto sin asignación pendiente) con un turno diurno requerido. */
    private Fixture fixture(LocalDate day) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Object[] row = (Object[]) em.createNativeQuery("""
                select po.id,p.company_id from post po
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
                join service sv on sv.id=p.service_id and sv.instance_country_id=p.instance_country_id
                join company c on c.id=p.company_id
                where c.company_type='SECURITY' and p.status='ACTIVE' and p.operational_assignment_status is distinct from 'PENDING'
                  and p.operational_transition_until is null
                  and sv.commercial_status='ACTIVE' and po.commercial_status='ACTIVE'
                  and sv.config_status='CONFIGURED' and po.config_status='CONFIGURED'
                limit 1
                """).getSingleResult();
            UUID post = (UUID) row[0], company = (UUID) row[1];
            Instant start = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
            UUID shift = UUID.randomUUID();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'D12','Diurno',:start,:start)
                """).setParameter("id", shift).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("post", post).setParameter("start", start)
                .setParameter("end", day.atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant()).setParameter("day", day).executeUpdate();
            return new Fixture(post, company, shift, start);
        });
    }

    /** Relevo ejecutado por un agente entrante con el IC guardado (null = sin IC). */
    private void reliefWithAgent(Fixture f, Instant executedAt, Double incomingCompatibilityIndex) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,incoming_employee_id,incoming_compatibility_index,status,planned_at,executed_at,created_at,updated_at)
            values(:id,:tenant,:post,:shift,:employee,:ic,'PENDIENTE',:planned,:executed,:executed,:executed)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("post", f.post()).setParameter("shift", f.shift()).setParameter("employee", UUID.randomUUID())
            .setParameter("ic", incomingCompatibilityIndex).setParameter("planned", f.start())
            .setParameter("executed", executedAt).executeUpdate());
    }

    /** Asignación publicada con un IC distinto: no debe alterar el resultado. */
    private void publishedAssignment(Fixture f, double compatibilityIndex) {
        QuarkusTransaction.requiringNew().run(() -> {
            UUID plan = UUID.randomUUID();
            em.createNativeQuery("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values (:id,:tenant,:company,:week,'PUBLISHED',now(),now())
                """).setParameter("id", plan).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("company", f.company()).setParameter("week", f.start().atZone(ReportingPeriod.ZONE).toLocalDate()).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,compatibility_index,status,created_at,updated_at)
                values (:id,:tenant,:plan,:shift,null,:ic,'CONFIRMED',now(),now())
                """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("plan", plan).setParameter("shift", f.shift()).setParameter("ic", compatibilityIndex).executeUpdate();
        });
    }

    private LocalDate freshDay(int offset) {
        return LocalDate.of(1990, 1, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset);
    }

    private ObjectNode m03(UUID company, LocalDate day, Instant cutoff) {
        ObjectNode snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "DAY"), company, cutoff));
        return (ObjectNode) snapshot.path("companies").path(0).path("ndoInputs").path("M03");
    }

    @Test void reliefIncomingCompatibilityBelowHundredCountsAsGap() {
        LocalDate day = freshDay(0);
        Fixture f = fixture(day);
        reliefWithAgent(f, f.start().plusSeconds(300), 85.0);
        ObjectNode m03 = m03(f.company(), day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertEquals(1.0, m03.path("x").asDouble()); assertEquals(1.0, m03.path("d").asDouble());
    }

    @Test void reliefIncomingCompatibilityOfHundredIsNotAGap() {
        LocalDate day = freshDay(1);
        Fixture f = fixture(day);
        reliefWithAgent(f, f.start().plusSeconds(300), 100.0);
        ObjectNode m03 = m03(f.company(), day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertEquals(0.0, m03.path("x").asDouble()); assertEquals(1.0, m03.path("d").asDouble());
    }

    @Test void reliefWithoutIncomingCompatibilityCountsAsZeroAndIsAGap() {
        LocalDate day = freshDay(2);
        Fixture f = fixture(day);
        reliefWithAgent(f, f.start().plusSeconds(300), null);
        ObjectNode m03 = m03(f.company(), day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertEquals(1.0, m03.path("x").asDouble()); assertEquals(1.0, m03.path("d").asDouble());
    }

    @Test void assignmentCompatibilityDoesNotReplaceTheReliefValue() {
        LocalDate day = freshDay(3);
        Fixture f = fixture(day);
        publishedAssignment(f, 50.0);
        reliefWithAgent(f, f.start().plusSeconds(300), 100.0);
        ObjectNode m03 = m03(f.company(), day, day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertEquals(0.0, m03.path("x").asDouble(), "el IC de la asignación (50) no debe usarse: el relevo dice 100");
        assertEquals(1.0, m03.path("d").asDouble());
    }

    @Test void pendingShiftStillOpenAtCutoffLeavesM03AsNd() {
        LocalDate day = freshDay(4);
        Fixture f = fixture(day);
        reliefWithAgent(f, f.start().plusSeconds(300), 50.0);
        ObjectNode m03 = m03(f.company(), day, day.atTime(12, 0).atZone(ReportingPeriod.ZONE).toInstant());
        assertTrue(m03.path("x").isNull(), "el turno sigue abierto al corte; no se adelanta una conclusión parcial");
    }
}
