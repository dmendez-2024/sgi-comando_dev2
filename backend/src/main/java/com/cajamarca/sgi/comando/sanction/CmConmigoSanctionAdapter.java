package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.interconnections.GenericInterconnectionExecutor;
import com.cajamarca.sgi.comando.interconnections.IntegrationRequest;
import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.UUID;

/** Salida SGI_COM -> CM_CON (tarea de impugnación). CORE resuelve URL, método y credentialRef. */
@ApplicationScoped
public class CmConmigoSanctionAdapter {
    @Inject GenericInterconnectionExecutor executor;

    public IntegrationResult send(JsonNode payload) {
        UUID eventId = requiredUuid(payload, "eventId");
        requiredUuid(payload, "sanctionId");
        requiredUuid(payload, "instanceCountryId");
        if (!payload.path("personaId").canConvertToLong()) throw new IllegalArgumentException("personaId es obligatorio");

        IntegrationRequest request = new IntegrationRequest();
        request.body = payload;
        request.idempotencyKey = eventId.toString();
        request.correlationId = eventId.toString();
        request.maxRetriesOverride = 3;
        request.requireOpenBaoCredentials = false;
        return executor.execute(
            InterconnectionIds.CM_CONMIGO_SANCTION_IMPUGNATION,
            InterconnectionIds.CM_CONMIGO_SANCTION_IMPUGNATION_INTERFACE,
            request
        );
    }

    private static UUID requiredUuid(JsonNode payload, String field) {
        try { return UUID.fromString(payload.path(field).asText()); }
        catch (RuntimeException error) { throw new IllegalArgumentException(field + " inválido", error); }
    }
}
