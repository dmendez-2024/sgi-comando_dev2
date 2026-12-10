package com.cajamarca.sgi.comando.obsint;

import com.cajamarca.sgi.comando.reporting.ReportingAccess;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Reportería OBSINT (Reportes → debajo de Reportería Ad-Hoc). Lista y PDF del consolidado semanal o mensual.
 * El acceso es el de Reportería Ad-Hoc: Presidencia, Gerencia General, Director Nacional y Coordinador de Compañía.
 * El coordinador solo ve los puntos de sus compañías.
 */
@Path("/api/reports/obsint")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class ObsintManagerialResource {
    private static final int MAX_DAYS = 366;

    @Inject ObsintManagerialService reports;
    @Inject ObsintPlatform platform;
    @Inject ReportingAccess access;

    @GET
    @Path("/options")
    @Transactional
    public ObjectNode options() {
        access.requireRole();
        return reports.options(access.national() ? null : access.companies());
    }

    @GET
    @Transactional
    public ObjectNode list(@QueryParam("periodicity") @DefaultValue("WEEK") String periodicity, @QueryParam("from") String from,
                           @QueryParam("to") String to, @QueryParam("client") String client, @QueryParam("pointId") UUID pointId,
                           @QueryParam("status") String status, @QueryParam("history") @DefaultValue("false") boolean history,
                           @QueryParam("page") @DefaultValue("0") int page) {
        if (!Set.of("WEEK", "MONTH").contains(periodicity) || page < 0 || page > 10000) throw new BadRequestException("Filtro inválido");
        if (status != null && !status.isBlank() && !Set.of("AVAILABLE", "SIN_VERIFICACIONES", "INCOMPLETE", "REPLACED").contains(status))
            throw new BadRequestException("Estado inválido");
        LocalDate end = date(to, LocalDate.now(platform.zone()));
        LocalDate start = date(from, end.minusDays(29));
        if (start.isAfter(end) || start.plusDays(MAX_DAYS).isBefore(end)) throw new BadRequestException("La fecha inicial no puede ser posterior a la final, ni el rango superar " + MAX_DAYS + " días.");
        access.requireRole();
        List<ObsintManagerialMath.Scope> scopes = reports.scopesFor(client, pointId, access.national(), access.companies());
        if (scopes.isEmpty()) return reports.emptyList();
        Instant now = Instant.now();
        for (ObsintManagerialMath.Scope scope : scopes) reports.ensureClosed(periodicity, start, end, scope, now);
        return reports.list(periodicity, start, end, scopes, status == null || status.isBlank() ? null : status, history, page);
    }

    @GET
    @Path("/{id}/pdf")
    @Produces("application/pdf")
    @Transactional
    public Response pdf(@PathParam("id") UUID id, @QueryParam("download") @DefaultValue("false") boolean download) {
        access.requireRole();
        ObsintManagerialReport report = reports.pdf(id);
        if (!reports.visible(report, access.national(), access.companies())) throw new NotFoundException();
        String name = ("WEEK".equals(report.periodicity) ? "obs-s-" : "obs-m-") + report.periodStart + "-v" + report.reportVersion + ".pdf";
        return Response.ok(report.pdfBytes, "application/pdf")
            .header(HttpHeaders.CONTENT_DISPOSITION, (download ? "attachment" : "inline") + "; filename=\"" + name + "\"")
            .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
            .header("X-Content-Type-Options", "nosniff")
            .build();
    }

    private static LocalDate date(String value, LocalDate fallback) {
        try { return value == null || value.isBlank() ? fallback : LocalDate.parse(value); }
        catch (DateTimeParseException e) { throw new BadRequestException("Fecha inválida: use el formato aaaa-mm-dd."); }
    }
}
