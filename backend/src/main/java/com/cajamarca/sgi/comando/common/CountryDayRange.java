package com.cajamarca.sgi.comando.common;

import jakarta.ws.rs.BadRequestException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.Supplier;

/**
 * Rango de días de calendario del país de la instancia (fecha inicio y fecha fin incluidas) para filtrar en el servidor.
 * El día termina a medianoche del país, no de UTC: en Ecuador un registro de las 20:00 del 17 cae en el 17.
 */
public record CountryDayRange(Instant start, Instant end) {
    static final int DEFAULT_DAYS = 30;

    /**
     * Sin fechas devuelve null (la consulta conserva su comportamiento anterior) y no consulta la zona; con una sola fecha,
     * la otra se completa.
     */
    public static CountryDayRange parse(String from, String to, Supplier<ZoneId> zone) {
        if ((from == null || from.isBlank()) && (to == null || to.isBlank())) return null;
        ZoneId z = zone.get();
        return parse(from, to, z, LocalDate.now(z));
    }

    static CountryDayRange parse(String from, String to, ZoneId zone, LocalDate today) {
        boolean noFrom = from == null || from.isBlank(), noTo = to == null || to.isBlank();
        if (noFrom && noTo) return null;
        LocalDate end = noTo ? today : day(to);
        LocalDate start = noFrom ? end.minusDays(DEFAULT_DAYS) : day(from);
        if (end.isBefore(start)) throw new BadRequestException("La fecha fin no puede ser menor que la fecha inicio.");
        if (start.plusYears(1).isBefore(end)) throw new BadRequestException("El período consultado no puede ser mayor a 1 año.");
        return new CountryDayRange(start.atStartOfDay(zone).toInstant(), end.plusDays(1).atStartOfDay(zone).toInstant());
    }

    private static LocalDate day(String value) {
        try { return LocalDate.parse(value.trim()); }
        catch (DateTimeException e) { throw new BadRequestException("Fecha inválida: " + value); }
    }
}
