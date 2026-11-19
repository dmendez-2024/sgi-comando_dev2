package com.cajamarca.sgi.comando.visint;

import jakarta.ws.rs.BadRequestException;

import java.util.Locale;
import java.util.Set;

/** Reglas de la revisión del monitorista sobre una excepción de VISINT, sin dependencias de infraestructura. */
public final class VisintExceptionRules {
    public static final String CONFIRMED = "CONFIRMED", DISMISSED = "DISMISSED";
    private static final Set<String> DECISIONS = Set.of(CONFIRMED, DISMISSED);
    static final int MAX_COMMENT = 1000;

    private VisintExceptionRules() {}

    /** CONFIRMED (no cumple) o DISMISSED (sí cumple, VISINT se equivocó). */
    public static String decision(String value) {
        String v = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!DECISIONS.contains(v)) throw new BadRequestException("Indique si confirma que no cumple o si descarta la alerta.");
        return v;
    }

    /** El comentario es obligatorio: la acción correctiva al confirmar, o el motivo al descartar. */
    public static String comment(String decision, String value) {
        String v = value == null ? "" : value.trim();
        if (v.isEmpty()) throw new BadRequestException(CONFIRMED.equals(decision)
            ? "Describa la acción correctiva para confirmar que no cumple."
            : "Indique por qué la ejecución sí cumple para descartar la alerta.");
        return v.length() > MAX_COMMENT ? v.substring(0, MAX_COMMENT) : v;
    }
}
