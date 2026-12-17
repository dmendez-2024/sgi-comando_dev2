package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Seguimiento de escoltas (solo lectura): rutas y recorridos de Mi Ruta que los Escoltas Líder registran
 * desde SGI Operador, acotados a la Instancia PE y a las compañías del alcance territorial del usuario.
 * Lo consume la web de SGI: Comando; no es una interconexión de CORE.
 */
@Path("/api/escort-tracking") @Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
public class EscortTrackingResource {
    /** Cargos con Mi Ruta en SGI Operador (claves normalizadas → etiqueta y código del selector de Rol). */
    static final Map<String,String[]> ESCORT_ROLES = Map.of(
        "escolta lider", new String[]{"ESCOLTA_LIDER","Escolta Líder"},
        "escolta lider jt", new String[]{"ESCOLTA_LIDER_JT","Escolta Líder JT"});
    static final int MAX_POSITIONS = 5000, MAX_RUNS = 50, MAX_SEARCH_DAYS = 31, MAX_PAGE_SIZE = 100;
    /** Los días del filtro son días de Ecuador, igual que en los demás filtros por fecha de SGI: Comando. */
    static final ZoneId OPERATING_ZONE = ZoneId.of("America/Guayaquil");

    public record MapConfig(String provider, String googleKey, String tileUrl, String attribution, int pollSeconds, int staleSeconds) {}
    public record Option(UUID id, String name) {}
    public record RoleCount(String code, String label, int count) {}
    public record Escort(UUID employeeId, String fullName, String roleCode, String roleLabel, String status, UUID runId, UUID routeId,
                         String routeName, Instant startedAt, Instant lastPositionAt, Double latitude, Double longitude, int routeCount) {}
    public record EscortList(List<RoleCount> roles, List<Escort> escorts) {}
    public record Point(UUID pointId, String kind, int order, String name, String description, double latitude, double longitude, boolean photoAvailable) {}
    public record Route(UUID routeId, String name, String status, int revision, Instant updatedAt, UUID openRunId, List<Point> points) {}
    public record RunSummary(UUID runId, UUID routeId, String routeName, String status, Instant startedAt, Instant finishedAt,
                             long pausedSeconds, Boolean completed, String observation) {}
    public record Position(Instant capturedAt, double latitude, double longitude, double accuracyMeters) {}
    public record Pause(Instant suspendedAt, Instant resumedAt, String reason) {}
    public record RunTrack(RunSummary run, Instant suspendedAt, String employeeName, List<Point> points, List<Position> positions, boolean truncated, List<Pause> pauses) {}
    /** Fila del buscador de recorridos: quién, qué ruta, para qué cliente y punto, cuándo y cómo terminó. */
    public record RunRow(UUID runId, UUID routeId, String routeName, String status, Boolean completed, Instant startedAt, Instant finishedAt,
                         long pausedSeconds, String observation, UUID employeeId, String employeeName, String roleLabel,
                         String clientName, String pointName, int waypoints, int pauses, Instant lastPositionAt) {}
    public record RunPage(List<RunRow> items, long total, int page, int size) {}

    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject EntityManager em;
    @Inject StorageService storage;
    @Inject EscortRunSearch runSearch;
    @ConfigProperty(name="sgi.maps.browser-key") Optional<String> googleKey;
    /** Teselas por defecto. Va en Java y no en application.properties, donde la «}» de {z} cerraría la expresión ${…:…}. */
    static final String OSM_TILE_URL = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
    @ConfigProperty(name="sgi.maps.tile-url") Optional<String> tileUrl;
    @ConfigProperty(name="sgi.maps.attribution",defaultValue="© colaboradores de OpenStreetMap") String attribution;
    @ConfigProperty(name="sgi.escort-tracking.poll-seconds",defaultValue="10") int pollSeconds;
    @ConfigProperty(name="sgi.escort-tracking.stale-seconds",defaultValue="60") int staleSeconds;

    /** Mapa base: Google Maps solo cuando hay una llave web configurada; si no, teselas OpenStreetMap. */
    @GET @Path("/config")
    public MapConfig config() {
        String key = googleKey.map(String::trim).filter(k -> !k.isEmpty()).orElse(null);
        String tiles = tileUrl.map(String::trim).filter(u -> !u.isEmpty()).orElse(OSM_TILE_URL);
        return new MapConfig(key == null ? "OSM" : "GOOGLE", key, tiles, attribution, pollSeconds, staleSeconds);
    }

