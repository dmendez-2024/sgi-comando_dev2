package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Consulta real sobre tablas temporales PostgreSQL: no altera datos de desarrollo. */
@QuarkusTest
@TestProfile(ProgrammedAbsenceCollaboratorsTest.Profile.class)
class ProgrammedAbsenceCollaboratorsTest {
    public static class Profile implements QuarkusTestProfile {
        @Override public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.scheduler.enabled", "false", "sgi.smc.enabled", "false",
                "sgi.ident.publish-roles.enabled", "false", "sgi.core.catalog-base-url", "http://127.0.0.1:1",
                "sgi.interconnections.core-resolver-url", "http://127.0.0.1:1");
        }
    }

    @Inject EntityManager em;
    @Inject ProgrammedAbsenceCollaborators query;
    private final UUID tenant = UUID.randomUUID(), point = UUID.randomUUID(), post = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-11T17:00:00Z");

    private void tables() {
        em.createNativeQuery("create temp table post(id uuid,instance_country_id uuid,point_id uuid,name text) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table assignment_plan(id uuid,instance_country_id uuid,status text) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table shift_occurrence(id uuid,instance_country_id uuid,post_id uuid,starts_at timestamptz,coordination_post_id uuid) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table operational_assignment(id uuid,instance_country_id uuid,assignment_plan_id uuid,shift_occurrence_id uuid,employee_id uuid,actual_employee_id uuid,status text) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table employee_operational_snapshot(instance_country_id uuid,employee_id uuid,full_name text,role_code text) on commit drop").executeUpdate();
        addPost(tenant, point, post, "Garita");
    }

    private void addPost(UUID t, UUID p, UUID po, String name) {
        em.createNativeQuery("insert into post values(:id,:tenant,:point,:name)")
            .setParameter("id", po).setParameter("tenant", t).setParameter("point", p).setParameter("name", name).executeUpdate();
    }

    private void assignment(UUID t, UUID po, UUID employee, UUID effective, Instant starts, String planStatus, String status) {
        UUID plan = UUID.randomUUID(), shift = UUID.randomUUID();
        em.createNativeQuery("insert into assignment_plan values(:id,:tenant,:status)")
            .setParameter("id", plan).setParameter("tenant", t).setParameter("status", planStatus).executeUpdate();
        em.createNativeQuery("insert into shift_occurrence(id,instance_country_id,post_id,starts_at) values(:id,:tenant,:post,:starts)")
            .setParameter("id", shift).setParameter("tenant", t).setParameter("post", po).setParameter("starts", starts).executeUpdate();
        em.createNativeQuery("insert into operational_assignment values(:id,:tenant,:plan,:shift,:employee,:effective,:status)")
            .setParameter("id", UUID.randomUUID()).setParameter("tenant", t).setParameter("plan", plan)
            .setParameter("shift", shift).setParameter("employee", employee).setParameter("effective", effective)
            .setParameter("status", status).executeUpdate();
    }

    @Test void excludesPastPresentDraftClosedRemovedUnassignedAndOutsideWindow() {
        QuarkusTransaction.requiringNew().run(() -> {
            tables();
            assignment(tenant, post, UUID.randomUUID(), null, now.minusSeconds(1), "PUBLISHED", "ASSIGNED");
            assignment(tenant, post, UUID.randomUUID(), null, now, "PUBLISHED", "ASSIGNED");
            assignment(tenant, post, UUID.randomUUID(), null, now.plusSeconds(1), "DRAFT", "ASSIGNED");
            assignment(tenant, post, UUID.randomUUID(), null, now.plusSeconds(1), "CLOSED", "ASSIGNED");
            assignment(tenant, post, UUID.randomUUID(), null, now.plusSeconds(1), "PUBLISHED", "REMOVED");
            assignment(tenant, post, null, null, now.plusSeconds(1), "PUBLISHED", "ASSIGNED");
            assignment(tenant, post, UUID.randomUUID(), null, now.plus(Duration.ofDays(14)).plusSeconds(1), "PUBLISHED", "ASSIGNED");
            UUID first = UUID.randomUUID(), boundary = UUID.randomUUID();
            assignment(tenant, post, first, null, now.plusSeconds(1), "PUBLISHED", "ASSIGNED");
            assignment(tenant, post, boundary, null, now.plus(Duration.ofDays(14)), "PUBLISHED", "ASSIGNED");
            List<OperationResource.CollaboratorRow> rows = query.list(tenant, point, now);
            assertEquals(List.of(first, boundary), rows.stream().map(OperationResource.CollaboratorRow::employeeId).toList());
            assertTrue(rows.stream().allMatch(r -> r.source().equals("UPCOMING_SHIFT")));
        });
    }

    @Test void selectsNearestAcrossPostsAndUsesEffectiveEmployeeAndProfile() {
        QuarkusTransaction.requiringNew().run(() -> {
            tables();
            UUID otherPost = UUID.randomUUID(), original = UUID.randomUUID(), effective = UUID.randomUUID();
            addPost(tenant, point, otherPost, "Acceso principal");
            em.createNativeQuery("insert into employee_operational_snapshot values(:tenant,:employee,'Ana Ejemplo','AGENTE_SEGURIDAD')")
                .setParameter("tenant", tenant).setParameter("employee", effective).executeUpdate();
            assignment(tenant, post, effective, null, now.plusSeconds(500), "PUBLISHED", "ASSIGNED");
            assignment(tenant, otherPost, original, effective, now.plusSeconds(100), "PUBLISHED", "ASSIGNED");
            assignment(tenant, post, effective, null, now.plusSeconds(300), "PUBLISHED", "ASSIGNED");
            var rows = query.list(tenant, point, now);
            assertEquals(1, rows.size());
            assertEquals(effective, rows.getFirst().employeeId());
            assertEquals(now.plusSeconds(100), rows.getFirst().lastAt());
            assertEquals("Acceso principal", rows.getFirst().postName());
            assertEquals("Ana Ejemplo", rows.getFirst().fullName());
            assertEquals("AGENTE_SEGURIDAD", rows.getFirst().roleCode());
        });
    }

    @Test void listsOnlyThePeopleOfTheCoordinationPost() {
        QuarkusTransaction.requiringNew().run(() -> {
            tables();
            em.createNativeQuery("create temp table coordination_post(id uuid,instance_country_id uuid,name text) on commit drop").executeUpdate();
            UUID supervision = UUID.randomUUID(), monitoring = UUID.randomUUID(), supervisor = UUID.randomUUID(), monitor = UUID.randomUUID();
            for (UUID id : List.of(supervision, monitoring))
                em.createNativeQuery("insert into coordination_post values(:id,:tenant,'Puesto')").setParameter("id", id).setParameter("tenant", tenant).executeUpdate();
            assignment(tenant, supervision, supervisor, null, now.plusSeconds(60), "PUBLISHED", "ASSIGNED");
            assignment(tenant, monitoring, monitor, null, now.plusSeconds(60), "PUBLISHED", "ASSIGNED");
            em.createNativeQuery("update shift_occurrence set coordination_post_id=post_id, post_id=null").executeUpdate();
            assignment(tenant, post, UUID.randomUUID(), null, now.plusSeconds(60), "PUBLISHED", "ASSIGNED");
            assertEquals(List.of(supervisor), query.listCoordination(tenant, supervision, now).stream().map(OperationResource.CollaboratorRow::employeeId).toList());
            assertEquals(List.of(monitor), query.listCoordination(tenant, monitoring, now).stream().map(OperationResource.CollaboratorRow::employeeId).toList());
            assertTrue(query.listCoordination(UUID.randomUUID(), monitoring, now).isEmpty());
            assertEquals(1, query.list(tenant, point, now).size(), "La consulta del Punto no trae Puestos de Coordinación");
        });
    }

    @Test void isolatesPointAndTenantAndReturnsEmptyWhenNoneQualify() {
        QuarkusTransaction.requiringNew().run(() -> {
            tables();
            UUID otherPost = UUID.randomUUID(), otherTenant = UUID.randomUUID();
            addPost(tenant, UUID.randomUUID(), otherPost, "Otro Punto");
            assignment(tenant, otherPost, UUID.randomUUID(), null, now.plusSeconds(1), "PUBLISHED", "ASSIGNED");
            UUID foreignPost = UUID.randomUUID();
            addPost(otherTenant, point, foreignPost, "Otra instancia");
            assignment(otherTenant, foreignPost, UUID.randomUUID(), null, now.plusSeconds(1), "PUBLISHED", "ASSIGNED");
            assertTrue(query.list(tenant, point, now).isEmpty());
        });
    }

    @Test void endpointChecksPointTenantAndCompanyScopeBeforeReadingAssignments() {
        QuarkusTransaction.requiringNew().run(() -> {
            em.createNativeQuery("create temp table point as select * from public.point with no data").executeUpdate();
            UUID company = UUID.randomUUID();
            em.createNativeQuery("insert into point(id,instance_country_id,company_id) values(:id,:tenant,:company)")
                .setParameter("id", point).setParameter("tenant", tenant).setParameter("company", company).executeUpdate();
            OperationResource resource = new OperationResource();
            resource.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
            resource.scope = new OperationalScopeService() {
                @Override public void requireCompany(UUID id) { assertEquals(company, id); throw new ForbiddenException(); }
            };
            assertThrows(NotFoundException.class, () -> resource.programmedAbsenceOptions(UUID.randomUUID()));
            assertThrows(ForbiddenException.class, () -> resource.programmedAbsenceOptions(point));
            resource.scope = new OperationalScopeService() { @Override public void requireCompany(UUID id) { assertEquals(company, id); } };
            resource.programmedAbsenceCollaborators = new ProgrammedAbsenceCollaborators() {
                @Override public List<OperationResource.CollaboratorRow> list(UUID t, UUID p, Instant at) {
                    assertEquals(tenant, t); assertEquals(point, p); return List.of();
                }
            };
            assertTrue(resource.programmedAbsenceOptions(point).isEmpty());
            em.createNativeQuery("drop table point").executeUpdate();
        });
    }
}
