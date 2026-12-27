package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * VISINT real (POST multipart/form-data, ver docs/API_CONTRACTS.md): en "image" va la foto del agente y en
 * "referenceImages" (+ "referenceIds") las fotos estándar del Hito (1 a 5). VISINT responde el status y la foto estándar que coincidió.
 * La URL la da {@link VisintEndpoint} (CORE y, si falla, SGI_VISINT_URL). El token también: el que CORE entrega en la misma
 * respuesta (credentialRef) y, si no lo entrega, SGI_VISINT_TOKEN. Va en sgi.visint.auth-header (X-API-Key por defecto).
 */
@ApplicationScoped
public class HttpVisintAdapter implements VisintPort {
    private static final Logger LOG = Logger.getLogger(HttpVisintAdapter.class);
    @Inject StorageService storage;
    @Inject ObjectMapper mapper;
    @Inject VisintEndpoint endpoint;
    @ConfigProperty(name="sgi.visint.token") Optional<String> token;
    @ConfigProperty(name="sgi.visint.auth-header", defaultValue="X-API-Key") String authHeader;
    @ConfigProperty(name="sgi.visint.auth-scheme") Optional<String> authScheme;
    @ConfigProperty(name="sgi.visint.timeout-seconds", defaultValue="60") int timeoutSeconds;
    /** Porte revisa dos fotos completas: VISINT responde TIMEOUT a los 180 s. */
    @ConfigProperty(name="sgi.visint.uniform-timeout-seconds", defaultValue="200") int uniformTimeoutSeconds;

    @Override
    public ReviewResult review(ReviewRequest r) {
        VisintEndpoint.Resolution target = endpoint.resolve(false);
        if (target.url() == null) throw new VisintUnavailableException("VISINT no configurado: " + target.coreError() + " y SGI_VISINT_URL está vacío");
        String url = target.url();
        String credential = credential(target.token(), token);
        LOG.debugf("Token de VISINT: %s", target.token() != null ? "CORE" : credential != null ? "SGI_VISINT_TOKEN" : "ninguno");
        Multipart form = new Multipart();
        boolean uniform = ValidationType.UNIFORM.equals(r.validationType());
        // Porte: el mismo requestId en cada reintento (VISINT puede haber terminado en segundo plano y devuelve lo guardado).
        form.field("requestId", uniform ? r.reviewId().toString() : r.reviewId() + "-" + r.attempt());
        form.field("source", "SGI_COM");
        form.field("companyId", r.companyId());
        form.field("pointId", r.pointId());
        form.field("postId", r.postId());
        form.field("serviceType", serviceType(r.taskType()));
        // Campo obligatorio de VISINT (POST /v1/validate): site (lugar contra fotos estándar), face (rostro contra la foto
        // del empleado) o credential. Sin él VISINT responde 422.
        form.field("domain", ValidationType.domain(r.validationType()));
        form.field("serviceId", r.serviceId());
        form.field("activityId", r.activityId());
        EvidenceRef photo = r.evidence();
        form.field("evidenceId", photo.evidenceId());
        // Umbral de decisión que exige VISINT en cada petición: PASS si la mejor coincidencia lo alcanza o supera.
        if (!uniform) form.field("matchThreshold", MatchThreshold.format(r.matchThreshold()));
        form.field("capturedAt", photo.capturedAt());
        form.field("latitude", photo.latitude());
        form.field("longitude", photo.longitude());
        form.file("image", photo.evidenceId().toString(), photo.contentType(), photo(photo.bucket(), photo.objectKey()));
        EvidenceRef side = r.sideEvidence();
        if (side != null) form.file("sideImage", side.evidenceId().toString(), side.contentType(), photo(side.bucket(), side.objectKey()));
        for (StandardRef s : r.standards()) {
            form.file("referenceImages", s.imageId().toString(), s.contentType(), photo(s.bucket(), s.objectKey()));
            form.field("referenceIds", s.imageId());
        }
        InlineRef inline = r.inlineReference();
        if (inline != null) {
            form.file("referenceImages", inline.referenceId().toString(), inline.contentType(), inline.content());
            form.field("referenceIds", inline.referenceId());
        }
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(uniform ? uniformTimeoutSeconds : timeoutSeconds))
            .header("Content-Type", "multipart/form-data; boundary=" + form.boundary)
            .header("X-Correlation-Id", r.correlationId().toString())
            .POST(HttpRequest.BodyPublishers.ofByteArray(form.bytes()));
        if (credential != null) req.header(authHeader, authScheme.filter(s -> !s.isBlank()).map(s -> s + " " + credential).orElse(credential));
        HttpResponse<String> res;
        try {
            res = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build().send(req.build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new VisintUnavailableException("VISINT no disponible: llamada interrumpida", e);
        } catch (Exception e) {
            LOG.warnf("VISINT no respondió en %s (requestId %s-%d): %s", url, r.reviewId(), r.attempt(), e.getMessage());
            throw new VisintUnavailableException("VISINT no disponible: " + e.getMessage(), e);
        }
        if (res.statusCode() / 100 != 2) {
            String body = res.body() == null ? "" : res.body().replaceAll("\\s+", " ").trim();
            String detail = "VISINT respondió HTTP " + res.statusCode() + (body.isEmpty() ? "" : ": " + body.substring(0, Math.min(300, body.length())));
            // 5xx, 429 y 408 son fallas temporales aunque traigan cuerpo (p. ej. 503 mientras VISINT carga los modelos al
            // reconstruir su contenedor, o 500 + ERROR_VISINT): siempre se reintentan, nunca se leen como veredicto.
            if (retryable(res.statusCode())) {
                LOG.warnf("VISINT no disponible en %s (requestId %s-%d): HTTP %d, se reintentará", url, r.reviewId(), r.attempt(), res.statusCode());
                throw new VisintUnavailableException(detail);
            }
            // Otro 4xx con veredicto estructurado: se interpreta su status.
            if (hasStatus(res.body(), mapper)) return uniform ? parseUniform(res.body(), mapper) : parseResult(res.body(), mapper);
            throw new VisintUnavailableException(detail);
        }
        return uniform ? parseUniform(res.body(), mapper) : parseResult(res.body(), mapper);
    }

