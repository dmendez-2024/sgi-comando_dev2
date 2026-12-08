package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.CountryZone;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Ventana operativa de la Consola: el turno actual y el turno anterior (turnos de 12 h que arrancan a la hora configurada,
 * en la zona horaria del país de la instancia según CORE). El cálculo vive aquí para que cada país use su propia zona.
 */
@Path("/api/console/operative-window")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleWindowResource {
    public record Window(String zone, String today, Instant shiftStart, Instant start, Instant end) {}

    @Inject CountryZone countryZone;
    @ConfigProperty(name = "sgi.console.shift-start-hour", defaultValue = "7") int shiftStartHour;

    @GET
    public Window window() { return compute(Instant.now(), countryZone.zone(), shiftStartHour); }

    /** Inicio del turno vigente = última hora de arranque (h y h+12) ya alcanzada en la zona; ventana = [inicio−12 h, inicio+12 h). */
    static Window compute(Instant now, ZoneId zone, int startHour) {
        ZonedDateTime local = now.atZone(zone);
        int second = (startHour + 12) % 24;
        ZonedDateTime best = null;
        for (int back = 0; back <= 1; back++) {
            LocalDate d = local.toLocalDate().minusDays(back);
            for (int h : new int[]{startHour, second}) {
                ZonedDateTime c = d.atTime(h, 0).atZone(zone);
                if (!c.isAfter(local) && (best == null || c.isAfter(best))) best = c;
            }
        }
        Instant shift = best.toInstant();
        return new Window(zone.getId(), local.toLocalDate().toString(), shift, shift.minusSeconds(12 * 3600L), shift.plusSeconds(12 * 3600L));
    }
}
