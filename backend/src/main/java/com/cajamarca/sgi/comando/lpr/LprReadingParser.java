package com.cajamarca.sgi.comando.lpr;

import com.cajamarca.sgi.comando.storage.Digests;
import com.cajamarca.sgi.comando.storage.ImageSniffer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Valida una lectura LPR (diccionario de datos LPR para Cajamarca) y junta todos los campos rechazados en un solo
 * {@code 400 INVALID_PAYLOAD}. Una imagen más grande que el límite responde {@code 413} sin decodificarla.
 * <p>Obligatorios en v1: {@code id}, {@code license_plate}, {@code detected}, {@code camera_id}, {@code confidences},
 * {@code frame_resolution}, {@code bbox_car}, {@code bbox_plate}, {@code image_base64} y {@code plate_base64}. Los
 * demás campos del diccionario son opcionales, pero si llegan deben tener el tipo correcto.
 */
final class LprReadingParser {
    /** Límites de validación (configurables por ambiente en {@link LprReadingResource}). */
    record Limits(Duration maxAge, Duration futureSkew, int maxImageBytes, int maxPlateImageBytes) {}

    static final Pattern READING_ID = Pattern.compile("^[A-Za-z0-9_-]{8,40}$");
    static final Pattern PLATE = Pattern.compile("^[A-Z0-9]{1,16}$");
    private static final ObjectMapper CANONICAL = JsonMapper.builder()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();

    private final JsonNode body;
    private final List<LprException.FieldError> errors = new ArrayList<>();

    private LprReadingParser(JsonNode body) { this.body = body; }

    static LprReading parse(JsonNode body, Instant now, Limits limits) {
        if (body == null || !body.isObject())
            throw LprException.invalid(List.of(new LprException.FieldError("body", "Debe ser un objeto JSON con una lectura.")));
        return new LprReadingParser(body).read(now, limits);
    }

    private LprReading read(Instant now, Limits limits) {
        // Las imágenes primero: si alguna es demasiado grande se responde 413 sin decodificar nada más.
        byte[] image = image("image_base64", limits.maxImageBytes());
        byte[] plate = image("plate_base64", limits.maxPlateImageBytes());

        String readingId = text("id", true, 40);
        if (readingId != null && !READING_ID.matcher(readingId).matches())
            reject("id", "De 8 a 40 caracteres: letras, dígitos, - o _.");
        String licensePlate = text("license_plate", true, 16);
        if (licensePlate != null) {
            licensePlate = licensePlate.toUpperCase(Locale.ROOT);
            if (!PLATE.matcher(licensePlate).matches()) reject("license_plate", "Solo mayúsculas y dígitos, sin guiones ni espacios.");
        }
        Instant detected = instant("detected", true);
        if (detected != null) {
            if (detected.isAfter(now.plus(limits.futureSkew())))
                reject("detected", "Está en el futuro respecto de la hora de SGI Comando.");
            else if (detected.isBefore(now.minus(limits.maxAge())))
                reject("detected", "Es más antigua que " + limits.maxAge().toHours() + " horas; no se acepta.");
        }
        Instant created = instant("created", false), updated = instant("updated", false);
        Long eventType = integer("event_type", false, Integer.MIN_VALUE, Integer.MAX_VALUE);
        String objectDetection = text("object_detection", false, 40);
        String trackerId = text("tracker_id", false, 60);
        String podName = text("pod_name", false, 120);

        Long cameraId = integer("camera_id", true, 0, Long.MAX_VALUE);
        String cameraLabel = text("camera_label", false, 160);
        String cameraExternalId = text("camera_external_id", false, 120);
        Long cameraGroupId = integer("camera_group_id", false, 0, Long.MAX_VALUE);
        String cameraGroupExternalId = text("camera_group_external_id", false, 120);
        Long clientId = integer("client_id", false, 0, Long.MAX_VALUE);
        Long clientExternalId = integer("client_external_id", false, 0, Long.MAX_VALUE);

        String vehicleType = lower(text("vehicle_type", false, 40));
        String carType = lower(text("car_type", false, 40));
        String carColor = lower(text("car_color", false, 40));
        String carBrand = lower(text("car_brand", false, 80));
        String carModel = lower(text("car_model", false, 80));

        Long direction = direction();
        String directionLabel = text("direction_label", false, 120);

        BigDecimal confidence = confidence();
        int[] frame = frame();
        String bboxCar = box("bbox_car", body.get("bbox_car"), true);
        String bboxPlate = box("bbox_plate", body.get("bbox_plate"), true);
        String bboxList = boxList();
        Boolean occlusion = bool("occlusion");
        Long occlusionPlate = integer("occlusion_plate", false, 0, 1);
        Long countOcclusion = integer("count_oclusion", false, 0, Integer.MAX_VALUE);

        if (!errors.isEmpty()) throw LprException.invalid(errors);

        String imageSha = Digests.sha256Hex(image), plateSha = Digests.sha256Hex(plate);
        return new LprReading(readingId, licensePlate, detected, created, updated,
                toInt(eventType), objectDetection, trackerId, podName,
                cameraId, cameraLabel, cameraExternalId, cameraGroupId, cameraGroupExternalId, clientId, clientExternalId,
                vehicleType, carType, carColor, carBrand, carModel,
                toInt(direction), directionLabel,
                confidence, frame[0], frame[1], bboxCar, bboxPlate, bboxList,
                occlusion, toInt(occlusionPlate), toInt(countOcclusion),
                image, imageSha, plate, plateSha, contentSha256(imageSha, plateSha));
    }

