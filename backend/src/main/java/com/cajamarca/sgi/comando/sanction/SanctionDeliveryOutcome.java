package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Cómo interpretar la respuesta de DHO a registroComando v2. */
public record SanctionDeliveryOutcome(String status, String errorCode, Long dhoSanctionId) {

    /** delivery_last_error admite 500 caracteres: código + ": " + extracto del mensaje de DHO. */
    static final int MAX_ERROR = 500;
    private static final String[] MESSAGE_FIELDS = {"message", "mensaje", "error", "detail", "codigo", "result"};

    public static SanctionDeliveryOutcome from(IntegrationResult result, ObjectMapper mapper) {
        if (result.statusCode >= 200 && result.statusCode < 300) {
            Long dhoId = null;
            if (result.body != null && !result.body.isBlank()) {
                try {
                    JsonNode response = mapper.readTree(result.body);
                    if (response.has("success") && !response.path("success").asBoolean())
                        return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_FAILED,
                            withDetail("DHO_REJECTED", result.body, mapper), null);
                    JsonNode id = response.path("dhoSanctionId");
                    if (id.canConvertToLong() && id.asLong() > 0) dhoId = id.asLong();
                } catch (Exception ignored) {
                    // Un 2xx es suficiente aunque el cuerpo no sea JSON.
                }
            }
            return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_SENT, null, dhoId);
        }
        String code = withDetail("DHO_HTTP_" + result.statusCode, result.body, mapper);
        if (result.statusCode == 408 || result.statusCode == 429 || result.statusCode >= 500)
            return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_PENDING, code, null);
        return new SanctionDeliveryOutcome(SanctionRules.DELIVERY_FAILED, code, null);
    }

    /**
     * Código más un extracto de lo que respondió DHO, para diagnosticar sin pedir sus registros:
     * "DHO_HTTP_400: personaId no existe". Del JSON toma message/mensaje/error/detail/codigo/result; si no
     * es JSON, el texto. En una línea y recortado a MAX_ERROR.
     */
    static String withDetail(String code, String body, ObjectMapper mapper) {
        String detail = detail(body, mapper);
        if (detail.isEmpty()) return code;
        String out = code + ": " + detail;
        return out.length() <= MAX_ERROR ? out : out.substring(0, MAX_ERROR - 1) + "…";
    }

    private static String detail(String body, ObjectMapper mapper) {
        if (body == null || body.isBlank()) return "";
        String text = body;
        try {
            JsonNode json = mapper.readTree(body);
            if (json != null && json.isObject()) {
                StringBuilder parts = new StringBuilder();
                for (String field : MESSAGE_FIELDS) {
                    JsonNode v = json.path(field);
                    if (v.isValueNode() && !v.asText().isBlank()) {
                        if (!parts.isEmpty()) parts.append(" · ");
                        parts.append(v.asText().trim());
                    }
                }
                if (!parts.isEmpty()) text = parts.toString();
            }
        } catch (Exception ignored) {
            // No es JSON: se usa el texto tal cual.
        }
        return text.replaceAll("\\s+", " ").trim();
    }
}
