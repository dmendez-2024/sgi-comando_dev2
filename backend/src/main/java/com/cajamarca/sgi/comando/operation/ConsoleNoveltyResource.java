package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operator.OperationalReportResource;
import com.cajamarca.sgi.comando.operator.OperatorReportResource;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.util.*;

/**
 * Consola · Novedades paginadas en el servidor: incidentes notificados y reportes de SGI Operador en una sola lista, con
 * el total real (los reportes ya no se cortan en 200 ni los incidentes se cargan completos para filtrar). Un reporte que
 * ya tiene incidente no se repite: se muestra el incidente, igual que en la pantalla.
 */
@Path("/api/console/novelties")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleNoveltyResource {
    /** Sin Compañías autorizadas, el filtro "in" necesita al menos un valor: este no corresponde a ninguna. */
    private static final UUID NO_COMPANY = new UUID(0, 0);

    /**
     * Columnas como las muestra la pantalla (incidentToConsoleItem y operatorReportToConsoleItem en ConsolaMonitor.tsx).
     * shown_at es la fecha del hecho: creación del incidente u ocurrencia del reporte.
     */
    /** Expresiones por columna de cada rama; el incidente lee su JSON, el reporte sus tablas. */
    private static final Map<String, String> INC = Map.ofEntries(
        Map.entry("company", "coalesce(nullif(j->>'company',''),'—')"), Map.entry("client", "coalesce(nullif(j->>'client',''),'—')"),
        Map.entry("city", "coalesce(nullif(j->>'city',''),'—')"), Map.entry("point", "coalesce(nullif(j->>'point',''),'—')"),
        Map.entry("post", "coalesce(nullif(j->>'post',''),'—')"),
        Map.entry("responsible", "coalesce(nullif((select string_agg(n,', ') from jsonb_array_elements_text("
            + "case when jsonb_typeof(j->'collaboratorNames')='array' then j->'collaboratorNames' else '[]'::jsonb end) n),''),'Operador de Consola')"),
        Map.entry("text", "concat_ws(' ', i.code, coalesce(nullif(j->>'title',''),'Incidente sin título'), 'Incidente', "
            + "coalesce(nullif(j->>'description',''),'Incidente en elaboración.'))"),
        Map.entry("ntype", "'Incidente'"), Map.entry("severity", "upper(coalesce(j->>'severity',''))"),
        // Incidente creado desde un incumplimiento o una excepción VISINT: esos casos ya cuentan en su propia tarjeta.
        Map.entry("linked", "case when i.payload_json like '%\"nonComplianceId\"%' or i.payload_json like '%\"visintReviewId\"%' then 'Y' else 'N' end"),
        // Crítica con el riesgo abierto: el incidente de Consola sigue abierto mientras es borrador; emitido, ya fue gestionado.
        Map.entry("risk", "case when upper(coalesce(j->>'severity',''))='CRITICAL' and i.status='DRAFT' then 'OPEN' else 'N' end"));
    private static final Map<String, String> REP = Map.ofEntries(
        Map.entry("company", "coalesce(nullif(co.name,''),'Sin dato')"), Map.entry("client", "coalesce(nullif(p.client_name,''),'Sin dato')"),
        Map.entry("city", "coalesce(nullif(p.city,''),'Sin dato')"), Map.entry("point", "coalesce(nullif(p.name,''),'Sin dato')"),
        Map.entry("post", "coalesce(po.name,'—')"), Map.entry("responsible", "coalesce(nullif(coalesce(e.full_name,r.reporter_name,r.username),''),'SGI Operador')"),
        Map.entry("text", "concat_ws(' ', coalesce(r.code,'OPR-'||upper(left(cast(r.id as text),8))), r.title, "
            + "case r.report_type when 'INCIDENT' then 'Incidente' when 'FINDING' then 'Hallazgo' else 'Vulnerabilidad' end, r.description)"),
        Map.entry("ntype", "case r.report_type when 'INCIDENT' then 'Incidente' when 'FINDING' then 'Hallazgo' else 'Vulnerabilidad' end"),
        Map.entry("severity", "upper(coalesce(r.severity,''))"), Map.entry("linked", "'N'"),
        // Mismo criterio que Novedades · Críticas y Consignas · Alertas críticas: pendiente, confirmada o aprobada sin cierre en STC.
        Map.entry("risk", "case when " + OperationalReportResource.criticalOpen(OperationalReportResource.STATUS, "r.severity", "r.routing_status")
            + " then 'OPEN' else 'N' end"));
    // "offset 0" evita que Postgres inline la subconsulta y convierta el JSON otra vez por cada campo leído (la búsqueda pasó de 1,3 s a 0,14 s).
    /**
     * El incidente ya emitido desde un incumplimiento o una excepción VISINT no es otra fila: el caso original pasa a Confirmada
     * y lleva su código. El borrador sí se lista, para poder retomarlo.
     */
    static final String HIDE_LINKED_INCIDENT = "and not (i.status<>'DRAFT' and (i.payload_json like '%\"nonComplianceId\"%' or i.payload_json like '%\"visintReviewId\"%'))";
    private static final List<String> TEXT_COLUMNS = List.of("company", "client", "city", "point", "post", "responsible", "text", "ntype", "severity", "linked", "risk");

    /**
     * Unión de incidentes y reportes. Solo calcula las columnas que algún filtro usa; el resto va como null, porque Postgres
     * no descarta las columnas sin usar de una unión y el subplan de responsables corría por cada incidente en cada conteo.
     * La fecha se aplica dentro de cada rama para descartar filas antes de unir.
     */
    static String union(Set<String> needed, boolean ranged) {
        StringBuilder inc = new StringBuilder("select 'INCIDENT' as source, i.id");
        StringBuilder rep = new StringBuilder("select 'REPORT', r.id");
        for (String c : TEXT_COLUMNS) {
            inc.append(", ").append(needed.contains(c) ? INC.get(c) : "cast(null as text)");
            rep.append(", ").append(needed.contains(c) ? REP.get(c) : "cast(null as text)");
        }
        inc.append(", case i.status when 'DRAFT' then 'PENDING' else 'CONFIRMED' end, i.created_at");
        rep.append(", case upper(trim(r.status)) when 'CONFIRMED' then 'CONFIRMED' when 'APPROVED' then 'APPROVED' "
            + "when 'DISCARDED' then 'DISCARDED' when 'FINALIZED' then 'APPROVED' else 'PENDING' end, r.occurred_at");
        String incFrom = """
            from incident_notification i cross join lateral (select cast(i.payload_json as jsonb) as j offset 0) payload
            where i.instance_country_id=:tenant and (i.company_id in (:companies) or (i.company_id is null and i.created_by=:username))
            """ + " " + HIDE_LINKED_INCIDENT + " ";
        String repFrom = """
            from operator_operational_report r
            join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
            left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
            left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id
            left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id
            where r.instance_country_id=:tenant and p.company_id in (:companies)
              and not exists(select 1 from incident_notification x where x.instance_country_id=r.instance_country_id and x.operational_report_id=r.id)
            """;
        return inc + " " + incFrom + (ranged ? " and i.created_at>=:from and i.created_at<:to " : "")
            + " union all " + rep + " " + repFrom + (ranged ? " and r.occurred_at>=:from and r.occurred_at<:to " : "");
    }

    /** Columnas de la unión que usan los filtros recibidos (la búsqueda de texto lee varias). */
    static Set<String> neededColumns(Map<String, Object> filterParams) {
        Set<String> needed = new HashSet<>();
        if (filterParams.containsKey("fCompany")) needed.add("company");
        if (filterParams.containsKey("fClient")) needed.add("client");
        if (filterParams.containsKey("fCity")) needed.add("city");
        if (filterParams.containsKey("fPoint")) needed.add("point");
        if (filterParams.containsKey("fPost")) needed.add("post");
        if (filterParams.containsKey("fResponsible")) needed.add("responsible");
        if (filterParams.containsKey("fType")) needed.add("ntype");
        if (filterParams.containsKey("fSeverity")) needed.add("severity");
        if (filterParams.containsKey("fUnlinked")) needed.add("linked");
        if (filterParams.containsKey("fRisk")) needed.add("risk");
        if (filterParams.containsKey("fQuery")) needed.addAll(List.of("text", "client", "point", "post", "responsible"));
        return needed;
    }
    /** Al final: reportes aprobados o descartados e incidentes ya emitidos (en la unión, todo incidente que no es borrador sale CONFIRMED). */
    static final String CLOSED_LAST = "case when status in ('APPROVED','DISCARDED') or (source='INCIDENT' and status='CONFIRMED') then 1 else 0 end";
    static final String COLUMNS = "source,id,company,client,city,point,post,responsible,text,ntype,severity,linked,risk,status,shown_at";
    static final ConsolePage.Filters.Columns FILTER_COLUMNS = new ConsolePage.Filters.Columns(
        "company", "client", "city", "point", "post", "responsible", "status",
        "concat_ws(' ',text,client,point,post,responsible)");

    public record Item(String source, JsonNode data) {}

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject CountryZone countryZone;
    @Inject IncidentNotificationResource incidents;
    @Inject OperatorReportResource reports;
    @Inject ObjectMapper mapper;

    public record CatalogRow(String company, String client, String city, String point, String post) {}

    /**
     * Opciones de los filtros de la Consola: Compañía, Cliente, Ciudad, Punto y Puesto de todos los Puntos del alcance, con
     * los mismos textos que muestran las filas. No depende de los listados cargados, que pueden estar recortados.
     */
    @GET @Path("/catalog")
    public List<CatalogRow> catalog() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
            select distinct co.name, pt.client_name, pt.city, pt.name, po.name
            from point pt
            left join post po on po.point_id=pt.id and po.instance_country_id=pt.instance_country_id
            left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id
            where pt.instance_country_id=:tenant and pt.company_id in (:companies)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies).getResultList();
        return rows.stream().map(r -> new CatalogRow(text(r[0]), text(r[1]), text(r[2]), text(r[3]), text(r[4]))).toList();
    }

    private static String text(Object value) { return value == null || value.toString().isBlank() ? null : value.toString(); }

    /** Página de Novedades con los filtros de la Consola; las filas traen el mismo detalle que los listados de cada fuente. */
    @GET @Path("/page")
    public ConsolePage<Item> page(@QueryParam("from") String from, @QueryParam("to") String to,
                                  @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                                  @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
                                  @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
                                  @QueryParam("responsible") String responsible, @QueryParam("status") String status,
                                  @QueryParam("type") String type, @QueryParam("severity") String severity,
                                  @QueryParam("unlinked") String unlinked, @QueryParam("risk") String risk) throws JsonProcessingException {
        ConsolePage.checkWindow(offset, limit);
        CountryDayRange range = CountryDayRange.parse(from, to, () -> countryZone.zone());
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        Map<String, Object> params = new LinkedHashMap<>();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, status).where(FILTER_COLUMNS, params);
        // Tipo (Incidente, Hallazgo, Vulnerabilidad), tal como lo muestra la pantalla.
        if (type != null && !type.isBlank() && !"ALL".equals(type.trim())) { where += " and ntype=:fType"; params.put("fType", type.trim()); }
        // Críticas cuenta las novedades de criticidad crítica; Atención requerida deja fuera las ya enlazadas a otra tarjeta.
        if (severity != null && !severity.isBlank()) { where += " and severity=:fSeverity"; params.put("fSeverity", severity.trim().toUpperCase()); }
        if ("true".equalsIgnoreCase(unlinked)) { where += " and linked=:fUnlinked"; params.put("fUnlinked", "N"); }
        // risk=open: críticas con el riesgo sin cerrar (tarjeta Críticas de la Consola), con cualquier estado de la pantalla.
        if ("open".equalsIgnoreCase(risk)) { where += " and risk=:fRisk"; params.put("fRisk", "OPEN"); }
        params.put("tenant", tenant.instanceCountryId());
        params.put("companies", companies.isEmpty() ? Set.of(NO_COMPANY) : companies);
        params.put("username", scope.username());
        if (range != null) { params.put("from", range.start()); params.put("to", range.end()); }
        String body = " from (" + union(neededColumns(params), range != null) + ") as x(" + COLUMNS + ") where true"
            + (range == null ? "" : " and shown_at>=:from and shown_at<:to") + where;
        var count = em.createNativeQuery("select count(*)" + body);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        // Como la pantalla: primero las abiertas y al final las aprobadas, descartadas o emitidas; dentro de cada grupo, por fecha del hecho.
        var pageQuery = em.createNativeQuery("select source, id" + body + " order by " + CLOSED_LAST + ", shown_at desc, id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        @SuppressWarnings("unchecked") List<Object[]> rows = pageQuery.getResultList();
        // Detalle en lote (una consulta por tipo) en vez de una o más por fila; se conserva el orden de la página.
        List<UUID> incidentIds = new ArrayList<>(), reportIds = new ArrayList<>();
        for (Object[] row : rows) {
            UUID id = row[1] instanceof UUID u ? u : UUID.fromString(row[1].toString());
            ("INCIDENT".equals(row[0]) ? incidentIds : reportIds).add(id);
        }
        Map<UUID, ObjectNode> incidentViews = new HashMap<>();
        if (!incidentIds.isEmpty()) {
            List<IncidentNotificationEntity> found = IncidentNotificationEntity.list("id in ?1", incidentIds);
            List<ObjectNode> views = incidents.viewAll(found);
            for (int i = 0; i < found.size(); i++) incidentViews.put(found.get(i).id, views.get(i));
        }
        Map<String, ObjectNode> reportViews = new HashMap<>();
        for (JsonNode node : reports.rowsByIds(reportIds)) reportViews.put(node.path("reportId").asText(), (ObjectNode) node);
        List<Item> items = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            UUID id = row[1] instanceof UUID u ? u : UUID.fromString(row[1].toString());
            if ("INCIDENT".equals(row[0])) {
                ObjectNode view = incidentViews.get(id);
                if (view != null) items.add(new Item("INCIDENT", view));
            } else {
                ObjectNode view = reportViews.get(id.toString());
                if (view != null) items.add(new Item("REPORT", view));
            }
        }
        return new ConsolePage<>(items, total);
    }
}
