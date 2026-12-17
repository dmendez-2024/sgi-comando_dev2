package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operation.NonComplianceResource;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Coordinated, tenant-scoped inbox. The view never limits an individual source. */
@Path("/api/consignments/executions")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsignmentExecutionResource {
    @Inject CountryZone countryZone;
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
        /** Vista operativa: además del período, lo que sigue pendiente de días anteriores (hasta {@link #CARRY_OVER_DAYS}). */
        @QueryParam("carryOver") @DefaultValue("false") public boolean carryOver;
        /** Detalle de una tarjeta: el conjunto exacto que suma (RELIEF_RUNNING, PATROL_RUNNING, ADHOC_ACTIVE); se suma al tipo y al estado de la búsqueda, como el resumen. */
        @QueryParam("card") public String card;
    }

    /** Estados de una consigna ad-hoc que sigue activa (la tarjeta y su detalle usan el mismo criterio). */
    static final String ADHOC_ACTIVE_STATUSES="'IN_PROGRESS','PENDING'";

    /** Hasta cuántos días atrás se buscan pendientes de turnos anteriores en la vista operativa. */
    static final int CARRY_OVER_DAYS=30;
    /** Estados que todavía requieren gestión (los que la vista operativa conserva aunque sean de un día anterior). */
    static final String OPEN_STATUSES="'IN_PROGRESS','PENDING','OVERDUE'";

    record Predicate(String sql,Map<String,Object> parameters) {}

    /** Los días del filtro son días de calendario del país ({@link CountryZone}). */
    static Predicate predicate(Filters f,ZoneId zone) {
        LocalDate from,to;
        try { from=LocalDate.parse(f.dateFrom);to=LocalDate.parse(f.dateTo); }
        catch(DateTimeParseException|NullPointerException e){throw new BadRequestException("Debe indicar fechas válidas de inicio y fin.");}
        if(from.isAfter(to)||from.plusYears(1).isBefore(to))throw new BadRequestException("El rango no puede ser invertido ni superar un año.");
        String type=f.type,status=f.status,cardSql="";
        if(f.card!=null&&!f.card.isBlank()){
            switch(f.card){
                case "RELIEF_RUNNING"->cardSql=" and type='RELIEF' and status='IN_PROGRESS'";
                case "PATROL_RUNNING"->cardSql=" and type='PATROL' and status='IN_PROGRESS'";
                case "ADHOC_ACTIVE"->cardSql=" and type='ADHOC' and status in ("+ADHOC_ACTIVE_STATUSES+")";
                default->throw new BadRequestException("Tarjeta inválida.");
            }
        }
        if(type==null||!Set.of("ALL","RELIEF","PATROL","ADHOC").contains(type)
            ||status==null||!Set.of("ALL","IN_PROGRESS","COMPLETED","OVERDUE","PENDING","CRITICAL","MISSING").contains(status))
            throw new BadRequestException("Tipo o estado de ejecución inválido.");
        Map<String,Object> params=new LinkedHashMap<>();
        params.put("from",from.atStartOfDay(zone).toInstant());
        params.put("to",to.plusDays(1).atStartOfDay(zone).toInstant());
        StringBuilder sql=new StringBuilder();
        if(f.carryOver){
            params.put("carryFrom",from.minusDays(CARRY_OVER_DAYS).atStartOfDay(zone).toInstant());
            sql.append(" and ((started_at>=:from and started_at<:to) or (started_at>=:carryFrom and started_at<:from and status in ("+OPEN_STATUSES+")))");
        }else sql.append(" and started_at>=:from and started_at<:to");
        Map<String,String> values=new LinkedHashMap<>();
        sql.append(cardSql);
        values.put("type",type);values.put("status",status);values.put("company",f.company);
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

    /**
     * Estado de un relevo iniciado y sin finalizar (alias {@code st} = operator_relief_start, {@code sh} = su turno):
     * "Vencido" (OVERDUE) desde la hora de inicio del turno; antes, "En curso". Es la regla de Gerencia (Ajustes de tarjetas
     * operativas, CS02/CS03): el relevo vence a la hora T, sin tolerancia; la alerta previa (T−10) es de la Consola y no vence.
     * Sin turno asociado no hay hora T y sigue "En curso". Se calcula al consultar con now(): no se guarda ningún estado.
     */
    static final String RELIEF_STARTED_STATUS="""
        CASE WHEN sh.starts_at < now() THEN 'OVERDUE' ELSE 'IN_PROGRESS' END
        """;

    /**
     * Índice liviano de la bandeja: mismas fuentes, filas y columnas de filtro que la vista
     * consignment_execution_inbox (V187, redefinida en V191 con el relevo iniciado "En curso"), pero sin la columna {@code data} ni sus subconsultas por fila (fotos, hitos,
     * línea de tiempo). Postgres no descarta columnas que no se usan en un UNION ALL, así que filtrar, contar y paginar
     * sobre la vista completa armaba el detalle de todo el rango. Aquí solo se filtra y ordena; el detalle se pide a la
     * vista por id y únicamente para las filas de la página.
     * <p>Diferencia deliberada con V187: el responsable del relevo sale de employee_operational_snapshot y no de
     * context_json (texto de ~38 KB por relevo que había que interpretar en cada consulta). El detalle ({@code data})
     * sigue mostrando el nombre guardado en el relevo.
     * <p>Una patrulla cerrada tiene estado de ejecución COMPLETED aunque su resultado operativo sea INCOMPLETA.
     * El resultado de cumplimiento se presenta por separado y no altera el estado de ejecución.
     * <p>Tercera: el relevo solo iniciado pasa a OVERDUE ("Vencido") según {@link #RELIEF_STARTED_STATUS}; la vista
     * lo deja IN_PROGRESS y {@link #items} corrige {@code data.status} con el estado del índice.
     * <p>Si se agrega o cambia una fuente en la vista, hay que replicarlo aquí: el test de equivalencia lo detecta.
     */
    public static final String INDEX_SQL="""
        (
        SELECT 'opr-review-'||r.id::text AS id, r.instance_country_id, pt.company_id, po.id AS post_id,
         'ADHOC'::text AS type, 'OPR-'||upper(left(r.id::text,8)) AS code, r.title AS name, r.submitted_at AS started_at,
         'PENDING'::text AS status, coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
         coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
         coalesce(nullif(po.name,''),'—') AS post,
         coalesce(nullif(btrim(e.full_name),''),nullif(btrim(r.username),''),'Operador') AS responsible
         FROM operator_consignment_review_request r
         JOIN post po ON po.id=r.post_id AND po.instance_country_id=r.instance_country_id
         JOIN point pt ON pt.id=r.point_id AND pt.instance_country_id=r.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=r.employee_id AND e.instance_country_id=r.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=r.instance_country_id
         WHERE r.status='PENDING'
        UNION ALL
        SELECT 'protocol-compliance-'||cc.id::text, cc.instance_country_id, pt.company_id, po.id,
         'ADHOC', cs.code, cs.title, coalesce(cc.executed_at,cc.confirmed_at),
         'COMPLETED', coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,cc.username,'Operador')
         FROM consignment_compliance cc
         JOIN consignment cs ON cs.id=cc.consignment_id AND cs.instance_country_id=cc.instance_country_id
         JOIN consignment_protocol cp ON cp.id=cc.protocol_id AND cp.instance_country_id=cc.instance_country_id
         JOIN operational_assignment a ON a.id=cc.assignment_id AND a.instance_country_id=cc.instance_country_id
         JOIN shift_occurrence sh ON sh.id=a.shift_occurrence_id AND sh.instance_country_id=a.instance_country_id
         JOIN post po ON po.id=sh.post_id AND po.instance_country_id=sh.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=po.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=cc.employee_id AND e.instance_country_id=cc.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=cc.instance_country_id
         WHERE cc.result='CUMPLIDA'
        UNION ALL
        SELECT 'relief-'||s.id::text, s.instance_country_id, pt.company_id, po.id,
         'RELIEF', 'REL-'||upper(left(s.id::text,8)), 'Relevo de puesto', coalesce(st.started_at,r.executed_at,s.received_at),
         'COMPLETED', coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,s.username,'Operador')
         FROM operator_relief_submission s
         JOIN relief_event r ON r.id=s.id AND r.instance_country_id=s.instance_country_id
         JOIN post po ON po.id=r.post_id AND po.instance_country_id=s.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=s.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=s.employee_id AND e.instance_country_id=s.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=s.instance_country_id
         LEFT JOIN operator_relief_start st ON st.instance_country_id=s.instance_country_id AND st.assignment_id=s.assignment_id
        UNION ALL
        SELECT 'relief-'||s.id::text, s.instance_country_id, cp.company_id, cp.id,
         'RELIEF', 'REL-'||upper(left(s.id::text,8)), 'Relevo de coordinación', coalesce(st.started_at,r.executed_at,s.received_at),
         'COMPLETED', '—', coalesce(nullif(c.name,''),'—'), '—', 'Coordinación',
         coalesce(nullif(cp.name,''),'—'), coalesce(e.full_name,s.username,'Operador')
         FROM operator_relief_submission s
         JOIN relief_event r ON r.id=s.id AND r.instance_country_id=s.instance_country_id
         JOIN coordination_post cp ON cp.id=r.coordination_post_id AND cp.instance_country_id=s.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=s.employee_id AND e.instance_country_id=s.instance_country_id
         LEFT JOIN company c ON c.id=cp.company_id AND c.instance_country_id=s.instance_country_id
         LEFT JOIN operator_relief_start st ON st.instance_country_id=s.instance_country_id AND st.assignment_id=s.assignment_id
         WHERE cp.post_type IN ('MONITORING','SUPERVISION')
        UNION ALL
        SELECT 'relief-'||st.id::text, st.instance_country_id, pt.company_id, po.id,
         'RELIEF', 'REL-'||upper(left(st.id::text,8)), 'Relevo de puesto', st.started_at,
         """+RELIEF_STARTED_STATUS+"""
         , coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,st.username,'Operador')
         FROM operator_relief_start st
         LEFT JOIN shift_occurrence sh ON sh.id=st.shift_occurrence_id AND sh.instance_country_id=st.instance_country_id
         JOIN post po ON po.id=st.post_id AND po.instance_country_id=st.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=st.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=st.employee_id AND e.instance_country_id=st.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=st.instance_country_id
         WHERE NOT EXISTS (SELECT 1 FROM operator_relief_submission s WHERE s.instance_country_id=st.instance_country_id AND s.assignment_id=st.assignment_id)
        UNION ALL
        SELECT 'relief-'||st.id::text, st.instance_country_id, cp.company_id, cp.id,
         'RELIEF', 'REL-'||upper(left(st.id::text,8)), 'Relevo de coordinación', st.started_at,
         """+RELIEF_STARTED_STATUS+"""
         , '—', coalesce(nullif(c.name,''),'—'), '—', 'Coordinación',
         coalesce(nullif(cp.name,''),'—'), coalesce(e.full_name,st.username,'Operador')
         FROM operator_relief_start st
         LEFT JOIN shift_occurrence sh ON sh.id=st.shift_occurrence_id AND sh.instance_country_id=st.instance_country_id
         JOIN coordination_post cp ON cp.id=st.coordination_post_id AND cp.instance_country_id=st.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=st.employee_id AND e.instance_country_id=st.instance_country_id
         LEFT JOIN company c ON c.id=cp.company_id AND c.instance_country_id=st.instance_country_id
         WHERE cp.post_type IN ('MONITORING','SUPERVISION')
           AND NOT EXISTS (SELECT 1 FROM operator_relief_submission s WHERE s.instance_country_id=st.instance_country_id AND s.assignment_id=st.assignment_id)
        UNION ALL
        SELECT 'post-closure-'||cl.id::text, cl.instance_country_id, pt.company_id, po.id,
         'RELIEF', 'REL-'||upper(left(cl.id::text,8)), 'Cierre de puesto', cl.confirmed_at,
         'COMPLETED', coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,'Agente de seguridad')
         FROM operator_post_closure cl
         JOIN post po ON po.id=cl.post_id AND po.instance_country_id=cl.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=cl.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=cl.employee_id AND e.instance_country_id=cl.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=cl.instance_country_id
        UNION ALL
        SELECT 'patrol-execution-'||pe.id::text, pe.instance_country_id, pt.company_id, po.id,
         'PATROL', d.code, d.name, pe.started_at,
         CASE WHEN pe.finished_at IS NOT NULL THEN 'COMPLETED' ELSE 'IN_PROGRESS' END,
         coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,'Operador')
         FROM patrol_execution pe
         JOIN patrol_plan pl ON pl.id=pe.patrol_plan_id AND pl.instance_country_id=pe.instance_country_id
         JOIN patrol_definition d ON d.id=pl.patrol_definition_id AND d.instance_country_id=pe.instance_country_id
         JOIN patrol_protocol pr ON pr.id=d.protocol_id AND pr.instance_country_id=pe.instance_country_id
         JOIN post po ON po.id=pl.post_id AND po.instance_country_id=pe.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=pe.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=pe.employee_id AND e.instance_country_id=pe.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=pe.instance_country_id
        ) inbox_index
        """;

    /** Ids por consulta de detalle: una lista corta de literales se lleva a cada fuente y se busca solo esas filas. */
    static final int DETAIL_CHUNK=500;

    @GET
    public ObjectNode list(@BeanParam Filters filters,@QueryParam("page") @DefaultValue("0") int page,
                           @QueryParam("size") @DefaultValue("20") int size) {
        if(page<0||size<1||size>100)throw new BadRequestException("Página o tamaño inválido.");
        Predicate predicate=predicate(filters,countryZone.zone());
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        ObjectNode result=mapper.createObjectNode().put("total",0).put("page",page).put("size",size);
        result.putArray("items");
        if(companies.isEmpty())return result;
        // Paso 1: total e ids de la página sobre el índice liviano (count y página comparten el mismo snapshot).
        String sql="""
            with filtered as materialized (
              select id,started_at,status from """+INDEX_SQL+"""
              where instance_country_id=:tenant and company_id in (:companies)
            """+predicate.sql()+"""
            )
            select (select count(*) from filtered),coalesce((
              select jsonb_agg(jsonb_build_array(p.id,p.status) order by p.started_at desc,p.id) from (
                select id,started_at,status from filtered order by started_at desc,id limit :size offset :offset) p
            ),'[]'::jsonb)::text
            """;
        Query q=scopedQuery(sql,companies,predicate.parameters()).setParameter("size",size).setParameter("offset",(long)page*size);
        Object[] row=(Object[])q.getSingleResult();
        result.put("total",((Number)row[0]).longValue());
        // Paso 2: detalle solo de esas filas.
        result.set("items",items(ids(row[1]),companies));
        return result;
    }

    /** Filas por petición al exportar: la pantalla pide los bloques siguientes con offset hasta completar el total. */
    static final int EXPORT_LIMIT=10_000;

    @GET @Path("/export")
    public JsonNode export(@BeanParam Filters filters,@QueryParam("offset") @DefaultValue("0") int offset,
                           @QueryParam("limit") @DefaultValue("10000") int limit) {
        if(offset<0||limit<1||limit>EXPORT_LIMIT)throw new BadRequestException("offset o limit inválido (limit entre 1 y "+EXPORT_LIMIT+").");
        Predicate predicate=predicate(filters,countryZone.zone());
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty())return mapper.createArrayNode();
        Object ids=scopedQuery("""
            select coalesce(jsonb_agg(jsonb_build_array(p.id,p.status) order by p.started_at desc,p.id),'[]'::jsonb)::text from (
              select id,started_at,status from """+INDEX_SQL+"""
              where instance_country_id=:tenant and company_id in (:companies)
            """+predicate.sql()+"""
              order by started_at desc,id limit :exportLimit offset :exportOffset
            ) p
            """,companies,predicate.parameters()).setParameter("exportLimit",limit).setParameter("exportOffset",(long)offset).getSingleResult();
        return items(ids(ids),companies);
    }

    /** Ids de la página en orden y cuáles están vencidos según el índice ({@code [[id,status],...]}). */
    record Page(List<String> ids,Set<String> overdue) {}

    private Page ids(Object raw) {
        List<String> ids=new ArrayList<>();
        Set<String> overdue=new HashSet<>();
        json(raw).forEach(pair->{
            ids.add(pair.get(0).asText());
            if("OVERDUE".equals(pair.get(1).asText()))overdue.add(pair.get(0).asText());
        });
        return new Page(ids,overdue);
    }

    /**
     * Detalle ({@code source} + {@code data}) de la vista para los ids dados, en el mismo orden. El filtro por id se
     * aplica en cada fuente antes de armar {@code data}, así que el costo depende de las filas pedidas y no del rango.
     * La vista no sabe de vencimientos: a las filas vencidas del índice se les pone {@code data.status=OVERDUE}.
     */
    private ArrayNode items(Page page,Set<UUID> companies) {
        List<String> ids=page.ids();
        Map<String,JsonNode> found=new HashMap<>();
        for(int from=0;from<ids.size();from+=DETAIL_CHUNK){
            List<String> chunk=ids.subList(from,Math.min(ids.size(),from+DETAIL_CHUNK));
            @SuppressWarnings("unchecked") List<Object[]> rows=scopedQuery("""
                select id,jsonb_build_object('source',source,'data',data)::text from consignment_execution_inbox
                where instance_country_id=:tenant and company_id in (:companies) and id in (:ids)
                """,companies,Map.of("ids",chunk)).getResultList();
            for(Object[] r:rows)found.put((String)r[0],json(r[1]));
        }
        ArrayNode items=mapper.createArrayNode();
        // Una fila que desaparece entre el conteo y el detalle se omite en vez de fallar.
        for(String id:ids){
            JsonNode item=found.get(id);
            if(item==null)continue;
            if(page.overdue().contains(id)&&item.get("data") instanceof ObjectNode data)data.put("status","OVERDUE");
            items.add(item);
        }
        return items;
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
     * Indicadores del período y de los filtros aplicados (los mismos que el listado: compañía, cliente, ciudad, punto, puesto,
     * responsable, búsqueda, tipo y estado). Las opciones de filtro ({@code catalog}) salen solo del período, para que no se
     * reduzcan a lo ya elegido. Sin fechas resume todo el historial sin filtros, que crece sin límite: la pantalla siempre las envía.
     */
    @GET @Path("/summary")
    public JsonNode summary(@BeanParam Filters filters) {
        filters.card=null; // el resumen no cambia al abrir el detalle de una tarjeta
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        boolean dated=(filters.dateFrom!=null&&!filters.dateFrom.isBlank())||(filters.dateTo!=null&&!filters.dateTo.isBlank());
        Map<String,Object> params=new LinkedHashMap<>();
        String rangeSql="",filterSql="";
        if(dated){
            ZoneId zone=countryZone.zone();
            Filters dates=new Filters();dates.dateFrom=filters.dateFrom;dates.dateTo=filters.dateTo;dates.carryOver=filters.carryOver;
            rangeSql=predicate(dates,zone).sql();
            Predicate p=predicate(filters,zone);filterSql=p.sql();params.putAll(p.parameters());
        }
        if(companies.isEmpty())return json("{\"postsWithRecords\":0,\"metrics\":{\"reliefRunning\":0,\"reliefOverdue\":0,\"patrolRunning\":0,\"adhocActive\":0,\"critical\":0},\"catalog\":[]}");
        // Sobre el índice liviano: no arma data ni lee context_json. Post identity is a UUID, not its display name.
        JsonNode result=json(scopedQuery("""
            with scoped as materialized (
              select post_id,type,status,code,name,started_at,company,client,city,point,post,responsible
              from """+INDEX_SQL+"""
              where instance_country_id=:tenant and company_id in (:companies)
            """+rangeSql+"""
            ), filtered as (
              select * from scoped where true
            """+filterSql+"""
            )
            select jsonb_build_object('postsWithRecords',(select count(distinct post_id) from filtered), 'metrics',(select jsonb_build_object(
              'reliefRunning',count(*) filter(where type='RELIEF' and status='IN_PROGRESS'),
              'patrolRunning',count(*) filter(where type='PATROL' and status='IN_PROGRESS'),
              'adhocActive',count(*) filter(where type='ADHOC' and status in ("""+ADHOC_ACTIVE_STATUSES+"""
              )),
              'critical',0) from filtered),
              'catalog',coalesce((select jsonb_agg(to_jsonb(catalog)) from (
                select distinct company,client,city,point,post,responsible from scoped
                order by company,client,city,point,post,responsible
              ) catalog),'[]'::jsonb))::text
            """,companies,params).getSingleResult());
        ((ObjectNode)result.path("metrics")).put("reliefOverdue",cardCount("RELIEF_OVERDUE",dated?filters:null,params,companies));
        ((ObjectNode)result.path("metrics")).put("critical",cardCount("CRITICAL",dated?filters:null,params,companies));
        return result;
    }

    /** Resumen solo por período (sin otros filtros). */
    public JsonNode summary(String dateFrom,String dateTo) {
        Filters f=new Filters();f.dateFrom=dateFrom;f.dateTo=dateTo;
        return summary(f);
    }

    /** Consulta de una tarjeta que no sale del índice: filas uniformes (id, kind, post_id, post, post_code, company, client, city, point, responsible, happened_at, detail). */
    record CardQuery(String sql,Map<String,Object> params,List<String> extras) {
        CardQuery(String sql,Map<String,Object> params){this(sql,params,List.of());}
    }

    /**
     * Columnas propias del detalle de Relevos vencidos (respuesta de Gerencia del 16/12, consulta 9): agente programado y reemplazo
     * por separado, llegada real (inicio del relevo en la app del agente efectivo, si existe), estado y estado de cobertura.
     */
    static final List<String> RELIEF_OVERDUE_EXTRAS=List.of("scheduled","replacement","arrived_at","state","coverage");

    static final String CARD_COLUMNS="id,kind,post_id,post,post_code,company,client,city,point,responsible,happened_at,detail";

    /**
     * Fuente única de "Relevos vencidos" y "Alertas críticas": el total de la tarjeta y su detalle cuentan la misma consulta.
     * <ul>
     *   <li>RELIEF_OVERDUE = los "Relevo no realizado" de Consola · Incumplimientos ({@link NonComplianceResource#UNREGISTERED_RELIEF_WHERE}):
     *       turnos con Agente cuyo inicio ya pasó sin relevo registrado, se haya iniciado o no en el teléfono.</li>
     *   <li>CRITICAL = cinco reglas ({@link ConsignmentCardQueries#CRITICAL_SQL}); cada hecho cuenta una sola vez.</li>
     * </ul>
     * El período es por fecha del hecho; sin fechas, todo el historial hasta ahora. {@code f} null = sin filtros.
     * Con filtros aplica los mismos que el listado; devuelve null cuando el tipo o el estado elegidos excluyen la tarjeta.
     */
    private CardQuery cardQuery(String card,Filters f,Map<String,Object> range,Instant now) {
        Map<String,Object> params=new LinkedHashMap<>();
        String inner;
        if("RELIEF_OVERDUE".equals(card)) {
            if(f!=null&&(!Set.of("ALL","RELIEF").contains(f.type)||!Set.of("ALL","OVERDUE").contains(f.status)))return null;
            // Vence a la hora de inicio del turno (T), igual que RELIEF_STARTED_STATUS. El detalle dice el tramo con los nombres de
            // Consola: «Tardío» de T a T+120 y «No efectuado» después (NonComplianceResource.RELIEF_LATE_UNTIL_MINUTES). Ambos suman.
            params.put("start",range.getOrDefault("carryFrom",range.getOrDefault("from",Instant.EPOCH)));
            params.put("end",range.getOrDefault("to",now));params.put("reliefDue",now);
            inner="""
                select 'rel-'||a.id::text id,'RELIEF' kind,p.id post_id,coalesce(nullif(p.name,''),'—') post,coalesce(nullif(p.code,''),'—') post_code,
                  coalesce(nullif(co.name,''),'—') company,coalesce(nullif(pt.client_name,''),'—') client,coalesce(nullif(pt.city,''),'—') city,
                  coalesce(nullif(pt.name,''),'—') point,coalesce(nullif(btrim(e.full_name),''),'Operador') responsible,sh.starts_at happened_at,
                  'Turno '||coalesce(nullif(sh.shift_code,''),nullif(sh.shift_name,''),'sin código')||': '||case when """
                +" "+NonComplianceResource.reliefLateExpired(":reliefDue")+"""
                   then 'No efectuado, pasaron más de %1$d minutos desde la hora de inicio sin relevo registrado.'
                   else 'Tardío, sin relevo registrado desde la hora de inicio (hasta T+%1$d).' end detail,
                  coalesce(nullif(btrim((select x.full_name from employee_operational_snapshot x where x.instance_country_id=a.instance_country_id
                    and x.employee_id=a.employee_id)),''),'—') scheduled,
                  case when a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id
                    then coalesce(nullif(btrim(e.full_name),''),'Reemplazo sin nombre') end replacement,
                  (select min(st.started_at) from operator_relief_start st where st.instance_country_id=a.instance_country_id
                    and st.assignment_id=a.id and st.employee_id=coalesce(a.actual_employee_id,a.employee_id)) arrived_at,
                  case when """.formatted(NonComplianceResource.RELIEF_LATE_UNTIL_MINUTES)
                +" "+NonComplianceResource.reliefLateExpired(":reliefDue")+"""
                   then 'No efectuado' else 'Tardío' end state,
                  case when sh.ends_at<=:reliefDue then 'Sin cobertura: el turno terminó sin relevo'
                       when a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id
                         then 'Pendiente: reemplazo designado, falta su relevo'
                       else 'Pendiente: falta el relevo del agente' end coverage
                """
                +NonComplianceResource.BASE+NonComplianceResource.UNREGISTERED_RELIEF_WHERE;
        } else if("CRITICAL".equals(card)) {
            if(f!=null&&(!Set.of("ALL","CRITICAL").contains(f.status)))return null;
            List<String> kinds=new ArrayList<>();
            for(String[] k:ConsignmentCardQueries.CRITICAL_KINDS) {
                String type=ConsignmentCardQueries.typeOf(k[0]);
                if(f==null||"ALL".equals(f.type)||f.type.equals(type))kinds.add("'"+k[0]+"'");
            }
            if(kinds.isEmpty())return null;
            params.put("now",now);
            params.put("cFrom",range.getOrDefault("carryFrom",range.getOrDefault("from",Instant.EPOCH)));
            params.put("cTo",range.getOrDefault("to",now.plus(Duration.ofDays(1))));
            inner="select kind,id,post_id,post,post_code,company,client,city,point,responsible,happened_at,detail from "+ConsignmentCardQueries.CRITICAL_SQL
                +" where company_id in (:companies) and kind in ("+String.join(",",kinds)+") and happened_at<:cTo"
                // Pánico y novedad crítica siguen abiertos hasta resolverse: no salen por antigüedad (el límite de 30 días no los corta).
                +" and (kind in ('PANICO','NOVEDAD') or happened_at>=:cFrom)";
        } else throw new BadRequestException("Tarjeta inválida.");
        StringBuilder where=new StringBuilder();
        if(f!=null) {
            Map<String,String> values=new LinkedHashMap<>();
            values.put("company",f.company);values.put("client",f.client);values.put("city",f.city);
            values.put("point",f.point);values.put("post",f.post);values.put("responsible",f.responsible);
            values.forEach((key,value)->{
                if(value!=null&&!value.isEmpty()&&!value.equals("ALL")){where.append(" and ").append(key).append("=:f_").append(key);params.put("f_"+key,value);}
            });
            if(f.query!=null&&!f.query.isBlank()) {
                where.append(" and strpos(lower(concat_ws(' ',post_code,post,client,point,responsible,company,city,detail)),lower(:f_search))>0");
                params.put("f_search",f.query.trim());
            }
        }
        List<String> extras="RELIEF_OVERDUE".equals(card)?RELIEF_OVERDUE_EXTRAS:List.of();
        String columns=CARD_COLUMNS+extras.stream().map(c->","+c).collect(java.util.stream.Collectors.joining());
        return new CardQuery("select "+columns+" from ("+inner+") card_rows where true"+where,params,extras);
    }

    /**
     * Puestos con registros: una fila por puesto con lo que registró en el período (mismo conjunto que la tarjeta).
     * El índice trae también los puestos de coordinación (monitoreo y supervisión), con el id de coordination_post:
     * el resumen los cuenta, así que el detalle no puede exigir que existan en post.
     */
    private CardQuery postsQuery(Predicate predicate) {
        String sql="""
            select g.post_id::text id,'POST' kind,g.post_id,g.post,coalesce(nullif(po.code,''),nullif(cp.code,''),'—') post_code,g.company,g.client,g.city,g.point,
              '—' responsible,g.last_at happened_at,
              g.total||' registros: '||g.relevos||' relevos, '||g.patrullas||' patrullas, '||g.adhoc||' consignas ad-hoc' detail
            from (
              select post_id,max(post) post,max(company) company,max(client) client,max(city) city,max(point) point,max(started_at) last_at,
                     count(*) total,count(*) filter(where type='RELIEF') relevos,count(*) filter(where type='PATROL') patrullas,
                     count(*) filter(where type='ADHOC') adhoc
              from (
                select post_id,type,post,company,client,city,point,started_at,status,code,name,responsible from """+INDEX_SQL+"""
                where instance_country_id=:tenant and company_id in (:companies)
                """+predicate.sql()+"""
              ) f group by post_id
            ) g left join post po on po.id=g.post_id and po.instance_country_id=:tenant
              left join coordination_post cp on cp.id=g.post_id and cp.instance_country_id=:tenant
            """;
        return new CardQuery(sql,predicate.parameters());
    }

    private long cardCount(String card,Filters f,Map<String,Object> range,Set<UUID> companies) {
        CardQuery q=cardQuery(card,f,range,Instant.now());
        if(q==null)return 0;
        return ((Number)scopedQuery("select count(*) from ("+q.sql()+") card_count",companies,q.params()).getSingleResult()).longValue();
    }

    /** Detalle paginado de las tarjetas Puestos con registros (POSTS), Relevos vencidos (RELIEF_OVERDUE) y Alertas críticas (CRITICAL). */
    @GET @Path("/card/{cardId}")
    public ObjectNode cardDetail(@PathParam("cardId") String cardId,@BeanParam Filters filters,
                                 @QueryParam("page") @DefaultValue("0") int page,@QueryParam("size") @DefaultValue("20") int size) {
        if(page<0||size<1||size>100)throw new BadRequestException("Página o tamaño inválido.");
        filters.card=null;
        Predicate predicate=predicate(filters,countryZone.zone());
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        ObjectNode result=mapper.createObjectNode().put("total",0).put("page",page).put("size",size);
        ArrayNode items=result.putArray("items");
        CardQuery q;
        if("POSTS".equals(cardId))q=postsQuery(predicate);
        else q=cardQuery(cardId,filters,predicate.parameters(),Instant.now());
        if(q==null||companies.isEmpty())return result;
        long total=((Number)scopedQuery("select count(*) from ("+q.sql()+") card_count",companies,q.params()).getSingleResult()).longValue();
        result.put("total",total);
        @SuppressWarnings("unchecked") List<Object[]> rows=scopedQuery(
            "select "+CARD_COLUMNS+q.extras().stream().map(c->","+c).collect(java.util.stream.Collectors.joining())
                +" from ("+q.sql()+") card_page order by happened_at desc,id limit :cardSize offset :cardOffset",
            companies,q.params()).setParameter("cardSize",size).setParameter("cardOffset",(long)page*size).getResultList();
        List<String> names=new ArrayList<>(List.of("id","kind","postId","post","postCode","company","client","city","point","responsible","at","detail"));
        q.extras().forEach(c->names.add(c.equals("arrived_at")?"arrivedAt":c));
        for(Object[] r:rows) {
            ObjectNode item=items.addObject();
            for(int i=0;i<names.size();i++) {
                Object v=r[i];
                if(v instanceof java.sql.Timestamp t)v=t.toInstant();
                else if(v instanceof java.time.OffsetDateTime o)v=o.toInstant();
                item.put(names.get(i),v==null?null:v.toString());
            }
        }
        return result;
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
