package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reintento de los envíos a DHO que quedaron FAILED (DHO caído, no existe en ese ambiente, rechazo), SIN token
 * como el simulador. Solo responde si operational_setting 'sanction.delivery_retry.enabled' = 'true'
 * (por defecto 'false'); apagado responde 404 y no toca nada.
 *
 *   GET  /api/internal/sanctions/delivery-retry   sanciones con envío FAILED y si el reintento masivo las tomaría
 *   POST /api/internal/sanctions/delivery-retry   vuelve a encolar las FAILED por comunicación
 *        body opcional {"ids":["…"]}               solo esas, por cualquier motivo (ya corregido en DHO)
 *
 * Reencolar = PENDING, intentos en 0 y mismo eventId: el ciclo de envío (cada 30 s) las manda de nuevo y DHO no las
 * duplica. Si DHO ya tenía la sanción (avisó un estado o devolvió su id) no se reenvía: queda SENT.
 */
@Path("/api/internal/sanctions/delivery-retry")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@PermitAll
public class SanctionDeliveryRetryResource {
    private static final Logger LOG = Logger.getLogger(SanctionDeliveryRetryResource.class);
    private static final String ACTOR = "SGI:REINTENTO";
    private static final int MAX = 500;

    @Inject TenantContext tenant;
    @Inject SanctionSettings settings;
    @Inject SanctionService sanctions;
    @Inject EntityManager em;

    public record RetryRequest(List<UUID> ids) {}

    @GET
    public Map<String, Object> failed() {
        UUID instance = requireEnabled();
        return QuarkusTransaction.requiringNew().call(() -> {
            List<Map<String, Object>> items = new ArrayList<>();
            for (SanctionEntity s : SanctionEntity.<SanctionEntity>find(
                    "instanceCountryId=?1 and deliveryStatus=?2 order by createdAt", instance, SanctionRules.DELIVERY_FAILED)
                    .page(0, MAX).list()) {
                Map<String, Object> item = item(s);
                item.put("reintentoMasivo", SanctionDeliveryRetry.connectionFailure(s.deliveryLastError));
                items.add(item);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("envioDhoEncendido", settings.dhoV2Enabled(instance));
            out.put("fallidas", items.size());
            out.put("sanciones", items);
            return out;
        });
    }

    @POST
    public Map<String, Object> retry(RetryRequest body) {
        UUID instance = requireEnabled();
        List<UUID> ids = body == null || body.ids() == null ? List.of() : body.ids().stream().distinct().toList();
        if (ids.size() > MAX) throw error(400, "TOO_MANY_IDS", "Máximo " + MAX + " ids por llamada");
        boolean bulk = ids.isEmpty();
        List<Map<String, Object>> items = QuarkusTransaction.requiringNew().call(() -> {
            List<Map<String, Object>> out = new ArrayList<>();
            List<SanctionEntity> targets = new ArrayList<>();
            if (bulk) targets.addAll(SanctionEntity.<SanctionEntity>find(
                    "instanceCountryId=?1 and deliveryStatus=?2 order by createdAt", instance, SanctionRules.DELIVERY_FAILED)
                .withLock(LockModeType.PESSIMISTIC_WRITE).page(0, MAX).list());
            else for (UUID id : ids) {
                SanctionEntity s = em.find(SanctionEntity.class, id, LockModeType.PESSIMISTIC_WRITE);
                if (s != null && instance.equals(s.instanceCountryId)) targets.add(s);
                else {
                    Map<String, Object> missing = new LinkedHashMap<>();
                    missing.put("id", id);
                    missing.put("resultado", "NO_ENCONTRADA");
                    out.add(missing);
                }
            }
            Instant now = Instant.now();
            for (SanctionEntity s : targets) {
                String previousError = s.deliveryLastError;
                SanctionDeliveryRetry.Result result = SanctionDeliveryRetry.apply(s, bulk, now);
                if (result == SanctionDeliveryRetry.Result.REQUEUED || result == SanctionDeliveryRetry.Result.ALREADY_IN_DHO)
                    sanctions.history(s, result == SanctionDeliveryRetry.Result.REQUEUED ? "RETRY_DELIVERY" : "DELIVERY_CONFIRMED",
                        s.status, s.status, ACTOR, SanctionRules.SYSTEM_ROLE,
                        result == SanctionDeliveryRetry.Result.REQUEUED
                            ? "Reintento del envío a RRHH. Error anterior: " + previousError
                            : "RRHH ya tenía la sanción; el envío queda como enviado.");
                Map<String, Object> item = item(s);
                item.put("errorAnterior", previousError);
                item.put("resultado", label(result));
                out.add(item);
                LOG.infof("sanction_delivery_retry sanction=%s result=%s previous_error=%s", s.id, result, previousError);
            }
            return out;
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("reencoladas", count(items, "REENCOLADA"));
        out.put("yaEnDho", count(items, "YA_EN_DHO"));
        out.put("noReintentadas", items.size() - count(items, "REENCOLADA") - count(items, "YA_EN_DHO"));
        out.put("nota", settings.dhoV2Enabled(instance)
            ? "Las reencoladas se envían en el próximo ciclo (≤30 s). Consulta GET para ver cómo quedaron."
            : "La bandera sanction.dho_v2.enabled está apagada: las reencoladas esperan en cola hasta encenderla.");
        out.put("sanciones", items);
        return out;
    }

    private static String label(SanctionDeliveryRetry.Result result) {
        return switch (result) {
            case REQUEUED -> "REENCOLADA";
            case ALREADY_IN_DHO -> "YA_EN_DHO";
            case NOT_FAILED -> "NO_ESTA_FALLIDA";
            case NOT_RETRYABLE -> "RECHAZO_DE_DATOS";
        };
    }

    private static long count(List<Map<String, Object>> items, String result) {
        return items.stream().filter(i -> result.equals(i.get("resultado"))).count();
    }

    private static Map<String, Object> item(SanctionEntity s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.id);
        m.put("estado", s.status);
        m.put("criticidad", s.severity);
        m.put("personaId", s.personaId);
        m.put("creada", s.createdAt);
        m.put("envio", s.deliveryStatus);
        m.put("intentos", s.deliveryAttempts);
        m.put("ultimoHttp", s.deliveryLastHttpStatus);
        m.put("ultimoError", s.deliveryLastError);
        m.put("dhoSanctionId", s.dhoSanctionId);
        return m;
    }

    private UUID requireEnabled() {
        UUID instance = tenant.instanceCountryId();
        if (!settings.deliveryRetryEnabled(instance))
            throw error(404, "DELIVERY_RETRY_DISABLED", "Reintento de envíos de sanciones apagado");
        return instance;
    }

    private static WebApplicationException error(int status, String code, String message) {
        return new WebApplicationException(Response.status(status).type(MediaType.APPLICATION_JSON)
            .entity(Map.of("error", code, "message", message)).build());
    }
}
