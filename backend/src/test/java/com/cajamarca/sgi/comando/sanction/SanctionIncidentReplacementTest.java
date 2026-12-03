package com.cajamarca.sgi.comando.sanction;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Real PostgreSQL resolution and persisted retry snapshot; no calls to DHO. */
@QuarkusTest
@TestProfile(SanctionIncidentReplacementTest.Profile.class)
class SanctionIncidentReplacementTest {
    public static class Profile implements QuarkusTestProfile {
        @Override public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.scheduler.enabled", "false", "sgi.smc.enabled", "false",
                "sgi.ident.publish-roles.enabled", "false", "sgi.core.catalog-base-url", "http://127.0.0.1:1",
                "sgi.interconnections.core-resolver-url", "http://127.0.0.1:1");
        }
    }
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject SanctionIncidentReplacement resolver;
    @Inject SanctionDeliveryWorker worker;
    private final UUID tenant = UUID.randomUUID(), incident = UUID.randomUUID(), assignment = UUID.randomUUID(),
        shift = UUID.randomUUID(), employee = UUID.randomUUID(), replacement = UUID.randomUUID();

    private ObjectNode fixtures() {
        em.createNativeQuery("create temp table incident_notification(id uuid,instance_country_id uuid,status text,payload_json text) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table operational_assignment(id uuid,instance_country_id uuid,shift_occurrence_id uuid,employee_id uuid) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table employee_operational_snapshot(instance_country_id uuid,employee_id uuid,persona_id bigint) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table sanction (like public.sanction including defaults including constraints) on commit drop").executeUpdate();
        em.createNativeQuery("insert into operational_assignment values(:id,:tenant,:shift,:employee)")
            .setParameter("id", assignment).setParameter("tenant", tenant).setParameter("shift", shift).setParameter("employee", employee).executeUpdate();
        em.createNativeQuery("insert into employee_operational_snapshot values(:tenant,:employee,9021)")
            .setParameter("tenant", tenant).setParameter("employee", replacement).executeUpdate();
        ObjectNode body = mapper.createObjectNode().put("replacementEmployeeId", replacement.toString())
            .put("coverageAssignmentId", assignment.toString()).put("targetShiftId", shift.toString());
        em.createNativeQuery("insert into incident_notification values(:id,:tenant,'FINALIZED',:body)")
            .setParameter("id", incident).setParameter("tenant", tenant).setParameter("body", body.toString()).executeUpdate();
        return body;
    }

    private void body(ObjectNode body) {
        em.createNativeQuery("update incident_notification set payload_json=:body").setParameter("body", body.toString()).executeUpdate();
    }

    private SanctionEntity sanction(UUID employeeId) {
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID(); s.instanceCountryId = tenant; s.originId = incident;
        s.originType = SanctionRules.ORIGIN_INCIDENT; s.employeeId = employeeId; s.personaId = 8665L;
        s.emitterUsername = "test"; s.pointId = UUID.randomUUID(); s.severity = "LOW"; s.description = "Test";
        s.occurredAt = Instant.now(); s.status = SanctionRules.APPROVED; s.deliveryStatus = SanctionRules.DELIVERY_PENDING;
        s.deliveryEventId = UUID.randomUUID(); s.createdAt = Instant.now(); s.updatedAt = s.createdAt;
        return s;
    }

    @Test void resolvesTheIncidentReplacementOnlyForTheCoveredEmployee() {
        QuarkusTransaction.requiringNew().run(() -> {
            fixtures();
            assertEquals(9021L, resolver.personaId(sanction(employee)));
            assertNull(resolver.personaId(sanction(UUID.randomUUID())), "Another sanctioned collaborator has no such replacement");
        });
    }

    @Test void effectiveEmployeeSnapshotTakesPrecedenceOverThePlannedEmployee() {
        QuarkusTransaction.requiringNew().run(() -> {
            ObjectNode body = fixtures();
            UUID priorReplacement = UUID.randomUUID();
            body.put("coverageReplacedEmployeeId", priorReplacement.toString()); body(body);
            assertEquals(9021L, resolver.personaId(sanction(priorReplacement)));
            assertNull(resolver.personaId(sanction(employee)));
            body.putNull("coverageReplacedEmployeeId"); body(body);
            assertNull(resolver.personaId(sanction(employee)), "An uncovered shift replaces no employee");
        });
    }

    @Test void absentUnconfirmedInvalidAndSelfReplacementsAreNull() {
        QuarkusTransaction.requiringNew().run(() -> {
            ObjectNode original = fixtures();
            for (String field : List.of("replacementEmployeeId", "coverageAssignmentId", "targetShiftId")) {
                ObjectNode body = original.deepCopy(); body.remove(field); body(body);
                assertNull(resolver.personaId(sanction(employee)), field);
            }
            ObjectNode invalid = original.deepCopy().put("replacementEmployeeId", "not-a-uuid"); body(invalid);
            assertNull(resolver.personaId(sanction(employee)));
            body(original.deepCopy().put("replacementEmployeeId", employee.toString()));
            assertNull(resolver.personaId(sanction(employee)));
            body(original);
            em.createNativeQuery("update employee_operational_snapshot set persona_id=null").executeUpdate();
            assertNull(resolver.personaId(sanction(employee)));
            em.createNativeQuery("update employee_operational_snapshot set persona_id=8665").executeUpdate();
            assertNull(resolver.personaId(sanction(employee)), "DHO identity must differ from the sanctioned employee");
        });
    }

    @Test void otherTenantsAndOtherShiftsCannotSupplyTheReplacement() {
        QuarkusTransaction.requiringNew().run(() -> {
            ObjectNode original = fixtures();
            SanctionEntity foreign = sanction(employee); foreign.instanceCountryId = UUID.randomUUID();
            assertNull(resolver.personaId(foreign));
            body(original.deepCopy().put("targetShiftId", UUID.randomUUID().toString()));
            assertNull(resolver.personaId(sanction(employee)));
            body(original);
            em.createNativeQuery("update employee_operational_snapshot set instance_country_id=:foreign")
                .setParameter("foreign", UUID.randomUUID()).executeUpdate();
            assertNull(resolver.personaId(sanction(employee)));
        });
    }

    @Test void supervisionAndSystemSendExplicitNullEvenWithGlobalNonNullSerialization() {
        QuarkusTransaction.requiringNew().run(() -> {
            fixtures();
            ObjectMapper nonNull = mapper.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
            for (String origin : List.of(SanctionRules.ORIGIN_SUPERVISION, SanctionRules.ORIGIN_SYSTEM)) {
                SanctionEntity s = sanction(employee); s.originType = origin;
                worker.resolveReplacement(s);
                assertNull(s.replacementPersonaId);
                var json = nonNull.valueToTree(SanctionDhoPayload.of(s,
                    new SanctionDhoPayload.Place("P", null, "C", "Company"), List.of(), Instant.now()));
                assertTrue(json.has("reemplazantePersonaId"));
                assertTrue(json.path("reemplazantePersonaId").isNull());
            }
        });
    }

    @Test void persistsTheValueAndNullSnapshotAcrossRetryPreparation() {
        QuarkusTransaction.requiringNew().run(() -> {
            ObjectNode original = fixtures();
            SanctionEntity present = sanction(employee); present.persist();
            worker.resolveReplacement(present);
            assertEquals(9021L, present.replacementPersonaId);
            var json = mapper.valueToTree(SanctionDhoPayload.of(present,
                new SanctionDhoPayload.Place("P", null, "C", "Company"), List.of(), Instant.now()));
            assertEquals(9021L, json.path("reemplazantePersonaId").asLong());
            body(mapper.createObjectNode());
            SanctionEntity absent = sanction(employee); absent.persist();
            worker.resolveReplacement(absent);
            em.flush(); em.clear();
            present = em.find(SanctionEntity.class, present.id);
            absent = em.find(SanctionEntity.class, absent.id);
            body(original);
            em.createNativeQuery("update employee_operational_snapshot set persona_id=9999").executeUpdate();
            worker.resolveReplacement(present); worker.resolveReplacement(absent);
            assertEquals(9021L, present.replacementPersonaId);
            assertNull(absent.replacementPersonaId);
            assertTrue(present.replacementResolved); assertTrue(absent.replacementResolved);
        });
    }
}
