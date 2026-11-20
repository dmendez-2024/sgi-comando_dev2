package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SanctionFlowTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void graveWaitsForNovedadesAndOnceApprovedCanBeImpugnedFor72Hours() {
        assertEquals(SanctionRules.PENDING_APPROVAL, SanctionRules.initialStatus("HIGH"));
        assertTrue(SanctionRules.impugnable("HIGH"));
        assertNull(SanctionRules.impugnationDueAt("HIGH", null), "Hasta que DHO la registra no corre el plazo");
        assertEquals(Instant.parse("2026-11-12T15:00:00Z"),
            SanctionRules.impugnationDueAt("HIGH", Instant.parse("2026-11-09T15:00:00Z")));
    }

    @Test
    void withoutImpugnationTheSanctionBecomesFirmWhenTheWindowEnds() {
        Instant due = Instant.parse("2026-11-12T15:00:00Z");
        assertFalse(SanctionRules.dueForAutoFirm(SanctionRules.REGISTERED, due, due.minusSeconds(1)));
        assertTrue(SanctionRules.dueForAutoFirm(SanctionRules.REGISTERED, due, due));
        assertTrue(SanctionRules.dueForAutoFirm(SanctionRules.REGISTERED, due, due.plusSeconds(60)));
        assertFalse(SanctionRules.dueForAutoFirm(SanctionRules.APPROVED, due, due.plusSeconds(60)),
            "Aprobada pero sin registro en DHO: el plazo aún no corre");
        assertFalse(SanctionRules.dueForAutoFirm(SanctionRules.REGISTERED, null, due));
        assertFalse(SanctionRules.dueForAutoFirm(SanctionRules.IMPUGNED, due, due.plusSeconds(60)), "Impugnada: decide RRHH");
        assertFalse(SanctionRules.dueForAutoFirm(SanctionRules.PENDING_APPROVAL, null, due));
        assertFalse(SanctionRules.dueForAutoFirm(SanctionRules.FIRM, due, due.plusSeconds(60)));
    }

    @Test
    void anImpugnationMadeInTimeReopensAnAutoFirmedSanction() {
        Instant due = Instant.parse("2026-11-12T15:00:00Z");
        assertTrue(SanctionRules.canApplyDhoState(SanctionRules.FIRM, SanctionRules.IMPUGNED));
        assertTrue(SanctionRules.impugnationInTime(SanctionRules.FIRM, due.minusSeconds(30), due));
        assertFalse(SanctionRules.impugnationInTime(SanctionRules.FIRM, due.plusSeconds(1), due));
        assertTrue(SanctionRules.impugnationInTime(SanctionRules.REGISTERED, due.plusSeconds(1), due),
            "Fuera de FIRM manda la tabla de transiciones");
    }

    @Test
    void systemFaultsAreReportedToDhoAsSistema() {
        assertEquals("SISTEMA", SanctionRules.dhoOrigin(SanctionRules.ORIGIN_SYSTEM));
        assertEquals("INCIDENTE", SanctionRules.dhoOrigin(SanctionRules.ORIGIN_INCIDENT));
        assertEquals("SUPERVISION", SanctionRules.dhoOrigin(SanctionRules.ORIGIN_SUPERVISION));
        assertEquals("MEDIUM", SystemSanctionDetector.severity(" medium "));
        assertThrows(IllegalStateException.class, () -> SystemSanctionDetector.severity("CRITICAL"));
        assertEquals(500, SystemSanctionDetector.truncate("x".repeat(800)).length());
    }

    @Test
    void approvalQueuesOnlyForDhoAndTheWindowStartsWhenDhoRegistersIt() {
        SanctionEntity s = new SanctionEntity();
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        SanctionService.enqueue(s, now);
        assertEquals(SanctionRules.DELIVERY_PENDING, s.deliveryStatus);
        assertNotNull(s.deliveryEventId);
        assertEquals(now, s.deliveryNextAttemptAt);
        UUID dho = s.deliveryEventId;
        SanctionService.enqueue(s, now.plusSeconds(60));
        assertEquals(dho, s.deliveryEventId, "Los reintentos conservan el eventId");

        Instant registered = Instant.parse("2026-11-20T12:30:00Z");
        assertEquals(Instant.parse("2026-11-23T12:30:00Z"), SanctionRules.impugnationDueAt("MEDIUM", registered),
            "72 h desde el aviso REGISTRADA de DHO");
    }

    @Test
    void leveYMediaAreApprovedWithA72HourWindow() {
        Instant approved = Instant.parse("2026-11-09T15:00:00Z");
        for (String severity : List.of("LOW", "MEDIUM")) {
            assertEquals(SanctionRules.APPROVED, SanctionRules.initialStatus(severity));
            assertTrue(SanctionRules.impugnable(severity));
            assertEquals(Instant.parse("2026-11-12T15:00:00Z"), SanctionRules.impugnationDueAt(severity, approved));
        }
    }

    @Test
    void mapsDhoStatesAndAllowedTransitions() {
        assertEquals(SanctionRules.REGISTERED, SanctionRules.fromDhoState("registrada"));
        assertEquals(SanctionRules.IMPUGNED, SanctionRules.fromDhoState("IMPUGNADA"));
        assertEquals(SanctionRules.FIRM, SanctionRules.fromDhoState("FIRME"));
        assertEquals(SanctionRules.ANNULLED, SanctionRules.fromDhoState("ANULADA"));
        assertNull(SanctionRules.fromDhoState("APROBADO"));

        assertTrue(SanctionRules.canApplyDhoState(SanctionRules.APPROVED, SanctionRules.REGISTERED));
        assertTrue(SanctionRules.canApplyDhoState(SanctionRules.REGISTERED, SanctionRules.IMPUGNED));
        assertTrue(SanctionRules.canApplyDhoState(SanctionRules.IMPUGNED, SanctionRules.ANNULLED));
        assertTrue(SanctionRules.canApplyDhoState(SanctionRules.APPROVED, SanctionRules.FIRM));
        assertFalse(SanctionRules.canApplyDhoState(SanctionRules.PENDING_APPROVAL, SanctionRules.REGISTERED));
        assertFalse(SanctionRules.canApplyDhoState(SanctionRules.REJECTED, SanctionRules.FIRM));
        assertFalse(SanctionRules.canApplyDhoState(SanctionRules.ANNULLED, SanctionRules.FIRM));
    }

    @Test
    void serializesOneSanctionPerEmployeeWithTheV2Fields() throws Exception {
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID();
        s.deliveryEventId = UUID.randomUUID();
        s.instanceCountryId = UUID.randomUUID();
        s.originType = SanctionRules.ORIGIN_SUPERVISION;
        s.originId = UUID.randomUUID();
        s.employeeId = UUID.randomUUID();
        s.personaId = 12345L;
        s.emitterPersonaId = 98765L;
        s.severity = "LOW";
        s.description = "No portaba el uniforme completo";
        s.occurredAt = Instant.parse("2026-11-09T15:30:00Z");
        s.impugnable = true;
        s.approvedAt = Instant.parse("2026-11-09T15:35:00Z");
        s.impugnationDueAt = null; // se fija con el aviso REGISTRADA de DHO

        SanctionDhoPayload payload = SanctionDhoPayload.of(s,
            new SanctionDhoPayload.Place("Hospital Regional", "Garita principal", "Ministerio de Salud", "URRACA"),
            List.of(new SanctionDhoPayload.Evidencia("sancion_1.jpg", "image/jpeg", "AAEC", "abc", s.occurredAt, -2.17, -79.92)),
            Instant.parse("2026-11-09T15:36:00Z"));
        JsonNode json = mapper.readTree(mapper.writeValueAsString(payload));

        assertEquals(s.deliveryEventId.toString(), json.path("eventId").asText());
        assertEquals(s.id.toString(), json.path("sanctionId").asText());
        assertEquals("SUPERVISION", json.path("origen").asText());
        assertEquals(12345L, json.path("personaId").asLong());
        assertEquals("Garita principal", json.path("puesto").asText());
        assertEquals("LEVE", json.path("criticidad").asText());
        assertEquals("2026-11-09T15:30:00Z", json.path("infraccionFecha").asText());
        assertTrue(json.path("aprobadorPersonaId").isNull(), "Leve/Media del supervisor no pasa por Novedades");
        assertTrue(json.path("aprobacionFecha").isNull());
        assertTrue(json.path("impugnable").asBoolean());
        assertTrue(json.path("impugnacionVence").isNull(), "El plazo lo abre DHO al registrarla");
        assertEquals(1, json.path("evidencias").size());
        assertEquals("AAEC", json.path("evidencias").get(0).path("contenidoBase64").asText());
        assertFalse(json.has("employees"), "v2 ya no envía la lista de empleados");
        assertFalse(json.has("incidentId"));
        assertFalse(json.has("cedula"));
    }

    @Test
    void graveApprovedInNovedadesCarriesTheApproverAndTheWindow() throws Exception {
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID();
        s.deliveryEventId = UUID.randomUUID();
        s.instanceCountryId = UUID.randomUUID();
        s.originType = SanctionRules.ORIGIN_SUPERVISION;
        s.originId = UUID.randomUUID();
        s.employeeId = UUID.randomUUID();
        s.personaId = 1L;
        s.severity = "HIGH";
        s.description = "Abandono del puesto";
        s.occurredAt = Instant.parse("2026-11-09T15:30:00Z");
        s.impugnable = true;
        s.approvedBy = "coord@cajamarca.ec";
        s.approvedByPersonaId = 555L;
        s.approvedAt = Instant.parse("2026-11-09T18:00:00Z");

        JsonNode json = mapper.valueToTree(SanctionDhoPayload.of(s,
            new SanctionDhoPayload.Place("P", null, "C", "URRACA"), List.of(), Instant.now()));
        assertEquals("GRAVE", json.path("criticidad").asText());
        assertEquals(555L, json.path("aprobadorPersonaId").asLong());
        assertEquals("2026-11-09T18:00:00Z", json.path("aprobacionFecha").asText());
        assertTrue(json.path("impugnable").asBoolean());
        assertTrue(json.path("impugnacionVence").isNull());
    }

    @Test
    void readsTheDhoResponse() {
        assertEquals(new SanctionDeliveryOutcome("SENT", null, 37204L), outcome(200, "{\"success\":true,\"dhoSanctionId\":37204}"));
        assertEquals(new SanctionDeliveryOutcome("SENT", null, null), outcome(201, ""));
        assertEquals("FAILED", outcome(200, "{\"success\":false}").status());
        assertEquals("PENDING", outcome(503, "").status());
        assertEquals("PENDING", outcome(429, "").status());
        assertEquals("FAILED", outcome(400, "{}").status());
    }

    private SanctionDeliveryOutcome outcome(int status, String body) {
        IntegrationResult result = new IntegrationResult();
        result.statusCode = status;
        result.body = body;
        return SanctionDeliveryOutcome.from(result, mapper);
    }
}
