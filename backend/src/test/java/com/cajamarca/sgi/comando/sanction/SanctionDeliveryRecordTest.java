package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Resultado del envío a DHO: aviso de DHO frente a la respuesta de registroComando, y extracto del error. */
class SanctionDeliveryRecordTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-11-23T21:00:00Z");

    private static SanctionEntity pending() {
        SanctionEntity s = new SanctionEntity();
        s.id = UUID.randomUUID();
        s.deliveryStatus = SanctionRules.DELIVERY_PENDING;
        s.deliveryNextAttemptAt = NOW.plusSeconds(180);
        return s;
    }

    private static IntegrationResult http(int status, String body) {
        IntegrationResult r = new IntegrationResult();
        r.statusCode = status;
        r.body = body;
        return r;
    }

    @Test
    void theDhoNoticeMarksTheSanctionAsDelivered() {
        SanctionEntity s = pending();
        SanctionStatusService.markDelivered(s, NOW);
        assertEquals(SanctionRules.DELIVERY_SENT, s.deliveryStatus);
        assertEquals(NOW, s.deliverySentAt);
        assertNull(s.deliveryNextAttemptAt, "No se vuelve a enviar");
    }

    @Test
    void aLateErrorDoesNotUndoTheNotice() {
        // Primera prueba en Dev: DHO avisó REGISTRADA y luego respondió 400 a registroComando.
        SanctionEntity s = pending();
        SanctionStatusService.markDelivered(s, NOW);
        SanctionDeliveryOutcome outcome = SanctionDeliveryOutcome.from(http(400, "{\"message\":\"Error al procesar\"}"), mapper);
        SanctionDeliveryWorker.record(s, 1, 400, outcome, NOW, 10);
        assertEquals(SanctionRules.DELIVERY_SENT, s.deliveryStatus);
        assertEquals(1, s.deliveryAttempts);
        assertEquals(400, s.deliveryLastHttpStatus);
        assertEquals("DHO_HTTP_400: Error al procesar", s.deliveryLastError, "Se anota como referencia");
    }

    @Test
    void aTimeoutAfterTheNoticeIsNotRetried() {
        SanctionEntity s = pending();
        SanctionStatusService.markDelivered(s, NOW);
        SanctionDeliveryWorker.record(s, 1, null,
            new SanctionDeliveryOutcome(SanctionRules.DELIVERY_PENDING, "TRANSPORT_TIMEOUT", null), NOW, 10);
        assertEquals(SanctionRules.DELIVERY_SENT, s.deliveryStatus);
        assertNull(s.deliveryNextAttemptAt);
    }

    @Test
    void withoutNoticeATimeoutIsRetriedAndA400Fails() {
        SanctionEntity s = pending();
        SanctionDeliveryWorker.record(s, 1, null,
            new SanctionDeliveryOutcome(SanctionRules.DELIVERY_PENDING, "TRANSPORT_TIMEOUT", null), NOW, 10);
        assertEquals(SanctionRules.DELIVERY_PENDING, s.deliveryStatus);
        assertEquals(NOW.plusSeconds(30), s.deliveryNextAttemptAt);

        SanctionDeliveryWorker.record(s, 2, 400,
            SanctionDeliveryOutcome.from(http(400, "{\"message\":\"personaId no existe\"}"), mapper), NOW, 10);
        assertEquals(SanctionRules.DELIVERY_FAILED, s.deliveryStatus);
        assertEquals("DHO_HTTP_400: personaId no existe", s.deliveryLastError);
        assertNull(s.deliveryNextAttemptAt);
    }

    @Test
    void aSuccessfulResponseKeepsTheDhoId() {
        SanctionEntity s = pending();
        SanctionDeliveryWorker.record(s, 1, 200,
            SanctionDeliveryOutcome.from(http(200, "{\"success\":true,\"dhoSanctionId\":33727}"), mapper), NOW, 10);
        assertEquals(SanctionRules.DELIVERY_SENT, s.deliveryStatus);
        assertEquals(33727L, s.dhoSanctionId);
        assertNull(s.deliveryLastError);
    }

    @Test
    void theErrorKeepsAnExtractOfWhatDhoSaid() {
        assertEquals("DHO_HTTP_400", SanctionDeliveryOutcome.from(http(400, ""), mapper).errorCode());
        assertEquals("DHO_HTTP_400: Bad Request",
            SanctionDeliveryOutcome.from(http(400, "  Bad\n  Request "), mapper).errorCode());
        assertEquals("DHO_HTTP_422: Criticidad inválida · CRITICIDAD",
            SanctionDeliveryOutcome.from(http(422, "{\"message\":\"Criticidad inválida\",\"codigo\":\"CRITICIDAD\"}"), mapper).errorCode());
        assertEquals("DHO_REJECTED: Empleado inactivo",
            SanctionDeliveryOutcome.from(http(200, "{\"success\":false,\"message\":\"Empleado inactivo\"}"), mapper).errorCode());
        String longError = SanctionDeliveryOutcome.from(http(500, "x".repeat(2000)), mapper).errorCode();
        assertEquals(SanctionDeliveryOutcome.MAX_ERROR, longError.length(), "Cabe en delivery_last_error");
        assertTrue(longError.startsWith("DHO_HTTP_500: "));
        assertEquals(SanctionRules.DELIVERY_PENDING, SanctionDeliveryOutcome.from(http(503, "x"), mapper).status());
    }
}
