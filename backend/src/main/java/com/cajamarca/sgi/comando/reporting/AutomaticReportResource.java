package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.time.*;
import java.util.*;

/** Read-only library: generation is exclusively scheduled, never driven by a browser download. */
@Path("/api/reports/operational") @Authenticated @Produces(MediaType.APPLICATION_JSON)
public class AutomaticReportResource {
    @Inject ReportingAccess access;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject ReportingSource source;

    @GET @Path("/options") @Transactional
    public ObjectNode options() {
        access.requireRole();ObjectNode out=mapper.createObjectNode().put("national",access.national());
        Set<UUID> allowed=access.companies();ArrayNode companies=out.putArray("companies");
        source.companies().stream().filter(c->access.national()||allowed.contains(c.id))
            .forEach(c->companies.addObject().put("id",c.id.toString()).put("name",c.name));
        return out;
    }
    @GET @Transactional
    @SuppressWarnings("unchecked")
    public ObjectNode list(@QueryParam("from") String from,@QueryParam("to") String to,@QueryParam("type") String type,
            @QueryParam("scope") String scope,@QueryParam("companyId") UUID company,@QueryParam("status") String status,
            @QueryParam("history") @DefaultValue("false") boolean history,@QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("version") Integer version,@QueryParam("frequency") String frequency) {
        access.requireRole();LocalDate end=date(to,LocalDate.now(ReportingPeriod.ZONE)),start=date(from,end.minusDays(29));
        if(start.isAfter(end)||start.plusDays(366).isBefore(end)||page<0||page>10000||version!=null&&version<1)throw new BadRequestException("Rango o paginación inválidos");
        if(frequency!=null&&!Set.of("SHIFT","WEEK").contains(frequency)||type!=null&&!Set.of("DAY","NIGHT","WEEK").contains(type)||scope!=null&&!Set.of("NATIONAL","COMPANY").contains(scope)
            ||status!=null&&!Set.of("PENDING","GENERATING","AVAILABLE","INCOMPLETE","FAILED","REPLACED").contains(status))throw new BadRequestException("Filtro inválido");
        ObjectNode out=mapper.createObjectNode();ArrayNode items=out.putArray("items");
        Set<UUID> allowed=access.companies();if(!access.national()&&(allowed.isEmpty()||"NATIONAL".equals(scope)||company!=null&&!allowed.contains(company)))return out.put("hasMore",false);
        String sql="""
            select j.id,j.report_code,j.company_id,c.name,j.operational_date,j.shift_type,j.scheduled_at,
                coalesce(r.status,j.status),j.last_error,r.id,r.report_version,r.generated_at,r.pdf_sha256,r.snapshot_json
            from automatic_report_job j left join company c on c.id=j.company_id and c.instance_country_id=j.instance_country_id
            left join automatic_report r on r.job_id=j.id and r.instance_country_id=j.instance_country_id
            """;
        if(!history&&version==null)sql+=" and r.report_version=(select max(v.report_version) from automatic_report v where v.job_id=j.id) ";
        sql+=" where j.instance_country_id=:tenant and j.operational_date between :from and :to ";
        if(!access.national())sql+=" and j.company_id in (:allowed) ";
        if(type!=null)sql+=" and j.shift_type=:type ";
        if(frequency!=null)sql+="WEEK".equals(frequency)?" and j.shift_type='WEEK' ":" and j.shift_type<>'WEEK' ";
        if(company!=null)sql+=" and j.company_id=:company ";
        if(scope!=null)sql+="NATIONAL".equals(scope)?" and j.company_id is null ":" and j.company_id is not null ";
        if(status!=null)sql+=" and coalesce(r.status,j.status)=:status ";
        if(version!=null)sql+=" and r.report_version=:version ";
        sql+=" order by j.operational_date desc,j.shift_type,j.report_code,c.name,r.report_version desc,j.id ";
        var query=em.createNativeQuery(sql).setParameter("tenant",tenant.instanceCountryId()).setParameter("from",start).setParameter("to",end);
        if(!access.national())query.setParameter("allowed",allowed);
        if(type!=null)query.setParameter("type",type);if(company!=null)query.setParameter("company",company);
        if(status!=null)query.setParameter("status",status);if(version!=null)query.setParameter("version",version);
        List<Object[]> rows=query.setFirstResult(page*50).setMaxResults(51).getResultList();
        out.put("hasMore",rows.size()>50);
        for(Object[] r:rows.stream().limit(50).toList()) {
            ObjectNode item=items.addObject().put("jobId",r[0].toString()).put("reportCode",r[1].toString()).put("companyId",str(r[2]))
                .put("scopeLabel",r[3]==null?"NACIONAL":r[3].toString()).put("operationalDate",r[4].toString()).put("shiftType",r[5].toString())
                .put("scheduledAt",ReportingSource.local(ReportingSource.instant(r[6]))).put("status",r[7].toString()).put("reason",str(r[8]))
                .put("id",str(r[9])).put("reportVersion",r[10]==null?null:((Number)r[10]).intValue()).put("generatedAt",r[11]==null?null:ReportingSource.local(ReportingSource.instant(r[11])))
                .put("pdfSha256",str(r[12]));
            if(r[13]!=null){JsonNode s=read(r[13].toString());item.set("ndo",s.path("ndo").path("value"));item.set("reasons",s.path("reasons"));}
        }
        return out;
    }
    @GET @Path("/{id}") @Transactional
    public JsonNode detail(@PathParam("id") UUID id){return read(authorized(id).snapshotJson);}

    @GET @Path("/{id}/pdf") @Produces("application/pdf") @Transactional
    public Response pdf(@PathParam("id") UUID id,@QueryParam("download") @DefaultValue("false") boolean download) {
        AutomaticReport r=authorized(id);
        return Response.ok(r.pdfBytes,"application/pdf")
            .header(HttpHeaders.CONTENT_DISPOSITION,(download?"attachment":"inline")+"; filename=\"SGI-REP-"+id+"-v"+r.reportVersion+".pdf\"")
            .header(HttpHeaders.CACHE_CONTROL,"private, no-store").header("X-Content-Type-Options","nosniff").header("X-PDF-SHA256",r.pdfSha256).build();
    }
    private AutomaticReport authorized(UUID id) {
        access.requireRole();AutomaticReport r=AutomaticReport.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();
        if(r==null)throw new NotFoundException();
        AutomaticReportJob job=AutomaticReportJob.findById(r.jobId);
        if(job==null||!tenant.instanceCountryId().equals(job.instanceCountryId)||!access.allows(job.companyId))throw new NotFoundException();
        return r;
    }
    private JsonNode read(String json){try{return mapper.readTree(json);}catch(java.io.IOException e){throw new IllegalStateException("Invalid stored snapshot",e);}}
    private static String str(Object v){return v==null?null:v.toString();}
    private static LocalDate date(String value,LocalDate fallback){try{return value==null||value.isBlank()?fallback:LocalDate.parse(value);}catch(java.time.format.DateTimeParseException e){throw new BadRequestException("Fecha inválida; use aaaa-mm-dd");}}
}