    /** Huella del contenido: el cuerpo con las claves ordenadas y cada base64 sustituido por el sha256 de su imagen. */
    private String contentSha256(String imageSha, String plateSha) {
        ObjectNode copy = body.deepCopy();
        copy.put("image_base64", "sha256:" + imageSha);
        copy.put("plate_base64", "sha256:" + plateSha);
        try {
            String canonical = CANONICAL.writeValueAsString(CANONICAL.convertValue(copy, Object.class));
            return Digests.sha256Hex(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { throw new IllegalStateException("No se pudo calcular la huella de la lectura", e); }
    }

    // ---------- campos ----------

    private String text(String field, boolean required, int max) {
        JsonNode n = body.get(field);
        if (n == null || n.isNull()) { if (required) reject(field, "Es obligatorio."); return null; }
        if (!n.isTextual()) { reject(field, "Debe ser texto."); return null; }
        String v = n.textValue().trim();
        if (v.isEmpty()) { if (required) reject(field, "Es obligatorio."); return null; }
        if (v.length() > max) { reject(field, "Máximo " + max + " caracteres."); return null; }
        return v;
    }

    private Long integer(String field, boolean required, long min, long max) {
        JsonNode n = body.get(field);
        if (n == null || n.isNull()) { if (required) reject(field, "Es obligatorio."); return null; }
        if (!n.isIntegralNumber() || !n.canConvertToLong()) { reject(field, "Debe ser un número entero."); return null; }
        long v = n.longValue();
        if (v < min || v > max) { reject(field, "Fuera de rango (" + min + " a " + max + ")."); return null; }
        return v;
    }

    private Instant instant(String field, boolean required) {
        String v = text(field, required, 40);
        if (v == null) return null;
        try { return OffsetDateTime.parse(v).toInstant(); }
        catch (DateTimeParseException e) { reject(field, "Debe ser fecha ISO 8601 con zona, por ejemplo 2026-12-05T14:32:18.412Z."); return null; }
    }

    private Boolean bool(String field) {
        JsonNode n = body.get(field);
        if (n == null || n.isNull()) return null;
        if (!n.isBoolean()) { reject(field, "Debe ser true o false."); return null; }
        return n.booleanValue();
    }

    /** {@code direction}: entero, o "" si la cámara no tiene sentido configurado. */
    private Long direction() {
        JsonNode n = body.get("direction");
        if (n != null && n.isTextual() && n.textValue().isBlank()) return null;
        return integer("direction", false, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    private BigDecimal confidence() {
        JsonNode n = body.get("confidences");
        if (n == null || n.isNull()) { reject("confidences", "Es obligatorio."); return null; }
        if (!n.isNumber()) { reject("confidences", "Debe ser un número de 0 a 1."); return null; }
        BigDecimal v = n.decimalValue();
        if (v.signum() < 0 || v.compareTo(BigDecimal.ONE) > 0) { reject("confidences", "Debe estar entre 0 y 1."); return null; }
        return v;
    }

    private int[] frame() {
        JsonNode n = body.get("frame_resolution");
        if (n == null || n.isNull()) { reject("frame_resolution", "Es obligatorio."); return new int[] {0, 0}; }
        JsonNode w = n.path("width"), h = n.path("height");
        if (!n.isObject() || !w.isIntegralNumber() || !h.isIntegralNumber() || w.asLong() <= 0 || h.asLong() <= 0
                || w.asLong() > 20_000 || h.asLong() > 20_000) {
            reject("frame_resolution", "Debe ser {width, height} con enteros positivos en píxeles.");
            return new int[] {0, 0};
        }
        return new int[] {w.intValue(), h.intValue()};
    }

    /** Caja {@code {points: [[x, y], [ancho, alto]]}} en píxeles. x e y pueden salir del cuadro (vehículo entrando). */
    private String box(String field, JsonNode n, boolean required) {
        if (n == null || n.isNull()) { if (required) reject(field, "Es obligatorio."); return null; }
        JsonNode p = n.path("points");
        boolean ok = n.isObject() && p.isArray() && p.size() == 2;
        for (int i = 0; ok && i < 2; i++) {
            JsonNode pair = p.get(i);
            ok = pair.isArray() && pair.size() == 2 && pair.get(0).isNumber() && pair.get(1).isNumber();
        }
        if (ok) ok = p.get(1).get(0).doubleValue() > 0 && p.get(1).get(1).doubleValue() > 0;
        if (!ok) { reject(field, "Debe ser {points: [[x, y], [ancho, alto]]} con ancho y alto positivos."); return null; }
        return n.toString();
    }

    private String boxList() {
        JsonNode n = body.get("bbox_list");
        if (n == null || n.isNull()) return null;
        if (!n.isObject()) { reject("bbox_list", "Debe ser un objeto con car_metadata y license_plate."); return null; }
        for (String part : List.of("car_metadata", "license_plate")) {
            JsonNode item = n.get(part);
            if (item == null || item.isNull()) continue;
            box("bbox_list." + part, item, false);
            JsonNode t = item.get("time_detection");
            if (t != null && !t.isNull()) {
                try { OffsetDateTime.parse(t.asText()); }
                catch (DateTimeParseException e) { reject("bbox_list." + part + ".time_detection", "Debe ser fecha ISO 8601 con zona."); }
            }
        }
        return n.toString();
    }

    /** JPEG en base64 estándar (RFC 4648), sin prefijo data:. */
    private byte[] image(String field, int maxBytes) {
        JsonNode n = body.get(field);
        if (n == null || n.isNull() || n.isTextual() && n.textValue().isBlank()) { reject(field, "Es obligatorio."); return null; }
        if (!n.isTextual()) { reject(field, "Debe ser texto en base64."); return null; }
        String v = n.textValue().trim();
        if (v.regionMatches(true, 0, "data:", 0, 5)) { reject(field, "Va sin prefijo data:, solo el base64."); return null; }
        long estimated = (long) v.length() * 3 / 4;
        if (estimated > maxBytes + 2L)
            throw LprException.tooLarge(field, "Máximo " + maxBytes + " bytes de imagen (" + maxBytes / 1024 + " KB).");
        byte[] bytes;
        try { bytes = Base64.getDecoder().decode(v); }
        catch (IllegalArgumentException e) { reject(field, "No es base64 estándar (RFC 4648)."); return null; }
        if (bytes.length > maxBytes)
            throw LprException.tooLarge(field, "Máximo " + maxBytes + " bytes de imagen (" + maxBytes / 1024 + " KB).");
        if (!"image/jpeg".equals(ImageSniffer.detect(bytes))) { reject(field, "Debe ser una imagen JPEG."); return null; }
        return bytes;
    }

    private void reject(String field, String message) { errors.add(new LprException.FieldError(field, message)); }

    private static String lower(String v) { return v == null ? null : v.toLowerCase(Locale.ROOT); }

    private static Integer toInt(Long v) { return v == null ? null : Math.toIntExact(v); }
}
