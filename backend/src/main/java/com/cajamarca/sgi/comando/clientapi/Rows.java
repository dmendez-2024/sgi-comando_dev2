package com.cajamarca.sgi.comando.clientapi;

import java.math.BigDecimal;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** Lectura de columnas de consultas nativas (Hibernate entrega tipos distintos según la columna y el driver). */
final class Rows {
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private Rows() {}

    static UUID uuid(Object v) {
        if (v == null) return null;
        if (v instanceof UUID u) return u;
        return UUID.fromString(v.toString());
    }

    static String str(Object v) {
        if (v == null) return null;
        String s = v.toString();
        return s;
    }

    /** Texto sin espacios a los lados; null si está vacío. */
    static String text(Object v) {
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }

    static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof ZonedDateTime z) return z.toInstant();
        if (v instanceof Timestamp t) return t.toInstant();
        if (v instanceof LocalDateTime l) return l.toInstant(ZoneOffset.UTC);
        if (v instanceof java.util.Date d) return d.toInstant();
        return OffsetDateTime.parse(v.toString()).toInstant();
    }

    static Integer integer(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        return Integer.valueOf(v.toString());
    }

    static int intOr(Object v, int fallback) {
        Integer i = integer(v);
        return i == null ? fallback : i;
    }

    static Long longValue(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        return Long.valueOf(v.toString());
    }

    static Double dbl(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal b) return b.doubleValue();
        if (v instanceof Number n) return n.doubleValue();
        return Double.valueOf(v.toString());
    }

    static boolean bool(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        return "true".equalsIgnoreCase(v.toString()) || "t".equalsIgnoreCase(v.toString());
    }

    /** Hora local "HH:mm" de una columna {@code time}. */
    static String hhmm(Object v) {
        if (v == null) return null;
        if (v instanceof LocalTime t) return t.format(HH_MM);
        if (v instanceof Time t) return t.toLocalTime().format(HH_MM);
        String s = v.toString();
        return s.length() >= 5 ? s.substring(0, 5) : s;
    }

    /** Coordenada normalizada (0..1) del plano; null si falta o está fuera de rango. */
    static Double unit(Object v) {
        Double d = dbl(v);
        return d == null || d.isNaN() || d < 0 || d > 1 ? null : d;
    }
}
