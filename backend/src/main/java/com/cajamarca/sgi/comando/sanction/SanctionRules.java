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
    /** Falta detectada por el sistema al cerrar el turno (patrulla no ejecutada, consigna no cumplida). */
    public static final String ORIGIN_SYSTEM = "SYSTEM";
    public static final String DETAIL_PATROL_OMISSION = "PATROL_OMISSION";
    public static final String DETAIL_CONSIGNMENT_NOT_DONE = "CONSIGNMENT_NOT_DONE";

    /** Actor con el que SGI firma las acciones automáticas en el historial. */
    public static final String SYSTEM_ACTOR = "SGI:COMANDO";
    public static final String SYSTEM_ROLE = "SISTEMA";
    /** Simulador de pruebas: no es decisión humana; su rol marca la sanción como de prueba. */
    public static final String SIMULATOR_ACTOR = "SGI:SIMULADOR";
    public static final String SIMULATOR_ROLE = "SIMULADOR_PRUEBAS";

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
        // FIRM: la impugnación hecha a tiempo puede llegar después de que SGI la dejó firme al vencer el plazo.
        IMPUGNED, Set.of(APPROVED, REGISTERED, FIRM),
        FIRM, Set.of(APPROVED, REGISTERED, IMPUGNED),
        ANNULLED, Set.of(APPROVED, REGISTERED, IMPUGNED)
    );

    private SanctionRules() {}

    /** Toda sanción aprobada se puede impugnar en CM Conmigo, también la Grave. */
    public static boolean impugnable(String severity) {
        return severity != null;
    }

    /** La Grave espera aprobación en Novedades; Leve y Media quedan aprobadas. */
    public static String initialStatus(String severity) {
        return "HIGH".equals(severity) ? PENDING_APPROVAL : APPROVED;
    }

    /**
     * Vence al cumplirse el plazo (sanction.impugnation_window_hours, 72 h por defecto) desde que DHO la
     * registra (aviso REGISTRADA); antes de eso no corre el plazo.
     */
    public static Instant impugnationDueAt(String severity, Instant registeredAt, Duration window) {
        return impugnable(severity) && registeredAt != null && window != null ? registeredAt.plus(window) : null;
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
        return switch (originType) {
            case ORIGIN_INCIDENT -> "INCIDENTE";
            case ORIGIN_SYSTEM -> "SISTEMA";
            default -> "SUPERVISION";
        };
    }

    /** Sin impugnación al vencer el plazo, la sanción queda firme sin esperar a RRHH. */
    public static boolean dueForAutoFirm(String status, Instant impugnationDueAt, Instant now) {
        return REGISTERED.equals(status) && impugnationDueAt != null && !now.isBefore(impugnationDueAt);
    }

    /**
     * IMPUGNADA sobre una sanción que SGI ya dejó firme solo vale si el agente impugnó dentro del plazo;
     * en cualquier otro estado se aplica la tabla de transiciones normal.
     */
    public static boolean impugnationInTime(String current, Instant impugnedAt, Instant impugnationDueAt) {
        if (!FIRM.equals(current)) return true;
        return impugnedAt != null && impugnationDueAt != null && !impugnedAt.isAfter(impugnationDueAt);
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
