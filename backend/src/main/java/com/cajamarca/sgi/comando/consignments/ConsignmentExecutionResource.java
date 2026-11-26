package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Coordinated, tenant-scoped inbox. The view never limits an individual source. */
@Path("/api/consignments/executions")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsignmentExecutionResource {
    static final ZoneId ZONE=ZoneId.of("America/Guayaquil");
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject ObjectMapper mapper;

    public static class Filters {
        @QueryParam("dateFrom") public String dateFrom;
        @QueryParam("dateTo") public String dateTo;
        @QueryParam("query") public String query;
        @QueryParam("company") public String company;
        @QueryParam("client") public String client;
        @QueryParam("city") public String city;
        @QueryParam("point") public String point;
        @QueryParam("post") public String post;
        @QueryParam("responsible") public String responsible;
        @QueryParam("type") @DefaultValue("ALL") public String type="ALL";
        @QueryParam("status") @DefaultValue("ALL") public String status="ALL";
    }

    record Predicate(String sql,Map<String,Object> parameters) {}

    static Predicate predicate(Filters f) {
        LocalDate from,to;
        try { from=LocalDate.parse(f.dateFrom);to=LocalDate.parse(f.dateTo); }
        catch(DateTimeParseException|NullPointerException e){throw new BadRequestException("Debe indicar fechas válidas de inicio y fin.");}
        if(from.isAfter(to)||from.plusYears(1).isBefore(to))throw new BadRequestException("El rango no puede ser invertido ni superar un año.");
        if(f.type==null||!Set.of("ALL","RELIEF","PATROL","ADHOC").contains(f.type)
            ||f.status==null||!Set.of("ALL","IN_PROGRESS","COMPLETED","OVERDUE","PENDING","CRITICAL").contains(f.status))
            throw new BadRequestException("Tipo o estado de ejecución inválido.");
        Map<String,Object> params=new LinkedHashMap<>();
        params.put("from",from.atStartOfDay(ZONE).toInstant());
        params.put("to",to.plusDays(1).atStartOfDay(ZONE).toInstant());
        StringBuilder sql=new StringBuilder(" and started_at>=:from and started_at<:to");
        Map<String,String> values=new LinkedHashMap<>();
        values.put("type",f.type);values.put("status",f.status);values.put("company",f.company);
        values.put("client",f.client);values.put("city",f.city);values.put("point",f.point);
        values.put("post",f.post);values.put("responsible",f.responsible);
        values.forEach((key,value)->{
            if(value!=null&&!value.isEmpty()&&!value.equals("ALL")){sql.append(" and ").append(key).append("=:").append(key);params.put(key,value);}
        });
        if(f.query!=null&&!f.query.isBlank()){
            // strpos treats %, _ and backslashes literally, just like the previous includes search.
            sql.append(" and strpos(lower(concat_ws(' ',code,name,client,point,post,responsible,company,city)),lower(:search))>0");
            params.put("search",f.query.trim());
        }
        return new Predicate(sql.toString(),params);
    }

    @GET
    public ObjectNode list(@BeanParam Filters filters,@QueryParam("page") @DefaultValue("0") int page,
                           @QueryParam("size") @DefaultValue("20") int size) {
        if(page<0||size<1||size>100)throw new BadRequestException("Página o tamaño inválido.");
        Predicate predicate=predicate(filters);
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        ObjectNode result=mapper.createObjectNode().put("total",0).put("page",page).put("size",size);
        result.putArray("items");
        if(companies.isEmpty())return result;
        // Materialize only matching keys, not evidence/timelines. Count and page share one snapshot.
        String sql="""
            with filtered as materialized (
              select id,started_at from consignment_execution_inbox
              where instance_country_id=:tenant and company_id in (:companies)
            """+predicate.sql()+"""
            ), page_keys as (
              select id,started_at from filtered order by started_at desc,id limit :size offset :offset
            )
            select (select count(*) from filtered),coalesce((
              select jsonb_agg(jsonb_build_object('source',v.source,'data',v.data) order by p.started_at desc,p.id)
              from page_keys p join consignment_execution_inbox v on v.id=p.id
              where v.instance_country_id=:tenant and v.company_id in (:companies)
            ),'[]'::jsonb)::text
            """;
        Query q=scopedQuery(sql,companies,predicate.parameters()).setParameter("size",size).setParameter("offset",(long)page*size);
        Object[] row=(Object[])q.getSingleResult();
        result.put("total",((Number)row[0]).longValue());result.set("items",json(row[1]));
        return result;
    }

    /** Filas por petición al exportar: la pantalla pide los bloques siguientes con offset hasta completar el total. */
    static final int EXPORT_LIMIT=10_000;

    @GET @Path("/export")
    public JsonNode export(@BeanParam Filters filters,@QueryParam("offset") @DefaultValue("0") int offset,
                           @QueryParam("limit") @DefaultValue("10000") int limit) {
        if(offset<0||limit<1||limit>EXPORT_LIMIT)throw new BadRequestException("offset o limit inválido (limit entre 1 y "+EXPORT_LIMIT+").");
        Predicate predicate=predicate(filters);
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty())return mapper.createArrayNode();
        return json(scopedQuery("""
            with page_keys as (
              select id,started_at from consignment_execution_inbox where instance_country_id=:tenant and company_id in (:companies)
            """+predicate.sql()+"""
              order by started_at desc,id limit :exportLimit offset :exportOffset
            )
            select coalesce(jsonb_agg(jsonb_build_object('source',v.source,'data',v.data) order by p.started_at desc,p.id),'[]'::jsonb)::text
            from page_keys p join consignment_execution_inbox v on v.id=p.id
            where v.instance_country_id=:tenant and v.company_id in (:companies)
            """,companies,predicate.parameters()).setParameter("exportLimit",limit).setParameter("exportOffset",(long)offset).getSingleResult());
    }

    @GET @Path("/item/{id}")
    public JsonNode detail(@PathParam("id") String id) {
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty())throw new NotFoundException("Ejecución no encontrada en tu alcance.");
        List<?> rows=scopedQuery("""
            select jsonb_build_object('source',source,'data',data)::text from consignment_execution_inbox
            where instance_country_id=:tenant and company_id in (:companies) and id=:id
            """,companies,Map.of("id",id)).getResultList();
        if(rows.isEmpty())throw new NotFoundException("Ejecución no encontrada en tu alcance.");
        return json(rows.getFirst());
    }

    /**
     * Indicadores y opciones de filtro del período consultado (el mismo rango del listado). Sin fechas resume todo el
     * historial, que crece sin límite: la pantalla siempre las envía.
     */
    @GET @Path("/summary")
    public JsonNode summary(@QueryParam("dateFrom") String dateFrom,@QueryParam("dateTo") String dateTo) {
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        Map<String,Object> range=new LinkedHashMap<>();
        String rangeSql="";
        if((dateFrom!=null&&!dateFrom.isBlank())||(dateTo!=null&&!dateTo.isBlank())){
            Filters f=new Filters();f.dateFrom=dateFrom;f.dateTo=dateTo;
            Predicate p=predicate(f);rangeSql=p.sql();range.putAll(p.parameters());
        }
        if(companies.isEmpty())return json("{\"postsWithRecords\":0,\"metrics\":{\"reliefRunning\":0,\"reliefOverdue\":0,\"patrolRunning\":0,\"adhocActive\":0,\"critical\":0},\"catalog\":[]}");
        // Summary never evaluates the large source data column. Post identity is a UUID, not its display name.
        return json(scopedQuery("""
            with scoped as materialized (
              select post_id,type,status,company,client,city,point,post,responsible
              from consignment_execution_inbox where instance_country_id=:tenant and company_id in (:companies)
            """+rangeSql+"""
            )
            select jsonb_build_object('postsWithRecords',count(distinct post_id), 'metrics',jsonb_build_object(
              'reliefRunning',count(*) filter(where type='RELIEF' and status='IN_PROGRESS'),
              'reliefOverdue',count(*) filter(where type='RELIEF' and status='OVERDUE'),
              'patrolRunning',count(*) filter(where type='PATROL' and status='IN_PROGRESS'),
              'adhocActive',count(*) filter(where type='ADHOC' and status in ('IN_PROGRESS','PENDING','CRITICAL')),
              'critical',count(*) filter(where status='CRITICAL')),
              'catalog',coalesce((select jsonb_agg(to_jsonb(catalog)) from (
                select distinct company,client,city,point,post,responsible from scoped
                order by company,client,city,point,post,responsible
              ) catalog),'[]'::jsonb))::text from scoped
            """,companies,range).getSingleResult());
    }

    private Query scopedQuery(String sql,Set<UUID> companies,Map<String,Object> parameters) {
        Query query=em.createNativeQuery(sql).setParameter("tenant",tenant.instanceCountryId()).setParameter("companies",companies);
        parameters.forEach(query::setParameter);
        return query;
    }

    private JsonNode json(Object raw) {
        try{return mapper.readTree(raw.toString());}
        catch(Exception e){throw new InternalServerErrorException("No fue posible leer la consulta de ejecuciones.",e);}
    }
}
