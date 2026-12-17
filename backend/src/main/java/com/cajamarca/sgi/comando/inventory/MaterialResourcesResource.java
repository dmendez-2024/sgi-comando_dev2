package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.territory.UserOperationalScope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.*;

/**
 * Recurso Material. Fungibles y loteados: inventario local por puesto (copia de SGI_COM_SIC_RRMM_0001).
 * Identificados (/assets): Control de Activos de SIC:RRMM en solo lectura (SGI_COM_SIC_RRMM_0004/0005), recortado al
 * alcance del usuario. Nunca amplía una asignación explícita de COMPANY.
 */
@Path("/api/material-resources")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
@Transactional
public class MaterialResourcesResource {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject OperationalScopeService scope;
    @Inject ObjectMapper mapper;
    /** Día operativo para los KPIs de condición: el último relevo cuenta solo si se hizo hoy en esta zona. */

    // Grants are matched directly, rather than COMPANY -> REGION -> every neighbouring company.
    Set<UUID> companies() {
        if (scope.countryWide() || scope.monitorWide()) return ids(em.createNativeQuery(
            "select id from company where instance_country_id=:t").setParameter("t",tenant.instanceCountryId()).getResultList());
        Set<UUID> out=new HashSet<>();
        for(UserOperationalScope grant:UserOperationalScope.of(identity,tenant.instanceCountryId())) {
            if("COUNTRY".equals(grant.scopeType)) {
                out.addAll(ids(em.createNativeQuery("select id from company where instance_country_id=:t")
                    .setParameter("t",tenant.instanceCountryId()).getResultList()));
                continue;
            }
            if(grant.scopeId==null) continue;
            out.addAll(ids(em.createNativeQuery("""
                select c.id from company c where c.instance_country_id=:t and (
                  (:kind='COMPANY' and c.id=:grant) or (:kind='ZONE' and c.zone_id=:grant)
                  or exists(select 1 from company_region cr join territory_region r
                    on r.id=cr.region_id and r.instance_country_id=cr.instance_country_id
                    where cr.company_id=c.id and cr.instance_country_id=c.instance_country_id
                    and ((:kind='REGION' and r.id=:grant) or (:kind='ZONE' and r.zone_id=:grant)))
                  or (not exists(select 1 from company_region cr where cr.company_id=c.id and cr.instance_country_id=c.instance_country_id)
                    and exists(select 1 from territory_region r where r.id=c.region_id and r.instance_country_id=c.instance_country_id
                    and ((:kind='REGION' and r.id=:grant) or (:kind='ZONE' and r.zone_id=:grant))))
                )
                """).setParameter("t",tenant.instanceCountryId()).setParameter("kind",grant.scopeType)
                .setParameter("grant",grant.scopeId).getResultList()));
        }
        return out;
    }
    private static Set<UUID> ids(List<?> values){Set<UUID> out=new HashSet<>();for(Object value:values)out.add(UUID.fromString(value.toString()));return out;}

    private static final String POSTS="""
        select po.id post_id,po.code post_code,po.name post_name,p.id point_id,p.name point_name,
          c.id company_id,c.name company_name,cl.id client_id,cl.name client_name
        from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
        join company c on c.id=p.company_id and c.instance_country_id=p.instance_country_id
        left join service s on s.id=p.service_id and s.instance_country_id=p.instance_country_id
        left join client cl on cl.id=s.client_id and cl.instance_country_id=s.instance_country_id
        where po.instance_country_id=:t and c.id in (:companies)
        """;
    private static final String DATA="""
        with posts as (%s), rows as (
          select a.id,a.post_id,a.asset_id,a.code,a.description,a.record_type,a.quantity,a.serial_number,a.lot_code,
            true current,a.fetched_at
          from inventory_expected_asset a join posts p on p.post_id=a.post_id
          where a.instance_country_id=:t and a.active=true
          union all
          (select distinct on (r.post_id,i.asset_code) i.id,r.post_id,i.asset_id,i.asset_code,i.asset_description,
            'IDENTIFIED',cast(1 as numeric),cast(null as varchar),cast(null as varchar),false,cast(null as timestamptz)
          from inventory_report r join inventory_report_item i on i.report_id=r.id and i.instance_country_id=r.instance_country_id
          join posts p on p.post_id=r.post_id
          where r.instance_country_id=:t and not exists(select 1 from inventory_expected_asset a
            where a.instance_country_id=r.instance_country_id and a.post_id=r.post_id and a.code=i.asset_code and a.active=true)
          order by r.post_id,i.asset_code,r.reported_at desc,r.created_at desc,i.id desc)
        ), data as (
          select a.*,p.post_code,p.post_name,p.point_id,p.point_name,p.company_id,p.company_name,p.client_id,p.client_name,
            last.observed_condition,last.observation,last.reported_at,last.delivery_status
          from rows a join posts p on p.post_id=a.post_id
          left join lateral (select i.observed_condition,i.observation,r.reported_at,r.delivery_status
            from inventory_report r join inventory_report_item i on i.report_id=r.id and i.instance_country_id=r.instance_country_id
            where r.instance_country_id=:t and r.post_id=a.post_id and i.asset_code=a.code and a.record_type='IDENTIFIED'
            order by r.reported_at desc,r.created_at desc,i.id desc limit 1) last on true
        )
        """.formatted(POSTS);

