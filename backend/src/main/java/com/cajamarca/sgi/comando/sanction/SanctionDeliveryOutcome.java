package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Cómo interpretar la respuesta de DHO (registroComando v2) y de CM Conmigo. */
public record SanctionDeliveryOutcome(String status, String errorCode, Long dhoSanctionId) {

    /** Respuesta de CM Conmigo: 2xx con accepted!=false es envío; taskId se guarda como referencia. */
    public record Conmigo(String status, String errorCode, String taskId) {}

    public static Conmigo fromConmigo(IntegrationResult result, ObjectMapper mapper) {
        if (result.statusCode >= 200 && result.statusCode < 300) {
            String taskId = null;
            if (result.body != null && !result.body.isBlank()) {
                try {
                    JsonNode response = mapper.readTree(result.body);
                    if (response.has("accepted") && !response.path("accepted").asBoolean())
                        return new Conmigo(SanctionRules.DELIVERY_FAILED, "CM_CON_REJECTED", null);
                    String id = response.path("taskId").asText("");
                    if (!id.isBlank()) taskId = id.length() > 120 ? id.substring(0, 120) : id;
                } catch (Exception ignored) {
                    // Un 2xx es suficiente aunque el cuerpo no sea JSON.
                }
            }
            return new Conmigo(SanctionRules.DELIVERY_SENT, null, taskId);
        }
        if (result.statusCode == 408 || result.statusCode == 429 || result.statusCode >= 500)
            return new Conmigo(SanctionRules.DELIVERY_PENDING, "CM_CON_HTTP_" + result.statusCode, null);
        return new Conmigo(SanctionRules.DELIVERY_FAILED, "CM_CON_HTTP_" + result.statusCode, null);
    }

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
