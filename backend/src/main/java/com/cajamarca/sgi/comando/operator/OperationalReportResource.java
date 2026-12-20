package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operation.ConsolePage;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.inject.Inject;
import jakarta.annotation.security.RolesAllowed;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.*;

/** Lectura para la bandeja operativa de SGI Comando. */
@Path("/api/operational-reports")
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
@Produces(MediaType.APPLICATION_JSON)
public class OperationalReportResource {
    /** Estado como lo muestra la pantalla de Novedades (fromOperatorReport en NovedadesExecution.tsx). */
    public static final String STATUS = "(case upper(trim(r.status)) when 'FINALIZED' then 'FINALIZED' when 'APPROVED' then 'APPROVED' when 'DISCARDED' then 'DISCARDED' when 'CONFIRMED' then 'CONFIRMED' else 'PENDING' end)";
    /**
     * Estado de ejecución de la novedad con los nombres de la pizarra, el mismo de la Consola (REPORT_STATES en trayStates.ts):
     * recibida = Pendiente, confirmada = En curso, aprobada o finalizada = Efectuado, descartada = No efectuado.
     */
    public static final String EXECUTION = "(case " + STATUS + " when 'CONFIRMED' then 'En curso' when 'APPROVED' then 'Efectuado'"
        + " when 'FINALIZED' then 'Efectuado' when 'DISCARDED' then 'No efectuado' else 'Pendiente' end)";
    static final Set<String> EXECUTION_STATES = Set.of("Pendiente", "En curso", "Efectuado", "No efectuado");
    static final String REPORTER ="coalesce(nullif(trim(coalesce(employee.full_name,r.reporter_name,r.username)),''),'Operador')";
    static final String CODE = "coalesce(incident.code,r.code,'OPR-'||upper(left(cast(r.id as text),8)))";
    /**
     * Tablas para filtrar y contar, sin la búsqueda de la foto: esa se hace solo para las filas de la página.
     * Empleado, Puesto y Compañía se unen por clave única: Postgres los descarta cuando la consulta no los usa.
     */
    static final String FROM_BASE = """
          from operator_operational_report r join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
          left join employee_operational_snapshot employee on employee.employee_id=r.employee_id and employee.instance_country_id=r.instance_country_id
          left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id""";
    /**
     * Solo la búsqueda de texto usa el código del incidente ({@link #CODE}). Postgres no descarta este join por su
     * cuenta (el índice único es parcial), así que se agrega únicamente cuando hay búsqueda.
     */
    static final String INCIDENT_JOIN = """

          left join incident_notification incident on incident.operational_report_id=r.id and incident.instance_country_id=r.instance_country_id""";
    static final String SCOPE = """

          where r.instance_country_id=:tenant and p.company_id in (:companies)""";
    /**
     * Crítica que todavía requiere intervención: severidad crítica y riesgo sin cerrar. Pendiente y Confirmada siguen abiertas;
     * una Aprobada sigue abierta mientras su envío a STC no esté finalizado (routing_status PENDING_INTEGRATION o CREATED).
     * Descartada y Finalizada la cierran. {@code s}, {@code sev} y {@code rs} son el estado, la severidad y el routing del reporte.
     */
    public static String criticalOpen(String s, String sev, String rs) {
        return "(" + sev + "='CRITICAL' and (" + s + " in ('PENDING','CONFIRMED') or (" + s + "='APPROVED' and " + rs + " in ('PENDING_INTEGRATION','CREATED'))))";
    }
    static final String CRITICAL_OPEN = criticalOpen("s", "sev", "rs");
    /** Conjunto exacto de cada tarjeta de gestión (sin fechas), con las columnas de {@link #FROM_BASE}. */
    static String cardWhere(String card) {
        String s = STATUS, sev = "r.severity", t = "r.report_type";
        return switch (card == null ? "" : card) {
            case "PENDING" -> " and " + s + "='PENDING'";
            case "FINDINGS" -> " and " + s + "='PENDING' and " + t + "='FINDING'";
            case "VULNERABILITIES" -> " and " + s + "='PENDING' and " + t + "='VULNERABILITY'";
            case "INCIDENTS" -> " and " + s + "='PENDING' and " + t + "='INCIDENT'";
            case "CONFIRMED" -> " and " + s + "='CONFIRMED'";
            case "CRITICAL" -> " and " + criticalOpen(s, sev, "r.routing_status");
            default -> "";
        };
    }
    /** Orden de la bandeja y de la exportación; coincide con ix_operator_report_tenant_occurred (V189). */
    static final String ORDER = " order by r.occurred_at desc, r.id";

