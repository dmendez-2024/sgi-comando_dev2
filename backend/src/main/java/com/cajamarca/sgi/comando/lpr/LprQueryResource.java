package com.cajamarca.sgi.comando.lpr;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.inventory.InventoryEvidenceUrls;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.cajamarca.sgi.comando.storage.StorageUnavailableException;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Consulta de las lecturas LPR recibidas (docs/INTEGRACION_LPR_ENTRANTE.md §7). Solo Presidente, Monitor y Director
 * Nacional. El rol del proveedor (sgi.lpr.roles) envía lecturas pero no las consulta.
 * <ul>
 *   <li>{@code GET /api/v1/lpr/readings}: lista paginada, la más reciente primero. Filtros: {@code from} y {@code to}
 *       (ISO 8601 con zona sobre {@code detected}; por defecto las últimas 24 h; rango máximo 31 días), {@code plate}
 *       (exacta) y {@code cameraId}. Cada lectura trae {@code imageUrl} y {@code plateImageUrl}.</li>
 *   <li>{@code GET /api/v1/lpr/readings/{id}/image} y {@code /plate-image}: el JPEG, con el mismo token de IDENT.</li>
 * </ul>
 */
@Path("/api/v1/lpr/readings")
@RolesAllowed({"PRESIDENTE", "MONITOR", "DIRECTOR_NACIONAL"})
public class LprQueryResource {
    static final int DEFAULT_SIZE = 50, MAX_SIZE = 200;
    static final Duration DEFAULT_RANGE = Duration.ofHours(24), MAX_RANGE = Duration.ofDays(31);
    static final String PATH = "/api/v1/lpr/readings/";

    @Inject TenantContext tenant;
    @Inject LprReadingQueries queries;
    @Inject StorageService storage;
    @Inject InventoryEvidenceUrls urls;

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@QueryParam("from") String fromParam, @QueryParam("to") String toParam,
                         @QueryParam("plate") String plateParam, @QueryParam("cameraId") Long cameraId,
                         @QueryParam("page") Integer pageParam, @QueryParam("size") Integer sizeParam) {
        List<Map<String, String>> errors = new ArrayList<>();
        Instant to = instant("to", toParam, errors), from = instant("from", fromParam, errors);
        if (to == null) to = Instant.now();
        if (from == null) from = to.minus(DEFAULT_RANGE);
        if (!from.isBefore(to)) errors.add(error("from", "Debe ser anterior a to."));
        else if (Duration.between(from, to).compareTo(MAX_RANGE) > 0) errors.add(error("to", "El rango máximo es de 31 días."));
        String plate = plateParam == null || plateParam.isBlank() ? null : plateParam.trim().toUpperCase(Locale.ROOT);
        if (plate != null && !LprReadingParser.PLATE.matcher(plate).matches())
            errors.add(error("plate", "Solo mayúsculas y dígitos, sin guiones ni espacios."));
        int page = pageParam == null ? 0 : pageParam, size = sizeParam == null ? DEFAULT_SIZE : sizeParam;
        if (page < 0) errors.add(error("page", "Debe ser 0 o mayor."));
        if (size < 1 || size > MAX_SIZE) errors.add(error("size", "De 1 a " + MAX_SIZE + "."));
        if (!errors.isEmpty())
            return Response.status(400).type(MediaType.APPLICATION_JSON)
                    .entity(Map.of("code", "INVALID_PARAMETER", "message", "Parámetros no válidos.", "fields", errors)).build();

        LprReadingQueries.Page result = queries.list(new LprReadingQueries.Filter(tenant.instanceCountryId(), from, to, plate, cameraId, page, size));
        String base = base();
        List<Map<String, Object>> items = result.items().stream()
                .map(r -> LprReadingQueries.view(r, base + PATH + r.id() + "/image", base + PATH + r.id() + "/plate-image")).toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", items);
        body.put("page", page);
        body.put("size", size);
        body.put("total", result.total());
        body.put("from", from);
        body.put("to", to);
        return Response.ok(body, MediaType.APPLICATION_JSON_TYPE).header("Cache-Control", "no-store").build();
    }

    @GET
    @Path("/{id}/image")
    @Produces("image/jpeg")
    public Response image(@PathParam("id") String id) { return jpeg(id, false); }

    @GET
    @Path("/{id}/plate-image")
    @Produces("image/jpeg")
    public Response plateImage(@PathParam("id") String id) { return jpeg(id, true); }

    private Response jpeg(String idParam, boolean plate) {
        UUID id;
        try { id = UUID.fromString(idParam); } catch (IllegalArgumentException e) { throw new NotFoundException(); }
        LprReadingQueries.Image image = queries.image(tenant.instanceCountryId(), id, plate);
        if (image == null) throw new NotFoundException();
        try {
            return Response.ok(storage.read(image.bucket(), image.key()), "image/jpeg")
                    .header("Cache-Control", "private, no-store").build();
        } catch (StorageUnavailableException e) {
            return Response.status(503).header("Retry-After", 30).type(MediaType.APPLICATION_JSON)
                    .entity(Map.of("code", "UNAVAILABLE", "message", "No se pudo leer la imagen en este momento.")).build();
        }
    }

    /** Dirección pública de Comando (sgi.evidence.public-base-url, en dev https://apps.cajamarca.ec/dev.comando); vacía = URL relativa. */
    private String base() {
        return urls.publicBase().map(String::trim).filter(v -> !v.isEmpty()).map(v -> v.replaceAll("/+$", "")).orElse("");
    }

    private static Instant instant(String field, String value, List<Map<String, String>> errors) {
        if (value == null || value.isBlank()) return null;
        // Un "+" sin codificar en la URL llega como espacio: 2026-12-17T00:00:00+00:00 → "...00 00:00".
        try { return OffsetDateTime.parse(value.trim().replace(' ', '+')).toInstant(); }
        catch (DateTimeParseException e) {
            errors.add(error(field, "Debe ser fecha ISO 8601 con zona, por ejemplo 2026-12-17T00:00:00-05:00."));
            return null;
        }
    }

    private static Map<String, String> error(String field, String message) { return Map.of("field", field, "message", message); }
}
