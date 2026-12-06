package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Consultas de turno y destinatarios contra Postgres real. Tablas temporales (solo de esta conexión, se borran al
 * confirmar) tapan a las reales: no se tocan catálogos UAT.
 */
@QuarkusTest
class CommunicationShiftsQueryTest {
    @Inject EntityManager em;
    @Inject CommunicationShifts shifts;
    @Inject CommunicationRecipients recipients;

    final UUID tenant = UUID.randomUUID(), company = UUID.randomUUID(), client = UUID.randomUUID(), service = UUID.randomUUID();
    final UUID point = UUID.randomUUID(), otherPoint = UUID.randomUUID(), post = UUID.randomUUID(), coordination = UUID.randomUUID(), route = UUID.randomUUID();
    final UUID onShift = UUID.randomUUID(), nextShift = UUID.randomUUID(), noShift = UUID.randomUUID(), supervisor = UUID.randomUUID();
    final UUID monitor = UUID.randomUUID(), coordinator = UUID.randomUUID(), assistant = UUID.randomUUID(), inactive = UUID.randomUUID(), draftOnly = UUID.randomUUID();
    final UUID published = UUID.randomUUID(), draft = UUID.randomUUID();
    final UUID otherCompany = UUID.randomUUID(), otherAgent = UUID.randomUUID();

