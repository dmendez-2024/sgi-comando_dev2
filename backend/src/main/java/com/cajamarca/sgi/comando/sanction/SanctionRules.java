package com.cajamarca.sgi.comando.sanction;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Reglas del flujo de sanciones acordado con Gerencia, sin dependencias de infraestructura. */
public final class SanctionRules {
    public static final String ORIGIN_SUPERVISION = "SUPERVISION";
    public static final String ORIGIN_INCIDENT = "INCIDENT";

    public static final String PENDING_APPROVAL = "PENDING_APPROVAL";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String REGISTERED = "REGISTERED";
    public static final String IMPUGNED = "IMPUGNED";
    public static final String FIRM = "FIRM";
    public static final String ANNULLED = "ANNULLED";

    public static final String DELIVERY_NOT_REQUIRED = "NOT_REQUIRED";
    public static final String DELIVERY_PENDING = "PENDING";
    public static final String DELIVERY_SENT = "SENT";
    public static final String DELIVERY_FAILED = "FAILED";

    /** Plazo para impugnar una sanción Leve o Media desde CM Conmigo. */
    public static final Duration IMPUGNATION_WINDOW = Duration.ofHours(72);

    /** Estados que DHO puede informar y el estado interno al que corresponden. */
    private static final Map<String, String> DHO_STATES = Map.of(
        "REGISTRADA", REGISTERED,
        "IMPUGNADA", IMPUGNED,
        "FIRME", FIRM,
        "ANULADA", ANNULLED
    );

    /** Estados desde los que DHO puede mover la sanción. */
    private static final Map<String, Set<String>> DHO_TRANSITIONS = Map.of(
        REGISTERED, Set.of(APPROVED),
        IMPUGNED, Set.of(APPROVED, REGISTERED),
        FIRM, Set.of(APPROVED, REGISTERED, IMPUGNED),
        ANNULLED, Set.of(APPROVED, REGISTERED, IMPUGNED)
    );

    private SanctionRules() {}

    /** La Grave (HIGH) no se puede impugnar; Leve (LOW) y Media (MEDIUM) sí. */
    public static boolean impugnable(String severity) {
        return !"HIGH".equals(severity);
    }

    /** La Grave del supervisor espera aprobación en Novedades; Leve y Media quedan aprobadas. */
    public static String initialStatus(String severity) {
        return "HIGH".equals(severity) ? PENDING_APPROVAL : APPROVED;
    }

    /** Vence 72 h después de la aprobación. La Grave no tiene plazo. */
    public static Instant impugnationDueAt(String severity, Instant approvedAt) {
        return impugnable(severity) && approvedAt != null ? approvedAt.plus(IMPUGNATION_WINDOW) : null;
    }

    /** Criticidad interna a la que se envía a DHO. */
    public static String dhoSeverity(String severity) {
        return switch (severity) {
            case "LOW" -> "LEVE";
            case "MEDIUM" -> "MEDIA";
            case "HIGH" -> "GRAVE";
            default -> throw new IllegalArgumentException("Criticidad desconocida: " + severity);
        };
    }

    public static String dhoOrigin(String originType) {
        return ORIGIN_INCIDENT.equals(originType) ? "INCIDENTE" : "SUPERVISION";
    }

    /** null si DHO envía un estado desconocido. */
    public static String fromDhoState(String value) {
        return value == null ? null : DHO_STATES.get(value.trim().toUpperCase(Locale.ROOT));
    }

    /** true si DHO puede llevar la sanción de {@code current} a {@code next}. */
    public static boolean canApplyDhoState(String current, String next) {
        if (next == null) return false;
        if (next.equals(current)) return true;
        return DHO_TRANSITIONS.getOrDefault(next, Set.of()).contains(current);
    }
}
