package com.cajamarca.sgi.comando.reporting;

import java.time.*;
import java.time.temporal.TemporalAdjusters;

public record ReportingPeriod(LocalDate date, String type) {
    public static final ZoneId ZONE=ZoneId.of("America/Guayaquil");
    public ReportingPeriod {
        if(!java.util.Set.of("DAY","NIGHT","WEEK").contains(type))throw new IllegalArgumentException("Invalid shift type");
        if("WEEK".equals(type)&&date.getDayOfWeek()!=DayOfWeek.MONDAY)throw new IllegalArgumentException("Week must start Monday");
    }
    public Instant scheduledAt() {
        return ("DAY".equals(type)?date.atTime(19,50):date.plusDays("WEEK".equals(type)?7:1).atTime(7,50)).atZone(ZONE).toInstant();
    }
    public LocalDate endDate(){return date.plusDays("WEEK".equals(type)?7:1);}
    public static LocalDate previousWeek(LocalDate monday){return monday.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);}
    /**
     * Explicit contract codes only; unknown schedules block completion instead of assuming 07:00/19:00.
     * T1/T2 son el Turno 1 (Día) / Turno 2 (Noche) de puestos de coordinación 24/7 (ver
     * AssignmentResource.coordinationShifts); H01 se observa siempre 07:00-19:00, igual que D12. H02 queda
     * sin clasificar a propósito: su horario real varía (11:00-19:00, 13:00-21:00, 16:00-02:00, 19:00-07:00),
     * así que no hay una única ventana diurna/nocturna que lo represente sin adivinar.
     */
    static final java.util.List<String> DAY_CODES=java.util.List.of("DAY","D","DIURNO","D08","D12","T1","H01");
    static final java.util.List<String> NIGHT_CODES=java.util.List.of("NIGHT","N","NOCTURNO","N12","T2");
    public static String shiftType(String code) {
        if(code==null)return null;
        String normalized=code.trim().toUpperCase(java.util.Locale.ROOT);
        return DAY_CODES.contains(normalized)?"DAY":NIGHT_CODES.contains(normalized)?"NIGHT":null;
    }
    /**
     * Mismo catálogo que shiftType, como predicado SQL. Las tarjetas D01…D10 clasifican en Java y la exposición de
     * M01/M02/M04 filtra en SQL: ambas deben leer exactamente los mismos turnos (§6.4, "exposición real").
     */
    static String shiftCodePredicate(String column,String type) {
        java.util.List<String> codes="DAY".equals(type)?DAY_CODES:"NIGHT".equals(type)?NIGHT_CODES
            :java.util.stream.Stream.concat(DAY_CODES.stream(),NIGHT_CODES.stream()).toList();
        return " upper(trim("+column+")) in ('"+String.join("','",codes)+"')";
    }
}