    private Query query(String sql,Set<UUID> companies){return em.createNativeQuery(sql).setParameter("t",tenant.instanceCountryId()).setParameter("companies",companies);}
    private static int size(int value){if(value<1||value>100)throw new BadRequestException("size debe estar entre 1 y 100");return value;}
    private static int page(int value){if(value<0||value>1000000)throw new BadRequestException("page inválida");return value;}
    private ObjectNode envelope(int page,int size){return mapper.createObjectNode().put("page",page).put("size",size);}
    private ObjectNode metrics(Object[] row){return mapper.createObjectNode().put("records",number(row[0])).put("identified",number(row[1]))
        .put("fungible",number(row[2])).put("lotted",number(row[3])).put("novelties",number(row[4])).put("unverified",number(row[5]))
        // Condición del último relevo de cada activo identificado en su puesto (inventory_report_item.observed_condition), sin
        // restricción al día: la medianoche no la cambia y un relevo más reciente la reemplaza (regla de Gerencia, 17/12/2026).
        .put("withIssue",number(row[6])).put("damaged",number(row[7])).put("missing",number(row[8]));}
    private static long number(Object value){return ((Number)value).longValue();}

    @GET
    public ObjectNode list(@QueryParam("page") @DefaultValue("0") int page,@QueryParam("size") @DefaultValue("20") int size,
        @QueryParam("type") String type,@QueryParam("q") String search,@QueryParam("condition") String condition,
        @QueryParam("companyId") UUID company,@QueryParam("clientId") UUID client,@QueryParam("pointId") UUID point,@QueryParam("postId") UUID post){
        page(page);size(size);
        if(type!=null&&!Set.of("IDENTIFIED","FUNGIBLE","LOTTED").contains(type))throw new BadRequestException("Tipo inválido");
        if(condition!=null&&!Set.of("GOOD","WITH_ISSUE","DAMAGED","MISSING","REPLACED","NOT_VERIFIED","UNVERIFIED","NOVELTY").contains(condition))throw new BadRequestException("Condición inválida");
        if(search!=null&&search.length()>200)throw new BadRequestException("Búsqueda demasiado larga");
        ObjectNode out=envelope(page,size);ArrayNode items=out.putArray("items");Set<UUID> allowed=companies();
        out.put("total",0);out.set("metrics",metrics(new Object[]{0,0,0,0,0,0,0,0,0}));if(allowed.isEmpty())return out;
        StringBuilder where=new StringBuilder(" where true");Map<String,Object> params=new LinkedHashMap<>();
        if(type!=null)params.put("type",type); // la pestaña filtra la tabla, no los indicadores
        if(search!=null&&!search.isBlank()){where.append(" and (strpos(lower(code),:search)>0 or strpos(lower(description),:search)>0 or strpos(lower(coalesce(serial_number,'')),:search)>0 or strpos(lower(coalesce(lot_code,'')),:search)>0)");params.put("search",search.trim().toLowerCase(Locale.ROOT));}
        if(condition!=null){if("NOVELTY".equals(condition))where.append(" and observed_condition is not null and observed_condition<>'GOOD'");
            else if("UNVERIFIED".equals(condition))where.append(" and record_type='IDENTIFIED' and observed_condition is null");
            else {where.append(" and observed_condition=:condition");params.put("condition",condition);}}
        UUID[] values={company,client,point,post};String[] names={"company_id","client_id","point_id","post_id"};
        for(int i=0;i<values.length;i++)if(values[i]!=null){where.append(" and "+names[i]+"=:"+names[i]);params.put(names[i],values[i]);}
        // Indicadores: mismos filtros que la tabla salvo la pestaña (tipo) y solo activos de la copia vigente del puesto (current).
        // El primer valor es el total de la tabla, que sí respeta la pestaña.
        String typed=type!=null?" and record_type=:type":"";
        Query counts=query(DATA+"select count(*) filter(where true"+typed+"),count(*) filter(where current and record_type='IDENTIFIED'),count(*) filter(where current and record_type='FUNGIBLE'),count(*) filter(where current and record_type='LOTTED'),count(*) filter(where current and observed_condition is not null and observed_condition<>'GOOD'),count(*) filter(where current and record_type='IDENTIFIED' and observed_condition is null),count(*) filter(where current and record_type='IDENTIFIED' and observed_condition='WITH_ISSUE' and reported_at is not null),count(*) filter(where current and record_type='IDENTIFIED' and observed_condition='DAMAGED' and reported_at is not null),count(*) filter(where current and record_type='IDENTIFIED' and observed_condition='MISSING' and reported_at is not null) from data"+where,allowed);
        params.forEach(counts::setParameter);Object[] totals=(Object[])counts.getSingleResult();out.put("total",number(totals[0]));out.set("metrics",metrics(totals));
        Query rows=query(DATA+"select * from data"+where+typed+" order by code,post_id,id",allowed);params.forEach(rows::setParameter);
        for(Object value:rows.setFirstResult(page*size).setMaxResults(size).getResultList())items.add(item((Object[])value));
        return out;
    }

