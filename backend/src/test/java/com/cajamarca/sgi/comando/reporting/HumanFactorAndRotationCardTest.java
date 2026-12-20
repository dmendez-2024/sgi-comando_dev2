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

/**
 * D09/D10 (Anexo B #09/#10): las tarjetas de dashboard, no solo los insumos NDO M09/M10, deben llenarse. D09 usa
 * el mismo corte que M09; Disponible=asignado, Exceso=max(0,asignado-FHE), FHT queda ND (sin fuente propia). D10
 * expone el recuento de bajas del período (un flujo, no una tasa), igual en las tarjetas DAY y NIGHT porque una
 * baja de personal no pertenece a un turno.
 */
@QuarkusTest
class HumanFactorAndRotationCardTest {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    private record Env(UUID company) {}

    private Env env(String label, LocalDate day) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Company c = new Company(); c.instanceCountryId = tenant.instanceCountryId(); c.code = label; c.name = label;
            c.status = "ACTIVE"; c.companyType = "SECURITY"; c.sourceSystem = "CORE"; c.sourceVersion = "TEST"; c.versionNumber = 1;
            c.persist();
            UUID client = UUID.randomUUID(), service = UUID.randomUUID(), point = UUID.randomUUID(), post = UUID.randomUUID();
            em.createNativeQuery("""
                insert into client(id,instance_country_id,code,name,commercial_status,source_system,created_at,updated_at)
                values(:id,:tenant,:code,'Cliente','ACTIVE','TEST',now(),now())
                """).setParameter("id", client).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("code", "CLI-" + label).executeUpdate();
            em.createNativeQuery("""
                insert into service(id,instance_country_id,code,name,client_name,client_id,commercial_status,config_status,source_system,created_at,updated_at)
                values(:id,:tenant,:code,'Servicio','Cliente',:client,'ACTIVE','TO_CONFIGURE','TEST',now(),now())
                """).setParameter("id", service).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("code", "SVC-" + label).setParameter("client", client).executeUpdate();
            em.createNativeQuery("""
                insert into point(id,instance_country_id,service_id,code,name,province,city,client_name,company_id,status,operational_assignment_status,created_at,updated_at)
                values(:id,:tenant,:service,:code,'Punto','Guayas','Guayaquil','Cliente',:company,'ACTIVE','ASSIGNED',now(),now())
                """).setParameter("id", point).setParameter("tenant", tenant.instanceCountryId()).setParameter("service", service)
                .setParameter("code", "PT-" + label).setParameter("company", c.id).executeUpdate();
            em.createNativeQuery("""
                insert into post(id,instance_country_id,point_id,code,name,format,fhe,tier,config_status,created_at,updated_at)
                values(:id,:tenant,:point,:code,'Puesto','24/7',12,'II','TO_CONFIGURE',now(),now())
                """).setParameter("id", post).setParameter("tenant", tenant.instanceCountryId()).setParameter("point", point)
                .setParameter("code", "PO-" + label).executeUpdate();
            UUID plan = UUID.randomUUID();
            em.createNativeQuery("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values (:id,:tenant,:company,:week,'PUBLISHED',now(),now())
                """).setParameter("id", plan).setParameter("tenant", tenant.instanceCountryId())
                .setParameter("company", c.id).setParameter("week", day).executeUpdate();
            Instant dayStart = day.atTime(7, 0).atZone(ReportingPeriod.ZONE).toInstant();
            shiftAndAssignment(post, plan, dayStart, dayStart.plusSeconds(12 * 3600), "D12");
            shiftAndAssignment(post, plan, dayStart.plusSeconds(12 * 3600), dayStart.plusSeconds(24 * 3600), "N12");
            return new Env(c.id);
        });
    }

    private void shiftAndAssignment(UUID post, UUID plan, Instant start, Instant end, String shiftCode) {
        UUID shift = UUID.randomUUID();
        em.createNativeQuery("""
            insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,shift_code,shift_name,created_at,updated_at)
            values (:id,:tenant,:post,:start,:end,true,:code,'Test',:start,:start)
            """).setParameter("id", shift).setParameter("tenant", tenant.instanceCountryId()).setParameter("post", post)
            .setParameter("start", start).setParameter("end", end).setParameter("code", shiftCode).executeUpdate();
        em.createNativeQuery("""
            insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
            values (:id,:tenant,:plan,:shift,:employee,'CONFIRMED',now(),now())
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("plan", plan).setParameter("shift", shift).setParameter("employee", UUID.randomUUID()).executeUpdate();
    }

    private void humanFactorSnapshot(UUID company, Instant capturedAt, double fhe, long assigned) {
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

    private void membership(UUID company, Instant startsAt, Instant endsAt) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into company_membership(id,instance_country_id,company_id,employee_id,membership_type,role_code,starts_at,ends_at,created_at,updated_at)
            values (:id,:tenant,:company,:employee,'PRIMARY','Agente de Seguridad',:start,:end,:start,:start)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("company", company).setParameter("employee", UUID.randomUUID())
            .setParameter("start", startsAt).setParameter("end", endsAt).executeUpdate());
    }

    private void separation(UUID company, Instant effectiveAt) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into employee_separation_event(id,instance_country_id,employee_id,company_id,separation_reason,effective_at,source_updated_at,source_idempotency_key,created_at,updated_at)
            values (:id,:tenant,:employee,:company,'RESIGNATION',:at,:at,:key,:at,:at)
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("employee", UUID.randomUUID()).setParameter("company", company).setParameter("at", effectiveAt)
            .setParameter("key", "TEST-" + UUID.randomUUID()).executeUpdate());
    }

    private LocalDate freshDay(int offset) { return LocalDate.of(1996, 3, 1).plusDays(Math.floorMod(suffix.hashCode(), 4000) + offset); }
    private JsonNode card(UUID company, LocalDate day, String type, Instant cutoff, String id) {
        var snapshot = QuarkusTransaction.requiringNew().call(() -> source.capture(new ReportingPeriod(day, type), company, cutoff));
        for (JsonNode metric : snapshot.path("companies").path(0).path("byType").path(type).path("metrics"))
            if (id.equals(metric.path("id").asText())) return metric;
        throw new AssertionError(id + " not found");
    }
    private Instant closeOf(LocalDate day) { return day.atTime(23, 0).atZone(ReportingPeriod.ZONE).toInstant(); }

    @Test void d09ShowsAvailableAndExcessButLeavesFhtAsNd() {
        LocalDate day = freshDay(0);
        Env e = env("D09A-" + suffix, day);
        Instant boundary = day.atTime(19, 0).atZone(ReportingPeriod.ZONE).toInstant();
        humanFactorSnapshot(e.company(), boundary, 10.0, 13);
        JsonNode d09 = card(e.company(), day, "DAY", closeOf(day), "D09");
        assertEquals(3.0, d09.path("value").asDouble());
        assertEquals(13.0, d09.path("components").path("Disponible").asDouble());
        assertEquals(3.0, d09.path("components").path("Exceso").asDouble());
        assertTrue(d09.path("components").path("FHT").isNull(), "FHT no tiene fuente propia confirmada");
    }

    @Test void d09WithoutSnapshotStaysNd() {
        LocalDate day = freshDay(1);
        Env e = env("D09B-" + suffix, day);
        JsonNode d09 = card(e.company(), day, "DAY", closeOf(day), "D09");
        assertTrue(d09.path("value").isNull());
    }

    @Test void d10ShowsSeparationCountAsAFlowNotARate() {
        LocalDate day = freshDay(2);
        Env e = env("D10A-" + suffix, day);
        Instant before = day.minusDays(10).atStartOfDay(ReportingPeriod.ZONE).toInstant();
        Instant mid = day.atTime(12, 0).atZone(ReportingPeriod.ZONE).toInstant();
        membership(e.company(), before, mid);
        membership(e.company(), before, null);
        separation(e.company(), mid);
        JsonNode d10 = card(e.company(), day, "DAY", day.plusDays(1).atStartOfDay(ReportingPeriod.ZONE).toInstant(), "D10");
        assertEquals(1, d10.path("value").asInt());
        assertEquals(1.5, d10.path("denominator").asDouble(), "dotación promedio = (2 al inicio + 1 al cierre) / 2");
    }

    @Test void d10ShowsSameTotalInBothDayAndNightCards() {
        LocalDate day = freshDay(3);
        Env e = env("D10B-" + suffix, day);
        Instant before = day.minusDays(10).atStartOfDay(ReportingPeriod.ZONE).toInstant();
        membership(e.company(), before, null);
        separation(e.company(), day.atTime(12, 0).atZone(ReportingPeriod.ZONE).toInstant());
        Instant cutoff = day.plusDays(1).atTime(8, 0).atZone(ReportingPeriod.ZONE).toInstant(); // tras el cierre del turno NIGHT (termina a las 07:00)
        JsonNode dayCard = card(e.company(), day, "DAY", cutoff, "D10");
        JsonNode nightCard = card(e.company(), day, "NIGHT", cutoff, "D10");
        assertEquals(1, dayCard.path("value").asInt());
        assertEquals(dayCard.path("value").asInt(), nightCard.path("value").asInt());
    }
}