    /**
     * Porte. PASS cumple; FAIL_NON_COMPLIANT no cumple; REVIEW_REQUIRED va a revisión humana (queda como FAIL con
     * reasonCode HUMAN_REVIEW_REQUIRED, que la pantalla muestra como "Para revisar"). FAIL_QUALITY / FAIL_INVALID_IMAGE no son
     * una falta del agente: las fotos no se pudieron inspeccionar (ERROR). Se conserva el bloque "uniform".
     */
    static ReviewResult parseUniform(String json, ObjectMapper mapper) {
        ReviewResult r = parseResult(json, mapper);
        JsonNode n;
        try { n = mapper.readTree(json); } catch (Exception e) { throw new VisintUnavailableException("Respuesta de VISINT inválida", e); }
        String status = n.path("status").asText("").toUpperCase(Locale.ROOT);
        boolean unusable = status.equals("FAIL_QUALITY") || status.equals("FAIL_INVALID_IMAGE");
        JsonNode detail = n.path("uniform");
        return new ReviewResult(r.externalId(), unusable ? "ERROR" : r.result(), r.findings(), null, r.reasonCode(), r.modelVersion(),
            r.qualityValid(), r.qualityScore(), r.matchCompatible(), r.matchScore(), detail.isObject() ? detail.toString() : null);
    }

    /** Códigos HTTP que indican que VISINT no pudo atender ahora (arranque, sobrecarga, error interno): se reintentan. */
    static boolean retryable(int httpStatus) { return httpStatus >= 500 || httpStatus == 429 || httpStatus == 408; }

    /** Token para VISINT: el de CORE si vino; si no, SGI_VISINT_TOKEN; null si no hay ninguno. */
    static String credential(String fromCore, Optional<String> configured) {
        if (fromCore != null && !fromCore.isBlank()) return fromCore.trim();
        return configured.filter(v -> !v.isBlank()).map(String::trim).orElse(null);
    }

