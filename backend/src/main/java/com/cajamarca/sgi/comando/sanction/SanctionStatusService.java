package com.cajamarca.sgi.comando.sanction;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/** Aplica, de forma idempotente, los avisos de estado que SIC:DHO envía por sanción (contrato v2). */
@ApplicationScoped
public class SanctionStatusService {
    @Inject SanctionService sanctions;
    @Inject com.cajamarca.sgi.comando.settings.SanctionSettings settings;

    public record StatusNotice(UUID eventId, UUID sanctionId, Long dhoSanctionId, String estado,
                               String responsable, String observacion, Instant fechaDecision) {}

    public void apply(StatusNotice notice) {
        if (notice.eventId() == null) throw error(400, "INVALID_EVENTID");
        if (notice.dhoSanctionId() == null || notice.dhoSanctionId() <= 0) throw error(400, "INVALID_DHO_SANCTION_ID");
        if (notice.fechaDecision() == null) throw error(400, "INVALID_DECIDED_AT");
        String next = SanctionRules.fromDhoState(notice.estado());
        if (next == null) throw error(400, "INVALID_STATUS");
        String hash = hash(notice, next);

        SanctionEntity s = SanctionEntity.find("id=?1", notice.sanctionId())
            .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (s == null) throw error(404, "SANCTION_NOT_FOUND");

        if (notice.eventId().equals(s.lastEventId)) {
            if (!hash.equals(s.lastEventHash)) throw error(409, "EVENT_ID_REUSED");
            return;
        }
        if (s.dhoSanctionId != null && !s.dhoSanctionId.equals(notice.dhoSanctionId()))
            throw error(409, "DHO_SANCTION_ID_CONFLICT");
        if (SanctionRules.FIRM.equals(next) && s.impugnable && SanctionRules.IMPUGNED.equals(s.status) && notice.responsable() == null)
            throw error(400, "INVALID_RESPONSIBLE");
        if (!SanctionRules.canApplyDhoState(s.status, next)) throw error(409, "INVALID_TRANSITION_FROM_" + s.status);
        if (SanctionRules.IMPUGNED.equals(next)
            && !SanctionRules.impugnationInTime(s.status, notice.fechaDecision(), s.impugnationDueAt))
            throw error(409, "IMPUGNATION_OUT_OF_TIME");
        if (SanctionRules.ANNULLED.equals(next) && !s.impugnable) throw error(409, "SANCTION_NOT_IMPUGNABLE");
        if (SanctionRules.IMPUGNED.equals(next) && !s.impugnable) throw error(409, "SANCTION_NOT_IMPUGNABLE");

        String previous = s.status;
        s.status = next;
        s.dhoSanctionId = notice.dhoSanctionId();
        s.dhoStatusAt = notice.fechaDecision();
        if (SanctionRules.REGISTERED.equals(next) && s.impugnationDueAt == null && s.impugnable)
            s.impugnationDueAt = SanctionRules.impugnationDueAt(s.severity, notice.fechaDecision(),
                settings.impugnationWindow(s.instanceCountryId));
        if (SanctionRules.FIRM.equals(next) && s.firmAt == null) s.firmAt = notice.fechaDecision();
        if (SanctionRules.IMPUGNED.equals(next)) s.firmAt = null;
        if (notice.responsable() != null) s.dhoResponsible = notice.responsable();
        if (notice.observacion() != null) s.dhoObservation = notice.observacion();
        s.lastEventId = notice.eventId();
        s.lastEventHash = hash;
        s.updatedAt = Instant.now();
        markDelivered(s, s.updatedAt);
        if (!previous.equals(next))
            sanctions.history(s, "DHO_STATUS", previous, next,
                notice.responsable() == null ? "SIC:DHO" : notice.responsable(), "SIC_DHO", notice.observacion());
    }

    /**
     * Un aviso de DHO sobre la sanción prueba que DHO la recibió: el envío queda SENT aunque la respuesta a
     * registroComando haya sido un error o un corte por tiempo, y deja de reintentarse. El último error se
     * conserva como referencia.
     */
    static void markDelivered(SanctionEntity s, Instant now) {
        if (SanctionRules.DELIVERY_SENT.equals(s.deliveryStatus)) return;
        s.deliveryStatus = SanctionRules.DELIVERY_SENT;
        if (s.deliverySentAt == null) s.deliverySentAt = now;
        s.deliveryNextAttemptAt = null;
    }

    private static String hash(StatusNotice n, String status) {
        String canonical = n.eventId() + "|" + n.sanctionId() + "|" + n.dhoSanctionId() + "|" + status + "|"
            + (n.responsable() == null ? "" : n.responsable()) + "|" + (n.observacion() == null ? "" : n.observacion())
            + "|" + n.fechaDecision();
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException("No se pudo calcular la idempotencia del aviso", error);
        }
    }

    private static WebApplicationException error(int status, String message) {
        return new WebApplicationException(Response.status(status).type(MediaType.APPLICATION_JSON)
            .entity(Map.of("message", message)).build());
    }
}
