package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.audit.AuditLog;

import com.cajamarca.sgi.comando.sanction.SanctionDhoPayload;
import com.cajamarca.sgi.comando.sanction.SanctionEntity;
import com.cajamarca.sgi.comando.sanction.SanctionRules;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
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
        IncidentSanctionDeliveryService service = service();
        for (String severity : new String[] {null, "", "CRITICA"}) {
            BadRequestException error = assertThrows(BadRequestException.class,
                () -> service.deliverIfRequired(finalizedIncident(), body(severity)));
            assertTrue(error.getMessage().contains("criticidad"), error.getMessage());
        }
    }

    @Test
    void v2RequiresThePointOfTheIncident() {
        IncidentSanctionDeliveryService service = service();
        IncidentNotificationEntity incident = finalizedIncident();
        incident.pointId = null;
        assertThrows(BadRequestException.class, () -> service.deliverIfRequired(incident, body("LOW")));
    }

    /** El envío anterior a DHO no admite un Puesto de Coordinación; con el registro de sanciones apagado se rechaza con el motivo. */
    @Test
    void aCoordinationPostNeedsTheSanctionRegistry() {
        IncidentSanctionDeliveryService service = service();
        service.settings = new SanctionSettings() {
            @Override public boolean dhoV2Enabled(UUID instance) { return false; }
        };
        IncidentNotificationEntity incident = finalizedIncident();
        incident.pointId = null;
        ObjectNode body = body("LOW").put("coordinationPostId", UUID.randomUUID().toString());
        BadRequestException error = assertThrows(BadRequestException.class, () -> service.deliverIfRequired(incident, body));
        assertTrue(error.getMessage().contains("registro de sanciones"), error.getMessage());
        service.deliverIfRequired(incident, body.put("sanction", false));
        assertEquals("NOT_REQUIRED", incident.sanctionDeliveryStatus);
    }

    @Test
    void incidentWithoutSanctionNeedsNothing() {
        IncidentSanctionDeliveryService service = service();
        IncidentNotificationEntity incident = finalizedIncident();
        ObjectNode body = body(null).put("sanction", false);
        service.deliverIfRequired(incident, body);
        assertEquals("NOT_REQUIRED", incident.sanctionDeliveryStatus);
        assertNull(incident.sanctionEventId);
        assertEquals(List.of("INCIDENT_NO_SANCTION"), audited, "La decisión de no sancionar queda en auditoría");

        service.deliverIfRequired(incident, body);
        assertEquals(1, audited.size(), "Se audita una sola vez por incidente");
    }

    @Test
    void anInvalidSanctionIsNotAudited() {
        IncidentSanctionDeliveryService service = service();
        assertThrows(BadRequestException.class, () -> service.deliverIfRequired(finalizedIncident(), body("CRITICA")));
        assertTrue(audited.isEmpty(), "Si la sanción no pasa la validación no se audita una decisión");
    }

    private final java.util.List<String> audited = new java.util.ArrayList<>();

    /** Servicio con un módulo de auditoría en memoria (sin base). */
    private IncidentSanctionDeliveryService service() {
        IncidentSanctionDeliveryService service = new IncidentSanctionDeliveryService();
        // Bandera sanction.dho_v2.enabled encendida, sin base.
        service.settings = new SanctionSettings() {
            @Override public boolean dhoV2Enabled(UUID instance) { return true; }
        };
        service.audit = new AuditLog() {
            @Override public void record(UUID tenant, String entityType, UUID entityId, String eventType, String action,
                                         String actor, String actorRole, boolean human, String previousStatus,
                                         String resultingStatus, String comment, java.util.Map<String, Object> details) {
                audited.add(eventType);
            }
            @Override public boolean exists(UUID tenant, String entityType, UUID entityId, java.util.Collection<String> types) {
                return !audited.isEmpty();
            }
        };
        return service;
    }

    @Test
    void registeredSanctionCannotChangeItsSeverity() {
        IncidentSanctionDeliveryService service = service();
        IncidentNotificationEntity incident = finalizedIncident();
        incident.sanctionEventId = UUID.randomUUID();
        ObjectNode previous = body("LOW");
        ObjectNode incoming = previous.deepCopy().put("sanctionSeverity", "HIGH");
        assertThrows(BadRequestException.class, () -> service.requireQueuedSanctionUnchanged(incident, previous, incoming));
        assertDoesNotThrow(() -> service.requireQueuedSanctionUnchanged(incident, previous, previous.deepCopy()));
        // Tampoco el Puesto de Coordinación de la persona sancionada.
        previous.put("coordinationPostId", UUID.randomUUID().toString());
        assertThrows(BadRequestException.class, () -> service.requireQueuedSanctionUnchanged(incident, previous,
            previous.deepCopy().put("coordinationPostId", UUID.randomUUID().toString())));
    }

    @Test
    void graveIncidentSanctionApprovedGoesToDhoAsIncidenteAndImpugnable() throws Exception {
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

        JsonNode json = mapper.readTree(mapper.writeValueAsString(SanctionDhoPayload.of(s,
            new SanctionDhoPayload.Place("IASA Manta", "Guardianía", "IASA S.A.", "Galvarino"), List.of(),
            Instant.parse("2026-11-19T16:01:00Z"))));
        assertEquals("INCIDENTE", json.path("origen").asText());
        assertEquals(s.originId.toString(), json.path("origenId").asText());
        assertEquals("GRAVE", json.path("criticidad").asText());
        assertTrue(json.path("impugnable").asBoolean(), "La Grave aprobada también se puede impugnar");
        assertTrue(json.path("impugnacionVence").isNull(), "El plazo corre desde que DHO la registra");
        assertEquals(4040L, json.path("aprobadorPersonaId").asLong());
    }
}
