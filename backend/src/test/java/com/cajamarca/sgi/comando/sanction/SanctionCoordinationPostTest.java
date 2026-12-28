package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.audit.AuditLog;
import com.cajamarca.sgi.comando.audit.AuditResource;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.operation.DhoSanctionCatalogAdapter;
import com.cajamarca.sgi.comando.operation.IncidentNotificationEntity;
import com.cajamarca.sgi.comando.operation.IncidentSanctionDeliveryService;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
import com.cajamarca.sgi.comando.territory.MonitorShiftScope;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Sanción a un supervisor o monitor: su Puesto de Coordinación no tiene Punto ni cliente. Misma regla de criticidad que un agente. */
@QuarkusTest
class SanctionCoordinationPostTest {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject SanctionService sanctions;
    @Inject AuditLog audit;
    @Inject SanctionDeliveryWorker worker;
    @Inject SanctionEvidence evidence;

    private Company company;
    private CoordinationPost post;
    private EmployeeOperationalSnapshot supervisor;
    private Long currentPersona = 7001L;

    @Test @TestTransaction
    void laLeveYLaMediaVanDirectoARrhhYLaGraveEsperaAprobacion() {
        fixture();
        for (String severity : List.of("LOW", "MEDIUM", "HIGH")) {
            SanctionEntity s = sanction(finalized(severity));
            assertNull(s.pointId); assertNull(s.postId);
            assertEquals(post.id, s.coordinationPostId);
            assertEquals(supervisor.personaId, s.personaId);
            boolean grave = "HIGH".equals(severity);
            assertEquals(grave ? SanctionRules.PENDING_APPROVAL : SanctionRules.APPROVED, s.status, severity);
            assertEquals(grave ? SanctionRules.DELIVERY_NOT_REQUIRED : SanctionRules.DELIVERY_PENDING, s.deliveryStatus, severity);
        }
    }

    @Test @TestTransaction
    void rrhhRecibeLosNombresDelPuestoDeCoordinacion() {
        fixture();
        SanctionEntity s = sanction(finalized("MEDIUM"));
        assertEquals(new SanctionDhoPayload.Place("Puestos de Coordinación", post.name, "Coordinación", company.name), worker.place(s));
    }

    @Test @TestTransaction
    void seVeEnNovedadesYLaApruebaElCoordinadorDeSuCompania() {
        fixture();
        SanctionEntity s = sanction(finalized("HIGH"));
        SanctionReviewResource review = review(company.id);
        SanctionReviewResource.SanctionRow row = review.list("PENDING_APPROVAL", "INCIDENT", null).getFirst();
        assertEquals(s.id, row.id());
        assertEquals(List.of("Coordinación", "Puestos de Coordinación", post.name, company.name, "Supervisor Uno"),
            List.of(row.clientName(), row.pointName(), row.postName(), row.companyName(), row.employeeName()));
        assertEquals(1, review.page(null, null, 0, 20, "supervisión norte", company.name, "Coordinación", "Puestos de Coordinación",
            post.name, null, null, null, null).total());
        assertEquals(0, review.page(null, null, 0, 20, null, null, "Otro cliente", null, null, null, null, null, null).total());
        assertEquals(new SanctionReviewResource.CatalogRow(company.name, "Coordinación", "Puestos de Coordinación", post.name, "Supervisor Uno", "PENDING_APPROVAL"),
            review.catalog().getFirst());
        assertEquals("REGISTER", review.detail(s.id).history().getFirst().action());

        SanctionReviewResource other = review(UUID.randomUUID());
        assertTrue(other.list(null, null, null).isEmpty(), "Otra Compañía no la ve");
        assertThrows(ForbiddenException.class, () -> other.approve(s.id, null));
        assertThrows(ForbiddenException.class, () -> other.detail(s.id));

        assertEquals(SanctionRules.APPROVED, review.approve(s.id, null).status());
        assertEquals(SanctionRules.DELIVERY_PENDING, s.deliveryStatus, "Aprobada, entra a la cola de RRHH");
    }

