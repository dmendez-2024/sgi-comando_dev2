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
    /** Explicit contract codes only; unknown schedules block completion instead of assuming 07:00/19:00. */
    public static String shiftType(String code) {
        if(code==null)return null;
        return switch(code.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "DAY","D","DIURNO","D08","D12" -> "DAY";
            case "NIGHT","N","NOCTURNO","N12" -> "NIGHT";
            default -> null;
        };
    }
}
