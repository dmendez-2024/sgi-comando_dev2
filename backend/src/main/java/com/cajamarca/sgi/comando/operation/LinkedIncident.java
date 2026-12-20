package com.cajamarca.sgi.comando.operation;

/**
 * Incidente más reciente emitido desde un caso de la Consola (incumplimiento o excepción VISINT), que viaja dentro de la fila de
 * su página. Antes la pantalla lo pedía aparte enviando los ids en la dirección (non-compliance-links / visint-links), y el
 * firewall de apps.cajamarca.ec bloqueaba esas direcciones largas al exportar.
 *
 * @param sanctionStatus solo incumplimientos: estado de la sanción del incidente (primero la vigente, luego la más reciente)
 * @param sanction       solo VISINT: el incidente se emitió con sanción
 */
public record LinkedIncident(String id, String code, String status, String sanctionStatus, Boolean sanction) {}
