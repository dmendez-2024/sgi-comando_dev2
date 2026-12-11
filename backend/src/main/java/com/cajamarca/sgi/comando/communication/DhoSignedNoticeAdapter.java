package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.interconnections.GenericInterconnectionExecutor;
import com.cajamarca.sgi.comando.interconnections.IntegrationRequest;
import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.UUID;

/** Salida SGI_COM -> SIC_DHO de la constancia firmada de un Comunicado Oficial. CORE resuelve URL, método y credencial. */
@ApplicationScoped
public class DhoSignedNoticeAdapter {
    @Inject GenericInterconnectionExecutor executor;

    public IntegrationResult send(JsonNode payload) {
        validate(payload);
        String eventId = payload.path("eventId").asText();
        IntegrationRequest request = new IntegrationRequest();
        request.body = payload;
        request.idempotencyKey = eventId;
        request.correlationId = eventId;
        // Pocos reintentos inmediatos: los demás los hace CommunicationDhoSignedWorker con espera creciente.
        request.maxRetriesOverride = 2;
        return executor.execute(InterconnectionIds.DHO_SIGNED_NOTICE, InterconnectionIds.DHO_SIGNED_NOTICE_INTERFACE, request);
    }

    /** Rechaza un cuerpo incompleto antes de llamar a DHO. */
    static void validate(JsonNode payload) {
        requiredUuid(payload, "eventId");
        requiredUuid(payload, "instanceCountryId");
        requiredUuid(payload, "communicationId");
        if (!payload.path("personaId").canConvertToLong() || payload.path("personaId").asLong() <= 0)
            throw new IllegalArgumentException("personaId es obligatorio");
        if (payload.path("signedAt").asText("").isBlank()) throw new IllegalArgumentException("signedAt es obligatorio");
        JsonNode document = payload.path("document");
        if (document.path("contentBase64").asText("").isBlank()) throw new IllegalArgumentException("document.contentBase64 es obligatorio");
        if (document.path("sha256").asText("").length() != 64) throw new IllegalArgumentException("document.sha256 inválido");
    }

    private static void requiredUuid(JsonNode payload, String field) {
        try { UUID.fromString(payload.path(field).asText()); }
        catch (RuntimeException error) { throw new IllegalArgumentException(field + " inválido", error); }
    }
}
