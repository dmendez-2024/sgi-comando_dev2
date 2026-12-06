package com.cajamarca.sgi.comando.dashboard;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.QueryParam;
import java.time.*;

/** Optional dashboard view; callers without a view retain their existing reporting windows. */
public class DashboardSelection {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @QueryParam("view") public String view;
    @QueryParam("shiftStart") public String shiftStart;

    DashboardResource.ConsignmentWindow window(LocalDate week, String period, LocalDate today) {
        if (view == null) {
            if (shiftStart != null) throw new BadRequestException("shiftStart requiere view=shift.");
            return DashboardResource.consignmentWindow(week, period, today);
        }
        if ("week".equals(view) && shiftStart == null)
            return new DashboardResource.ConsignmentWindow(week.atStartOfDay(ZONE).toInstant(),
                week.plusDays(7).atStartOfDay(ZONE).toInstant());
        if (!"shift".equals(view) || shiftStart == null)
            throw new BadRequestException("Vista inválida: use week o shift con shiftStart.");
        try {
            Instant start = Instant.parse(shiftStart);
            ZonedDateTime local = start.atZone(ZONE);
            if ((local.getHour() != 7 && local.getHour() != 19)
                    || local.getMinute() != 0 || local.getSecond() != 0 || local.getNano() != 0)
                throw new DateTimeException("Inicio fuera de franja");
            return new DashboardResource.ConsignmentWindow(start, start.plus(Duration.ofHours(12)));
        } catch (DateTimeException error) {
            throw new BadRequestException("shiftStart debe indicar las 07:00 o 19:00 de America/Guayaquil.");
        }
    }
}