    @Test @TestTransaction
    void apareceEnAuditoriaConSuPuesto() throws Exception {
        fixture();
        IncidentNotificationEntity incident = finalized("LOW");
        incident.persistAndFlush();
        AuditResource resource = new AuditResource();
        set(resource, "em", em); set(resource, "tenant", tenant); set(resource, "scope", scope(company.id));
        var row = resource.events("SANCTION", null, null, null, "supervisión norte").getFirst();
        assertEquals(List.of(company.name, post.name, "Supervisor Uno"), List.of(row.companyName(), row.pointName(), row.subject()));
        // La decisión del operador (con o sin sanción) también dice su Puesto y se encuentra por él.
        var decision = resource.events("INCIDENT", true, null, null, "supervisión norte").getFirst();
        assertEquals(List.of("INCIDENT_SANCTION_DECIDED", company.name, post.name), List.of(decision.eventType(), decision.companyName(), decision.pointName()));
        set(resource, "scope", scope(UUID.randomUUID()));
        assertTrue(resource.events("SANCTION", null, null, null, null).isEmpty());
    }

    @Test @TestTransaction
    void nadieSeSancionaASiMismoNiCambiaSuPropiaSancion() {
        fixture();
        IncidentNotificationEntity mine = incident();
        currentPersona = supervisor.personaId;
        BadRequestException error = assertThrows(BadRequestException.class, () -> service().deliverIfRequired(mine, body("LOW")));
        assertTrue(error.getMessage().contains("sí mismo"), error.getMessage());
        assertEquals(0, SanctionEntity.count("originId", mine.id));
        assertDoesNotThrow(() -> service().requireNotSanctioned(mine), "Sin sanción registrada puede seguir editando");

        currentPersona = 7001L;
        IncidentNotificationEntity registered = finalized("HIGH");
        assertDoesNotThrow(() -> service().requireNotSanctioned(registered));
        currentPersona = supervisor.personaId;
        assertThrows(ForbiddenException.class, () -> service().requireNotSanctioned(registered));
        currentPersona = null; // usuario sin persona conocida: no se le puede reconocer como el sancionado
        assertDoesNotThrow(() -> service().requireNotSanctioned(registered));
    }

    @Test @TestTransaction
    void unaSancionLlevaPuntoOPuestoDeCoordinacionNuncaAmbos() {
        fixture();
        SanctionEntity s = sanction(finalized("LOW"));
        assertThrows(PersistenceException.class, () -> em.createNativeQuery("update sanction set point_id=:p where id=:id")
            .setParameter("p", UUID.randomUUID()).setParameter("id", s.id).executeUpdate());
    }

    @Test @TestTransaction
    void unaSancionSinLugarNoSeGuarda() {
        fixture();
        SanctionEntity s = sanction(finalized("LOW"));
        assertThrows(PersistenceException.class, () -> em.createNativeQuery("update sanction set coordination_post_id=null where id=:id")
            .setParameter("id", s.id).executeUpdate());
    }

    private void fixture() {
        company = new Company(); company.instanceCountryId = tenant.instanceCountryId(); company.code = "SC-" + UUID.randomUUID().toString().substring(0, 8);
        company.name = company.code; company.status = "ACTIVE"; company.sourceSystem = "TEST"; company.companyType = "SECURITY"; company.versionNumber = 1; company.persist();
        post = new CoordinationPost(); post.instanceCountryId = tenant.instanceCountryId(); post.companyId = company.id;
        post.code = "SUP-" + UUID.randomUUID().toString().substring(0, 8); post.name = "Supervisión Norte"; post.postType = "SUPERVISION";
        post.format = "24/7"; post.rotation = "6-2"; post.shiftStartTime = LocalTime.of(6, 0); post.dayMask = 127;
        post.status = "ACTIVE"; post.configurationLocked = true; post.updatedByUsername = "test"; post.persist();
        supervisor = new EmployeeOperationalSnapshot(); supervisor.instanceCountryId = tenant.instanceCountryId(); supervisor.employeeId = UUID.randomUUID();
        supervisor.companyId = company.id; supervisor.fullName = "Supervisor Uno"; supervisor.roleCode = "Supervisor de Seguridad";
        supervisor.employmentStatus = "ACTIVE"; supervisor.personaId = 990_000_000L + (long) (Math.random() * 1_000_000); supervisor.updatedFromSourceAt = Instant.now(); supervisor.persist();
        em.flush();
    }

