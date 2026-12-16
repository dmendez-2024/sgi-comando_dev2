package com.cajamarca.sgi.comando.rrhh;

import org.junit.jupiter.api.Test;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.BadRequestException;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class RrhhEmployeeSyncServiceContractTest {
    private final RrhhEmployeeSyncService service = new RrhhEmployeeSyncService();
    @Test void datesAreOptionalPreservedValidatedAndParticipateInHash() throws Exception {
        var mapper=new ObjectMapper().findAndRegisterModules();
        var original=mapper.readValue("{}",RrhhEmployeeEventResource.EmployeeEventRequest.class);
        var explicitNull=mapper.readValue("{\"birthDate\":null,\"employmentStartDate\":null}",RrhhEmployeeEventResource.EmployeeEventRequest.class);
        var dated=mapper.readValue("{\"birthDate\":\"1990-02-28\",\"employmentStartDate\":\"2020-01-15\"}",RrhhEmployeeEventResource.EmployeeEventRequest.class);
        assertEquals(service.contentHash(original),service.contentHash(explicitNull));
        assertNotEquals(service.contentHash(original),service.contentHash(dated));
        var employee=new EmployeeOperationalSnapshot();
        RrhhEmployeeSyncService.applyEmploymentDates(employee,dated);
        RrhhEmployeeSyncService.applyEmploymentDates(employee,original);
        assertEquals(LocalDate.parse("1990-02-28"),employee.birthDate);
        assertEquals(LocalDate.parse("2020-01-15"),employee.employmentStartDate);
        var changed=mapper.readValue("{\"birthDate\":\"1990-03-01\"}",RrhhEmployeeEventResource.EmployeeEventRequest.class);
        assertNotEquals(service.contentHash(changed),service.contentHash(dated));
        var invalidMerged=mapper.readValue("{\"birthDate\":\"2021-01-01\"}",RrhhEmployeeEventResource.EmployeeEventRequest.class);
        assertThrows(BadRequestException.class,()->RrhhEmployeeSyncService.applyEmploymentDates(employee,invalidMerged));
        assertThrows(BadRequestException.class,()->RrhhEmployeeSyncService.validateEmploymentDates(LocalDate.now().plusDays(2),null));
        assertThrows(BadRequestException.class,()->RrhhEmployeeSyncService.validateEmploymentDates(null,LocalDate.now().plusDays(2)));
    }

    @Test void dhoSnakeCaseDatesAndGeneroAreAcceptedPersistedAndHashed() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var request = mapper.readValue("{\"birth_date\":\"1990-02-28\",\"employment_start_date\":\"2020-01-15\",\"genero\":\" M \"}",
            RrhhEmployeeEventResource.EmployeeEventRequest.class);
        assertEquals(LocalDate.parse("1990-02-28"), request.birthDate());
        assertEquals(LocalDate.parse("2020-01-15"), request.employmentStartDate());
        assertEquals(" M ", request.genero());
        var employee = new EmployeeOperationalSnapshot();
        RrhhEmployeeSyncService.applyGenero(employee, request);
        assertEquals("M", employee.genero);
        assertNotEquals(service.contentHash(mapper.readValue("{}", RrhhEmployeeEventResource.EmployeeEventRequest.class)),
            service.contentHash(request));
        var changed = mapper.readValue("{\"genero\":\"F\"}", RrhhEmployeeEventResource.EmployeeEventRequest.class);
        assertNotEquals(service.contentHash(request), service.contentHash(changed));
    }

    @Test void generoRejectsBlankOrControlValues() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        assertThrows(BadRequestException.class, () -> RrhhEmployeeSyncService.validateGenero(
            mapper.readValue("{\"genero\":\" \"}", RrhhEmployeeEventResource.EmployeeEventRequest.class)));
        assertThrows(BadRequestException.class, () -> RrhhEmployeeSyncService.validateGenero(
            mapper.readValue("{\"genero\":\"M\\n\"}", RrhhEmployeeEventResource.EmployeeEventRequest.class)));
    }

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