    private ObjectNode item(Object[] r){ObjectNode n=mapper.createObjectNode();String[] fields={"id","postId","recordId","code","description","recordType","quantity","serialNumber","lotCode","current","fetchedAt","postCode","postName","pointId","pointName","companyId","companyName","clientId","clientName","condition","observation","reportedAt","deliveryStatus"};
        for(int i=0;i<fields.length;i++){if(r[i]==null)n.putNull(fields[i]);else if(i==6)n.put(fields[i],new java.math.BigDecimal(r[i].toString()));else if(i==9)n.put(fields[i],Boolean.TRUE.equals(r[i]));else n.put(fields[i],r[i].toString());}return n;}

    @GET @Path("/filters")
    public ObjectNode filters(){ObjectNode out=mapper.createObjectNode();ArrayNode posts=out.putArray("posts");Set<UUID> allowed=companies();
        out.put("consultedPosts",0);out.put("totalPosts",0);if(allowed.isEmpty())return out;
        long consulted=0;for(Object value:query("with posts as ("+POSTS+") select p.*,s.fetched_at from posts p left join inventory_sync_state s on s.post_id=p.post_id and s.instance_country_id=:t order by p.company_name,p.point_name,p.post_code",allowed).getResultList()){
            Object[] r=(Object[])value;ObjectNode p=posts.addObject();String[] fields={"postId","postCode","postName","pointId","pointName","companyId","companyName","clientId","clientName","fetchedAt"};
            for(int i=0;i<fields.length;i++)if(r[i]!=null)p.put(fields[i],r[i].toString());else p.putNull(fields[i]);if(r[9]!=null)consulted++;
        }out.put("totalPosts",posts.size());out.put("consultedPosts",consulted);return out;}

    @GET @Path("/items/{id}")
    public ObjectNode detail(@PathParam("id") UUID id,@QueryParam("page") @DefaultValue("0") int page,@QueryParam("size") @DefaultValue("20") int size){
        page(page);size(size);Set<UUID> allowed=companies();if(allowed.isEmpty())throw new NotFoundException();
        List<?> rows=query(DATA+"select * from data where id=:id",allowed).setParameter("id",id).getResultList();if(rows.isEmpty())throw new NotFoundException();
        ObjectNode material=item((Object[])rows.getFirst());ObjectNode out=envelope(page,size);out.set("item",material);
        if(!"IDENTIFIED".equals(material.path("recordType").asText())){out.putArray("reports");out.put("total",0);return out;}
        UUID post=UUID.fromString(material.path("postId").asText());String code=material.path("code").asText();
        reliefHistory(post,code,page,size,out);return out;
    }