    @Test void turnoDeAgenteYSupervisorYFiltrosDeDestinatarios() {
        QuarkusTransaction.requiringNew().run(() -> {
            schema();
            Instant now = Instant.now();
            employee(onShift, 1L, "Ana Agente", "Agente de Seguridad", "ACTIVE");
            employee(nextShift, 2L, "Bruno Agente", "Agente de Seguridad", "ACTIVE");
            employee(noShift, null, "Carla Agente", "Agente de Seguridad", "ACTIVE");
            employee(supervisor, 4L, "Diego Supervisor", "Supervisor de Seguridad", "ACTIVE");
            employee(monitor, 5L, "Eva Monitor", "Monitor", "ACTIVE");
            employee(coordinator, 8L, "Iván Coordinador", "Coordinador de Compañía", "ACTIVE");
            employee(assistant, 10L, "Julia Asistente", "Asistente de Coordinación", "ACTIVE");
            employee(inactive, 6L, "Fede Agente", "Agente de Seguridad", "INACTIVE");
            employee(draftOnly, 7L, "Gina Agente", "Agente de Seguridad", "ACTIVE");
            shift(onShift, published, post, null, now.minus(Duration.ofHours(2)), now.plus(Duration.ofHours(6)));
            shift(nextShift, published, post, null, now.plus(Duration.ofHours(5)), now.plus(Duration.ofHours(17)));
            shift(nextShift, published, post, null, now.minus(Duration.ofDays(2)), now.minus(Duration.ofDays(2)).plus(Duration.ofHours(12)));
            shift(supervisor, published, null, coordination, now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(11)));
            shift(draftOnly, draft, post, null, now.minus(Duration.ofHours(1)), now.plus(Duration.ofHours(11)));

            var refs = shifts.references(tenant, List.of(onShift, nextShift, noShift, supervisor, draftOnly), now);
            assertTrue(refs.get(onShift).onShift());
            assertEquals(post, refs.get(onShift).postId());
            assertEquals(client, refs.get(onShift).clientId());
            assertFalse(refs.get(nextShift).onShift(), "El próximo turno gana al último, pero no está en turno");
            assertTrue(refs.get(nextShift).startsAt().isAfter(now));
            assertTrue(refs.get(supervisor).onShift());
            assertTrue(refs.get(supervisor).coordination());
            assertEquals(route, refs.get(supervisor).routeId(), "Sin ruta fijada en el turno se toma la activa del puesto");
            assertEquals("Supervisión Norte", refs.get(supervisor).coordinationPostName());
            assertNull(refs.get(noShift));
            assertNull(refs.get(draftOnly), "Un plan en borrador no es turno");
            assertTrue(shifts.onShift(tenant, supervisor, now));
            assertFalse(shifts.onShift(tenant, nextShift, now));
            assertFalse(shifts.onShift(tenant, draftOnly, now));

            var all = recipients.list(tenant, company, CommunicationRecipients.Filter.none(), now);
            assertEquals(Set.of(onShift, nextShift, noShift, supervisor, draftOnly, monitor, coordinator), ids(all),
                "Agentes, supervisores, monitores y coordinadores activos; no el Asistente");
            assertTrue(all.get(0).onShift() && all.get(1).onShift(), "En turno primero");
            var sup = all.stream().filter(r -> r.employeeId().equals(supervisor)).findFirst().orElseThrow();
            assertTrue(sup.supervisor());
            assertEquals("Supervisión Norte", sup.coordinationPostName());
            assertEquals(CommunicationShifts.ON_SHIFT, sup.shiftStatus());
            assertFalse(all.stream().filter(r -> r.employeeId().equals(noShift)).findFirst().orElseThrow().reachable());
            for (UUID id : List.of(monitor, coordinator)) {
                var r = all.stream().filter(x -> x.employeeId().equals(id)).findFirst().orElseThrow();
                assertFalse(r.supervisor(), "Monitor y Coordinador no son supervisores");
                assertEquals(CommunicationShifts.OFF_SHIFT, r.shiftStatus(), "Sin turno: fuera de turno");
            }

            assertEquals(Set.of(onShift, nextShift, supervisor), ids(recipients.list(tenant, company,
                new CommunicationRecipients.Filter(null, point, null, "ALL", null), now)), "El supervisor entra si su ruta cubre el punto");
            assertTrue(recipients.list(tenant, company, new CommunicationRecipients.Filter(null, otherPoint, null, "ALL", null), now).isEmpty(),
                "Nadie en Garita Sur y la ruta del supervisor no la cubre");
            assertEquals(Set.of(onShift, nextShift), ids(recipients.list(tenant, company,
                new CommunicationRecipients.Filter(null, null, post, "ALL", null), now)), "Con filtro de puesto no entra el supervisor");
            assertEquals(Set.of(onShift, nextShift, supervisor), ids(recipients.list(tenant, company,
                new CommunicationRecipients.Filter(client, null, null, "ALL", null), now)));
            assertEquals(Set.of(onShift, supervisor), ids(recipients.list(tenant, company,
                new CommunicationRecipients.Filter(null, null, null, "ON", null), now)));
            assertEquals(Set.of(onShift), ids(recipients.list(tenant, company,
                new CommunicationRecipients.Filter(null, null, null, "ALL", "ana agénte"), now)), "Búsqueda sin tildes ni mayúsculas");

            CommunicationResource web = new CommunicationResource();
            web.em = em;
            web.recipients = recipients;
            web.config = new CommunicationConfig() { public boolean enabled() { return true; } };
            web.tenant = new TenantContext() { public UUID instanceCountryId() { return tenant; } };
            web.scope = new OperationalScopeService() {
                public Set<UUID> allowedCompanyIdsForCompanyRoles() { return Set.of(company, otherCompany); }
                public void requireCompanyForCompanyRoles(UUID id) { assertTrue(Set.of(company, otherCompany).contains(id)); }
            };

            // Sin compañía: todos los agentes y supervisores de las compañías del alcance, con su compañía.
            exec("insert into company values (?1,?2,'Otra Compañía S.A.')", otherCompany, tenant);
            exec("insert into employee_operational_snapshot values (?1,9,'Hugo Otro Agente','Agente de Seguridad',?2,?3,'ACTIVE',now())", otherAgent, tenant, otherCompany);
            var everyone = web.recipients(null, null, null, null, null, null);
            Set<UUID> everyoneIds = new HashSet<>();
            everyone.forEach(r -> everyoneIds.add(r.employeeId()));
            assertEquals(Set.of(onShift, nextShift, noShift, supervisor, draftOnly, monitor, coordinator, otherAgent), everyoneIds);
            assertEquals("Otra Compañía S.A.", everyone.stream().filter(r -> r.employeeId().equals(otherAgent)).findFirst().orElseThrow().companyName());
            assertEquals(company, everyone.stream().filter(r -> r.employeeId().equals(onShift)).findFirst().orElseThrow().companyId());
            assertEquals(Set.of(otherAgent), new HashSet<>(web.recipients(otherCompany, null, null, null, null, null).stream()
                .map(CommunicationResource.RecipientView::employeeId).toList()), "Con compañía, solo esa");
            assertEquals(2, web.recipients(null, null, null, null, null, "ON").size(), "Los filtros siguen aplicando sin compañía");
            var filters = web.filters(company);
            assertEquals(Set.of(company, otherCompany), new HashSet<>(filters.companies().stream().map(CommunicationResource.Option::id).toList()));
            assertEquals(client, filters.clients().getFirst().id());
            assertEquals(client, filters.points().stream().filter(o -> o.id().equals(point)).findFirst().orElseThrow().parentId());
            assertEquals(point, filters.posts().getFirst().parentId());
        });
    }

    private static Set<UUID> ids(List<CommunicationRecipients.Recipient> list) {
        Set<UUID> out = new HashSet<>();
        list.forEach(r -> out.add(r.employeeId()));
        return out;
    }

    private void schema() {
        for (String ddl : List.of(
            "create temporary table employee_operational_snapshot(employee_id uuid,persona_id bigint,full_name text,role_code text,instance_country_id uuid,company_id uuid,employment_status text,updated_from_source_at timestamptz) on commit drop",
            "create temporary table assignment_plan(id uuid,instance_country_id uuid,status text) on commit drop",
            "create temporary table shift_occurrence(id uuid,instance_country_id uuid,post_id uuid,coordination_post_id uuid,supervision_route_id uuid,starts_at timestamptz,ends_at timestamptz) on commit drop",
            "create temporary table operational_assignment(id uuid,instance_country_id uuid,assignment_plan_id uuid,shift_occurrence_id uuid,employee_id uuid,actual_employee_id uuid,status text) on commit drop",
            "create temporary table company(id uuid,instance_country_id uuid,name text) on commit drop",
            "create temporary table client(id uuid,instance_country_id uuid,name text) on commit drop",
            "create temporary table service(id uuid,instance_country_id uuid,client_id uuid) on commit drop",
            "create temporary table point(id uuid,instance_country_id uuid,name text,service_id uuid,company_id uuid) on commit drop",
            "create temporary table post(id uuid,instance_country_id uuid,point_id uuid,name text) on commit drop",
            "create temporary table coordination_post(id uuid,instance_country_id uuid,name text,company_id uuid) on commit drop",
            "create temporary table supervision_route(id uuid,instance_country_id uuid,coordination_post_id uuid,status text,version_no int) on commit drop",
            "create temporary table supervision_route_point(route_id uuid,point_id uuid,instance_country_id uuid) on commit drop"))
            em.createNativeQuery(ddl).executeUpdate();
        exec("insert into assignment_plan values (?1,?2,'PUBLISHED'),(?3,?2,'DRAFT')", published, tenant, draft);
        exec("insert into company values (?1,?2,'Acero Caribe S.A.')", company, tenant);
        exec("insert into client values (?1,?2,'Cliente Uno')", client, tenant);
        exec("insert into service values (?1,?2,?3)", service, tenant, client);
        exec("insert into point values (?1,?2,'Acceso Principal',?3,?4),(?5,?2,'Garita Sur',?3,?4)", point, tenant, service, company, otherPoint);
        exec("insert into post values (?1,?2,?3,'Guardia')", post, tenant, point);
        exec("insert into coordination_post values (?1,?2,'Supervisión Norte',?3)", coordination, tenant, company);
        exec("insert into supervision_route values (?1,?2,?3,'ACTIVE',1)", route, tenant, coordination);
        exec("insert into supervision_route_point values (?1,?2,?3)", route, point, tenant);
    }

    private void employee(UUID id, Long persona, String name, String role, String status) {
        exec("insert into employee_operational_snapshot values (?1,cast(nullif(?2,'') as bigint),?3,?4,?5,?6,?7,now())", id, persona == null ? "" : persona.toString(), name, role, tenant, company, status);
    }

    private void shift(UUID employee, UUID plan, UUID postId, UUID coordinationPost, Instant starts, Instant ends) {
        UUID shiftId = UUID.randomUUID();
        exec("insert into shift_occurrence values (?1,?2,cast(nullif(?3,'') as uuid),cast(nullif(?4,'') as uuid),null,?5,?6)", shiftId, tenant,
            postId == null ? "" : postId.toString(), coordinationPost == null ? "" : coordinationPost.toString(), starts, ends);
        exec("insert into operational_assignment values (?1,?2,?3,?4,?5,null,'ASSIGNED')", UUID.randomUUID(), tenant, plan, shiftId, employee);
    }

    private void exec(String sql, Object... params) {
        var q = em.createNativeQuery(sql);
        for (int i = 0; i < params.length; i++) q.setParameter(i + 1, params[i]);
        q.executeUpdate();
    }
}
