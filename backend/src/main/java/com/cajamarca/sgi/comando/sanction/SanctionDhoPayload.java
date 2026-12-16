package com.cajamarca.sgi.comando.sanction;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Contrato v2 de registroComando: una sanción por empleado, ya aprobada.
 * Mantiene los nombres v1 que ya existen (eventId, emitterPersonaId, infraccionFecha, observacion, syncFecha).
 */
public record SanctionDhoPayload(
    UUID eventId,
    UUID sanctionId,
    UUID instanceCountryId,
    String origen,
    UUID origenId,
    Long personaId,
    UUID employeeId,
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    Long reemplazantePersonaId,
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
    Long reglamentoId,
    String punto,
    String puesto,
    String cliente,
    String compania,
    String criticidad,
    String observacion,
    Instant infraccionFecha,
    Long emitterPersonaId,
    Long aprobadorPersonaId,
    Instant aprobacionFecha,
    boolean impugnable,
    Instant impugnacionVence,
    Instant syncFecha,
    List<Evidencia> evidencias
) {
    public record Evidencia(
        String nombre,
        String mimeType,
        String contenidoBase64,
        String sha256,
        Instant capturaFecha,
        Double latitud,
        Double longitud
    ) {}

    /** Lugar resuelto desde el catálogo operativo al momento del envío. */
    public record Place(String punto, String puesto, String cliente, String compania) {}

    public static SanctionDhoPayload of(SanctionEntity s, Place place, List<Evidencia> evidencias, Instant syncFecha) {
        return new SanctionDhoPayload(
            s.deliveryEventId, s.id, s.instanceCountryId,
            SanctionRules.dhoOrigin(s.originType), s.originId,
            s.personaId, s.employeeId, s.replacementPersonaId, s.reglamentoId,
            place.punto(), place.puesto(), place.cliente(), place.compania(),
            SanctionRules.dhoSeverity(s.severity), s.description, s.occurredAt,
            s.emitterPersonaId,
            s.approvedByPersonaId, s.approvedBy == null ? null : s.approvedAt,
            s.impugnable, s.impugnationDueAt,
            syncFecha, List.copyOf(evidencias)
        );
    }
}
