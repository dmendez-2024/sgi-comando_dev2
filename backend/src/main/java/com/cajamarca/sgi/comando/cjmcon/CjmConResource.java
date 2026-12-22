package com.cajamarca.sgi.comando.cjmcon;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Servicios de solo lectura de SGI Comando para Cajamarca PATRIÆ (CJM_CON), CR-CJM_CON-0003. CORE no maneja
 * interfaces: cada URL tiene su propia interconexión; el control de acceso (token M2M de IDENT y encabezados) lo hace {@link CjmConGuard}. Contrato:
 * docs/INTEGRACION_CJM_CON.md.
 */
@Path("/api/v1/integration/cjm-con")
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class CjmConResource {
    static final int MAX_PERSONAS = 100;
    static final int MAX_LIMIT = 100;
    private static final Pattern PERSONA = Pattern.compile("^\\d{1,18}$");

    @Inject CjmConGuard guard;
    @Inject CjmConQueries queries;

    /** 0001 · Asignación vigente de una persona. */
    @GET @Path("/persons/{personaId}/current-assignment")
    public Response currentAssignment(@PathParam("personaId") String personaId, @Context HttpHeaders headers) {
        return guard.run(InterconnectionIds.CJM_CON_CURRENT_ASSIGNMENT, headers, personaId,
            () -> queries.currentAssignment(persona(personaId, "personaId")));
    }

    /** 0005 · Compañía, punto y estado de hasta 100 personas. Las que no existen no van en la lista. */
    @GET @Path("/current-assignments")
    public Response currentAssignments(@QueryParam("personaIds") String personaIds, @Context HttpHeaders headers) {
        return guard.run(InterconnectionIds.CJM_CON_CURRENT_ASSIGNMENTS, headers, personaIds,
            () -> queries.currentAssignments(personas(personaIds)));
    }

    /** 0002 · Historial operativo, del más reciente al más antiguo. */
    @GET @Path("/persons/{personaId}/operational-history")
    public Response operationalHistory(@PathParam("personaId") String personaId, @QueryParam("page") String page,
                                       @QueryParam("limit") String limit, @QueryParam("since") String since,
                                       @Context HttpHeaders headers) {
        return guard.run(InterconnectionIds.CJM_CON_OPERATIONAL_HISTORY, headers, personaId, () -> {
            long persona = persona(personaId, "personaId");
            int p = integer(page, "page", 1, 1, Integer.MAX_VALUE / MAX_LIMIT);
            int l = integer(limit, "limit", MAX_LIMIT, 1, MAX_LIMIT);
            return queries.history(persona, p, l, instant(since, "since"));
        });
    }

    /** 0003 · Turnos planificados, turnos trabajados y horas trabajadas de un periodo. */
    @GET @Path("/persons/{personaId}/shifts-summary")
    public Response shiftsSummary(@PathParam("personaId") String personaId, @QueryParam("from") String from,
                                  @QueryParam("to") String to, @Context HttpHeaders headers) {
        return guard.run(InterconnectionIds.CJM_CON_SHIFTS_SUMMARY, headers, personaId, () -> {
            long persona = persona(personaId, "personaId");
            LocalDate f = date(from, "from"), t = date(to, "to");
            if (t.isBefore(f)) throw CjmConException.invalidParameter("to", "Debe ser igual o posterior a from.");
            if (ChronoUnit.DAYS.between(f, t) + 1 > CjmConQueries.MAX_RANGE_DAYS) {
                String message = "El periodo puede tener hasta " + CjmConQueries.MAX_RANGE_DAYS + " días.";
                throw new CjmConException(400, "RANGE_TOO_LARGE", message, List.of(new ClientApiDto.FieldError("to", message)), null);
            }
            return queries.shiftsSummary(persona, f, t);
        });
    }

    /** 0004 · Compañías Operativas con sus puntos. Con since, solo las que cambiaron. */
    @GET @Path("/companies")
    public Response companies(@QueryParam("since") String since, @Context HttpHeaders headers) {
        return guard.run(InterconnectionIds.CJM_CON_COMPANIES, headers, null, () -> queries.companies(instant(since, "since")));
    }

    // ---------- parámetros ----------
    static long persona(String value, String field) {
        String v = value == null ? "" : value.trim();
        if (!PERSONA.matcher(v).matches() || Long.parseLong(v) <= 0)
            throw CjmConException.invalidParameter(field, "Debe ser el persona_id numérico de RRHH.");
        return Long.parseLong(v);
    }

    static List<Long> personas(String value) {
        if (value == null || value.isBlank()) throw CjmConException.invalidParameter("personaIds", "Es obligatorio (lista separada por comas).");
        Set<Long> ids = new LinkedHashSet<>();
        for (String part : value.split(",")) ids.add(persona(part, "personaIds"));
        if (ids.size() > MAX_PERSONAS)
            throw CjmConException.invalidParameter("personaIds", "Hasta " + MAX_PERSONAS + " personas por consulta.");
        return new ArrayList<>(ids);
    }

    static int integer(String value, String field, int defaultValue, int min, int max) {
        if (value == null || value.isBlank()) return defaultValue;
        try {
            int n = Integer.parseInt(value.trim());
            if (n < min || n > max) throw CjmConException.invalidParameter(field, "Debe estar entre " + min + " y " + max + ".");
            return n;
        } catch (NumberFormatException e) {
            throw CjmConException.invalidParameter(field, "Debe ser un número entero.");
        }
    }

    /** Fecha y hora ISO 8601 con zona (p. ej. 2026-12-21T15:04:05Z). Vacío = sin filtro. */
    static Instant instant(String value, String field) {
        if (value == null || value.isBlank()) return null;
        try {
            return OffsetDateTime.parse(value.trim()).toInstant();
        } catch (DateTimeParseException e) {
            throw CjmConException.invalidParameter(field, "Debe ser fecha y hora ISO 8601 con zona, p. ej. 2026-12-21T15:04:05Z.");
        }
    }

    static LocalDate date(String value, String field) {
        if (value == null || value.isBlank()) throw CjmConException.invalidParameter(field, "Es obligatorio (AAAA-MM-DD).");
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw CjmConException.invalidParameter(field, "Debe ser una fecha AAAA-MM-DD.");
        }
    }
}