    private IncidentNotificationEntity incident() {
        IncidentNotificationEntity i = new IncidentNotificationEntity(); i.id = UUID.randomUUID(); i.instanceCountryId = tenant.instanceCountryId();
        i.code = "INC-T-" + i.id.toString().substring(0, 8); i.status = "FINALIZED"; i.companyId = company.id; i.createdBy = i.updatedBy = "monitor";
        i.payloadJson = body("LOW").toString(); i.sanctionDeliveryStatus = "NOT_REQUIRED";
        return i;
    }

    private ObjectNode body(String severity) {
        ObjectNode body = mapper.createObjectNode().put("status", "FINALIZED").put("sanction", true).put("sanctionSeverity", severity)
            .put("sanctionDescription", "No asistió a su turno").put("coordinationPostId", post.id.toString());
        body.putArray("collaboratorIds").add(supervisor.employeeId.toString());
        return body;
    }

    private IncidentNotificationEntity finalized(String severity) {
        IncidentNotificationEntity i = incident();
        service().deliverIfRequired(i, body(severity));
        assertNotNull(i.sanctionEventId);
        return i;
    }

    private static SanctionEntity sanction(IncidentNotificationEntity incident) {
        return SanctionEntity.find("originId", incident.id).singleResult();
    }

    private IncidentSanctionDeliveryService service() {
        IncidentSanctionDeliveryService service = new IncidentSanctionDeliveryService();
        set(service, "mapper", mapper); set(service, "sanctions", sanctions); set(service, "audit", audit);
        set(service, "settings", new SanctionSettings() { @Override public boolean dhoV2Enabled(UUID instance) { return true; } });
        set(service, "dhoCatalogAdapter", noCatalog());
        set(service, "currentUser", new MonitorShiftScope() { @Override public Long persona() { return currentPersona; } });
        return service;
    }

    private SanctionReviewResource review(UUID allowedCompany) {
        SanctionReviewResource resource = new SanctionReviewResource();
        resource.em = em; resource.tenant = tenant; resource.sanctions = sanctions; resource.evidence = evidence;
        resource.scope = scope(allowedCompany); resource.dhoCatalogAdapter = noCatalog();
        resource.identity = QuarkusSecurityIdentity.builder().setPrincipal(new QuarkusPrincipal("coordinador")).addRole("COORDINADOR_COMPANIA").build();
        resource.settings = new SanctionSettings() { @Override public Duration impugnationWindow(UUID instance) { return Duration.ofHours(72); } };
        return resource;
    }

    private static DhoSanctionCatalogAdapter noCatalog() {
        return new DhoSanctionCatalogAdapter() { @Override public boolean hasEntries(UUID instance) { return false; } };
    }

    private static OperationalScopeService scope(UUID companyId) {
        return new OperationalScopeService() {
            @Override public String username() { return "coordinador"; }
            @Override public Set<UUID> allowedCompanyIdsForCompanyRoles() { return Set.of(companyId); }
            @Override public void requireCompanyForCompanyRoles(UUID id) { if (!companyId.equals(id)) throw new ForbiddenException(); }
        };
    }

    private static void set(Object target, String field, Object value) {
        try { var f = target.getClass().getDeclaredField(field); f.setAccessible(true); f.set(target, value); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