    public record Metrics(long pending, long findings, long vulnerabilities, long incidents, long critical, long confirmed,
                          long all, long allFindings, long allVulnerabilities, long allIncidents) {}
    /** {@code metrics} es null cuando se pide la página con {@code metrics=false} (la pantalla los pide aparte). */
    public record Page(List<JsonNode> items, long total, Metrics metrics) {}
    /**
     * Bloque de exportación. {@code total} solo viene en el primer bloque (sin cursor); en los siguientes es -1.
     * {@code nextAt}/{@code nextId} son el cursor del bloque siguiente; null cuando ya no hay más filas.
     */
    public record ExportBlock(List<JsonNode> items, long total, String nextAt, String nextId) {}
    public record CatalogRow(String company, String client, String city, String point, String post) {}
    public record Reporter(String company, String reporter) {}
    public record Catalog(List<CatalogRow> locations, List<Reporter> reporters) {}
    /** Consulta filtrada: tablas (con o sin incidentes), condiciones y parámetros. */
    record Filtered(String from, String where, Map<String, Object> params) {}

    static final int EXPORT_LIMIT = 10_000;
    static final Metrics NO_METRICS = new Metrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

    @Inject OperatorReportResource reports;
    @Inject OperationalScopeService scope;
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject CountryZone countryZone;

    @GET public ArrayNode list(@QueryParam("type") String type) { return reports.rows(null,OperatorReportResource.normalizeType(type),scope.allowedCompanyIdsForCompanyRoles()); }

    /**
     * Novedades paginadas en el servidor: todos los filtros de la pantalla y el total real (sin el tope de 200 del listado).
     * Con {@code metrics=true} (por defecto, para clientes anteriores) agrega los indicadores de {@link #metrics()};
     * la pantalla los pide aparte con {@code metrics=false} para no recalcularlos en cada cambio de página o filtro.
     */
    public Page page(String dateFrom, String dateTo, int offset, int limit, String type, String query, String city, String company,
                     String client, String point, String post, String status, String reporter, String subtype, boolean withMetrics) {
        return page(dateFrom, dateTo, offset, limit, type, query, city, company, client, point, post, status, reporter, subtype, withMetrics, null);
    }

