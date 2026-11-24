package com.cajamarca.sgi.comando.sanction;

import java.time.Instant;
import java.util.Set;

/**
 * Reintento manual de los envíos a DHO que quedaron FAILED (Novedades › Sanciones › Con problemas de envío).
 * La sanción vuelve a la cola (PENDING, intentos en 0) y el ciclo de envío la manda con el mismo eventId.
 *
 * <ul>
 *   <li>Si DHO ya la tiene (avisó un estado o devolvió su id), no se reenvía: el envío queda SENT.</li>
 *   <li>El reintento masivo solo toma los fallos de comunicación (DHO caído, tiempo agotado, 5xx, CORE,
 *       reintentos agotados). Un rechazo de DHO por datos (4xx, success:false) volvería a fallar igual.</li>
 *   <li>El reintento de una sola sanción acepta cualquier fallo: quien lo pide ya corrigió el dato en DHO.</li>
 * </ul>
 */
public final class SanctionDeliveryRetry {
    private SanctionDeliveryRetry() {}

    public enum Result { REQUEUED, ALREADY_IN_DHO, NOT_FAILED, NOT_RETRYABLE }

    /** Estados que solo existen después de un aviso de DHO. */
    private static final Set<String> NOTIFIED_BY_DHO =
        Set.of(SanctionRules.REGISTERED, SanctionRules.IMPUGNED, SanctionRules.FIRM, SanctionRules.ANNULLED);

    /** Un fallo de comunicación con DHO, no un rechazo de los datos enviados. */
    public static boolean connectionFailure(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) return true;
        if (errorCode.startsWith("DHO_REJECTED") || errorCode.startsWith("INVALID_LOCAL_PAYLOAD")) return false;
        if (errorCode.startsWith("DHO_HTTP_4"))
            return errorCode.startsWith("DHO_HTTP_408") || errorCode.startsWith("DHO_HTTP_429");
        return true;
    }

    /** Aplica el reintento a la sanción (bloqueada por quien llama). {@code onlyConnection}: modo masivo. */
    public static Result apply(SanctionEntity s, boolean onlyConnection, Instant now) {
        if (!SanctionRules.DELIVERY_FAILED.equals(s.deliveryStatus)) return Result.NOT_FAILED;
        if (s.dhoSanctionId != null || NOTIFIED_BY_DHO.contains(s.status)) {
            SanctionStatusService.markDelivered(s, now);
            s.updatedAt = now;
            return Result.ALREADY_IN_DHO;
        }
        if (onlyConnection && !connectionFailure(s.deliveryLastError)) return Result.NOT_RETRYABLE;
        s.deliveryStatus = SanctionRules.DELIVERY_PENDING;
        s.deliveryAttempts = 0;
        s.deliveryNextAttemptAt = now;
        s.deliveryLastHttpStatus = null;
        s.deliveryLastError = null;
        s.updatedAt = now;
        return Result.REQUEUED;
    }
}
