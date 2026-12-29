package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.consignments.ConsignmentCardQueries;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.util.*;

/**
 * Consola · Coberturas pendientes: una fila por puesto y turno que requiere cobertura y cuya cobertura efectiva sigue sin
 * verificarse ({@link ConsignmentCardQueries#COVERAGE_FROM}). El total y el detalle salen de la misma consulta y respetan el
 * alcance del usuario. Es un estado actual: no depende del período de la pantalla.
 */
@Path("/api/console/coverages")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleCoverageResource {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;

    /** state: SIN_AGENTE (turno sin agente), REEMPLAZO (reemplazo designado sin relevo confirmado), REEMPLAZO_MONITOREO (Monitoreo no registra relevo) o RELEVO_PENDIENTE (agente sin relevo). */
    public record Row(String id, UUID shiftId, UUID postId, String postCode, String post, String point, String client, String company,
                      String city, String shiftCode, Instant startsAt, Instant endsAt, String responsible, String state, String detail) {}

    static final String COLUMNS = """
        select 'cov-'||sh.id::text id, sh.id shift_id, p.id post_id, coalesce(nullif(p.code,''),'—') post_code, coalesce(nullif(p.name,''),'—') post,
          coalesce(nullif(pt.name,''),'—') point, coalesce(nullif(pt.client_name,''),'—') client, coalesce(nullif(co.name,''),'—') company,
          coalesce(nullif(pt.city,''),'—') city, coalesce(nullif(sh.shift_code,''),nullif(sh.shift_name,''),'—') shift_code, sh.starts_at, sh.ends_at,
          coalesce(nullif(btrim(e.full_name),''),'Sin agente asignado') responsible,
          case when a.id is null then 'SIN_AGENTE'
               when a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id then 'REEMPLAZO'
               else 'RELEVO_PENDIENTE' end state,
          case when a.id is null then 'El turno no tiene agente asignado.'
               when a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id
                 then 'Reemplazo designado: sigue pendiente hasta confirmar su relevo.'
               else 'El turno empezó y el relevo no está confirmado.' end detail
        """;
    static final String PAGE_COLUMNS = "id,shift_id,post_id,post_code,post,point,client,company,city,shift_code,starts_at,ends_at,responsible,state,detail";
    static final ConsolePage.Filters.Columns FILTER_COLUMNS = new ConsolePage.Filters.Columns("company","client","city","point","post",
        "responsible","'PENDING'","concat_ws(' ',post_code,post,client,point,responsible,company,city,shift_code,detail)");

    @GET @Path("/page")
    public ConsolePage<Row> page(@QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                                 @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
                                 @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
                                 @QueryParam("responsible") String responsible) {
        return query(COLUMNS + ConsignmentCardQueries.COVERAGE_FROM, "pt.company_id", offset, limit, query, company, client, city, point, post, responsible);
    }

    /** Página con las columnas de {@link #COLUMNS} sobre el from indicado (coberturas pendientes o reasignaciones activas); respeta el alcance. */
    @SuppressWarnings("unchecked")
    ConsolePage<Row> query(String selectFrom, String companyColumn, int offset, int limit, String query, String company, String client, String city, String point,
                           String post, String responsible) {
        ConsolePage.checkWindow(offset, limit);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Map<String, Object> params = ConsolePage.params();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, null).where(FILTER_COLUMNS, params);
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies); params.put("now", Instant.now());
        String body = " from (" + selectFrom + " and " + companyColumn + " in (:companies)) as x(" + PAGE_COLUMNS + ") where true" + where;
        long total = ((Number) ConsolePage.bind(em.createNativeQuery("select count(*)" + body), params).getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        Map<String, Object> pageParams = new LinkedHashMap<>(params);
        pageParams.put("limit", limit); pageParams.put("offset", offset);
        List<Object[]> rows = ConsolePage.bind(em.createNativeQuery("select x.*" + body + " order by starts_at, id limit :limit offset :offset"), pageParams).getResultList();
        return new ConsolePage<>(rows.stream().map(ConsoleCoverageResource::row).toList(), total);
    }

    private static Row row(Object[] x) {
        return new Row(str(x[0]), uuid(x[1]), uuid(x[2]), str(x[3]), str(x[4]), str(x[5]), str(x[6]), str(x[7]), str(x[8]), str(x[9]),
            instant(x[10]), instant(x[11]), str(x[12]), str(x[13]), str(x[14]));
    }
    private static String str(Object o) { return o == null ? null : o.toString(); }
    private static UUID uuid(Object o) { return o == null ? null : o instanceof UUID u ? u : UUID.fromString(o.toString()); }
    private static Instant instant(Object o) {
        if (o == null) return null;
        if (o instanceof Instant i) return i;
        if (o instanceof java.sql.Timestamp t) return t.toInstant();
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        return Instant.parse(o.toString());
    }
}
