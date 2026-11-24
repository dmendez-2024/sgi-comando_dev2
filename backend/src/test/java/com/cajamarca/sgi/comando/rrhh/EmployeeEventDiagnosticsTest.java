package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.CompanyMembershipEntity;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.vertx.core.json.JsonObject;
import jakarta.inject.Inject;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(DhoEmployeeSeparationTest.Profile.class)
class EmployeeEventDiagnosticsTest {
    private static final String PATH = "/api/v1/inbound/sic-rrhh/employee-events";
    private static final Instant AT = Instant.parse("2026-08-05T21:14:41Z");
    private final String prefix = UUID.randomUUID().toString();
    private final List<JsonObject> events = new CopyOnWriteArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord record) {
            String message = record instanceof ExtLogRecord ext ? ext.getFormattedMessage() : record.getMessage();
            if (message.startsWith("employee_event ")) events.add(new JsonObject(message.substring(15)));
        }
        @Override public void flush() {}
        @Override public void close() {}
    };
    private final java.util.logging.Logger logger = java.util.logging.Logger.getLogger(EmployeeEventTrace.class.getName());
    @Inject TenantContext tenant;
    @Inject RrhhEmployeeSyncService service;
    private UUID tenantId;
    private UUID companyId;
    private UUID employeeId;
    private long personaId;

    @BeforeEach void setup() {
        logger.addHandler(capture);
        tenantId = tenant.instanceCountryId();
        personaId = 8_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode());
        employeeId = service.internalEmployeeId(tenantId, personaId);
        QuarkusTransaction.requiringNew().run(() -> {
            Company company = new Company();
            company.instanceCountryId = tenantId;
            company.code = "NAME-" + UUID.randomUUID().toString().substring(0, 8);
            company.name = "Prueba nombre " + company.code;
            company.status = "ACTIVE"; company.sourceSystem = "TEST";
            company.companyType = "OPERATIONAL"; company.versionNumber = 1;
            company.persist(); companyId = company.id;
            EmployeeOperationalSnapshot employee = new EmployeeOperationalSnapshot();
            employee.instanceCountryId = tenantId; employee.employeeId = employeeId;
            employee.personaId = personaId; employee.companyId = companyId;
            employee.fullName = "Nombre Anterior"; employee.roleCode = "AGENTE";
            employee.employmentStatus = "ACTIVE"; employee.updatedFromSourceAt = AT; employee.persist();
            CompanyMembershipEntity membership = new CompanyMembershipEntity();
            membership.instanceCountryId = tenantId; membership.companyId = companyId;
            membership.employeeId = employeeId; membership.membershipType = "PRIMARY";
            membership.roleCode = "AGENTE"; membership.startsAt = AT.minusSeconds(86400); membership.persist();
        });
    }

    @AfterEach void cleanup() {
        logger.removeHandler(capture);
        QuarkusTransaction.requiringNew().run(() -> {
            RrhhEmployeeEventReceipt.delete("idempotencyKey like ?1", prefix + ":%");
            CompanyMembershipEntity.delete("instanceCountryId=?1 and employeeId=?2", tenantId, employeeId);
            EmployeeOperationalSnapshot.delete("instanceCountryId=?1 and employeeId=?2", tenantId, employeeId);
            Company.deleteById(companyId);
        });
    }

    @Test void updatesExistingNameWithEqualSourceTimestampAndConfirmsCommit() {
        send("equal-date", "new-key", payload("Nombre Actualizado", AT)).then()
            .statusCode(200).body("accepted", is(true)).body("correlationId", is(prefix + ":equal-date"))
            .body("containsKey('message')", is(false));
        assertName("Nombre Actualizado");
        assertEquals(prefix + ":new-key", stage("equal-date", "HTTP_RECEIVED").getString("idempotencyKey"));
        JsonObject committed = stage("equal-date", "TRANSACTION_COMPLETED");
        assertEquals("COMMITTED", committed.getString("transaction"));
        assertEquals("UPDATED", committed.getString("result"));
        assertEquals("Nombre Anterior", committed.getString("previousFullName"));
        assertEquals("Nombre Actualizado", committed.getString("resultingFullName"));
        assertEquals(employeeId.toString(), committed.getString("locatedEmployeeId"));
        assertEquals(tenantId.toString(), committed.getString("tenantId"));
        JsonObject response = stage("equal-date", "HTTP_RESPONSE");
        assertEquals(200, response.getInteger("httpStatus"));
        assertTrue(response.getBoolean("accepted"));
        assertEquals(prefix + ":equal-date", response.getString("responseCorrelationId"));
        assertNoCredentials();
    }

    @Test void distinguishesDuplicateFromChangedPayloadConflictWithoutChangingContract() {
        var first = payload("Primer Nombre", AT);
        send("first", "stable", first).then().statusCode(200);
        send("retry", "stable", first).then().statusCode(200).body("accepted", is(true));
        assertEquals("DUPLICATE", stage("retry", "HTTP_RESPONSE").getString("result"));
        send("conflict", "stable", payload("Segundo Nombre", AT)).then().statusCode(409);
        JsonObject failure = stage("conflict", "HTTP_RESPONSE");
        assertEquals("REJECTED", failure.getString("result"));
        assertTrue(failure.getString("reason").contains("contenido distinto"));
        assertEquals("ROLLED_BACK", stage("conflict", "TRANSACTION_COMPLETED").getString("transaction"));
        assertName("Primer Nombre");
        assertNoCredentials();
    }

    @Test void staleNameIsAcknowledgedButIgnoredWithExplicitReason() {
        send("stale", "stale", payload("Nombre Antiguo", AT.minusSeconds(1))).then()
            .statusCode(200).body("accepted", is(true));
        assertName("Nombre Anterior");
        JsonObject response = stage("stale", "HTTP_RESPONSE");
        assertEquals("IGNORED", response.getString("result"));
        assertTrue(response.getString("reason").startsWith("STALE_IGNORED"));
        assertEquals("Nombre Anterior", response.getString("resultingFullName"));
        assertEquals("COMMITTED", response.getString("transaction"));
    }

    @Test void rollbackIsLoggedAfterAnAttemptedNameUpdateAndDoesNotPersistIt() {
        EmployeeEventTrace trace = new EmployeeEventTrace(prefix + ":rollback", prefix + ":rollback");
        assertThrows(IllegalStateException.class, () -> QuarkusTransaction.requiringNew().run(() -> {
            service.synchronize(payload("Nombre No Confirmado", AT), prefix + ":rollback", trace);
            throw new IllegalStateException("Rollback solicitado por la prueba");
        }));
        assertName("Nombre Anterior");
        JsonObject completion = stage("rollback", "TRANSACTION_COMPLETED");
        assertEquals("ROLLED_BACK", completion.getString("transaction"));
        assertEquals("Nombre No Confirmado", completion.getString("attemptedFullName"));
        assertEquals("Nombre Anterior", completion.getString("resultingFullName"));
    }

    @Test void logsUnauthorizedAndMalformedJsonWithoutCredentials() {
        given().contentType("application/json").header("Authorization", "Bearer never-log-this-token")
            .header("X-Correlation-Id", prefix + ":unauthorized").header("Idempotency-Key", prefix + ":unauthorized")
            .body(payload("Nombre", AT)).post(PATH).then().statusCode(401);
        assertEquals("NOT_STARTED", stage("unauthorized", "HTTP_RESPONSE").getString("transaction"));
        given().contentType("application/json").header("X-Correlation-Id", prefix + ":bad-json")
            .header("Idempotency-Key", prefix + ":bad-json").body("{invalid-json")
            .post(PATH).then().statusCode(400);
        assertEquals(400, stage("bad-json", "HTTP_RESPONSE").getInteger("httpStatus"));
        assertNoCredentials();
    }

    private io.restassured.response.Response send(String correlation, String key,
            RrhhEmployeeEventResource.EmployeeEventRequest payload) {
        return given().contentType("application/json").header("Authorization", "Bearer dho-local-test-token")
            .header("X-Correlation-Id", prefix + ":" + correlation)
            .header("X-Interconnection-Id", "SIC_DHO_SGI_COM_0001_v001")
            .header("X-Contract-Version", "v1").header("Idempotency-Key", prefix + ":" + key)
            .body(payload).post(PATH);
    }

    private RrhhEmployeeEventResource.EmployeeEventRequest payload(String name, Instant at) {
        return new RrhhEmployeeEventResource.EmployeeEventRequest(personaId, personaId, null, name,
            "AGENTE", "ACTIVE", at, null, null, null, null, null, null, null, null, null);
    }

    private void assertName(String name) {
        QuarkusTransaction.requiringNew().run(() -> {
            EmployeeOperationalSnapshot employee = EmployeeOperationalSnapshot.find(
                "instanceCountryId=?1 and employeeId=?2", tenantId, employeeId).firstResult();
            assertEquals(name, employee.fullName);
        });
    }

    private JsonObject stage(String correlation, String stage) {
        return events.stream().filter(e -> (prefix + ":" + correlation).equals(e.getString("correlationId"))
            && stage.equals(e.getString("stage"))).findFirst().orElseThrow(() ->
                new AssertionError("Missing " + stage + " for " + correlation + ": " + events));
    }

    private void assertNoCredentials() {
        String logs = events.toString();
        assertFalse(logs.contains("dho-local-test-token"));
        assertFalse(logs.contains("never-log-this-token"));
        assertFalse(logs.contains("Authorization"));
    }
}
