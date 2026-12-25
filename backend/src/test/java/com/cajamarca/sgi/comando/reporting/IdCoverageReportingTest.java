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

/** D02 (Puestos sin cobertura idónea – Índice de Desempeño): misma población y regla que /api/dashboard/suitability. */
@QuarkusTest
class IdCoverageReportingTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Fixture(UUID post, UUID company, UUID shift, Instant start) {}

    /** Puesto evaluable (servicio y puesto activos y configurados, punto sin asignación pendiente) con un turno nocturno requerido. */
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
            Instant start = day.atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant();
            UUID shift = UUID.randomUUID();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'N12','Nocturno',:start,:start)
                """).setParameter("id", shift).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("post", post).setParameter("start", start)
                .setParameter("end", start.plusSeconds(12 * 3600)).setParameter("day", day).executeUpdate();
            return new Fixture(post, company, shift, start);
        });
    }

    /** Relevo ejecutado por un agente entrante con el ID dado. */
    private void reliefWithAgent(Fixture f, Instant executedAt, double idScore) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,incoming_employee_id,incoming_id_score,status,planned_at,executed_at,created_at,updated_at)
            values(:id,:tenant,:post,:shift,:employee,:score,'PENDIENTE',:planned,:executed,:executed,:executed)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("post", f.post()).setParameter("shift", f.shift()).setParameter("employee", UUID.randomUUID())
            .setParameter("score", idScore).setParameter("planned", f.start())
            .setParameter("executed", executedAt).executeUpdate());
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(1990, 1, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset); }

    private JsonNode d02(UUID company, LocalDate day, Instant cutoff) {
        var snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, "NIGHT"), company, cutoff));
        for (JsonNode metric : snapshot.path("companies").path(0).path("byType").path("NIGHT").path("metrics"))
            if ("D02".equals(metric.path("id").asText())) return metric;
        throw new AssertionError("D02 not found");
    }

    @Test void coveringAgentBelowTheTierMinimumMakesThePostInsufficient() {
        LocalDate day = freshDay(0);
        Fixture f = fixture(day);
        reliefWithAgent(f, f.start().plusSeconds(300), 0.0);
        JsonNode m = d02(f.company(), day, f.start().plusSeconds(13 * 3600));
        assertEquals(1, m.path("numerator").asInt());
        assertEquals(1, m.path("denominator").asInt());
    }

    @Test void coveringAgentAtOrAboveTheMinimumIsIdoneous() {
        LocalDate day = freshDay(1);
        Fixture f = fixture(day);
        reliefWithAgent(f, f.start().plusSeconds(300), 10.0);
        JsonNode m = d02(f.company(), day, f.start().plusSeconds(13 * 3600));
        assertEquals(0, m.path("numerator").asInt());
        assertEquals(1, m.path("denominator").asInt());
    }

    @Test void uncoveredPostStaysInTheDenominatorWithoutCountingAsInsufficient() {
        LocalDate day = freshDay(2);
        Fixture f = fixture(day);
        JsonNode m = d02(f.company(), day, f.start().plusSeconds(13 * 3600));
        assertEquals(0, m.path("numerator").asInt());
        assertEquals(1, m.path("denominator").asInt());
    }
}