    /** Histórico de relevos de Comando de un activo identificado en un puesto (paginado); llena total y reports. */
    private void reliefHistory(UUID post,String code,int page,int size,ObjectNode out){
        ArrayNode reports=out.putArray("reports");out.put("total",0);if(code==null)return;
        String from=" from inventory_report r join inventory_report_item i on i.report_id=r.id and i.instance_country_id=r.instance_country_id where r.instance_country_id=:t and r.post_id=:post and i.asset_code=:code";
        out.put("total",number(em.createNativeQuery("select count(*)"+from).setParameter("t",tenant.instanceCountryId()).setParameter("post",post).setParameter("code",code).getSingleResult()));
        List<?> history=em.createNativeQuery("select i.id,r.relief_event_id,r.reported_at,i.observed_condition,i.previous_condition,i.observation,r.delivery_status,r.delivery_attempts,r.last_error,coalesce(e.full_name,r.username)"+from.replace(" where r.instance_country_id", " left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id where r.instance_country_id")+" order by r.reported_at desc,r.created_at desc,i.id desc")
            .setParameter("t",tenant.instanceCountryId()).setParameter("post",post).setParameter("code",code).setFirstResult(page*size).setMaxResults(size).getResultList();
        for(Object value:history){Object[] r=(Object[])value;ObjectNode report=reports.addObject();String[] fields={"id","eventId","reportedAt","condition","previousCondition","observation","deliveryStatus","deliveryAttempts","lastError","reporterName"};
            for(int i=0;i<fields.length;i++)if(r[i]!=null)report.put(fields[i],r[i].toString());else report.putNull(fields[i]);
            ArrayNode photos=report.putArray("photoIds");for(Object photo:em.createNativeQuery("""
                select e.id from inventory_report_item_evidence link join evidence_object e on e.id=link.evidence_id
                where link.report_item_id=:item and e.instance_country_id=:t and e.event_id=:event and e.target_type='INVENTORY_ASSET'
                  and e.status in ('STORED','ATTACHED') and e.content_type like 'image/%' order by link.sort_order,e.id
                """).setParameter("item",r[0]).setParameter("t",tenant.instanceCountryId()).setParameter("event",r[1]).getResultList())photos.add(photo.toString());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Activos identificados desde el Control de Activos de SIC:RRMM (SGI_COM_SIC_RRMM_0004 listado, 0005 ficha).
    // Solo lectura. Comando muestra los activos en puestos (holderType=POSITION) cuyo positionReference coincide con
    // el código de un Puesto dentro del alcance del usuario. La condición del último relevo sale de los relevos de
    // Comando (incluye Conforme, que no se envía a RRMM); si el puesto no tiene relevo local se usa la de RRMM.
    // ---------------------------------------------------------------------------------------------------------------
    @Inject RrmmAssetCatalog rrmmAssets;
    private static final Set<String> ASSET_STATUSES=Set.of("AVAILABLE","ASSIGNED","IN_TRANSIT","UNAVAILABLE");
    private static final Set<String> SEARCH_BY=Set.of("any","code","serial","product","tag");
    private record PostRow(String postId,String postCode,String postName,String pointId,String pointName,String companyId,String companyName,String clientId,String clientName){}
    record Relief(String condition,String observation,java.time.Instant reportedAt,String source){}

    static String postKey(String value){return value==null?"":value.trim().toUpperCase(Locale.ROOT);}
    static String plain(String value){return value==null?"":java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT).trim();}
    /** Categoría de RRMM (campo tags) agrupada como en los indicadores de Control de Activos. */
    static String categoryGroup(String tags){String t=plain(tags);if(t.contains("armamento")||t.matches(".*\\barmas?\\b.*"))return "ARMAMENT";if(t.contains("comunicacion"))return "COMMUNICATIONS";return "OTHER";}
    /** Condición de RRMM → condición de Comando (inversa de la que usa SicRrmmAdapter al enviar el relevo). */
    static String comandoCondition(String rrmm){if(rrmm==null||rrmm.isBlank())return null;return switch(rrmm.trim().toUpperCase(Locale.ROOT)){case "GOOD"->"GOOD";case "OBSERVATION"->"WITH_ISSUE";case "DAMAGED"->"DAMAGED";case "NOT_FOUND"->"MISSING";default->"WITH_ISSUE";};}
    private static String txt(JsonNode node,String name){JsonNode v=node==null?null:node.get(name);return v==null||v.isNull()||v.isContainerNode()?null:v.asText();}
    private static java.time.Instant instant(Object value){
        if(value==null)return null;if(value instanceof java.time.Instant i)return i;if(value instanceof java.time.OffsetDateTime o)return o.toInstant();
        if(value instanceof java.time.ZonedDateTime z)return z.toInstant();if(value instanceof java.sql.Timestamp ts)return ts.toInstant();
        try{return java.time.OffsetDateTime.parse(value.toString()).toInstant();}catch(Exception e){try{return java.time.Instant.parse(value.toString());}catch(Exception ignored){return null;}}
    }
    /**
     * Último relevo aplicable del activo en su puesto: el de Comando (siempre con fecha) tiene prioridad; si no hay, el de
     * SIC: RRMM, solo con fecha válida. Una condición sin fecha no demuestra una verificación: queda sin verificar.
     */
    static Relief applicableRelief(Relief local,String rrmmCondition,String rrmmObservation,java.time.Instant rrmmAt){
        if(local!=null&&local.reportedAt()!=null)return local;
        String cond=comandoCondition(rrmmCondition);
        return cond==null||rrmmAt==null?null:new Relief(cond,rrmmObservation,rrmmAt,"RRMM");
    }
    /** Tarjeta del último relevo: Con novedad, Dañado o No encontrado; null si es Conforme o no está verificado. */
    static String reliefCard(String condition,java.time.Instant reportedAt){
        if(condition==null||reportedAt==null)return null;
        return switch(condition){case "WITH_ISSUE"->"withIssue";case "DAMAGED"->"damaged";case "MISSING"->"missing";default->null;};
    }
    private static final org.jboss.logging.Logger LOG=org.jboss.logging.Logger.getLogger(MaterialResourcesResource.class);
    /** 502 para la pantalla; el motivo técnico (código de la interconexión) queda en el log y en «cause». Nunca incluye secretos. */
    private static WebApplicationException rrmmUnavailable(com.cajamarca.sgi.comando.interconnections.InterconnectionException e){
        Throwable root=e;while(root.getCause()!=null&&root.getCause()!=root)root=root.getCause();
        LOG.warnf("rrmm_asset_control_failed code=%s message=%s root=%s",e.code(),e.getMessage(),root==e?"-":root.getClass().getSimpleName()+": "+root.getMessage());
        return new WebApplicationException(jakarta.ws.rs.core.Response.status(502).type(MediaType.APPLICATION_JSON)
            .entity(Map.of("code","RRMM_UNAVAILABLE","cause",Objects.toString(e.code(),"UNKNOWN"),"message","SIC: Recursos Materiales no respondió. Intente nuevamente.")).build());
    }

    private Map<String,PostRow> postsByCode(Set<UUID> allowed){
        Map<String,PostRow> out=new HashMap<>();if(allowed.isEmpty())return out;
        for(Object value:query(POSTS,allowed).getResultList()){Object[] r=(Object[])value;String[] s=new String[9];for(int i=0;i<9;i++)s[i]=r[i]==null?null:r[i].toString();
            out.putIfAbsent(postKey(s[1]),new PostRow(s[0],s[1],s[2],s[3],s[4],s[5],s[6],s[7],s[8]));}
        return out;
    }
    /** Último relevo de Comando por puesto y código de activo (clave postId|CODIGO). */
    private Map<String,Relief> localReliefs(Set<UUID> allowed,UUID onlyPost){
        Map<String,Relief> out=new HashMap<>();if(allowed.isEmpty())return out;
        Query q=query("with posts as ("+POSTS+") select distinct on (r.post_id,i.asset_code) cast(r.post_id as varchar),i.asset_code,i.observed_condition,i.observation,r.reported_at"
            +" from inventory_report r join inventory_report_item i on i.report_id=r.id and i.instance_country_id=r.instance_country_id join posts p on p.post_id=r.post_id"
            +" where r.instance_country_id=:t"+(onlyPost!=null?" and r.post_id=:post":"")+" order by r.post_id,i.asset_code,r.reported_at desc,r.created_at desc,i.id desc",allowed);
        if(onlyPost!=null)q.setParameter("post",onlyPost);
        for(Object value:q.getResultList()){Object[] r=(Object[])value;out.put(r[0]+"|"+postKey(Objects.toString(r[1],"")),new Relief(r[2]==null?null:r[2].toString(),r[3]==null?null:r[3].toString(),instant(r[4]),"COMANDO"));}
        return out;
    }
    private ObjectNode assetRow(JsonNode a,PostRow p,Relief local){
        ObjectNode n=mapper.createObjectNode();
        for(String f:new String[]{"id","assetCode","productCode","productName","variantCode","variantName","serialNumber","status","unavailableReason","lastMovementCode","lastMovementType","lastMovementStatus","lastMovementAt"})n.put(f,txt(a,f));
        n.put("category",txt(a,"tags"));n.put("categoryGroup",categoryGroup(txt(a,"tags")));
        n.put("openAlerts",a.path("openAlerts").asInt(0));n.put("historical",a.path("historical").asBoolean(false));
        n.put("postId",p.postId());n.put("postCode",p.postCode());n.put("postName",p.postName());n.put("pointId",p.pointId());n.put("pointName",p.pointName());
        n.put("companyId",p.companyId());n.put("companyName",p.companyName());n.put("clientId",p.clientId());n.put("clientName",p.clientName());
        Relief relief=applicableRelief(local,txt(a,"lastCondition"),txt(a,"lastObservation"),instant(txt(a,"lastHandoverAt")));
        n.put("condition",relief==null?null:relief.condition());n.put("observation",relief==null?null:relief.observation());
        n.put("reportedAt",relief==null||relief.reportedAt()==null?null:relief.reportedAt().toString());n.put("conditionSource",relief==null?null:relief.source());
        return n;
    }
    private static boolean matches(String value,String search,boolean exact){String v=plain(value);return exact?v.equals(search):v.contains(search);}

    @GET @Path("/assets")
    public ObjectNode assets(@QueryParam("page") @DefaultValue("0") int page,@QueryParam("size") @DefaultValue("20") int size,
        @QueryParam("q") String search,@QueryParam("searchBy") @DefaultValue("any") String searchBy,@QueryParam("exact") @DefaultValue("false") boolean exact,
        @QueryParam("status") String status,@QueryParam("attention") Boolean attention,@QueryParam("condition") String condition,
        @QueryParam("companyId") UUID company,@QueryParam("clientId") UUID client,@QueryParam("pointId") UUID point,@QueryParam("postId") UUID post,
        @QueryParam("includeHistorical") @DefaultValue("false") boolean includeHistorical,@QueryParam("refresh") @DefaultValue("false") boolean refresh){
        page(page);size(size);
        if(!SEARCH_BY.contains(searchBy))throw new BadRequestException("searchBy inválido");
        if(status!=null&&!status.isBlank()&&!ASSET_STATUSES.contains(status))throw new BadRequestException("Estado inválido");
        if(condition!=null&&!condition.isBlank()&&!Set.of("GOOD","WITH_ISSUE","DAMAGED","MISSING","REPLACED","NOT_VERIFIED","UNVERIFIED","NOVELTY").contains(condition))throw new BadRequestException("Condición inválida");
        if(search!=null&&search.length()>200)throw new BadRequestException("Búsqueda demasiado larga");
        // RRMM primero: la llamada HTTP no retiene una conexión de base de datos.
        RrmmAssetCatalog.Snapshot snapshot;
        try{snapshot=rrmmAssets.all(tenant.instanceCountryId(),includeHistorical,refresh);}
        catch(com.cajamarca.sgi.comando.interconnections.InterconnectionException e){throw rrmmUnavailable(e);}
        ObjectNode out=envelope(page,size);ArrayNode items=out.putArray("items");
        out.put("rrmmFetchedAt",snapshot.fetchedAt().toString());out.put("rrmmTotal",snapshot.totalItems());
        Set<UUID> allowed=companies();Map<String,PostRow> posts=postsByCode(allowed);Map<String,Relief> reliefs=localReliefs(allowed,null);
        String needle=search==null?"":plain(search);
        List<ObjectNode> rows=new ArrayList<>();
        long total=0,armament=0,communications=0,other=0,withAlerts=0,withIssue=0,damaged=0,missing=0,available=0,assigned=0,inTransit=0,unavailable=0;
        for(JsonNode a:snapshot.items()){
            if(!"POSITION".equals(txt(a,"holderType")))continue;
            PostRow p=posts.get(postKey(txt(a,"positionReference")));if(p==null)continue;
            if(company!=null&&!company.toString().equals(p.companyId())||client!=null&&!client.toString().equals(p.clientId())
                ||point!=null&&!point.toString().equals(p.pointId())||post!=null&&!post.toString().equals(p.postId()))continue;
            if(!needle.isEmpty()){boolean hit=switch(searchBy){
                case "code"->matches(txt(a,"assetCode"),needle,exact);
                case "serial"->matches(txt(a,"serialNumber"),needle,exact);
                case "product"->matches(txt(a,"productName"),needle,exact)||matches(txt(a,"variantName"),needle,exact)||matches(txt(a,"productCode"),needle,exact);
                case "tag"->matches(txt(a,"tags"),needle,exact);
                default->matches(txt(a,"assetCode"),needle,exact)||matches(txt(a,"serialNumber"),needle,exact);};
                if(!hit)continue;}
            if(status!=null&&!status.isBlank()&&!status.equals(txt(a,"status")))continue;
            int alerts=a.path("openAlerts").asInt(0);if(attention!=null&&attention!=(alerts>0))continue;
            ObjectNode row=assetRow(a,p,reliefs.get(p.postId()+"|"+postKey(txt(a,"assetCode"))));
            String cond=row.path("condition").isNull()?null:row.path("condition").asText();
            if(condition!=null&&!condition.isBlank()){boolean ok=switch(condition){case "NOVELTY"->cond!=null&&!"GOOD".equals(cond);case "UNVERIFIED"->cond==null;default->condition.equals(cond);};if(!ok)continue;}
            total++;
            switch(row.path("categoryGroup").asText()){case "ARMAMENT"->armament++;case "COMMUNICATIONS"->communications++;default->other++;}
            if(alerts>0)withAlerts++;
            switch(Objects.toString(txt(a,"status"),"")){case "AVAILABLE"->available++;case "ASSIGNED"->assigned++;case "IN_TRANSIT"->inTransit++;case "UNAVAILABLE"->unavailable++;default->{}}
            java.time.Instant at=instant(row.path("reportedAt").isNull()?null:row.path("reportedAt").asText());
            // Último relevo del activo, sin restricción al día de hoy.
            String card=reliefCard(cond,at);if(card!=null){switch(card){case "withIssue"->withIssue++;case "damaged"->damaged++;default->missing++;}}
            rows.add(row);
        }
        rows.sort(Comparator.comparing(r->r.path("assetCode").asText("")));
        for(int i=page*size;i<Math.min(rows.size(),page*size+size);i++)items.add(rows.get(i));
        out.put("total",total);
        out.set("metrics",mapper.createObjectNode().put("total",total).put("armament",armament).put("communications",communications).put("other",other)
            .put("withAlerts",withAlerts).put("withIssue",withIssue).put("damaged",damaged).put("missing",missing)
            .put("available",available).put("assigned",assigned).put("inTransit",inTransit).put("unavailable",unavailable));
        // Diagnóstico para perfiles de todo el país: activos en puesto cuyo positionReference no es un código de Puesto de Comando.
        if(scope.countryWide()||scope.monitorWide()){
            Set<String> codes=new HashSet<>();for(Object c:em.createNativeQuery("select code from post where instance_country_id=:t").setParameter("t",tenant.instanceCountryId()).getResultList())codes.add(postKey(Objects.toString(c,"")));
            long unmatched=snapshot.items().stream().filter(a->"POSITION".equals(txt(a,"holderType"))&&!codes.contains(postKey(txt(a,"positionReference")))).count();
            out.put("unmatchedPositions",unmatched);
        }
        return out;
    }

    @GET @Path("/assets/{id}")
    public ObjectNode asset(@PathParam("id") UUID id,@QueryParam("page") @DefaultValue("0") int page,@QueryParam("size") @DefaultValue("20") int size){
        page(page);size(size);
        JsonNode doc;
        try{doc=rrmmAssets.detail(id).orElseThrow(NotFoundException::new);}
        catch(com.cajamarca.sgi.comando.interconnections.InterconnectionException e){throw rrmmUnavailable(e);}
        JsonNode control=doc.path("control"),summary=control.path("asset"),full=doc.path("asset");
        Set<UUID> allowed=companies();if(allowed.isEmpty())throw new NotFoundException();
        PostRow p="POSITION".equals(txt(summary,"holderType"))?postsByCode(allowed).get(postKey(txt(summary,"positionReference"))):null;
        if(p==null)throw new NotFoundException();
        UUID postId=UUID.fromString(p.postId());String code=txt(summary,"assetCode");
        ObjectNode out=envelope(page,size);
        out.set("item",assetRow(summary,p,localReliefs(allowed,postId).get(p.postId()+"|"+postKey(code))));
        ArrayNode alerts=out.putArray("alerts");
        for(JsonNode a:control.path("alerts")){ObjectNode n=alerts.addObject();for(String f:new String[]{"id","alertType","severity","sourceSystem","description","status","createdAt","resolvedAt","resolutionNote"})n.put(f,txt(a,f));}
        ArrayNode movements=out.putArray("movements");
        for(JsonNode m:control.path("movements")){ObjectNode n=movements.addObject();for(String f:new String[]{"id","code","movementType","status","occurredAt","movementReason","notes"})n.put(f,txt(m,f));
            n.put("origin",endpoint(txt(m,"originType"),txt(m,"originReference"),txt(m,"originWarehouseName")));
            n.put("destination",endpoint(txt(m,"destinationType"),txt(m,"destinationReference"),txt(m,"destinationWarehouseName")));}
        // Documentos agrupados por requisito (tipos de CAT-01); RRMM aún no publica la descarga del archivo.
        ArrayNode documents=out.putArray("documents");Map<String,ArrayNode> files=new LinkedHashMap<>();
        for(JsonNode r:full.path("documentRequirements")){ObjectNode n=documents.addObject();for(String f:new String[]{"id","code","name","description","documentType"})n.put(f,txt(r,f));
            n.put("requiresExpiryDate",r.path("requiresExpiryDate").asBoolean(false));files.put(Objects.toString(txt(r,"id"),""),n.putArray("files"));}
        for(JsonNode d:full.path("documents")){ArrayNode target=files.get(Objects.toString(txt(d,"requirementId"),""));
            if(target==null){ObjectNode n=documents.addObject();n.put("id",txt(d,"requirementId"));n.putNull("code");n.put("name",txt(d,"requirementName"));n.putNull("description");n.put("documentType",txt(d,"documentType"));n.put("requiresExpiryDate",false);target=n.putArray("files");files.put(Objects.toString(txt(d,"requirementId"),""),target);}
            ObjectNode n=target.addObject();for(String f:new String[]{"id","label","originalFilename","expiryDate","createdAt"})n.put(f,txt(d,f));n.put("active",d.path("active").asBoolean(true));}
        ObjectNode odometer=out.putObject("odometer");odometer.put("hasOdometer",full.path("hasOdometer").asBoolean(false));
        for(String f:new String[]{"initialOdometerKm","currentOdometerKm","odometerUpdatedAt","odometerSourceSystem"}){JsonNode v=full.get(f);if(v==null||v.isNull())odometer.putNull(f);else odometer.set(f,v);}
        odometer.set("events",withoutPersonalIds(control.path("odometerEvents")));
        out.set("statusHistory",withoutPersonalIds(doc.path("statusHistory")));
        reliefHistory(postId,code,page,size,out);
        return out;
    }
    /** Origen/destino legible de un movimiento. Las referencias de persona (cédulas) no se muestran. */
    private static String endpoint(String type,String reference,String warehouse){
        if(type==null)return null;
        return switch(type){case "WAREHOUSE"->warehouse!=null?warehouse:reference!=null?"Bodega "+reference:"Bodega";case "POSITION"->reference!=null?"Puesto · "+reference:"Puesto";
            case "PERSON"->"Persona";case "WITHOUT_PO"->"Ingreso sin orden de compra";default->reference!=null?type+" · "+reference:type;};
    }
    private JsonNode withoutPersonalIds(JsonNode list){
        ArrayNode out=mapper.createArrayNode();if(list==null||!list.isArray())return out;
        for(JsonNode e:list){if(!e.isObject()){out.add(e);continue;}ObjectNode copy=((ObjectNode)e).deepCopy();
            copy.remove(List.of("personReference","reporterReference","changedByReference","userReference","identification"));out.add(copy);}
        return out;
    }
}
