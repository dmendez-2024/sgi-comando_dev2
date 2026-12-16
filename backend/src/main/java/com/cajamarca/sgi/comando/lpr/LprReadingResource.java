package com.cajamarca.sgi.comando.lpr;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import com.cajamarca.sgi.comando.security.IdentTokenVerifier;
import com.cajamarca.sgi.comando.storage.StorageUnavailableException;
import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Recepción de lecturas de placas (LPR) de un proveedor externo: interconexión {@code LPR_SGI_COM_0001_v001},
 * {@code POST /api/v1/integrations/lpr/readings}. Contrato: docs/INTEGRACION_LPR_ENTRANTE.md.
 * <p>El proveedor entra con un access token de IDENT para SGI_COM (aud=SGI_COM) de una persona con uno de los roles de
 * {@code sgi.lpr.roles}. Para el demo es {@code CLIENTE}; cuando IDENT cree un rol exclusivo del proveedor solo se
 * cambia esa propiedad. En cada envío, en este orden:
 * <ol>
 *   <li>Servicio encendido ({@code sgi.lpr.enabled}); si no, 503.</li>
 *   <li>Token de IDENT válido; si no, 401 {@code INVALID_TOKEN} con {@code WWW-Authenticate: Bearer}.</li>
 *   <li>Token de SGI_COM, rol permitido y la Instancia PE de este SGI Comando; si no, 403.</li>
 *   <li>Límite por remitente; si se supera, 429 {@code RATE_LIMITED} con {@code Retry-After}.</li>
 *   <li>Encabezados y lectura (400 / 413), y guardado sin duplicar (201 / 200 / 409).</li>
 * </ol>
 * Toda respuesta lleva {@code X-Correlation-Id}, {@code X-Contract-Version: v1} y {@code Cache-Control: no-store}, y
 * queda en el log con la etiqueta {@code [SGI-LPR]}.
 */
@Path("/api/v1/integrations/lpr/readings")
@PermitAll
public class LprReadingResource {
    private static final Logger LOG = Logger.getLogger(LprReadingResource.class);
    static final String CONTRACT_VERSION = "v1";
    private static final Pattern CORRELATION = Pattern.compile("^[A-Za-z0-9._:-]{8,80}$");

    @Inject SecurityIdentity identity;
    @Inject TenantContext tenant;
    @Inject LprReadingService service;
    @Inject LprRateLimiter limiter;

    @ConfigProperty(name = "sgi.lpr.enabled", defaultValue = "true") boolean enabled;
    @ConfigProperty(name = "sgi.lpr.roles", defaultValue = "CLIENTE") List<String> roles;
    @ConfigProperty(name = "sgi.lpr.interconnection-id", defaultValue = "LPR_SGI_COM_0001_v001") String interconnectionId;
    @ConfigProperty(name = "sgi.lpr.max-age-hours", defaultValue = "168") long maxAgeHours;
    @ConfigProperty(name = "sgi.lpr.future-skew-seconds", defaultValue = "300") long futureSkewSeconds;
    @ConfigProperty(name = "sgi.lpr.max-image-bytes", defaultValue = "3145728") int maxImageBytes;
    @ConfigProperty(name = "sgi.lpr.max-plate-image-bytes", defaultValue = "524288") int maxPlateImageBytes;

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response receive(JsonNode body,
                            @HeaderParam("Idempotency-Key") String idempotencyKey,
                            @HeaderParam("X-Correlation-Id") String correlationHeader,
                            @HeaderParam("X-Interconnection-Id") String interconnection,
                            @HeaderParam("X-Contract-Version") String version) {
        long started = System.nanoTime();
        String correlation = correlationHeader != null && CORRELATION.matcher(correlationHeader.trim()).matches()
                ? correlationHeader.trim() : "lpr-" + UUID.randomUUID();
        String sender = null, readingId = null, code = null;
        int status;
        Response response;
        try {
            if (!enabled) throw LprException.unavailable("La recepción de lecturas LPR está desactivada en este SGI Comando.", 300);
            LprReadingService.Sender caller = authorize();
            sender = caller.subject();
            Integer wait = limiter.acquire(sender, System.currentTimeMillis());
            if (wait != null) throw new LprException(429, "RATE_LIMITED", "Límite de envíos por minuto superado.", List.of(), wait);
            headers(interconnection, version);
            LprReading reading = LprReadingParser.parse(body, Instant.now(), new LprReadingParser.Limits(
                    Duration.ofHours(maxAgeHours), Duration.ofSeconds(futureSkewSeconds), maxImageBytes, maxPlateImageBytes));
            readingId = reading.readingId();
            if (idempotencyKey == null || !idempotencyKey.trim().equals(readingId))
                throw LprException.invalid(List.of(new LprException.FieldError("Idempotency-Key", "Es obligatorio y debe ser igual al id de la lectura.")));
            LprReadingService.Outcome outcome = service.receive(tenant.instanceCountryId(), caller, reading, correlation);
            status = outcome.duplicate() ? 200 : 201;
            Map<String, Object> entity = new LinkedHashMap<>();
            entity.put("id", outcome.id());
            entity.put("readingId", outcome.readingId());
            entity.put("status", outcome.status());
            entity.put("receivedAt", outcome.receivedAt());
            entity.put("correlationId", correlation);
            response = common(Response.status(status).entity(entity), correlation).build();
        } catch (LprException e) {
            status = e.status;
            code = e.code;
            response = error(e, correlation);
        } catch (StorageUnavailableException e) {
            status = 503;
            code = "UNAVAILABLE";
            LOG.warnf("[SGI-LPR] corr=%s almacenamiento no disponible: %s", correlation, e.getMessage());
            response = error(LprException.unavailable("SGI Comando no puede guardar imágenes en este momento. Reintente con el mismo id.", 30), correlation);
        } catch (RuntimeException e) {
            status = 500;
            code = "INTERNAL_ERROR";
            LOG.errorf(e, "[SGI-LPR] corr=%s error inesperado", correlation);
            response = error(new LprException(500, "INTERNAL_ERROR", "Error inesperado de SGI Comando. Reintente con el mismo id."), correlation);
        }
        LOG.infof("[SGI-LPR] status=%d%s corr=%s sender=%s reading=%s ms=%d", status, code == null ? "" : " code=" + code,
                correlation, sender, readingId, (System.nanoTime() - started) / 1_000_000);
        return response;
    }

