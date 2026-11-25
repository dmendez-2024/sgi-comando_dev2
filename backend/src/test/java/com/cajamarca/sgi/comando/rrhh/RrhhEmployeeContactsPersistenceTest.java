package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class RrhhEmployeeContactsPersistenceTest {
    @Inject RrhhEmployeeSyncService service;
    @Inject TenantContext tenant;
    @Inject EntityManager em;

    @Test
    @TestTransaction
    void savesMobilePhoneAndPreservesItWhenLaterEventsOmitIt() {
        Company company = new Company();
        company.instanceCountryId = tenant.instanceCountryId();
        company.code = "CONTACT-" + UUID.randomUUID().toString().substring(0, 8);
        company.name = "Compañía prueba contactos";
        company.status = "ACTIVE";
        company.sourceSystem = "TEST";
        company.companyType = "OPERATIONAL";
        company.versionNumber = 1;
        company.persistAndFlush();
        long personaId = 8_000_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode());
        UUID employeeId = service.internalEmployeeId(tenant.instanceCountryId(), personaId);
        Instant at = Instant.parse("2026-11-18T15:00:00Z");

        service.synchronize(request(personaId, company, at, " +593991234567 "),
            UUID.randomUUID().toString());
        em.flush();
        em.clear();
        EmployeeOperationalSnapshot saved = employee(employeeId);
        assertEquals("+593991234567", saved.mobilePhone);
        assertNotNull(saved.idScore);
        assertEquals(0, BigDecimal.ZERO.compareTo(saved.idScore));
        saved.idScore = new BigDecimal("7.25");
        em.flush();

        service.synchronize(request(personaId, company, at.plusSeconds(1), null),
            UUID.randomUUID().toString());
        em.flush();
        em.clear();
        saved = employee(employeeId);
        assertEquals("+593991234567", saved.mobilePhone);
        assertEquals(0, new BigDecimal("7.25").compareTo(saved.idScore));

        service.synchronize(request(personaId, company, at.plusSeconds(2), "+593991234568"),
            UUID.randomUUID().toString());
        em.flush();
        em.clear();
        saved = employee(employeeId);
        assertEquals("+593991234568", saved.mobilePhone);
        assertEquals(0, new BigDecimal("7.25").compareTo(saved.idScore));
    }

    private EmployeeOperationalSnapshot employee(UUID employeeId) {
        return EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",
            tenant.instanceCountryId(), employeeId).firstResult();
    }

    private static RrhhEmployeeEventResource.EmployeeEventRequest request(
        long personaId, Company company, Instant at, String phone
    ) {
        return new RrhhEmployeeEventResource.EmployeeEventRequest(
            null, personaId, null, "Empleado Prueba Contactos", "AGENTE", "ACTIVE", at,
            null, company.code, null, null, null, null, phone, null, null);
    }
}
