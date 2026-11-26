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
import java.util.*;

/** Lectura para la bandeja operativa de SGI Comando. */
@Path("/api/operational-reports")
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
@Produces(MediaType.APPLICATION_JSON)
public class OperationalReportResource {
    /** Estado como lo muestra la pantalla de Novedades (fromOperatorReport en NovedadesExecution.tsx). */
    static final String STATUS = "(case upper(trim(r.status)) when 'FINALIZED' then 'FINALIZED' when 'APPROVED' then 'APPROVED' when 'DISCARDED' then 'DISCARDED' when 'CONFIRMED' then 'CONFIRMED' else 'PENDING' end)";
    static final String REPORTER = "coalesce(nullif(trim(coalesce(employee.full_name,r.username)),''),'Operador')";
    static final String CODE = "coalesce(incident.code,'OPR-'||upper(left(cast(r.id as text),8)))";
    /** Tablas para filtrar y contar, sin la búsqueda de la foto: esa se hace solo para las filas de la página. */
    static final String FROM = """
          from operator_operational_report r join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
          left join employee_operational_snapshot employee on employee.employee_id=r.employee_id and employee.instance_country_id=r.instance_country_id
          left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id
          left join incident_notification incident on incident.operational_report_id=r.id and incident.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant and p.company_id in (:companies)""";

    public record Metrics(long pending, long findings, long vulnerabilities, long incidents, long critical, long confirmed,
                          long all, long allFindings, long allVulnerabilities, long allIncidents) {}
    public record Page(List<JsonNode> items, long total, Metrics metrics) {}
    public record CatalogRow(String company, String client, String city, String point, String post) {}
    public record Reporter(String company, String reporter) {}
    public record Catalog(List<CatalogRow> locations, List<Reporter> reporters) {}

    @Inject OperatorReportResource reports;
    @Inject OperationalScopeService scope;
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject CountryZone countryZone;

    @GET public ArrayNode list(@QueryParam("type") String type) { return reports.rows(null,OperatorReportResource.normalizeType(type),scope.allowedCompanyIdsForCompanyRoles()); }

    /**
     * Novedades paginadas en el servidor: todos los filtros de la pantalla, el total real (sin el tope de 200 del listado)
     * y los indicadores de pendientes de todo el alcance.
     */
    @GET @Path("/page")
    public Page page(@QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo,
                     @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                     @QueryParam("type") String type, @QueryParam("query") String query, @QueryParam("city") String city,
                     @QueryParam("company") String company, @QueryParam("client") String client, @QueryParam("point") String point,
                     @QueryParam("post") String post, @QueryParam("status") String status, @QueryParam("reporter") String reporter) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new Page(List.of(), 0, new Metrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        Map<String, Object> scopeParams = Map.of("tenant", tenant.instanceCountryId(), "companies", companies);
        var metricsQuery = em.createNativeQuery("select count(*) filter (where s='PENDING'), count(*) filter (where s='PENDING' and t='FINDING'),"
            + " count(*) filter (where s='PENDING' and t='VULNERABILITY'), count(*) filter (where s='PENDING' and t='INCIDENT'),"
            + " count(*) filter (where s='PENDING' and sev='CRITICAL'), count(*) filter (where s='CONFIRMED'), count(*), count(*) filter (where t='FINDING'), count(*) filter (where t='VULNERABILITY'), count(*) filter (where t='INCIDENT') from (select " + STATUS + " s, r.report_type t, r.severity sev " + FROM + ") x");
        scopeParams.forEach(metricsQuery::setParameter);
        Object[] m = (Object[]) metricsQuery.getSingleResult();
        Metrics metrics = new Metrics(n(m[0]), n(m[1]), n(m[2]), n(m[3]), n(m[4]), n(m[5]), n(m[6]), n(m[7]), n(m[8]), n(m[9]));

        CountryDayRange range = CountryDayRange.parse(dateFrom, dateTo, () -> countryZone.zone());
        Map<String, Object> params = new LinkedHashMap<>(scopeParams);
        StringBuilder where = new StringBuilder();
        if (range != null) { where.append(" and r.occurred_at>=:from and r.occurred_at<:to"); params.put("from", range.start()); params.put("to", range.end()); }
        eq(where, params, "fType", type, "r.report_type");
        eq(where, params, "fStatus", status, STATUS);
        eq(where, params, "fCompany", company, "coalesce(nullif(trim(co.name),''),'—')");
        eq(where, params, "fClient", client, "coalesce(nullif(trim(p.client_name),''),'—')");
        eq(where, params, "fCity", city, "coalesce(nullif(trim(p.city),''),'—')");
        eq(where, params, "fPoint", point, "coalesce(nullif(trim(p.name),''),'—')");
        eq(where, params, "fPost", post, "coalesce(nullif(trim(po.name),''),'—')");
        eq(where, params, "fReporter", reporter, REPORTER);
        String q = value(query);
        if (q != null) {
            where.append(" and strpos(lower(concat_ws(' '," + CODE + ",r.description,r.subcategory,r.category,p.client_name,co.name,p.city,p.name,po.name,"
                + REPORTER + ")), lower(:fQuery))>0");
            params.put("fQuery", q);
        }
        var count = em.createNativeQuery("select count(*) " + FROM + where);
        params.forEach(count::setParameter);
        long total = n(count.getSingleResult());
        if (limit == 0 || offset >= total) return new Page(List.of(), total, metrics);
        var ids = em.createNativeQuery("select r.id " + FROM + where + " order by r.occurred_at desc, r.id limit :limit offset :offset");
        params.forEach(ids::setParameter);
        ids.setParameter("limit", limit).setParameter("offset", offset);
        List<UUID> pageIds = new ArrayList<>();
        for (Object id : ids.getResultList()) pageIds.add(id instanceof UUID u ? u : UUID.fromString(id.toString()));
        List<JsonNode> items = new ArrayList<>(pageIds.size());
        reports.rowsByIds(pageIds).forEach(items::add);
        return new Page(items, total, metrics);
    }

    /** Opciones de los filtros: todos los Puntos y Puestos del alcance y quienes reportaron por Compañía. */
    @GET @Path("/catalog")
    public Catalog catalog() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new Catalog(List.of(), List.of());
        @SuppressWarnings("unchecked") List<Object[]> locations = em.createNativeQuery("""
            select distinct coalesce(nullif(trim(co.name),''),'—'), coalesce(nullif(trim(p.client_name),''),'—'),
                   coalesce(nullif(trim(p.city),''),'—'), coalesce(nullif(trim(p.name),''),'—'), coalesce(nullif(trim(po.name),''),'—')
            from point p
            left join post po on po.point_id=p.id and po.instance_country_id=p.instance_country_id
            left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
            where p.instance_country_id=:tenant and p.company_id in (:companies)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies).getResultList();
        @SuppressWarnings("unchecked") List<Object[]> reporters = em.createNativeQuery(
            "select distinct coalesce(nullif(trim(co.name),''),'—'), " + REPORTER + " " + FROM)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies).getResultList();
        return new Catalog(
            locations.stream().map(r -> new CatalogRow((String) r[0], (String) r[1], (String) r[2], (String) r[3], (String) r[4])).toList(),
            reporters.stream().map(r -> new Reporter((String) r[0], (String) r[1])).toList());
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
