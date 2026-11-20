package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.sanction.SanctionDhoPayload;
import com.cajamarca.sgi.comando.sanction.SanctionEntity;
import com.cajamarca.sgi.comando.sanction.SanctionRules;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Sanción por incidente en el flujo v2: misma regla de criticidad que la supervisión. */
class IncidentSanctionV2Test {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private IncidentNotificationEntity finalizedIncident() {
        IncidentNotificationEntity incident = new IncidentNotificationEntity();
        incident.id = UUID.randomUUID();
        incident.instanceCountryId = UUID.randomUUID();
        incident.code = "INC-2026-000001";
        incident.status = "FINALIZED";
        incident.pointId = UUID.randomUUID();
        return incident;
    }

    private ObjectNode body(String severity) {
        ObjectNode body = mapper.createObjectNode().put("status", "FINALIZED").put("sanction", true)
            .put("sanctionDescription", "Abandono del puesto sin relevo");
        if (severity != null) body.put("sanctionSeverity", severity);
        body.putArray("collaboratorIds").add(UUID.randomUUID().toString());
        return body;
    }

    @Test
    void v2RequiresTheSanctionSeverity() {
        IncidentSanctionDeliveryService service = new IncidentSanctionDeliveryService();
        service.sanctionV2Enabled = true;
        for (String severity : new String[] {null, "", "CRITICA"}) {
            BadRequestException error = assertThrows(BadRequestException.class,
                () -> service.deliverIfRequired(finalizedIncident(), body(severity)));
            assertTrue(error.getMessage().contains("criticidad"), error.getMessage());
        }
    }

    @Test
    void v2RequiresThePointOfTheIncident() {
        IncidentSanctionDeliveryService service = new IncidentSanctionDeliveryService();
        service.sanctionV2Enabled = true;
        IncidentNotificationEntity incident = finalizedIncident();
        incident.pointId = null;
        assertThrows(BadRequestException.class, () -> service.deliverIfRequired(incident, body("LOW")));
    }

    @Test
    void incidentWithoutSanctionNeedsNothing() {
        IncidentSanctionDeliveryService service = new IncidentSanctionDeliveryService();
        service.sanctionV2Enabled = true;
        IncidentNotificationEntity incident = finalizedIncident();
        ObjectNode body = body(null).put("sanction", false);
        service.deliverIfRequired(incident, body);
        assertEquals("NOT_REQUIRED", incident.sanctionDeliveryStatus);
        assertNull(incident.sanctionEventId);
    }

    @Test
    void registeredSanctionCannotChangeItsSeverity() {
        IncidentSanctionDeliveryService service = new IncidentSanctionDeliveryService();
        IncidentNotificationEntity incident = finalizedIncident();
        incident.sanctionEventId = UUID.randomUUID();
        ObjectNode previous = body("LOW");
        ObjectNode incoming = previous.deepCopy().put("sanctionSeverity", "HIGH");
        assertThrows(BadRequestException.class, () -> service.requireQueuedSanctionUnchanged(incident, previous, incoming));
        assertDoesNotThrow(() -> service.requireQueuedSanctionUnchanged(incident, previous, previous.deepCopy()));
    }

    @Test
    void graveIncidentSanctionApprovedGoesToDhoAsIncidenteWithA72HourWindow() throws Exception {
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID();
        s.deliveryEventId = UUID.randomUUID();
        s.originType = SanctionRules.ORIGIN_INCIDENT;
        s.originId = UUID.randomUUID();
        s.personaId = 2626L;
        s.severity = "HIGH";
        s.description = "Abandono del puesto sin relevo";
        s.occurredAt = Instant.parse("2026-11-19T15:00:00Z");
        s.impugnable = SanctionRules.impugnable(s.severity);
        s.status = SanctionRules.initialStatus(s.severity);
        assertEquals(SanctionRules.PENDING_APPROVAL, s.status, "La Grave del incidente espera revisión en Novedades");
        s.approvedByPersonaId = 4040L;
        s.approvedAt = Instant.parse("2026-11-19T16:00:00Z");
        s.impugnationDueAt = SanctionRules.impugnationDueAt(s.severity, s.approvedAt);

        JsonNode json = mapper.readTree(mapper.writeValueAsString(SanctionDhoPayload.of(s,
            new SanctionDhoPayload.Place("IASA Manta", "Guardianía", "IASA S.A.", "Galvarino"), List.of(),
            Instant.parse("2026-11-19T16:01:00Z"))));
        assertEquals("INCIDENTE", json.path("origen").asText());
        assertEquals(s.originId.toString(), json.path("origenId").asText());
        assertEquals("GRAVE", json.path("criticidad").asText());
        assertTrue(json.path("impugnable").asBoolean(), "La Grave aprobada también se puede impugnar");
        assertEquals("2026-11-22T16:00:00Z", json.path("impugnacionVence").asText());
        assertEquals(4040L, json.path("aprobadorPersonaId").asLong());
    }
}
