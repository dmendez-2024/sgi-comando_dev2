package com.cajamarca.sgi.comando.sanction;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reintento manual de los envíos a DHO que quedaron FAILED. */
class SanctionDeliveryRetryTest {
    private static final Instant NOW = Instant.parse("2026-11-24T16:00:00Z");

    private static SanctionEntity failed(String error) {
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID();
        s.status = SanctionRules.APPROVED;
        s.deliveryStatus = SanctionRules.DELIVERY_FAILED;
        s.deliveryAttempts = 10;
        s.deliveryLastHttpStatus = 503;
        s.deliveryLastError = error;
        return s;
    }

    @Test
    void aConnectionFailureGoesBackToTheQueue() {
        SanctionEntity s = failed("TRANSPORT_TIMEOUT");
        assertEquals(SanctionDeliveryRetry.Result.REQUEUED, SanctionDeliveryRetry.apply(s, true, NOW));
        assertEquals(SanctionRules.DELIVERY_PENDING, s.deliveryStatus);
        assertEquals(0, s.deliveryAttempts, "Vuelve a tener todos sus intentos");
        assertEquals(NOW, s.deliveryNextAttemptAt, "La toma el próximo ciclo");
        assertNull(s.deliveryLastError);
        assertNull(s.deliveryLastHttpStatus);
    }

    @Test
    void whatCountsAsAConnectionFailure() {
        for (String code : new String[]{"TRANSPORT_TIMEOUT", "TRANSPORT_FAILURE", "MAX_ATTEMPTS_REACHED", "CIRCUIT_OPEN",
                "CORE_RESOLUTION_FAILED", "DHO_HTTP_503: caído", "DHO_HTTP_500", "DHO_HTTP_408", "DHO_HTTP_429", null})
            assertTrue(SanctionDeliveryRetry.connectionFailure(code), code);
        for (String code : new String[]{"DHO_HTTP_400: personaId no existe", "DHO_HTTP_422", "DHO_REJECTED: Empleado inactivo",
                "INVALID_LOCAL_PAYLOAD"})
            assertFalse(SanctionDeliveryRetry.connectionFailure(code), code);
    }

    @Test
    void theBulkRetryLeavesDataRejectionsAlone() {
        SanctionEntity s = failed("DHO_REJECTED: Empleado inactivo");
        assertEquals(SanctionDeliveryRetry.Result.NOT_RETRYABLE, SanctionDeliveryRetry.apply(s, true, NOW));
        assertEquals(SanctionRules.DELIVERY_FAILED, s.deliveryStatus);
        assertEquals("DHO_REJECTED: Empleado inactivo", s.deliveryLastError);
    }

    @Test
    void oneSanctionCanBeRetriedWhateverTheReason() {
        SanctionEntity s = failed("DHO_HTTP_400: personaId no existe");
        assertEquals(SanctionDeliveryRetry.Result.REQUEUED, SanctionDeliveryRetry.apply(s, false, NOW));
        assertEquals(SanctionRules.DELIVERY_PENDING, s.deliveryStatus);
    }

    @Test
    void ifDhoAlreadyHasItItIsNotSentAgain() {
        // Caso 33728 en Dev: DHO avisó Registrada/Impugnada pero registroComando respondió 400.
        SanctionEntity notified = failed("DHO_HTTP_400: Error al procesar");
        notified.status = SanctionRules.IMPUGNED;
        assertEquals(SanctionDeliveryRetry.Result.ALREADY_IN_DHO, SanctionDeliveryRetry.apply(notified, true, NOW));
        assertEquals(SanctionRules.DELIVERY_SENT, notified.deliveryStatus);
        assertEquals(NOW, notified.deliverySentAt);
        assertNull(notified.deliveryNextAttemptAt);

        SanctionEntity withId = failed("TRANSPORT_TIMEOUT");
        withId.dhoSanctionId = 33725L;
        assertEquals(SanctionDeliveryRetry.Result.ALREADY_IN_DHO, SanctionDeliveryRetry.apply(withId, false, NOW));
        assertEquals(SanctionRules.DELIVERY_SENT, withId.deliveryStatus);
    }

    @Test
    void theEndpointIsOffUnlessTheDatabaseSaysTrue() {
        var key = com.cajamarca.sgi.comando.settings.SanctionSettings.DELIVERY_RETRY_ENABLED;
        assertFalse(com.cajamarca.sgi.comando.settings.SanctionSettings.deliveryRetryEnabled(java.util.Map.of()));
        assertFalse(com.cajamarca.sgi.comando.settings.SanctionSettings.deliveryRetryEnabled(java.util.Map.of(key, "1")));
        assertTrue(com.cajamarca.sgi.comando.settings.SanctionSettings.deliveryRetryEnabled(java.util.Map.of(key, "true")));
    }

    @Test
    void onlyFailedDeliveriesAreTouched() {
        for (String status : new String[]{SanctionRules.DELIVERY_PENDING, SanctionRules.DELIVERY_SENT, SanctionRules.DELIVERY_NOT_REQUIRED}) {
            SanctionEntity s = failed("TRANSPORT_TIMEOUT");
            s.deliveryStatus = status;
            assertEquals(SanctionDeliveryRetry.Result.NOT_FAILED, SanctionDeliveryRetry.apply(s, false, NOW));
            assertEquals(status, s.deliveryStatus);
            assertEquals(10, s.deliveryAttempts);
        }
    }
}