    @GET @Path("/companies")
    public List<Option> companies() {
        Set<UUID> allowed = scope.allowedCompanyIds();
        if (allowed.isEmpty()) return List.of();
        List<?> rows = em.createNativeQuery("select id,name from company where instance_country_id=:tenant and id in (:ids) and status='ACTIVE' order by name")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", allowed).getResultList();
        List<Option> out = new ArrayList<>();
        for (Object row : rows) { Object[] r = (Object[]) row; out.add(new Option(uuid(r[0]), str(r[1]))); }
        return out;
    }

    /** Escoltas de la compañía con su estado: en ruta, suspendida o sin recorrido abierto. */
    @GET @Path("/escorts")
    public EscortList escorts(@QueryParam("companyId") UUID companyId) {
        if (companyId == null) throw new BadRequestException("companyId es obligatorio");
        scope.requireCompany(companyId);
        List<?> rows = em.createNativeQuery("""
            select e.employee_id,e.full_name,e.role_code,r.id,r.route_id,er.name,r.status,r.started_at,
                   lp.captured_at,lp.latitude,lp.longitude,
                   (select count(*) from escort_route x where x.instance_country_id=e.instance_country_id and x.owner_employee_id=e.employee_id and x.status<>'INACTIVE')
              from employee_operational_snapshot e
              left join escort_route_run r on r.instance_country_id=e.instance_country_id and r.employee_id=e.employee_id and r.status in ('ACTIVE','SUSPENDED')
              left join escort_route er on er.id=r.route_id
              left join lateral (select p.captured_at,p.latitude,p.longitude from escort_route_position p where p.run_id=r.id
                                 order by p.captured_at desc limit 1) lp on true
             where e.instance_country_id=:tenant and e.company_id=:company and e.employment_status='ACTIVE'
             order by e.full_name""")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("company", companyId).getResultList();
        Map<String,Integer> counts = new LinkedHashMap<>();
        ESCORT_ROLES.values().stream().sorted(Comparator.comparing(v -> v[1])).forEach(v -> counts.put(v[0], 0));
        List<Escort> escorts = new ArrayList<>();
        for (Object row : rows) {
            Object[] r = (Object[]) row;
            String[] role = escortRole(str(r[2]));
            if (role == null) continue;
            counts.merge(role[0], 1, Integer::sum);
            String status = r[3] == null ? "IDLE" : "SUSPENDED".equals(r[6]) ? "SUSPENDED" : "RUNNING";
            escorts.add(new Escort(uuid(r[0]), str(r[1]), role[0], role[1], status, uuid(r[3]), uuid(r[4]), str(r[5]), instant(r[7]),
                instant(r[8]), number(r[9]), number(r[10]), ((Number) r[11]).intValue()));
        }
        escorts.sort(Comparator.comparingInt((Escort e) -> switch (e.status()) { case "RUNNING" -> 0; case "SUSPENDED" -> 1; default -> 2; })
            .thenComparing(Escort::fullName, String.CASE_INSENSITIVE_ORDER));
        List<RoleCount> roles = new ArrayList<>();
        counts.forEach((code, count) -> roles.add(new RoleCount(code, labelOf(code), count)));
        return new EscortList(roles, escorts);
    }

