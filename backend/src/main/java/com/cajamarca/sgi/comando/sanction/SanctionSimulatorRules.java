package com.cajamarca.sgi.comando.sanction;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;

/** Validación y normalización de los parámetros del simulador de sanciones (sin dependencias, probable en unitario). */
public final class SanctionSimulatorRules {
    private SanctionSimulatorRules() {}

    public static final String DEFAULT_DESCRIPTION = "[PRUEBA] Sanción simulada";
    public static final String DECISION_APPROVE = "APROBAR";
    public static final String DECISION_REJECT = "RECHAZAR";
    public static final String DECISION_PENDING = "PENDIENTE";

    private static final Map<String, String> SEVERITY = Map.of(
        "LEVE", "LOW", "LOW", "LOW",
        "MEDIA", "MEDIUM", "MEDIUM", "MEDIUM",
        "GRAVE", "HIGH", "HIGH", "HIGH");
    private static final Map<String, String> ORIGIN = Map.of(
        "SUPERVISION", SanctionRules.ORIGIN_SUPERVISION,
        "INCIDENTE", SanctionRules.ORIGIN_INCIDENT, "INCIDENT", SanctionRules.ORIGIN_INCIDENT,
        "SISTEMA", SanctionRules.ORIGIN_SYSTEM, "SYSTEM", SanctionRules.ORIGIN_SYSTEM);
    private static final Map<String, String> SYSTEM_DETAIL = Map.of(
        "PATRULLA", SanctionRules.DETAIL_PATROL_OMISSION, SanctionRules.DETAIL_PATROL_OMISSION, SanctionRules.DETAIL_PATROL_OMISSION,
        "CONSIGNA", SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE, SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE, SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE);

    /** Error de parámetros: el recurso lo responde como 400 con este código y mensaje. */
    public static final class InvalidRequest extends RuntimeException {
        public final String code;
        public InvalidRequest(String code, String message) { super(message); this.code = code; }
    }

    /** LEVE/MEDIA/GRAVE (o LOW/MEDIUM/HIGH) → LOW/MEDIUM/HIGH. Obligatoria. */
    public static String severity(String value) {
        String s = value == null ? null : SEVERITY.get(value.trim().toUpperCase(Locale.ROOT));
        if (s == null) throw new InvalidRequest("INVALID_SEVERITY", "criticidad debe ser LEVE, MEDIA o GRAVE");
        return s;
    }

    /** SUPERVISION, INCIDENTE o SISTEMA; por defecto SISTEMA (no necesita emisor). */
    public static String origin(String value) {
        if (blank(value)) return SanctionRules.ORIGIN_SYSTEM;
        String o = ORIGIN.get(value.trim().toUpperCase(Locale.ROOT));
        if (o == null) throw new InvalidRequest("INVALID_ORIGIN", "origen debe ser SUPERVISION, INCIDENTE o SISTEMA");
        return o;
    }

    /** Solo para SISTEMA: PATRULLA (por defecto) o CONSIGNA. */
    public static String systemDetail(String origin, String value) {
        if (!SanctionRules.ORIGIN_SYSTEM.equals(origin)) return null;
        if (blank(value)) return SanctionRules.DETAIL_PATROL_OMISSION;
        String d = SYSTEM_DETAIL.get(value.trim().toUpperCase(Locale.ROOT));
        if (d == null) throw new InvalidRequest("INVALID_SYSTEM_DETAIL", "detalleSistema debe ser PATRULLA o CONSIGNA");
        return d;
    }

    /** DHO exige quién emitió la sanción salvo en origen SISTEMA. */
    public static Long emitter(String origin, Long emitterPersonaId) {
        if (SanctionRules.ORIGIN_SYSTEM.equals(origin)) return null;
        if (emitterPersonaId == null || emitterPersonaId <= 0)
            throw new InvalidRequest("EMITTER_REQUIRED", "emisorPersonaId es obligatorio cuando el origen no es SISTEMA");
        return emitterPersonaId;
    }

    /** Solo aplica a la Grave: APROBAR (por defecto), RECHAZAR o PENDIENTE (queda en Novedades). */
    public static String graveDecision(String severity, String value) {
        if (!"HIGH".equals(severity)) return null;
        if (blank(value)) return DECISION_APPROVE;
        String d = value.trim().toUpperCase(Locale.ROOT);
        if (!d.equals(DECISION_APPROVE) && !d.equals(DECISION_REJECT) && !d.equals(DECISION_PENDING))
            throw new InvalidRequest("INVALID_DECISION", "decisionGrave debe ser APROBAR, RECHAZAR o PENDIENTE");
        return d;
    }

    public static String description(String value) {
        if (blank(value)) return DEFAULT_DESCRIPTION;
        String d = value.trim();
        if (d.length() > 500) throw new InvalidRequest("INVALID_DESCRIPTION", "descripcion admite hasta 500 caracteres");
        return d.startsWith("[PRUEBA]") ? d : "[PRUEBA] " + d;
    }

    /** Fecha del hecho ISO-8601; por defecto ahora. No puede ser futura. */
    public static Instant occurredAt(String value, Instant now) {
        if (blank(value)) return now;
        try {
            Instant at = Instant.parse(value.trim());
            if (at.isAfter(now)) throw new InvalidRequest("INVALID_DATE", "fechaHecho no puede ser futura");
            return at;
        } catch (DateTimeParseException e) {
            throw new InvalidRequest("INVALID_DATE", "fechaHecho debe ser ISO-8601, por ejemplo 2026-11-23T15:00:00Z");
        }
    }

    /** personaId es el dato principal (el que va a DHO); la cédula es opcional y, si viene, debe coincidir. */
    public static void requirePersona(Long personaId) {
        if (personaId == null || personaId <= 0)
            throw new InvalidRequest("PERSONA_REQUIRED", "personaId es obligatorio (la cédula es opcional)");
    }

    static boolean blank(String v) { return v == null || v.isBlank(); }
}
