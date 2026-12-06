package com.cajamarca.sgi.comando.clientapi;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static com.cajamarca.sgi.comando.clientapi.ClientApiException.invalidParameter;

/** Valida el JSON dentro del guard para registrar el campo rechazado y la correlación. */
final class ClientIncidentInput {
    record Location(double latitude, double longitude, Double accuracyM, String source) {
        Location rounded() {
            return new Location(round(latitude), round(longitude), accuracyM, source);
        }

        private static double round(double value) {
            return BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).doubleValue();
        }
    }

    /** Posición en el plano ATS: fracción 0–1 desde la esquina superior izquierda. */
    record PlanPosition(double x, double y) {}

    /**
     * @param reporterName nombre de quien reporta según su sesión de IDENT; lo pone el backend del CCC (opcional)
     * @param planPosition punto elegido en el plano (opcional)
     */
    record Create(UUID clientRequestId, UUID pointId, UUID postId, UUID categoryId, UUID subcategoryId,
                  UUID incidentTypeId, String severity, String title, String description, Instant occurredAt,
                  Location location, int photoCount, String reporterName, PlanPosition planPosition) {
        Create forHash() {
            return new Create(clientRequestId, pointId, postId, categoryId, subcategoryId, incidentTypeId,
                severity, title, description, occurredAt, location.rounded(), photoCount, reporterName, planPosition);
        }
    }

    static Create create(JsonNode body, String key) {
        if (body == null || !body.isObject()) throw invalidParameter("body", "Se requiere un objeto JSON.");
        UUID id = id(body, "clientRequestId", true);
        if (!id.toString().equalsIgnoreCase(key)) throw invalidParameter("Idempotency-Key", "Debe coincidir con clientRequestId.");
        JsonNode loc = body.path("location");
        double lat = coordinate(loc, "latitude", "location.", 90);
        double lon = coordinate(loc, "longitude", "location.", 180);
        if (lat == 0 && lon == 0) throw invalidParameter("location.latitude", "La ubicación 0,0 no es válida.");
        String source = loc.hasNonNull("source") ? text(loc, "source", 6) : "DEVICE";
        if (!Set.of("DEVICE", "MAP").contains(source)) throw invalidParameter("location.source", "Use DEVICE o MAP.");
        JsonNode count = body.path("photoCount");
        if (body.hasNonNull("photoCount") && (!count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 0 || count.intValue() > 1))
            throw invalidParameter("photoCount", "Debe ser 0 o 1.");
        String severity = text(body, "severity", 8);
        if (!Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL").contains(severity)) throw invalidParameter("severity", "Criticidad no válida.");
        return new Create(id, id(body, "pointId", true), id(body, "postId", false), id(body, "categoryId", true),
            id(body, "subcategoryId", true), id(body, "incidentTypeId", false), severity, text(body, "title", 200),
            text(body, "description", 2000), ClientParams.instant("occurredAt", text(body, "occurredAt", 64)),
            new Location(lat, lon, accuracy(loc, "location."), source), count.asInt(0),
            body.hasNonNull("reporterName") ? text(body, "reporterName", 180) : null, planPosition(body));
    }

    private static PlanPosition planPosition(JsonNode body) {
        if (!body.hasNonNull("planPosition")) return null;
        JsonNode p = body.path("planPosition");
        if (!p.isObject()) throw invalidParameter("planPosition", "Se requiere un objeto con x e y.");
        return new PlanPosition(fraction(p, "x"), fraction(p, "y"));
    }

    private static double fraction(JsonNode node, String name) {
        JsonNode value = node.path(name);
        double n = value.asDouble(Double.NaN);
        if (!value.isNumber() || !Double.isFinite(n) || n < 0 || n > 1)
            throw invalidParameter("planPosition." + name, "Debe ser un número entre 0 y 1.");
        return n;
    }

    static String text(JsonNode body, String name, int max) {
        JsonNode value = body.path(name);
        if (!value.isTextual() || value.asText().isBlank() || value.asText().trim().length() > max
                || value.asText().indexOf(0) >= 0)
            throw invalidParameter(name, "Se requiere texto de hasta " + max + " caracteres.");
        return value.asText().trim();
    }

    static UUID id(JsonNode body, String field, boolean required) {
        if (!required && !body.hasNonNull(field)) return null;
        String value = text(body, field, 36);
        UUID id = ClientParams.requiredUuid(field, value);
        if (!id.toString().equalsIgnoreCase(value)) throw invalidParameter(field, "Se requiere un UUID.");
        return id;
    }

    static double coordinate(JsonNode node, String name, String prefix, int max) {
        return number(node, name, prefix, -max, max);
    }

    static Double accuracy(JsonNode node, String prefix) {
        return node.hasNonNull("accuracyM") ? number(node, "accuracyM", prefix, 0, 10000) : null;
    }

    private static double number(JsonNode node, String name, String prefix, int min, int max) {
        JsonNode value = node.path(name);
        double n = value.asDouble(Double.NaN);
        if (!value.isNumber() || !Double.isFinite(n) || n < min || n > max)
            throw invalidParameter(prefix + name, "Debe ser un número entre " + min + " y " + max + ".");
        return n;
    }
}