    /**
     * Recorridos de la compañía en un rango de días de Ecuador (máximo 31), paginados: primero los abiertos y luego del más
     * reciente al más antiguo. Los abiertos (en curso o suspendidos) se incluyen si el rango llega a hoy, aunque hayan
     * empezado antes. status: ACTIVE, SUSPENDED, FINISHED (completo) o INCOMPLETE (finalizado sin completar).
     */
    @GET @Path("/runs")
    public RunPage searchRuns(@QueryParam("companyId") UUID companyId, @QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo,
                              @QueryParam("employeeId") UUID employeeId, @QueryParam("role") String role, @QueryParam("status") String status,
                              @QueryParam("page") @DefaultValue("0") int page, @QueryParam("size") @DefaultValue("20") int size) {
        if (companyId == null) throw new BadRequestException("companyId es obligatorio");
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) throw new BadRequestException("Paginación no válida");
        scope.requireCompany(companyId);
        LocalDate today = LocalDate.now(OPERATING_ZONE);
        LocalDate from = day(dateFrom, today, "dateFrom"), to = day(dateTo, today, "dateTo");
        if (to.isBefore(from)) throw new BadRequestException("La fecha hasta no puede ser menor que la fecha desde");
        if (from.plusDays(MAX_SEARCH_DAYS - 1L).isBefore(to)) throw new BadRequestException("El rango no puede superar " + MAX_SEARCH_DAYS + " días");
        EscortRunSearch.Criteria criteria = new EscortRunSearch.Criteria(tenant.instanceCountryId(), companyId,
            from.atStartOfDay(OPERATING_ZONE).toInstant(), to.plusDays(1).atStartOfDay(OPERATING_ZONE).toInstant(),
            !from.isAfter(today) && !to.isBefore(today), employeeId, roleKeys(role), runStatus(status));
        EscortRunSearch.Page result = runSearch.search(criteria, page, size);
        return new RunPage(result.items().stream().map(r -> new RunRow(r.runId(), r.routeId(), r.routeName(), r.status(), r.completed(),
            r.startedAt(), r.finishedAt(), r.pausedSeconds(), r.observation(), r.employeeId(), r.employeeName(), ESCORT_ROLES.get(r.roleKey())[1],
            r.clientName(), r.pointName(), r.waypoints(), r.pauses(), r.lastPositionAt())).toList(), result.total(), result.page(), result.size());
    }

    /** Claves normalizadas de los cargos admitidos; con rol, solo la suya. */
    private static List<String> roleKeys(String role) {
        if (role == null || role.isBlank()) return List.copyOf(ESCORT_ROLES.keySet());
        List<String> keys = ESCORT_ROLES.entrySet().stream().filter(e -> e.getValue()[0].equals(role.trim())).map(Map.Entry::getKey).toList();
        if (keys.isEmpty()) throw new BadRequestException("role no válido");
        return keys;
    }

    private static EscortRunSearch.Status runStatus(String status) {
        if (status == null || status.isBlank()) return null;
        try { return EscortRunSearch.Status.valueOf(status.trim().toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw new BadRequestException("status no válido"); }
    }

    private static LocalDate day(String value, LocalDate fallback, String name) {
        if (value == null || value.isBlank()) return fallback;
        try { return LocalDate.parse(value.trim()); } catch (DateTimeParseException e) { throw new BadRequestException(name + " debe tener el formato AAAA-MM-DD"); }
    }

    @GET @Path("/escorts/{employeeId}/routes")
    public List<Route> routes(@PathParam("employeeId") UUID employeeId) {
        requireEscort(employeeId);
        List<?> rows = em.createNativeQuery("""
            select r.id,r.name,r.status,r.revision,r.updated_at,
                   (select x.id from escort_route_run x where x.route_id=r.id and x.status in ('ACTIVE','SUSPENDED') limit 1)
              from escort_route r where r.instance_country_id=:tenant and r.owner_employee_id=:owner and r.status<>'INACTIVE' order by r.updated_at desc,r.id desc""")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("owner", employeeId).getResultList();
        List<Route> out = new ArrayList<>();
        for (Object row : rows) {
            Object[] r = (Object[]) row;
            UUID id = uuid(r[0]);
            out.add(new Route(id, str(r[1]), str(r[2]), ((Number) r[3]).intValue(), instant(r[4]), uuid(r[5]), points(id)));
        }
        return out;
    }

    @GET @Path("/escorts/{employeeId}/runs")
    public List<RunSummary> runs(@PathParam("employeeId") UUID employeeId, @DefaultValue("20") @QueryParam("limit") int limit) {
        requireEscort(employeeId);
        if (limit < 1 || limit > MAX_RUNS) throw new BadRequestException("limit debe estar entre 1 y " + MAX_RUNS);
        List<?> rows = em.createNativeQuery(RUN_SELECT + " where r.instance_country_id=:tenant and r.employee_id=:owner order by r.started_at desc limit :max")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("owner", employeeId).setParameter("max", limit).getResultList();
        List<RunSummary> out = new ArrayList<>();
        for (Object row : rows) out.add(runSummary((Object[]) row));
        return out;
    }

    /**
     * Recorrido con la ruta y las posiciones. Con {@code after} devuelve solo las muestras capturadas después
     * (consulta incremental del mapa en vivo).
     */
    @GET @Path("/runs/{runId}")
    public RunTrack run(@PathParam("runId") UUID runId, @QueryParam("after") String after) {
        List<?> rows = em.createNativeQuery(RUN_SELECT + " where r.id=:id and r.instance_country_id=:tenant")
            .setParameter("id", runId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (rows.isEmpty()) throw new NotFoundException("Recorrido no disponible");
        Object[] r = (Object[]) rows.get(0);
        String employeeName = requireEscort(uuid(r[9]));
        Instant since = parseAfter(after);
        List<?> samples = em.createNativeQuery("""
            select captured_at,latitude,longitude,accuracy_meters from escort_route_position
             where run_id=:run and captured_at>:since order by captured_at limit :max""")
            .setParameter("run", runId).setParameter("since", since).setParameter("max", MAX_POSITIONS + 1).getResultList();
        List<Position> positions = new ArrayList<>();
        for (int i = 0; i < Math.min(samples.size(), MAX_POSITIONS); i++) {
            Object[] p = (Object[]) samples.get(i);
            positions.add(new Position(instant(p[0]), number(p[1]), number(p[2]), number(p[3])));
        }
        List<Pause> pauses = new ArrayList<>();
        for (Object row : em.createNativeQuery("select suspended_at,resumed_at,reason from escort_route_run_pause where run_id=:run order by suspended_at")
                .setParameter("run", runId).getResultList()) {
            Object[] p = (Object[]) row;
            pauses.add(new Pause(instant(p[0]), instant(p[1]), str(p[2])));
        }
        return new RunTrack(runSummary(r), instant(r[10]), employeeName, points(uuid(r[1])), positions, samples.size() > MAX_POSITIONS, pauses);
    }

    @GET @Path("/routes/{routeId}/points/{pointId}/photo") @Produces("image/*")
    public Response photo(@PathParam("routeId") UUID routeId, @PathParam("pointId") UUID pointId) {
        List<?> owner = em.createNativeQuery("select owner_employee_id from escort_route where id=:id and instance_country_id=:tenant")
            .setParameter("id", routeId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (owner.isEmpty()) throw new NotFoundException("Foto no disponible");
        requireEscort(uuid(owner.get(0)));
        List<?> rows = em.createNativeQuery("select photo_bucket,photo_key,photo_content_type,photo_sha256 from escort_route_point where route_id=:route and id=:point")
            .setParameter("route", routeId).setParameter("point", pointId).getResultList();
        Object[] p = rows.isEmpty() ? null : (Object[]) rows.get(0);
        if (p == null || p[0] == null || p[1] == null) throw new NotFoundException("Foto no disponible");
        return Response.ok(storage.read(p[0].toString(), p[1].toString())).type(p[2].toString())
            .header(HttpHeaders.ETAG, p[3]).header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").build();
    }

    private static final String RUN_SELECT = """
        select r.id,r.route_id,er.name,r.status,r.started_at,r.finished_at,r.paused_seconds,r.completed,r.observation,r.employee_id,r.suspended_at
          from escort_route_run r join escort_route er on er.id=r.route_id""";

    private RunSummary runSummary(Object[] r) {
        return new RunSummary(uuid(r[0]), uuid(r[1]), str(r[2]), str(r[3]), instant(r[4]), instant(r[5]),
            ((Number) r[6]).longValue(), (Boolean) r[7], str(r[8]));
    }

    private List<Point> points(UUID routeId) {
        List<?> rows = em.createNativeQuery("""
            select id,kind,point_order,name,description,latitude,longitude,photo_key is not null
              from escort_route_point where route_id=:route order by point_order""")
            .setParameter("route", routeId).getResultList();
        List<Point> out = new ArrayList<>();
        for (Object row : rows) {
            Object[] p = (Object[]) row;
            out.add(new Point(uuid(p[0]), str(p[1]), ((Number) p[2]).intValue(), str(p[3]), str(p[4]), number(p[5]), number(p[6]), Boolean.TRUE.equals(p[7])));
        }
        return out;
    }

    /** El escolta debe ser Escolta Líder de una compañía del alcance; devuelve su nombre. 404 si no lo es (no se revela su existencia). */
    private String requireEscort(UUID employeeId) {
        Set<UUID> allowed = scope.allowedCompanyIds();
        if (employeeId == null || allowed.isEmpty()) throw new NotFoundException("Escolta no disponible");
        List<?> rows = em.createNativeQuery("select full_name,role_code from employee_operational_snapshot where instance_country_id=:tenant and employee_id=:id and company_id in (:companies)")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("id", employeeId).setParameter("companies", allowed).getResultList();
        for (Object row : rows) { Object[] r = (Object[]) row; if (escortRole(str(r[1])) != null) return str(r[0]); }
        throw new NotFoundException("Escolta no disponible");
    }

    static String[] escortRole(String roleCode) {
        if (roleCode == null) return null;
        String key = Normalizer.normalize(roleCode.trim(), Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
            .replace('_', ' ').replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        return ESCORT_ROLES.get(key);
    }

    private static String labelOf(String code) {
        return ESCORT_ROLES.values().stream().filter(v -> v[0].equals(code)).map(v -> v[1]).findFirst().orElse(code);
    }

    static Instant parseAfter(String after) {
        if (after == null || after.isBlank()) return Instant.EPOCH;
        try { return Instant.parse(after); } catch (Exception e) { throw new BadRequestException("after debe ser una fecha ISO-8601"); }
    }

    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static Double number(Object v) { return v == null ? null : v instanceof BigDecimal b ? b.doubleValue() : ((Number) v).doubleValue(); }
    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }
}
