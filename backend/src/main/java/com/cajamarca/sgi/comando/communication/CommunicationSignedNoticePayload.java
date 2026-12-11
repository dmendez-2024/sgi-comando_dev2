package com.cajamarca.sgi.comando.communication;

import java.time.Instant;
import java.util.UUID;

/**
 * Lo que recibe SIC:DHO cuando un agente firma un Comunicado Oficial: la constancia electrónica (el PDF con su
 * nombre, C.I. y fecha) identificada por personaId. eventId no cambia entre reintentos: DHO no debe duplicarla.
 */
public record CommunicationSignedNoticePayload(
    UUID eventId,
    UUID instanceCountryId,
    Long personaId,
    UUID employeeId,
    UUID communicationId,
    UUID chatMessageId,
    String title,
    Instant sentAt,
    Instant signedAt,
    Document document
) {
    public record Document(String fileName, String contentType, long sizeBytes, String sha256, String contentBase64) {}
}