    /** Token de IDENT para SGI_COM, con un rol permitido y de la Instancia PE de este SGI Comando. */
    private LprReadingService.Sender authorize() {
        if (identity.isAnonymous() || !IdentIdentity.isIdent(identity))
            throw new LprException(401, "INVALID_TOKEN", "Falta el token de IDENT (Authorization: Bearer), no es válido o venció.");
        if (!IdentTokenVerifier.PROGRAM_WEB.equals(identity.getAttribute(IdentIdentity.PROGRAM)))
            throw new LprException(403, "TOKEN_NOT_ALLOWED", "El token no es de SGI_COM.");
        Set<String> allowed = roles.stream().map(String::trim).filter(r -> !r.isEmpty()).collect(Collectors.toSet());
        if (allowed.stream().noneMatch(identity::hasRole))
            throw new LprException(403, "ROLE_NOT_ALLOWED", "El usuario no tiene un rol habilitado para enviar lecturas LPR.");
        UUID tokenPe = IdentIdentity.instanceCountryId(identity);
        if (tokenPe == null || !tokenPe.equals(tenant.instanceCountryId()))
            throw new LprException(403, "INSTANCE_COUNTRY_MISMATCH", "La Instancia PE del token no es la de este SGI Comando.");
        Object subject = identity.getAttribute(IdentIdentity.IDENTITY_ID);
        String sub = subject == null || subject.toString().isBlank() ? identity.getPrincipal().getName() : subject.toString();
        return new LprReadingService.Sender(sub, identity.getPrincipal().getName());
    }

    /** X-Interconnection-Id y X-Contract-Version son opcionales; si llegan, deben ser los de este servicio. */
    private void headers(String interconnection, String version) {
        List<LprException.FieldError> fields = new ArrayList<>();
        if (interconnection != null && !interconnection.isBlank() && !interconnectionId.equalsIgnoreCase(interconnection.trim()))
            fields.add(new LprException.FieldError("X-Interconnection-Id", "Debe ser " + interconnectionId + "."));
        if (version != null && !version.isBlank() && !CONTRACT_VERSION.equalsIgnoreCase(version.trim()))
            fields.add(new LprException.FieldError("X-Contract-Version", "Solo se admite " + CONTRACT_VERSION + "."));
        if (!fields.isEmpty()) throw new LprException(400, "INVALID_HEADER", "Encabezados no válidos.", fields, null);
    }

    private static Response.ResponseBuilder common(Response.ResponseBuilder b, String correlation) {
        return b.type(MediaType.APPLICATION_JSON_TYPE).header("X-Correlation-Id", correlation)
                .header("X-Contract-Version", CONTRACT_VERSION).header("Cache-Control", "no-store");
    }

    private static Response error(LprException e, String correlation) {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("code", e.code);
        entity.put("message", e.getMessage());
        entity.put("correlationId", correlation);
        entity.put("fields", e.fields.stream().map(f -> Map.of("field", f.field(), "message", f.message())).toList());
        Response.ResponseBuilder b = common(Response.status(e.status).entity(entity), correlation);
        if (e.retryAfterSeconds != null) b.header("Retry-After", e.retryAfterSeconds);
        if (e.status == 401) b.header("WWW-Authenticate", "Bearer");
        return b.build();
    }
}
