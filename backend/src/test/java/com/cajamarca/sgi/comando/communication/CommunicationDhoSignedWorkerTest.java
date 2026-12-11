package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Envío a SIC:DHO de la constancia firmada: cola, cuerpo, lectura de la respuesta y reintentos. */
class CommunicationDhoSignedWorkerTest {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private static final Instant NOW = Instant.parse("2026-12-10T17:00:00Z");

    private static CommunicationOfficialAction signed() {
        CommunicationOfficialAction a = new CommunicationOfficialAction();
        a.id = UUID.randomUUID();
        a.instanceCountryId = UUID.randomUUID();
        a.chatMessageId = UUID.randomUUID();
        a.employeeId = UUID.randomUUID();
        a.signedAt = NOW;
        a.signedEventId = UUID.randomUUID();
        return a;
    }

    private static IntegrationResult http(int status, String body) {
        IntegrationResult r = new IntegrationResult();
        r.statusCode = status;
        r.body = body;
        return r;
    }

    @Test
    void signingQueuesTheNoticeOnceWithAStableEventId() {
        CommunicationOfficialAction a = signed();
        CommunicationDhoSignedWorker.queue(a, NOW);
        UUID eventId = a.dhoEventId;
        assertEquals(CommunicationDhoSignedWorker.PENDING, a.dhoDeliveryStatus);
        assertEquals(NOW, a.dhoNextAttemptAt);
        assertNotNull(eventId);
        CommunicationDhoSignedWorker.queue(a, NOW.plusSeconds(60));
        assertEquals(eventId, a.dhoEventId, "No se vuelve a encolar ni cambia el eventId");
    }

    @Test
    void thePayloadCarriesPersonaIdAndTheSignedPdf() {
        CommunicationOfficialAction a = signed();
        CommunicationDhoSignedWorker.queue(a, NOW);
        CommunicationChatMessage source = new CommunicationChatMessage();
        source.id = a.chatMessageId;
        source.messageId = UUID.randomUUID();
        source.text = "Comunicado de prueba";
        source.sentAt = NOW.minusSeconds(3600);
        CommunicationAttachment file = new CommunicationAttachment();
        file.originalName = "comunicado-confirmado-" + source.id + ".pdf";
        file.contentType = CommunicationConfig.PDF;
        file.sha256 = "a".repeat(64);
        byte[] pdf = "%PDF-1.7 prueba".getBytes(StandardCharsets.UTF_8);

        JsonNode body = mapper.valueToTree(CommunicationDhoSignedWorker.payload(a, source, 12345L, file, pdf));
        DhoSignedNoticeAdapter.validate(body);
        assertEquals(12345L, body.path("personaId").asLong());
        assertEquals(a.dhoEventId.toString(), body.path("eventId").asText());
        assertEquals(source.messageId.toString(), body.path("communicationId").asText());
        assertEquals("2026-12-10T17:00:00Z", body.path("signedAt").asText());
        assertArrayEquals(pdf, Base64.getDecoder().decode(body.path("document").path("contentBase64").asText()));
        assertEquals(pdf.length, body.path("document").path("sizeBytes").asLong());
    }

    @Test
    void aPayloadWithoutPersonaIdIsNotSent() {
        ObjectNode body = mapper.createObjectNode();
        body.put("eventId", UUID.randomUUID().toString());
        body.put("instanceCountryId", UUID.randomUUID().toString());
        body.put("communicationId", UUID.randomUUID().toString());
        body.put("signedAt", NOW.toString());
        body.putObject("document").put("contentBase64", "JVBERg==").put("sha256", "a".repeat(64));
        assertThrows(IllegalArgumentException.class, () -> DhoSignedNoticeAdapter.validate(body));
    }

    @Test
    void dhoResponsesAreClassified() {
        assertEquals(CommunicationDhoSignedWorker.SENT, CommunicationDhoSignedWorker.outcome(http(200, ""), mapper).status());
        assertEquals(CommunicationDhoSignedWorker.SENT, CommunicationDhoSignedWorker.outcome(http(201, "ok"), mapper).status());
        var rejected = CommunicationDhoSignedWorker.outcome(http(200, "{\"success\":false,\"message\":\"persona no existe\"}"), mapper);
        assertEquals(CommunicationDhoSignedWorker.FAILED, rejected.status());
        assertEquals("DHO_REJECTED: persona no existe", rejected.errorCode());
        assertEquals(CommunicationDhoSignedWorker.FAILED, CommunicationDhoSignedWorker.outcome(http(400, "{}"), mapper).status());
        assertEquals(CommunicationDhoSignedWorker.PENDING, CommunicationDhoSignedWorker.outcome(http(503, ""), mapper).status());
        assertEquals(CommunicationDhoSignedWorker.PENDING, CommunicationDhoSignedWorker.outcome(http(429, ""), mapper).status());
    }

    @Test
    void aSuccessfulAttemptMarksTheNoticeAsSent() {
        CommunicationOfficialAction a = signed();
        CommunicationDhoSignedWorker.queue(a, NOW);
        CommunicationDhoSignedWorker.record(a, 1, 200, new CommunicationDhoSignedWorker.Outcome(CommunicationDhoSignedWorker.SENT, null), NOW, 10);
        assertEquals(CommunicationDhoSignedWorker.SENT, a.dhoDeliveryStatus);
        assertEquals(NOW, a.dhoSentAt);
        assertNull(a.dhoNextAttemptAt);
        assertEquals(1, a.dhoAttempts);
    }

    @Test
    void aTemporaryFailureIsRetriedUntilTheLimit() {
        CommunicationOfficialAction a = signed();
        CommunicationDhoSignedWorker.queue(a, NOW);
        var unavailable = new CommunicationDhoSignedWorker.Outcome(CommunicationDhoSignedWorker.PENDING, "DHO_HTTP_503");
        CommunicationDhoSignedWorker.record(a, 1, 503, unavailable, NOW, 3);
        assertEquals(CommunicationDhoSignedWorker.PENDING, a.dhoDeliveryStatus);
        assertEquals(NOW.plusSeconds(30), a.dhoNextAttemptAt);
        CommunicationDhoSignedWorker.record(a, 3, 503, unavailable, NOW, 3);
        assertEquals(CommunicationDhoSignedWorker.FAILED, a.dhoDeliveryStatus);
        assertNull(a.dhoNextAttemptAt);
    }
}
