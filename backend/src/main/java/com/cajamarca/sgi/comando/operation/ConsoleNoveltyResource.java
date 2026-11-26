package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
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
     * shown_at es la fecha de la tabla: última actualización del incidente o fecha del hecho del reporte.
     */
    static final String UNION = """
        select 'INCIDENT' as source, i.id,
               coalesce(nullif(j->>'company',''),'—'), coalesce(nullif(j->>'client',''),'—'), coalesce(nullif(j->>'city',''),'—'),
               coalesce(nullif(j->>'point',''),'—'), coalesce(nullif(j->>'post',''),'—'),
               coalesce(nullif((select string_agg(n,', ') from jsonb_array_elements_text(
                   case when jsonb_typeof(j->'collaboratorNames')='array' then j->'collaboratorNames' else '[]'::jsonb end) n),''),'Operador de Consola'),
               case i.status when 'DRAFT' then 'PENDING' else 'CONFIRMED' end, i.updated_at,
               concat_ws(' ', i.code, coalesce(nullif(j->>'title',''),'Incidente sin título'), 'Incidente',
                   coalesce(nullif(j->>'description',''),'Incidente en elaboración.'))
        from incident_notification i cross join lateral (select cast(i.payload_json as jsonb) as j) payload
        where i.instance_country_id=:tenant and (i.company_id in (:companies) or (i.company_id is null and i.created_by=:username))
        union all
        select 'REPORT', r.id,
               coalesce(nullif(co.name,''),'Sin dato'), coalesce(nullif(p.client_name,''),'Sin dato'), coalesce(nullif(p.city,''),'Sin dato'),
               coalesce(nullif(p.name,''),'Sin dato'), coalesce(po.name,'—'),
               coalesce(nullif(coalesce(e.full_name,r.username),''),'SGI Operador'),
               case upper(trim(r.status)) when 'CONFIRMED' then 'CONFIRMED' when 'APPROVED' then 'APPROVED' when 'DISCARDED' then 'DISCARDED'
                    when 'FINALIZED' then 'APPROVED' else 'PENDING' end,
               r.occurred_at,
               concat_ws(' ', 'OPR-'||upper(left(cast(r.id as text),8)), r.title,
                   case r.report_type when 'INCIDENT' then 'Incidente' when 'FINDING' then 'Hallazgo' else 'Vulnerabilidad' end, r.description)
        from operator_operational_report r
        join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
        left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
        left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id
        left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id
        where r.instance_country_id=:tenant and p.company_id in (:companies)
          and not exists(select 1 from incident_notification x where x.instance_country_id=r.instance_country_id and x.operational_report_id=r.id)
        """;
    static final String COLUMNS = "source,id,company,client,city,point,post,responsible,status,shown_at,text";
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
        Set<UUID> companies = scope.allowedCompanyIds();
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
                                  @QueryParam("responsible") String responsible, @QueryParam("status") String status) throws JsonProcessingException {
        ConsolePage.checkWindow(offset, limit);
        CountryDayRange range = CountryDayRange.parse(from, to, () -> countryZone.zone());
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        Map<String, Object> params = new LinkedHashMap<>();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, status).where(FILTER_COLUMNS, params);
        params.put("tenant", tenant.instanceCountryId());
        params.put("companies", companies.isEmpty() ? Set.of(NO_COMPANY) : companies);
        params.put("username", scope.username());
        if (range != null) { params.put("from", range.start()); params.put("to", range.end()); }
        String body = " from (" + UNION + ") as x(" + COLUMNS + ") where true"
            + (range == null ? "" : " and shown_at>=:from and shown_at<:to") + where;
        var count = em.createNativeQuery("select count(*)" + body);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        var pageQuery = em.createNativeQuery("select source, id" + body + " order by shown_at desc, id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        @SuppressWarnings("unchecked") List<Object[]> rows = pageQuery.getResultList();
        List<Item> items = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            UUID id = row[1] instanceof UUID u ? u : UUID.fromString(row[1].toString());
            if ("INCIDENT".equals(row[0])) {
                IncidentNotificationEntity record = IncidentNotificationEntity.findById(id);
                if (record != null) items.add(new Item("INCIDENT", incidents.view(record)));
            } else {
                var found = reports.byId(id);
                if (!found.isEmpty()) items.add(new Item("REPORT", (ObjectNode) found.get(0)));
            }
        }
        return new ConsolePage<>(items, total);
    }
}