    /**
     * Estados del plan de integración VISINT: PASS → cumple. FAIL_QUALITY / FAIL_NO_MATCH / FAIL_INVALID_IMAGE (u otro con
     * match.compatible=false) → no cumple. TIMEOUT / PROCESSING → VISINT no alcanzó a evaluar: se reintenta. ERROR_VISINT (error
     * interno de VISINT, aunque venga con HTTP 500) → se reintenta. Otro ERROR_* → ERROR (falla técnica, no es incumplimiento). Los puntajes (quality/match) se guardan solo como dato: no cambian el veredicto.
     */
    public static ReviewResult parseResult(String json, ObjectMapper mapper) {
        JsonNode n;
        try { n = mapper.readTree(json); } catch (Exception e) { throw new VisintUnavailableException("Respuesta de VISINT inválida", e); }
        String status = n.path("status").asText("").toUpperCase(Locale.ROOT);
        String reason = text(n, "reasonCode");
        if (status.isEmpty()) throw new VisintUnavailableException("Respuesta de VISINT sin status");
        if (status.equals("TIMEOUT") || status.equals("PROCESSING") || (reason != null && reason.toUpperCase(Locale.ROOT).endsWith("TIMEOUT")))
            throw new VisintUnavailableException("VISINT no alcanzó a evaluar (" + (reason == null ? status : reason) + ")");
        // Error interno de VISINT (la guía lo responde como HTTP 500): suele ser pasajero, se reintenta igual que un timeout
        // hasta sgi.visint.max-attempts; agotados los intentos la revisión queda en ERROR_FINAL.
        if (status.equals("ERROR_VISINT"))
            throw new VisintUnavailableException("VISINT tuvo un error interno (" + (reason == null ? status : reason) + ")");
        String result = status.equals("PASS") ? "PASS"
            : status.startsWith("FAIL") ? "FAIL"
            : status.startsWith("ERROR") ? "ERROR"
            : n.path("match").path("compatible").isBoolean() && !n.path("match").path("compatible").asBoolean() ? "FAIL" : "ERROR";
        String code = reason == null ? status : reason;
        String findings = "Código VISINT: " + code + (!code.equals(status) && !result.equals("PASS") ? " (" + status + ")" : "");
        return new ReviewResult(text(n, "requestId"), result, findings, result.equals("PASS") ? uuid(text(n, "matchedReferenceId")) : null, code, text(n, "modelVersion"),
            bool(n.path("quality"), "valid"), number(n.path("quality"), "score"), bool(n.path("match"), "compatible"), number(n.path("match"), "score"));
    }

    /** Si no se puede leer una foto se trata como falla temporal: sigue la regla de reintentos y termina en ERROR_FINAL. */
    private byte[] photo(String bucket, String key) {
        try { return storage.read(bucket, key); }
        catch (RuntimeException e) { throw new VisintUnavailableException("No se pudo leer la foto para VISINT: " + e.getMessage(), e); }
    }

    private static boolean hasStatus(String json, ObjectMapper mapper) {
        try { return json != null && !mapper.readTree(json).path("status").asText("").isBlank(); } catch (Exception e) { return false; }
    }

    static String serviceType(String taskType) {
        return switch (taskType) { case "PATROL_CHECKPOINT" -> "PATRULLA"; case "CONSIGNMENT_EVIDENCE" -> "CONSIGNA"; case "LOGBOOK_FIELD" -> "BITACORA"; case "POST_CONFIG" -> "RELEVO"; default -> taskType; };
    }
    private static Boolean bool(JsonNode n, String f) { return n.path(f).isBoolean() ? n.path(f).asBoolean() : null; }
    private static Double number(JsonNode n, String f) { return n.path(f).isNumber() ? n.path(f).asDouble() : null; }
    private static String text(JsonNode n, String f) { return n.hasNonNull(f) && !n.path(f).asText().isBlank() ? n.path(f).asText() : null; }
    private static UUID uuid(String s) { try { return s == null ? null : UUID.fromString(s); } catch (IllegalArgumentException e) { return null; } }

    /** Cuerpo multipart/form-data mínimo (campos de texto y archivos). */
    static final class Multipart {
        final String boundary = "sgi-" + UUID.randomUUID();
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        void field(String name, Object value) {
            if (value == null) return;
            write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n");
        }
        void file(String name, String baseName, String contentType, byte[] data) {
            String ext = switch (contentType == null ? "" : contentType) { case "image/png" -> ".png"; case "image/webp" -> ".webp"; default -> ".jpg"; };
            write("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"; filename=\"" + baseName + ext + "\"\r\nContent-Type: "
                + (contentType == null ? "image/jpeg" : contentType) + "\r\n\r\n");
            out.writeBytes(data);
            write("\r\n");
        }
        byte[] bytes() { write("--" + boundary + "--\r\n"); return out.toByteArray(); }
        private void write(String s) { out.writeBytes(s.getBytes(StandardCharsets.UTF_8)); }
    }
}
