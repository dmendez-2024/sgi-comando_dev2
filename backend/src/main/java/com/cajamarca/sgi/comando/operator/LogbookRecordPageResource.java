package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operation.ConsolePage;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

/**
 * Bitácora de SGI Comando paginada en el servidor: todos los filtros de la pantalla se aplican en la consulta, el total es
 * el real (sin el tope de 2000 del listado) y solo se arma el detalle de las filas de la página.
 */
@Path("/api/logbook/records")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class LogbookRecordPageResource {
    /** Tipo y estado como los muestra la pantalla (mismo criterio que {@link LogbookRecordViews#toItems}). */
    static final String TYPE = "(case when upper(p.object_type)='VHL' or upper(p.object_type) like '%VEH%' then 'VEHICLE' when upper(p.object_type) like '%CONT%' then 'CONTAINER' else 'PERSON' end)";
    static final String STATUS = "(case r.status when 'INSIDE' then 'REGISTERED' when 'EXITED' then 'RELEASED' else r.status end)";
    static final String POINT = "trim(pt.name||' · '||po.code||' - '||po.name)";
    static final String HAYSTACK = "concat_ws(' ',a.name,r.field_values_json,pt.client_name,pt.name,po.code,po.name,pt.city)";

    public record Page(List<?> items, long total, long people, long vehicles, long containers, Instant lastAt) {}
    public record CatalogRow(String company, String client, String city, String point) {}

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject CountryZone countryZone;
    @Inject ObjectMapper mapper;

    @GET @Path("/page")
    public Page page(@QueryParam("dateFrom") String dateFrom, @QueryParam("dateTo") String dateTo,
                     @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                     @QueryParam("type") String type, @QueryParam("query") String query,
                     @QueryParam("firstName") String firstName, @QueryParam("lastName") String lastName,
                     @QueryParam("identifier") String identifier, @QueryParam("city") String city,
                     @QueryParam("client") String client, @QueryParam("company") String company,
                     @QueryParam("point") String point, @QueryParam("status") String status) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new Page(List.of(), 0, 0, 0, 0, null);
        CountryDayRange range = CountryDayRange.parse(dateFrom, dateTo, () -> countryZone.zone());
        Map<String, Object> params = new LinkedHashMap<>();
        StringBuilder where = new StringBuilder(" and pt.company_id in (:companies)");
        params.put("tenant", tenant.instanceCountryId());
        params.put("companies", companies);
        if (range != null) {
            where.append(" and ((r.captured_at>=:from and r.captured_at<:to) or (r.exited_at>=:from and r.exited_at<:to))");
            params.put("from", range.start()); params.put("to", range.end());
        }
        String exitInRange = range == null ? "r.exited_at is not null" : "r.exited_at>=:from and r.exited_at<:to";
        String eventAt = "(case when " + exitInRange + " then r.exited_at else r.captured_at end)";
        String eventStatus = "(case when " + exitInRange + " then 'RELEASED' when r.status='EXITED' then 'REGISTERED' else " + STATUS + " end)";
        // El tipo se resuelve primero a los protocolos que lo cumplen (pocos cientos) y se filtra por esa lista: con la expresión
        // sobre la tabla unida Postgres estimaba 1 protocolo en vez de cientos y recorría los registros una vez por protocolo.
        String wantedType = value(type);
        if (wantedType != null) {
            @SuppressWarnings("unchecked") List<Object> protocolIds = em.createNativeQuery(
                "select p.id from logbook_protocol p where p.instance_country_id=:tenant and " + TYPE + "=:fType")
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("fType", wantedType).getResultList();
            if (protocolIds.isEmpty()) return new Page(List.of(), 0, 0, 0, 0, null);
            where.append(" and r.protocol_id in (:fProtocols)");
            params.put("fProtocols", protocolIds.stream().map(id -> id instanceof UUID u ? u : UUID.fromString(id.toString())).toList());
        }
        eq(where, params, "fStatus", status, range == null ? STATUS : eventStatus);
        eq(where, params, "fCompany", company, "coalesce(nullif(trim(c.name),''),'—')");
        eq(where, params, "fClient", client, "coalesce(nullif(trim(pt.client_name),''),'—')");
        eq(where, params, "fCity", city, "coalesce(nullif(trim(pt.city),''),'—')");
        eq(where, params, "fPoint", point, POINT);
        // Nombres, apellidos e identificación viven en los campos que llenó el agente.
        contains(where, params, "fFirst", firstName, "r.field_values_json");
        contains(where, params, "fLast", lastName, "r.field_values_json");
        contains(where, params, "fIdent", identifier, "r.field_values_json");
        contains(where, params, "fQuery", query, HAYSTACK);

        var count = em.createNativeQuery("select count(*), count(*) filter (where " + TYPE + "='PERSON'), count(*) filter (where " + TYPE
            + "='VEHICLE'), count(*) filter (where " + TYPE + "='CONTAINER'), max(" + eventAt + ") " + LogbookRecordViews.FROM + where);
        params.forEach(count::setParameter);
        Object[] totals = (Object[]) count.getSingleResult();
        long total = ((Number) totals[0]).longValue();
        Instant lastAt = instant(totals[4]);
        if (limit == 0 || offset >= total)
            return new Page(List.of(), total, n(totals[1]), n(totals[2]), n(totals[3]), lastAt);
        var pageQuery = em.createNativeQuery(LogbookRecordViews.SELECT + ", " + eventAt + ", " + eventStatus
            + LogbookRecordViews.FROM + where + " order by " + eventAt + " desc, r.id limit :limit offset :offset");
        params.forEach(pageQuery::setParameter);
        pageQuery.setParameter("limit", limit).setParameter("offset", offset);
        @SuppressWarnings("unchecked") List<Object[]> rows = pageQuery.getResultList();
        Set<UUID> accreditations = new HashSet<>();
        for (Object[] row : rows) { accreditations.add(UUID.fromString(row[22].toString())); accreditations.add(UUID.fromString(row[27].toString())); }
        ArrayNode items = LogbookRecordViews.toItems(mapper, rows, LogbookRecordViews.labels(em, mapper, tenant.instanceCountryId(), accreditations));
        List<Object> list = new ArrayList<>(items.size());
        items.forEach(list::add);
        return new Page(list, total, n(totals[1]), n(totals[2]), n(totals[3]), lastAt);
    }

    /** Opciones de los filtros: todos los Puntos y Puestos del alcance, no solo los que tienen registros cargados. */
    @GET @Path("/catalog")
    public List<CatalogRow> catalog() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return List.of();
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
            select distinct coalesce(nullif(trim(c.name),''),'—'), coalesce(nullif(trim(pt.client_name),''),'—'),
                   coalesce(nullif(trim(pt.city),''),'—'), trim(pt.name||' · '||po.code||' - '||po.name)
            from point pt
            join post po on po.point_id=pt.id and po.instance_country_id=pt.instance_country_id
            left join company c on c.id=pt.company_id and c.instance_country_id=pt.instance_country_id
            where pt.instance_country_id=:tenant and pt.company_id in (:companies)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies).getResultList();
        return rows.stream().map(r -> new CatalogRow((String) r[0], (String) r[1], (String) r[2], (String) r[3])).toList();
    }

    private static void eq(StringBuilder where, Map<String, Object> params, String name, String value, String column) {
        String v = value(value);
        if (v == null) return;
        where.append(" and ").append(column).append("=:").append(name);
        params.put(name, v);
    }

    private static void contains(StringBuilder where, Map<String, Object> params, String name, String value, String column) {
        String v = value(value);
        if (v == null) return;
        where.append(" and strpos(lower(").append(column).append("), lower(:").append(name).append("))>0");
        params.put(name, v);
    }

    private static String value(String value) {
        return value == null || value.isBlank() || "ALL".equals(value.trim()) ? null : value.trim();
    }

    private static long n(Object value) { return value == null ? 0 : ((Number) value).longValue(); }

    private static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant i) return i;
        if (value instanceof OffsetDateTime o) return o.toInstant();
        if (value instanceof java.sql.Timestamp t) return t.toInstant();
        return Instant.parse(value.toString());
    }
}
