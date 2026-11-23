package com.cajamarca.sgi.comando.rrhh;

import org.junit.jupiter.api.Test;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.BadRequestException;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class RrhhEmployeeSyncServiceContractTest {
    private final RrhhEmployeeSyncService service = new RrhhEmployeeSyncService();

    @Test
    void additiveProfileFieldsParticipateInIdempotencyHash() {
        var base = request("0102030405", "juan.paguay@empresa.com");
        assertEquals("b154d2d6d4d7d639b3605d7a7074114453c4d1a96086a73b3f54182e1dc1bf4a",
            service.contentHash(base), "Los eventos sin contactos deben conservar la huella anterior");
        assertNotEquals(service.contentHash(base), service.contentHash(
            request("0102030406", "juan.paguay@empresa.com")
        ));
        assertNotEquals(service.contentHash(base), service.contentHash(
            request("0102030405", "otro@empresa.com")
        ));
    }

    private static RrhhEmployeeEventResource.EmployeeEventRequest request(
        String identificationNumber, String corporateEmail
    ) {
        return request(identificationNumber, corporateEmail, null);
    }

    private static RrhhEmployeeEventResource.EmployeeEventRequest request(
        String identificationNumber, String corporateEmail, String mobilePhone
    ) {
        return new RrhhEmployeeEventResource.EmployeeEventRequest(
            42L,
            42L,
            null,
            "Paguay Lasso Juan David",
            "Agente de Seguridad",
            "ACTIVE",
            Instant.parse("2026-11-12T15:00:00Z"),
            null,
            null,
            null,
            null,
            identificationNumber,
            corporateEmail,
            mobilePhone,
            null,
            null
        );
    }

    @Test
    void mobilePhoneIsOptionalWhenDeserializingExistingRequests() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var omitted = mapper.readValue("{}", RrhhEmployeeEventResource.EmployeeEventRequest.class);
        var explicitNull = mapper.readValue("{\"mobilePhone\":null}",
            RrhhEmployeeEventResource.EmployeeEventRequest.class);
        assertNull(omitted.mobilePhone());
        assertEquals(service.contentHash(omitted), service.contentHash(explicitNull));
        assertDoesNotThrow(() -> RrhhEmployeeSyncService.validateMobilePhone(omitted));
    }

    @Test
    void mobilePhoneIsTrimmedAndMissingValuesPreserveStoredPhone() {
        var employee = new EmployeeOperationalSnapshot();
        RrhhEmployeeSyncService.applyMobilePhone(employee,
            request(null, null, " +593991234567 "));
        assertEquals("+593991234567", employee.mobilePhone);
        RrhhEmployeeSyncService.applyMobilePhone(employee, request(null, null));
        assertEquals("+593991234567", employee.mobilePhone);
        RrhhEmployeeSyncService.applyMobilePhone(employee, request(null, null, "+593991234568"));
        assertEquals("+593991234568", employee.mobilePhone);
    }

    @Test
    void changedMobilePhoneParticipatesInIdempotencyHash() {
        var base = request(null, null, "+593991234567");
        assertNotEquals(service.contentHash(base), service.contentHash(
            request(null, null, "+593991234568")));
        assertNotEquals(service.contentHash(request(null, null)), service.contentHash(base));
        assertEquals(service.contentHash(base), service.contentHash(
            request(null, null, " +593991234567 ")));
    }

    @Test
    void rejectsInvalidOrBlankMobilePhone() {
        for (String phone : new String[]{"", " ", "0991234567", "+593-991234567", "+012345678", "+1234567890123456"}) {
            assertThrows(BadRequestException.class,
                () -> RrhhEmployeeSyncService.validateMobilePhone(request(null, null, phone)), phone);
        }
    }

    @Test
    void missingOrNullSeparationFieldsKeepLegacyHashAndProcessingMode() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var missing = mapper.readValue("{}", RrhhEmployeeEventResource.EmployeeEventRequest.class);
        var explicitNull = mapper.readValue("{\"separationId\":null,\"dueToPointClosure\":null}",
            RrhhEmployeeEventResource.EmployeeEventRequest.class);
        assertNull(missing.separationId());
        assertNull(missing.dueToPointClosure());
        assertFalse(RrhhEmployeeSyncService.hasSeparationDetails(missing));
        assertFalse(RrhhEmployeeSyncService.hasSeparationDetails(explicitNull));
        assertEquals(service.contentHash(missing), service.contentHash(explicitNull));
    }

    @Test
    void separationIdAndExplicitFalseParticipateInHash() {
        var base = detailedRequest("10345", false);
        assertTrue(RrhhEmployeeSyncService.hasSeparationDetails(base));
        assertNotEquals(service.contentHash(base), service.contentHash(detailedRequest("10346", false)));
        assertNotEquals(service.contentHash(base), service.contentHash(detailedRequest("10345", true)));
        assertNotEquals(service.contentHash(base), service.contentHash(detailedRequest("10345", null)));
        assertEquals(service.contentHash(base), service.contentHash(detailedRequest(" 10345 ", false)));
        assertTrue(RrhhEmployeeSyncService.hasSeparationDetails(detailedRequest(null, false)));
    }

    private static RrhhEmployeeEventResource.EmployeeEventRequest detailedRequest(String separationId, Boolean closure) {
        return new RrhhEmployeeEventResource.EmployeeEventRequest(42L, 42L, null,
            "Paguay Lasso Juan David", "Agente de Seguridad", "INACTIVE", Instant.parse("2026-11-12T15:00:00Z"),
            null, null, "DISMISSAL", Instant.parse("2026-11-12T14:00:00Z"), null, null, null, separationId, closure);
    }
}
