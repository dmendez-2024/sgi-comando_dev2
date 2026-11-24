package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.security.TestIdentTokenVerifier;
import com.cajamarca.sgi.comando.interconnections.CredentialRefResolver;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.restassured.specification.RequestSpecification;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;

import static com.cajamarca.sgi.comando.rrhh.DhoEmployeeSeparationResource.SeparationRequest;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real local HTTP + PostgreSQL; only the service-token resolver is substituted. */
@QuarkusTest
@TestProfile(DhoEmployeeSeparationTest.Profile.class)
class DhoEmployeeSeparationTest {
    private static final String PATH = "/api/v1/inbound/sic-dho/employee-separations";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant EXIT = Instant.parse("2026-02-01T18:00:00Z");
    private static final Instant UPDATED = EXIT.plusSeconds(300);
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject RrhhEmployeeSyncService master;
    @Inject EmployeeSeparationService service;
    private final List<Fixture> fixtures = new ArrayList<>();
    private final List<UUID> plans = new ArrayList<>();
    private final List<UUID> shifts = new ArrayList<>();
    private final List<UUID> coordinationPosts = new ArrayList<>();
    private final String prefix = UUID.randomUUID().toString();

    public static class Profile implements QuarkusTestProfile {
        @Override public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.scheduler.enabled", "false", "sgi.smc.enabled", "false",
                "sgi.ident.enabled", "true",
                "sgi.ident.publish-roles.enabled", "false", "sgi.core.catalog-base-url", "http://127.0.0.1:1",
                "sgi.interconnections.core-resolver-url", "http://127.0.0.1:1",
                "sgi.rrhh.inbound.credential-ref", "dho-separation-test");
        }
        @Override public Set<Class<?>> getEnabledAlternatives() { return Set.of(TestCredentials.class); }
    }

    @Alternative
    @ApplicationScoped
    public static class TestCredentials extends CredentialRefResolver {
        @Override public String resolve(String ref) {
            if ("dho-separation-test".equals(ref)) return "dho-local-test-token";
            return super.resolve(ref);
        }
    }

    @Test
    void httpPersistsCompanyClosesMembershipAndReplaysWithoutDuplicates() {
        Fixture f = fixture(tenant.instanceCountryId());
        SeparationRequest request = request(f, true, UPDATED);
        http("create").body(request).post(PATH).then().statusCode(200)
            .body("accepted", is(true)).body("processingStatus", is("APPLIED"))
            .body("separationId", is(f.separationId)).body("correlationId", is(prefix));
        http("create").body(request).post(PATH).then().statusCode(200).body("processingStatus", is("APPLIED"));
        http("another-key").body(request).post(PATH).then().statusCode(200).body("processingStatus", is("DUPLICATE"));
        QuarkusTransaction.requiringNew().run(() -> {
            EmployeeSeparationEvent row = departure(f);
            assertEquals(1, count(f));
            assertEquals(f.companyId, row.companyId);
            assertEquals(f.employeeId, row.employeeId);
            assertTrue(row.dueToPointClosure);
            assertEquals("DISMISSAL", row.separationReason);
            assertEquals("INACTIVE", employee(f).employmentStatus);
            CompanyMembershipEntity membership = CompanyMembershipEntity.findById(f.membershipId);
            assertEquals(EXIT, membership.endsAt);
        });
        http("create").body(request(f, false, UPDATED)).post(PATH).then().statusCode(409)
            .body("code", is("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void legacyFirstWithoutEffectiveDateIsEnrichedInsteadOfDuplicated() {
        Fixture f = fixture(tenant.instanceCountryId());
        master.synchronize(legacy(f, null, UPDATED), prefix + ":legacy");
        http("detail").body(request(f, true, UPDATED.plusSeconds(1))).post(PATH).then().statusCode(200);
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(1, count(f));
            assertEquals(EXIT, departure(f).effectiveAt);
            assertEquals(f.separationId, departure(f).sourceSeparationId);
            assertTrue(departure(f).dueToPointClosure);
        });
    }

    @Test
    void newFirstThenLegacyWithoutEffectiveDateKeepsDhoClassificationAndSingleRow() {
        Fixture f = fixture(tenant.instanceCountryId());
        http("detail").body(request(f, true, UPDATED)).post(PATH).then().statusCode(200);
        master.synchronize(legacy(f, null, UPDATED.plusSeconds(1)), prefix + ":legacy");
        master.synchronize(legacy(f, EXIT, UPDATED.plusSeconds(2)), prefix + ":legacy2");
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(1, count(f));
            assertTrue(departure(f).dueToPointClosure);
            assertEquals(EXIT, departure(f).effectiveAt);
        });
    }

    @Test
    void lateHistoricalDepartureUsesOldCompanyAndPreservesRehire() {
        Fixture f = fixture(tenant.instanceCountryId());
        UUID newCompany = QuarkusTransaction.requiringNew().call(() -> {
            Company company = company(f.tenantId);
            CompanyMembershipEntity old = CompanyMembershipEntity.findById(f.membershipId);
            old.endsAt = EXIT;
            em.flush();
            membership(f.tenantId, f.employeeId, company.id, EXIT.plusSeconds(86400));
            EmployeeOperationalSnapshot employee = employee(f);
            employee.companyId = company.id;
            employee.updatedFromSourceAt = EXIT.plusSeconds(86400);
            return company.id;
        });
        master.synchronize(legacy(f, EXIT, EXIT.plusSeconds(172799)), prefix + ":legacy-history");
        http("history").body(request(f, false, EXIT.plusSeconds(172800))).post(PATH).then()
            .statusCode(200).body("processingStatus", is("HISTORICAL_RECORDED"));
        master.synchronize(legacy(f, EXIT, EXIT.plusSeconds(172801)), prefix + ":legacy-history-again");
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(1, count(f));
            assertEquals(f.companyId, departure(f).companyId);
            assertEquals(newCompany, employee(f).companyId);
            assertEquals("ACTIVE", employee(f).employmentStatus);
            assertEquals(1, CompanyMembershipEntity.count("instanceCountryId=?1 and employeeId=?2 and endsAt is null",
                f.tenantId, f.employeeId));
        });
    }

    @Test
    void correctsClassificationButIgnoresOlderVersionsAndRejectsDateChanges() {
        Fixture f = fixture(tenant.instanceCountryId());
        http("first").body(request(f, false, UPDATED)).post(PATH).then().statusCode(200);
        http("correction").body(request(f, true, UPDATED.plusSeconds(10))).post(PATH).then().statusCode(200);
        http("stale").body(request(f, false, UPDATED.plusSeconds(5))).post(PATH).then()
            .statusCode(200).body("processingStatus", is("STALE_IGNORED"));
        QuarkusTransaction.requiringNew().run(() -> { assertEquals(1, count(f)); assertTrue(departure(f).dueToPointClosure); });
        http("date-change").body(new SeparationRequest(f.personaId, f.separationId, "DISMISSAL", true,
            EXIT.minusSeconds(1), UPDATED.plusSeconds(20))).post(PATH).then().statusCode(409)
            .body("code", is("SEPARATION_DATE_CONFLICT"));
    }

    @Test
    void validatesAuthenticationHeadersRequiredFieldsDatesAndTenant() {
        Fixture f = fixture(tenant.instanceCountryId());
        SeparationRequest request = request(f, false, UPDATED);
        given().contentType("application/json").header("Authorization", "Bearer wrong-token")
            .body(request).post(PATH).then().statusCode(401);
        given().contentType("application/json").header("Authorization", "Bearer dho-local-test-token")
            .header("X-Correlation-Id", prefix).header("X-Interconnection-Id", "SIC_DHO_SGI_COM_0001_v001")
            .header("X-Contract-Version", "v1").header("Idempotency-Key", prefix + ":bad-header").body(request)
            .post(PATH).then().statusCode(400);
        http("missing-flag").body(new SeparationRequest(f.personaId, f.separationId, "DISMISSAL", null, EXIT, UPDATED))
            .post(PATH).then().statusCode(400).body("code", is("MISSING_POINT_CLOSURE_FLAG"));
        Instant future = Instant.now().plusSeconds(86400);
        http("future").body(new SeparationRequest(f.personaId, f.separationId, "DISMISSAL", false, future, future))
            .post(PATH).then().statusCode(400).body("code", is("FUTURE_SEPARATION_NOT_SUPPORTED"));
        Fixture foreign = fixture(UUID.randomUUID());
        http("foreign").body(request(foreign, false, UPDATED)).post(PATH).then().statusCode(404);
        QuarkusTransaction.requiringNew().run(() -> { assertEquals(0, count(f)); assertEquals("ACTIVE", employee(f).employmentStatus); });
    }

    @Test
    void missingHistoricalCompanyRollsBackWithoutDefaultCompany() {
        Fixture f = fixture(tenant.instanceCountryId());
        QuarkusTransaction.requiringNew().run(() -> {
            CompanyMembershipEntity.deleteById(f.membershipId);
            employee(f).updatedFromSourceAt = UPDATED;
        });
        http("no-company").body(request(f, false, UPDATED)).post(PATH).then().statusCode(409)
            .body("code", is("COMPANY_AT_SEPARATION_NOT_FOUND"));
        QuarkusTransaction.requiringNew().run(() -> { assertEquals(0, count(f)); assertEquals("ACTIVE", employee(f).employmentStatus); });
    }

    @Test
    void stableIdCannotIdentifyAnotherEmployee() {
        Fixture first = fixture(tenant.instanceCountryId());
        Fixture second = fixture(tenant.instanceCountryId());
        http("first-person").body(request(first, false, UPDATED)).post(PATH).then().statusCode(200);
        http("other-person").body(new SeparationRequest(second.personaId, first.separationId, "DISMISSAL", false, EXIT, UPDATED))
            .post(PATH).then().statusCode(409).body("code", is("SEPARATION_ID_REUSED"));
    }

    @Test
    void concurrentLegacyAndNewDeliveryCreateOnlyOneDeparture() throws Exception {
        Fixture f = fixture(tenant.instanceCountryId());
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> old = executor.submit(() -> master.synchronize(legacy(f, EXIT, UPDATED), prefix + ":legacy"));
            Future<?> detail = executor.submit(() -> service.receive(request(f, true, UPDATED.plusSeconds(1)), prefix + ":detail"));
            old.get(30, TimeUnit.SECONDS);
            detail.get(30, TimeUnit.SECONDS);
        }
        QuarkusTransaction.requiringNew().run(() -> { assertEquals(1, count(f)); assertTrue(departure(f).dueToPointClosure); });
    }

    @Test
    void dashboardExcludesDismissalsDueToClosureAndIncludesThemAfterCorrection() {
        Fixture f = fixture(tenant.instanceCountryId());
        http("closure").body(request(f, true, UPDATED)).post(PATH).then().statusCode(200);
        dashboard(f).get("/api/dashboard/personnel-rotation").then().statusCode(200)
            .body("dismissals", is(0)).body("pointClosureExclusions", is(1));
        http("ordinary-dismissal").body(request(f, false, UPDATED.plusSeconds(1))).post(PATH).then().statusCode(200);
        dashboard(f).get("/api/dashboard/personnel-rotation").then().statusCode(200)
            .body("dismissals", is(1)).body("pointClosureExclusions", is(0));
    }

    @Test
    void inactivationReleasesFutureAssignmentsAndPreservesPastPlanning() {
        Fixture f = fixture(tenant.instanceCountryId());
        UUID[] assignments = QuarkusTransaction.requiringNew().call(() -> {
            CoordinationPost post = new CoordinationPost();
            post.instanceCountryId = f.tenantId; post.companyId = f.companyId;
            post.code = "SEP-TEST"; post.name = "Monitoreo pruebas"; post.postType = "MONITORING";
            post.format = "12/7"; post.rotation = "6-2"; post.shiftStartTime = LocalTime.of(6, 0);
            post.dayMask = 127; post.status = "ACTIVE"; post.updatedByUsername = "TEST"; post.persist();
            coordinationPosts.add(post.id);
            AssignmentPlanEntity plan = new AssignmentPlanEntity();
            plan.instanceCountryId = f.tenantId; plan.companyId = f.companyId;
            plan.weekStart = LocalDate.of(2026, 2, 2); plan.status = "DRAFT"; plan.persist();
            plans.add(plan.id);
            return new UUID[]{assignment(f, plan.id, post.id, EXIT.minusSeconds(86400)),
                assignment(f, plan.id, post.id, Instant.now().plusSeconds(86400))};
        });
        http("release").body(request(f, false, UPDATED)).post(PATH).then().statusCode(200);
        QuarkusTransaction.requiringNew().run(() -> {
            OperationalAssignmentEntity past = OperationalAssignmentEntity.findById(assignments[0]);
            OperationalAssignmentEntity future = OperationalAssignmentEntity.findById(assignments[1]);
            assertEquals("ASSIGNED", past.status);
            assertEquals("REMOVED", future.status);
        });
    }

    private RequestSpecification dashboard(Fixture f) {
        String token = TestIdentTokenVerifier.token(Map.of("sub", "separation-dashboard-test", "aud", "SGI_COM",
            "token_use", "access", "exp", Instant.now().plusSeconds(600).getEpochSecond(),
            "groups", List.of("PRESIDENTE"), "persona_id", "999001",
            "active_instance_country_id", f.tenantId.toString()));
        return given().header("Authorization", "Bearer " + token).queryParam("companyId", f.companyId)
            .queryParam("weekStart", "2026-01-26").queryParam("period", "7d");
    }

    @Test
    void employeeEventsPersistsDetailsAndDeduplicatesAcrossBothRoutes() {
        Fixture f = fixture(tenant.instanceCountryId());
        var payload = detailedMaster(f, false, UPDATED);
        employeeHttp("master").body(payload).post("/api/v1/inbound/sic-rrhh/employee-events").then()
            .statusCode(200).body("accepted", is(true)).body("correlationId", is(prefix));
        employeeHttp("master").body(payload).post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(200);
        employeeHttp("master-retry").body(payload).post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(200);
        employeeHttp("master").body(detailedMaster(f, true, UPDATED))
            .post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(409);
        http("dedicated-retry").body(request(f, false, UPDATED)).post(PATH).then()
            .statusCode(200).body("processingStatus", is("DUPLICATE"));
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(1, count(f));
            assertEquals(f.companyId, departure(f).companyId);
            assertEquals(f.separationId, departure(f).sourceSeparationId);
            assertFalse(departure(f).dueToPointClosure);
            assertEquals("INACTIVE", employee(f).employmentStatus);
            CompanyMembershipEntity membership = CompanyMembershipEntity.findById(f.membershipId);
            assertEquals(EXIT, membership.endsAt);
        });
    }

    @Test
    void employeeEventsEnrichesLegacyAndCorrectsDedicatedDepartureWithoutDuplicates() {
        Fixture f = fixture(tenant.instanceCountryId());
        master.synchronize(legacy(f, null, UPDATED), prefix + ":legacy");
        master.synchronize(detailedMaster(f, false, UPDATED.plusSeconds(1)), prefix + ":enrich");
        http("dedicated").body(request(f, true, UPDATED.plusSeconds(3))).post(PATH).then().statusCode(200);
        master.synchronize(detailedMaster(f, false, UPDATED.plusSeconds(2)), prefix + ":stale");
        QuarkusTransaction.requiringNew().run(() -> assertTrue(departure(f).dueToPointClosure));
        master.synchronize(detailedMaster(f, false, UPDATED.plusSeconds(4)), prefix + ":correction");
        master.synchronize(legacy(f, EXIT, UPDATED.plusSeconds(5)), prefix + ":legacy-retry");
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(1, count(f));
            assertFalse(departure(f).dueToPointClosure);
            assertEquals(EXIT, departure(f).effectiveAt);
        });
    }

    @Test
    void employeeEventsHistoricalDetailsPreserveRehiredEmployeeAndProfile() {
        Fixture f = fixture(tenant.instanceCountryId());
        UUID newCompany = QuarkusTransaction.requiringNew().call(() -> {
            Company company = company(f.tenantId);
            CompanyMembershipEntity old = CompanyMembershipEntity.findById(f.membershipId);
            old.endsAt = EXIT;
            em.flush();
            membership(f.tenantId, f.employeeId, company.id, EXIT.plusSeconds(86400));
            EmployeeOperationalSnapshot employee = employee(f);
            employee.companyId = company.id;
            employee.fullName = "Empleado Reingresado";
            employee.updatedFromSourceAt = EXIT.plusSeconds(86400);
            return company.id;
        });
        master.synchronize(detailedMaster(f, true, EXIT.plusSeconds(172800)), prefix + ":history");
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(1, count(f));
            assertEquals(f.companyId, departure(f).companyId);
            assertEquals(newCompany, employee(f).companyId);
            assertEquals("ACTIVE", employee(f).employmentStatus);
            assertEquals("Empleado Reingresado", employee(f).fullName);
        });
    }

    @Test
    void employeeEventsRejectsPartialDetailsActiveStatusAndMissingDateAtomically() {
        Fixture f = fixture(tenant.instanceCountryId());
        var payload = detailedMaster(f, false, UPDATED);
        employeeHttp("missing-flag").body(detailedMaster(f, null, UPDATED))
            .post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(400);
        Map<String, Object> invalid = new HashMap<>(Map.of("personaId", f.personaId,
            "fullName", payload.fullName(), "roleCode", "AGENTE", "employmentStatus", "ACTIVE",
            "updatedFromSourceAt", UPDATED.toString(), "separationId", f.separationId,
            "dueToPointClosure", false, "separationReason", "DISMISSAL", "separationEffectiveAt", EXIT.toString()));
        employeeHttp("active").body(invalid).post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(400);
        invalid.put("employmentStatus", "INACTIVE");
        invalid.remove("separationEffectiveAt");
        employeeHttp("missing-date").body(invalid).post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(400);
        invalid.put("separationEffectiveAt", EXIT.toString());
        invalid.remove("separationId");
        employeeHttp("missing-id").body(invalid).post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(400);
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(0, count(f));
            assertEquals("ACTIVE", employee(f).employmentStatus);
            CompanyMembershipEntity membership = CompanyMembershipEntity.findById(f.membershipId);
            assertNull(membership.endsAt);
        });
    }

    @Test
    void concurrentDetailedEmployeeEventsAndDedicatedDeliveryShareBusinessLocks() throws Exception {
        Fixture f = fixture(tenant.instanceCountryId());
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> first = executor.submit(() -> master.synchronize(detailedMaster(f, true, UPDATED), prefix + ":master"));
            Future<?> second = executor.submit(() -> service.receive(request(f, true, UPDATED.plusSeconds(1)), prefix + ":detail"));
            first.get(30, TimeUnit.SECONDS);
            second.get(30, TimeUnit.SECONDS);
        }
        QuarkusTransaction.requiringNew().run(() -> { assertEquals(1, count(f)); assertTrue(departure(f).dueToPointClosure); });
    }

    @Test
    void employeeEventsCompanyMismatchRollsBackDepartureAndMembershipChanges() {
        Fixture f = fixture(tenant.instanceCountryId());
        Fixture other = fixture(tenant.instanceCountryId());
        String otherCode = QuarkusTransaction.requiringNew().call(() -> {
            Company company = Company.findById(other.companyId);
            return company.code;
        });
        var payload = new RrhhEmployeeEventResource.EmployeeEventRequest(null, f.personaId, null,
            "Empleado Prueba Baja", "AGENTE", "INACTIVE", UPDATED, null, otherCode,
            "DISMISSAL", EXIT, null, null, null, f.separationId, false);
        employeeHttp("wrong-company").body(payload).post("/api/v1/inbound/sic-rrhh/employee-events").then().statusCode(400);
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(0, count(f));
            assertEquals("ACTIVE", employee(f).employmentStatus);
            CompanyMembershipEntity membership = CompanyMembershipEntity.findById(f.membershipId);
            assertNull(membership.endsAt);
            assertEquals(0, RrhhEmployeeEventReceipt.count("instanceCountryId=?1 and idempotencyKey=?2",
                f.tenantId, prefix + ":wrong-company"));
        });
    }

    private RequestSpecification employeeHttp(String key) {
        return given().contentType("application/json").header("Authorization", "Bearer dho-local-test-token")
            .header("X-Correlation-Id", prefix).header("X-Interconnection-Id", "SIC_DHO_SGI_COM_0001_v001")
            .header("X-Contract-Version", "v1").header("Idempotency-Key", prefix + ":" + key);
    }

    private RrhhEmployeeEventResource.EmployeeEventRequest detailedMaster(Fixture f, Boolean closure, Instant updatedAt) {
        return new RrhhEmployeeEventResource.EmployeeEventRequest(null, f.personaId, null,
            "Empleado Prueba Baja", "AGENTE", "INACTIVE", updatedAt, null, null,
            "DISMISSAL", EXIT, null, null, null, f.separationId, closure);
    }

    private UUID assignment(Fixture f, UUID planId, UUID postId, Instant start) {
        ShiftOccurrenceEntity shift = new ShiftOccurrenceEntity();
        shift.instanceCountryId = f.tenantId; shift.coordinationPostId = postId;
        shift.startsAt = start; shift.endsAt = start.plusSeconds(43200); shift.required = true;
        shift.localDate = LocalDate.ofInstant(start, ZoneId.of("America/Guayaquil"));
        shift.shiftCode = "DAY"; shift.shiftName = "Diurno"; shift.persist(); shifts.add(shift.id);
        OperationalAssignmentEntity row = new OperationalAssignmentEntity();
        row.instanceCountryId = f.tenantId; row.assignmentPlanId = planId; row.shiftOccurrenceId = shift.id;
        row.employeeId = f.employeeId; row.status = "ASSIGNED"; row.persist(); return row.id;
    }

    private RequestSpecification http(String key) {
        return given().contentType("application/json").header("Authorization", "Bearer dho-local-test-token")
            .header("X-Correlation-Id", prefix).header("X-Interconnection-Id", "SIC_DHO_SGI_COM_0005_v001")
            .header("X-Contract-Version", "v1").header("Idempotency-Key", prefix + ":" + key);
    }

    private SeparationRequest request(Fixture f, boolean closure, Instant updatedAt) {
        return new SeparationRequest(f.personaId, f.separationId, "DISMISSAL", closure, EXIT, updatedAt);
    }

    private RrhhEmployeeEventResource.EmployeeEventRequest legacy(Fixture f, Instant effectiveAt, Instant updatedAt) {
        return new RrhhEmployeeEventResource.EmployeeEventRequest(null, f.personaId, null,
            "Empleado Prueba Baja", "AGENTE", "INACTIVE", updatedAt, null, null,
            "DISMISSAL", effectiveAt, null, null, null, null, null);
    }

    private Fixture fixture(UUID tenantId) {
        Fixture f = QuarkusTransaction.requiringNew().call(() -> {
            Company company = company(tenantId);
            long personaId = 9_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode());
            EmployeeOperationalSnapshot employee = new EmployeeOperationalSnapshot();
            employee.instanceCountryId = tenantId;
            employee.employeeId = master.internalEmployeeId(tenantId, personaId);
            employee.personaId = personaId;
            employee.companyId = company.id;
            employee.fullName = "Empleado Prueba Baja";
            employee.roleCode = "AGENTE";
            employee.employmentStatus = "ACTIVE";
            employee.updatedFromSourceAt = START;
            employee.persist();
            CompanyMembershipEntity membership = membership(tenantId, employee.employeeId, company.id, START);
            return new Fixture(tenantId, company.id, employee.employeeId, personaId, membership.id, prefix + ":" + personaId);
        });
        fixtures.add(f);
        return f;
    }

    private Company company(UUID tenantId) {
        Company company = new Company();
        company.instanceCountryId = tenantId;
        company.code = "SEP-" + UUID.randomUUID().toString().substring(0, 8);
        company.name = "Compañía prueba baja " + company.code;
        company.status = "ACTIVE";
        company.sourceSystem = "TEST";
        company.companyType = "OPERATIONAL";
        company.versionNumber = 1;
        company.persist();
        return company;
    }

    private CompanyMembershipEntity membership(UUID tenantId, UUID employeeId, UUID companyId, Instant start) {
        CompanyMembershipEntity row = new CompanyMembershipEntity();
        row.instanceCountryId = tenantId;
        row.employeeId = employeeId;
        row.companyId = companyId;
        row.membershipType = "PRIMARY";
        row.roleCode = "AGENTE";
        row.startsAt = start;
        row.persist();
        return row;
    }

    private EmployeeOperationalSnapshot employee(Fixture f) {
        return EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2", f.tenantId, f.employeeId).firstResult();
    }
    private EmployeeSeparationEvent departure(Fixture f) {
        return EmployeeSeparationEvent.find("instanceCountryId=?1 and employeeId=?2", f.tenantId, f.employeeId).firstResult();
    }
    private long count(Fixture f) {
        return EmployeeSeparationEvent.count("instanceCountryId=?1 and employeeId=?2", f.tenantId, f.employeeId);
    }

    @AfterEach
    void cleanup() {
        QuarkusTransaction.requiringNew().run(() -> {
            DhoEmployeeSeparationReceipt.delete("idempotencyKey like ?1", prefix + ":%");
            RrhhEmployeeEventReceipt.delete("idempotencyKey like ?1", prefix + ":%");
            for (UUID planId : plans) {
                AssignmentEventEntity.delete("assignmentPlanId=?1", planId);
                OperationalAssignmentEntity.delete("assignmentPlanId=?1", planId);
            }
            for (UUID shiftId : shifts) ShiftOccurrenceEntity.deleteById(shiftId);
            for (UUID planId : plans) AssignmentPlanEntity.deleteById(planId);
            for (UUID postId : coordinationPosts) CoordinationPost.deleteById(postId);
            for (Fixture f : fixtures) {
                EmployeeSeparationEvent.delete("instanceCountryId=?1 and employeeId=?2", f.tenantId, f.employeeId);
                List<CompanyMembershipEntity> memberships = CompanyMembershipEntity.list(
                    "instanceCountryId=?1 and employeeId=?2", f.tenantId, f.employeeId);
                Set<UUID> companies = new HashSet<>();
                companies.add(f.companyId);
                memberships.forEach(m -> companies.add(m.companyId));
                CompanyMembershipEntity.delete("instanceCountryId=?1 and employeeId=?2", f.tenantId, f.employeeId);
                EmployeeOperationalSnapshot.delete("instanceCountryId=?1 and employeeId=?2", f.tenantId, f.employeeId);
                for (UUID companyId : companies) Company.deleteById(companyId);
            }
        });
    }

    private record Fixture(UUID tenantId, UUID companyId, UUID employeeId, long personaId,
                           UUID membershipId, String separationId) {}
}