    @GET @Path("/page")
    public Page page(@QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo,
                     @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                     @QueryParam("type") String type, @QueryParam("query") String query, @QueryParam("city") String city,
                     @QueryParam("company") String company, @QueryParam("client") String client, @QueryParam("point") String point,
                     @QueryParam("post") String post, @QueryParam("status") String status, @QueryParam("reporter") String reporter,
                     @QueryParam("subtype") String subtype,
                     @QueryParam("metrics") @DefaultValue("true") boolean withMetrics,
                     @QueryParam("card") String card) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new Page(List.of(), 0, withMetrics ? NO_METRICS : null);
        // Clientes anteriores: pestañas sobre todo el historial, como antes.
        Metrics metrics = withMetrics ? metrics(companies, null) : null;
        // Con una tarjeta se abre el conjunto exacto de su contador: todo el historial abierto (sin fechas) con los filtros aplicados.
        Filtered f = byCardOrFilters(companies, card, dateFrom, dateTo, type, query, city, company, client, point, post, status, reporter, subtype);
        long total = n(bind(em.createNativeQuery("select count(*) " + f.from() + f.where()), f.params()).getSingleResult());
        if (limit == 0 || offset >= total) return new Page(List.of(), total, metrics);
        var ids = bind(em.createNativeQuery("select r.id " + f.from() + f.where() + ORDER + " limit :limit offset :offset"), f.params());
        ids.setParameter("limit", limit).setParameter("offset", offset);
        List<UUID> pageIds = new ArrayList<>();
        for (Object id : ids.getResultList()) pageIds.add(uuid(id));
        return new Page(details(pageIds), total, metrics);
    }

    /**
     * Indicadores y contadores de pestañas del alcance del usuario.
     * <ul>
     *   <li>Tarjetas (pending, findings, vulnerabilities, incidents, critical, confirmed): todo el historial, sin fechas
     *       ni filtros, como siempre mostró la pantalla: una novedad pendiente sigue pendiente aunque sea antigua.</li>
     *   <li>Pestañas (all, allFindings, allVulnerabilities, allIncidents): las del período consultado (fecha del hecho,
     *       días del país), igual que la tabla. Sin fechas, todo el historial.</li>
     * </ul>
     * La pantalla los pide al entrar, al buscar y al aprobar o descartar, no en cada página. Todos respetan los filtros aplicados
     * (texto, tipo, subtipo, ubicación, estado y reportado por): la tarjeta es la intersección de su condición con esos filtros,
     * y queda en cero si no hay casos que cumplan ambos.
     */
    @GET @Path("/metrics")
    public Metrics metrics(@QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo,
                           @QueryParam("type") String type, @QueryParam("query") String query, @QueryParam("city") String city,
                           @QueryParam("company") String company, @QueryParam("client") String client, @QueryParam("point") String point,
                           @QueryParam("post") String post, @QueryParam("status") String status, @QueryParam("reporter") String reporter,
                           @QueryParam("subtype") String subtype) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return NO_METRICS;
        return metrics(CountryDayRange.parse(dateFrom, dateTo, () -> countryZone.zone()),
            filtered(companies, null, null, type, query, city, company, client, point, post, status, reporter, subtype));
    }

    /** Indicadores sin filtros de la tabla (solo el período de las pestañas). */
    public Metrics metrics(String dateFrom, String dateTo) {
        return metrics(dateFrom, dateTo, null, null, null, null, null, null, null, null, null, null);
    }

    private Metrics metrics(Set<UUID> companies, CountryDayRange range) {
        return metrics(range, filtered(companies, null, null, null, null, null, null, null, null, null, null, null, null));
    }

    /** {@code f}: filtros sin fechas; {@code range} solo acota los contadores de pestañas, no las tarjetas de gestión. */
    private Metrics metrics(CountryDayRange range, Filtered f) {
        Map<String, Object> params = new LinkedHashMap<>(f.params());
        String inRange = "true";
        if (range != null) { inRange = "occurred>=:from and occurred<:to"; params.put("from", range.start()); params.put("to", range.end()); }
        Object[] m = (Object[]) bind(em.createNativeQuery("select count(*) filter (where s='PENDING'), count(*) filter (where s='PENDING' and t='FINDING'),"
            + " count(*) filter (where s='PENDING' and t='VULNERABILITY'), count(*) filter (where s='PENDING' and t='INCIDENT'),"
            + " count(*) filter (where " + CRITICAL_OPEN + "), count(*) filter (where s='CONFIRMED'),"
            + " count(*) filter (where " + inRange + "), count(*) filter (where t='FINDING' and " + inRange + "),"
            + " count(*) filter (where t='VULNERABILITY' and " + inRange + "), count(*) filter (where t='INCIDENT' and " + inRange + ")"
            + " from (select " + STATUS + " s, r.report_type t, r.severity sev, r.routing_status rs, r.occurred_at as occurred "
            + f.from() + f.where() + ") x"),
            params).getSingleResult();
        return new Metrics(n(m[0]), n(m[1]), n(m[2]), n(m[3]), n(m[4]), n(m[5]), n(m[6]), n(m[7]), n(m[8]), n(m[9]));
    }

    /**
     * Exportación por bloques con los mismos filtros y orden que {@link #page}, sin indicadores. Cada bloque sigue desde
     * la última fila del anterior ({@code afterAt}+{@code afterId}) en vez de saltar filas con OFFSET, así todos los
     * bloques cuestan lo mismo. El total se cuenta solo en el primero.
     */
    @GET @Path("/export")
    public ExportBlock export(@QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo,
                              @QueryParam("limit") @DefaultValue("10000") int limit,
                              @QueryParam("afterAt") String afterAt, @QueryParam("afterId") String afterId,
                              @QueryParam("type") String type, @QueryParam("query") String query, @QueryParam("city") String city,
                              @QueryParam("company") String company, @QueryParam("client") String client, @QueryParam("point") String point,
                              @QueryParam("post") String post, @QueryParam("status") String status, @QueryParam("reporter") String reporter, @QueryParam("subtype") String subtype,
                              @QueryParam("card") String card) {
        if (limit < 1 || limit > EXPORT_LIMIT) throw new BadRequestException("limit debe estar entre 1 y " + EXPORT_LIMIT + ".");
        boolean first = value(afterAt) == null && value(afterId) == null;
        Instant cursorAt = null; UUID cursorId = null;
        if (!first) {
            try { cursorAt = Instant.parse(afterAt.trim()); cursorId = UUID.fromString(afterId.trim()); }
            catch (RuntimeException e) { throw new BadRequestException("Cursor de exportación inválido."); }
        }
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new ExportBlock(List.of(), first ? 0 : -1, null, null);
        // Con una tarjeta abierta se exporta su conjunto (el mismo que su detalle), no el listado general.
        Filtered f = byCardOrFilters(companies, card, dateFrom, dateTo, type, query, city, company, client, point, post, status, reporter, subtype);
        long total = first ? n(bind(em.createNativeQuery("select count(*) " + f.from() + f.where()), f.params()).getSingleResult()) : -1;
        // Orden occurred_at desc, id asc: lo siguiente es más antiguo o, en el mismo instante, de id mayor.
        String after = first ? "" : " and (r.occurred_at<:afterAt or (r.occurred_at=:afterAt and r.id>:afterId))";
        var query2 = bind(em.createNativeQuery("select r.id, r.occurred_at " + f.from() + f.where() + after + ORDER + " limit :limit"), f.params())
            .setParameter("limit", limit);
        if (!first) query2.setParameter("afterAt", cursorAt).setParameter("afterId", cursorId);
        @SuppressWarnings("unchecked") List<Object[]> rows = query2.getResultList();
        List<UUID> ids = new ArrayList<>(rows.size());
        for (Object[] row : rows) ids.add(uuid(row[0]));
        Object[] last = rows.size() == limit ? rows.getLast() : null;
        return new ExportBlock(details(ids), total, last == null ? null : instant(last[1]).toString(), last == null ? null : last[0].toString());
    }

    /**
     * Opciones de los filtros: todos los Puntos y Puestos del alcance y quienes reportaron por Compañía. Con fechas, quienes
     * reportaron se limitan a ese período (recorrer todo el historial era la consulta más lenta de la pantalla).
     */
    @GET @Path("/catalog")
    public Catalog catalog(@QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo) {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new Catalog(List.of(), List.of());
        CountryDayRange range = CountryDayRange.parse(dateFrom, dateTo, () -> countryZone.zone());
        @SuppressWarnings("unchecked") List<Object[]> locations = em.createNativeQuery("""
            select distinct coalesce(nullif(trim(co.name),''),'—'), coalesce(nullif(trim(p.client_name),''),'—'),
                   coalesce(nullif(trim(p.city),''),'—'), coalesce(nullif(trim(p.name),''),'—'), coalesce(nullif(trim(po.name),''),'—')
            from point p
            left join post po on po.point_id=p.id and po.instance_country_id=p.instance_country_id
            left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
            where p.instance_country_id=:tenant and p.company_id in (:companies)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies).getResultList();
        Map<String, Object> params = new LinkedHashMap<>(scopeParams(companies));
        String period = "";
        if (range != null) { period = " and r.occurred_at>=:from and r.occurred_at<:to"; params.put("from", range.start()); params.put("to", range.end()); }
        @SuppressWarnings("unchecked") List<Object[]> reporters = bind(em.createNativeQuery(
            "select distinct coalesce(nullif(trim(co.name),''),'—'), " + REPORTER + " " + FROM_BASE + SCOPE + period), params).getResultList();
        return new Catalog(
            locations.stream().map(r -> new CatalogRow((String) r[0], (String) r[1], (String) r[2], (String) r[3], (String) r[4])).toList(),
            reporters.stream().map(r -> new Reporter((String) r[0], (String) r[1])).toList());
    }

    /**
     * Con tarjeta: su condición más los filtros aplicados, sin fechas (una novedad abierta sigue en su tarjeta aunque sea antigua).
     * Sin tarjeta: los filtros de la tabla con el período. Lo usan la página y la exportación, así ambas abren el mismo conjunto.
     */
    Filtered byCardOrFilters(Set<UUID> companies, String card, String dateFrom, String dateTo, String type, String query, String city,
                             String company, String client, String point, String post, String status, String reporter, String subtype) {
        String cardWhere = cardWhere(card);
        if (cardWhere.isEmpty()) return filtered(companies, dateFrom, dateTo, type, query, city, company, client, point, post, status, reporter, subtype);
        Filtered f = filtered(companies, null, null, type, query, city, company, client, point, post, status, reporter, subtype);
        return new Filtered(f.from(), f.where() + cardWhere, f.params());
    }

    /** Tablas, condiciones y parámetros de los filtros de la pantalla; el join de incidentes solo con búsqueda de texto. */
    Filtered filtered(Set<UUID> companies, String dateFrom, String dateTo, String type, String query, String city, String company,
                      String client, String point, String post, String status, String reporter, String subtype) {
        CountryDayRange range = CountryDayRange.parse(dateFrom, dateTo, () -> countryZone.zone());
        Map<String, Object> params = new LinkedHashMap<>(scopeParams(companies));
        StringBuilder where = new StringBuilder();
        if (range != null) { where.append(" and r.occurred_at>=:from and r.occurred_at<:to"); params.put("from", range.start()); params.put("to", range.end()); }
        eq(where, params, "fType", type, "r.report_type");
        // La pantalla filtra por el Estado de ejecución; el estado propio (PENDING, CONFIRMED…) se sigue aceptando.
        String st = value(status);
        eq(where, params, "fStatus", status, st != null && EXECUTION_STATES.contains(st) ? EXECUTION : STATUS);
        eq(where, params, "fCompany", company, "coalesce(nullif(trim(co.name),''),'—')");
        eq(where, params, "fClient", client, "coalesce(nullif(trim(p.client_name),''),'—')");
        eq(where, params, "fCity", city, "coalesce(nullif(trim(p.city),''),'—')");
        eq(where, params, "fPoint", point, "coalesce(nullif(trim(p.name),''),'—')");
        eq(where, params, "fPost", post, "coalesce(nullif(trim(po.name),''),'—')");
        eq(where, params, "fReporter", reporter, REPORTER);
        eq(where, params, "fSubtype", subtype, "coalesce(nullif(trim(r.subcategory),''),r.category)");
        String q = value(query);
        if (q != null) {
            where.append(" and strpos(lower(concat_ws(' '," + CODE + ",r.description,r.subcategory,r.category,p.client_name,co.name,p.city,p.name,po.name,"
                + REPORTER + ")), lower(:fQuery))>0");
            params.put("fQuery", q);
        }
        return new Filtered(FROM_BASE + (q == null ? "" : INCIDENT_JOIN) + SCOPE, where.toString(), params);
    }

    /** Detalle (foto con ubicación incluida) solo de las filas pedidas, en el mismo orden. */
    private List<JsonNode> details(List<UUID> ids) {
        List<JsonNode> items = new ArrayList<>(ids.size());
        reports.rowsByIds(ids).forEach(items::add);
        return items;
    }

    private Map<String, Object> scopeParams(Set<UUID> companies) {
        return Map.of("tenant", tenant.instanceCountryId(), "companies", companies);
    }

    private static jakarta.persistence.Query bind(jakarta.persistence.Query query, Map<String, Object> params) {
        params.forEach(query::setParameter);
        return query;
    }

    private static UUID uuid(Object id) { return id instanceof UUID u ? u : UUID.fromString(id.toString()); }

    private static Instant instant(Object value) {
        if (value instanceof Instant i) return i;
        if (value instanceof java.time.OffsetDateTime o) return o.toInstant();
        if (value instanceof java.sql.Timestamp t) return t.toInstant();
        return Instant.parse(value.toString());
    }

    @GET @Path("/{id}") public JsonNode detail(@PathParam("id") UUID id) {
        ArrayNode found=reports.rows(null,null,scope.allowedCompanyIdsForCompanyRoles(),id);
        if(found.isEmpty()) throw new NotFoundException("Reporte no encontrado en el alcance del usuario.");
        return found.get(0);
    }

    private static void eq(StringBuilder where, Map<String, Object> params, String name, String value, String column) {
        String v = value(value);
        if (v == null) return;
        where.append(" and ").append(column).append("=:").append(name);
        params.put(name, v);
    }

    private static String value(String value) {
        return value == null || value.isBlank() || "ALL".equals(value.trim()) ? null : value.trim();
    }

    private static long n(Object value) { return value == null ? 0 : ((Number) value).longValue(); }
}
