package com.cajamarca.sgi.comando.clientapi;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Parámetros de consulta del contrato. Llegan como texto para responder {@code 400 INVALID_PARAMETER} con el campo
 * rechazado (un entero mal escrito no debe terminar en un 404 de JAX-RS).
 */
final class ClientParams {
    static final int DEFAULT_SIZE = 200, MAX_SIZE = 500;
    static final Duration MAX_RANGE = Duration.ofDays(31);

    private ClientParams() {}

    /** Página validada: {@code page} desde 0; {@code size} de 1 a 500 (200 por defecto). */
    record Paging(int page, int size) {
        int offset() { return Math.multiplyExact(page, size); }
    }

    /** Rango semiabierto [from, to). */
    record Range(Instant from, Instant to) {}

    static Paging paging(String page, String size) {
        int p = integer("page", page, 0);
        int s = integer("size", size, DEFAULT_SIZE);
        if (p < 0) throw ClientApiException.invalidParameter("page", "Debe ser 0 o mayor.");
        if (s < 1 || s > MAX_SIZE) throw ClientApiException.invalidParameter("size", "Debe estar entre 1 y " + MAX_SIZE + ".");
        if ((long) p * s > Integer.MAX_VALUE) throw ClientApiException.invalidParameter("page", "Página fuera de rango.");
        return new Paging(p, s);
    }

    static UUID uuid(String name, String value) {
        if (value == null || value.isBlank()) return null;
        try { return UUID.fromString(value.trim()); }
        catch (IllegalArgumentException e) { throw ClientApiException.invalidParameter(name, "Debe ser un UUID."); }
    }

    static UUID requiredUuid(String name, String value) {
        UUID id = uuid(name, value);
        if (id == null) throw ClientApiException.invalidParameter(name, "Es obligatorio.");
        return id;
    }

    static Instant instant(String name, String value) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        try { return OffsetDateTime.parse(v).toInstant(); }
        catch (DateTimeParseException e) {
            try { return Instant.parse(v); }
            catch (DateTimeParseException e2) {
                throw ClientApiException.invalidParameter(name, "Debe ser una fecha ISO-8601 con zona (por ejemplo 2026-11-28T10:00:00Z).");
            }
        }
    }

    /** Rango opcional (IF01): si vienen los dos, from debe ser menor que to. */
    static Range optionalRange(String from, String to) {
        Instant f = instant("from", from), t = instant("to", to);
        if (f != null && t != null && !f.isBefore(t)) throw ClientApiException.invalidParameter("to", "Debe ser posterior a from.");
        return new Range(f, t);
    }

    /** Rango obligatorio de máximo 31 días (IF04, IF05). */
    static Range requiredRange(String from, String to) {
        Instant f = instant("from", from), t = instant("to", to);
        if (f == null) throw ClientApiException.invalidParameter("from", "Es obligatorio.");
        if (t == null) throw ClientApiException.invalidParameter("to", "Es obligatorio.");
        if (!f.isBefore(t)) throw ClientApiException.invalidParameter("to", "Debe ser posterior a from.");
        if (Duration.between(f, t).compareTo(MAX_RANGE) > 0)
            throw ClientApiException.rangeTooLarge("El rango máximo es de 31 días.");
        return new Range(f, t);
    }

    static boolean bool(String name, String value, boolean fallback) {
        if (value == null || value.isBlank()) return fallback;
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.equals("true")) return true;
        if (v.equals("false")) return false;
        throw ClientApiException.invalidParameter(name, "Debe ser true o false.");
    }

    /** Valor de una lista cerrada (en mayúsculas); null si no vino. */
    static String oneOf(String name, String value, Set<String> allowed) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(v)) throw ClientApiException.invalidParameter(name, "Valores permitidos: " + String.join(", ", new java.util.TreeSet<>(allowed)) + ".");
        return v;
    }

    static int intBetween(String name, String value, int fallback, int min, int max) {
        int v = integer(name, value, fallback);
        if (v < min || v > max) throw ClientApiException.invalidParameter(name, "Debe estar entre " + min + " y " + max + ".");
        return v;
    }

    private static int integer(String name, String value, int fallback) {
        if (value == null || value.isBlank()) return fallback;
        try { return Integer.parseInt(value.trim()); }
        catch (NumberFormatException e) { throw ClientApiException.invalidParameter(name, "Debe ser un número entero."); }
    }
}
