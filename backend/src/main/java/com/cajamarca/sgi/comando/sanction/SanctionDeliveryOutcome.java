package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Cómo interpretar la respuesta de DHO a registroComando v2. */
public record SanctionDeliveryOutcome(String status, String errorCode, Long dhoSanctionId) {

    public static SanctionDeliveryOutcome from(IntegrationResult result, ObjectMapper mapper) {
        if (result.statusCode >= 200 && result.statusCode < 300) {
            Long dhoId = null;
            if (result.body != null && !result.body.isBlank()) {
                try {
                    JsonNode response = mapper.readTree(result.body);
                    if (response.has("success") && !response.path("success").asBoolean())
                        return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_FAILED, "DHO_REJECTED", null);
                    JsonNode id = response.path("dhoSanctionId");
                    if (id.canConvertToLong() && id.asLong() > 0) dhoId = id.asLong();
                } catch (Exception ignored) {
                    // Un 2xx es suficiente aunque el cuerpo no sea JSON.
                }
            }
            return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_SENT, null, dhoId);
        }
        if (result.statusCode == 408 || result.statusCode == 429 || result.statusCode >= 500)
            return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_PENDING, "DHO_HTTP_" + result.statusCode, null);
        return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_FAILED, "DHO_HTTP_" + result.statusCode, null);
    }
}
