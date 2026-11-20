package com.cajamarca.sgi.comando.sanction;

import java.time.Instant;
import java.util.UUID;

/**
 * Contrato v1 SGI_COM_CM_CON_0002: con este aviso CM Conmigo informa al agente la falta y le abre
 * la tarea para impugnarla hasta {@code impugnacionVence}. No lleva evidencias (quedan en SGI y DHO).
 */
public record SanctionConmigoPayload(
    UUID eventId,
    UUID sanctionId,
    UUID instanceCountryId,
    Long personaId,
    UUID employeeId,
    String origen,
    String criticidad,
    String descripcion,
    Instant infraccionFecha,
    String punto,
    String puesto,
    String cliente,
    String compania,
    Instant impugnacionVence,
    Instant syncFecha
) {
    public static SanctionConmigoPayload of(SanctionEntity s, SanctionDhoPayload.Place place, Instant syncFecha) {
        if (s.impugnationDueAt == null) throw new IllegalArgumentException("La sanción no tiene plazo de impugnación");
        return new SanctionConmigoPayload(
            s.cmDeliveryEventId, s.id, s.instanceCountryId, s.personaId, s.employeeId,
            SanctionRules.dhoOrigin(s.originType), SanctionRules.dhoSeverity(s.severity), s.description, s.occurredAt,
            place.punto(), place.puesto(), place.cliente(), place.compania(),
            s.impugnationDueAt, syncFecha
        );
    }
}
