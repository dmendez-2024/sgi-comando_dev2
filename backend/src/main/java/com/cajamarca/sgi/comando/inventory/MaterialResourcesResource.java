package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.territory.UserOperationalScope;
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

/** Local operational inventory. Never fetches RRMM or broadens an explicit COMPANY grant. */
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
        .put("fungible",number(row[2])).put("lotted",number(row[3])).put("novelties",number(row[4])).put("unverified",number(row[5]));}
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
        out.put("total",0);out.set("metrics",metrics(new Object[]{0,0,0,0,0,0}));if(allowed.isEmpty())return out;
        StringBuilder where=new StringBuilder(" where true");Map<String,Object> params=new LinkedHashMap<>();
        if(type!=null){where.append(" and record_type=:type");params.put("type",type);}
        if(search!=null&&!search.isBlank()){where.append(" and (strpos(lower(code),:search)>0 or strpos(lower(description),:search)>0 or strpos(lower(coalesce(serial_number,'')),:search)>0 or strpos(lower(coalesce(lot_code,'')),:search)>0)");params.put("search",search.trim().toLowerCase(Locale.ROOT));}
        if(condition!=null){if("NOVELTY".equals(condition))where.append(" and observed_condition is not null and observed_condition<>'GOOD'");
            else if("UNVERIFIED".equals(condition))where.append(" and record_type='IDENTIFIED' and observed_condition is null");
            else {where.append(" and observed_condition=:condition");params.put("condition",condition);}}
        UUID[] values={company,client,point,post};String[] names={"company_id","client_id","point_id","post_id"};
        for(int i=0;i<values.length;i++)if(values[i]!=null){where.append(" and "+names[i]+"=:"+names[i]);params.put(names[i],values[i]);}
        Query counts=query(DATA+"select count(*),count(*) filter(where record_type='IDENTIFIED'),count(*) filter(where record_type='FUNGIBLE'),count(*) filter(where record_type='LOTTED'),count(*) filter(where observed_condition is not null and observed_condition<>'GOOD'),count(*) filter(where record_type='IDENTIFIED' and observed_condition is null) from data"+where,allowed);
        params.forEach(counts::setParameter);Object[] totals=(Object[])counts.getSingleResult();out.put("total",number(totals[0]));out.set("metrics",metrics(totals));
        Query rows=query(DATA+"select * from data"+where+" order by code,post_id,id",allowed);params.forEach(rows::setParameter);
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
        ObjectNode material=item((Object[])rows.getFirst());ObjectNode out=envelope(page,size);out.set("item",material);ArrayNode reports=out.putArray("reports");out.put("total",0);
        if(!"IDENTIFIED".equals(material.path("recordType").asText()))return out;
        UUID post=UUID.fromString(material.path("postId").asText());String code=material.path("code").asText();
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
        }return out;
    }
}
