package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.*;
import jakarta.transaction.Transactional;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class AutomaticReportingService {
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @ConfigProperty(name="sgi.reporting.corporate-logo-path") Optional<String> corporateLogoPath;
    @ConfigProperty(name="sgi.reporting.catchup-days",defaultValue="2") int catchupDays;

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void enqueue(Instant now) {
        LocalDate today=now.atZone(ReportingPeriod.ZONE).toLocalDate();
        List<Company> companies=source.companies();
        for(LocalDate day=today.minusDays(Math.max(0,Math.min(catchupDays,30)));!day.isAfter(today);day=day.plusDays(1)) {
            for(String type:List.of("NIGHT","DAY")) {
                ReportingPeriod p=new ReportingPeriod(day,type);if(p.scheduledAt().isAfter(now))continue;
                insert(p,"REP-T-NAC",null,now);
                for(Company c:companies)insert(p,"REP-T-CIA",c.id,now);
            }
            if(day.getDayOfWeek()==DayOfWeek.MONDAY) {
                ReportingPeriod week=new ReportingPeriod(day.minusWeeks(1),"WEEK");
                if(!week.scheduledAt().isAfter(now))insert(week,"REP-S-NAC",null,now);
            }
        }
    }
    private void insert(ReportingPeriod p,String code,UUID company,Instant now) {
        em.createNativeQuery("""
            insert into automatic_report_job(id,instance_country_id,report_code,company_id,scope_key,operational_date,
                shift_type,scheduled_at,status,next_attempt_at,created_at,updated_at)
            values (:id,:tenant,:code,:company,:scope,:day,:type,:scheduled,'PENDING',:now,:now,:now)
            on conflict(instance_country_id,report_code,scope_key,operational_date,shift_type) do nothing
            """).setParameter("id",UUID.randomUUID()).setParameter("tenant",tenant.instanceCountryId()).setParameter("code",code)
            .setParameter("company",company).setParameter("scope",company==null?"NATIONAL":company.toString()).setParameter("day",p.date())
            .setParameter("type",p.type()).setParameter("scheduled",p.scheduledAt()).setParameter("now",now).executeUpdate();
    }
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public List<UUID> due(Instant now) {
        return AutomaticReportJob.<AutomaticReportJob>find("instanceCountryId=?1 and status<>'AVAILABLE' and nextAttemptAt<=?2 order by scheduledAt,reportCode",tenant.instanceCountryId(),now)
            .page(0,32).list().stream().map(j->j.id).toList();
    }
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void generate(UUID jobId,Instant now) {
        em.createNativeQuery("set transaction isolation level repeatable read").executeUpdate();
        AutomaticReportJob job=em.find(AutomaticReportJob.class,jobId,LockModeType.PESSIMISTIC_WRITE,Map.of("jakarta.persistence.lock.timeout",0));
        if(job==null||!job.instanceCountryId.equals(tenant.instanceCountryId())||"AVAILABLE".equals(job.status)||job.nextAttemptAt.isAfter(now))return;
        job.attempts++;job.nextAttemptAt=now.plus(Duration.ofMinutes(15));job.status="GENERATING";
        if("WEEK".equals(job.shiftType)&&!lastNightAvailable(job)) {
            job.status="PENDING";job.lastError="DEPENDENCIA_NOCTURNO: esperando consolidación completa y publicación de los ocho informes del domingo→lunes";return;
        }
        ReportingPeriod period=new ReportingPeriod(job.operationalDate,job.shiftType);
        ObjectNode snapshot=source.capture(period,job.companyId,now);
        if(snapshot.path("simulated").asBoolean(false))throw new IllegalStateException("Simulated snapshots cannot be published by the production scheduler");
        snapshot.put("reportCode",job.reportCode).put("scopeLabel",job.companyId==null?"NACIONAL":snapshot.path("companies").path(0).path("name").asText("ND"));
        enrich(snapshot,period,job.companyId);
        byte[] logo=corporateLogo();
        if(logo==null){((ArrayNode)snapshot.path("reasons")).add("LOGO_PENDIENTE: falta el activo corporativo oficial Cajamarca; no se sustituye por una marca inventada");snapshot.put("status","INCOMPLETE");}
        AutomaticReport previous=AutomaticReport.find("jobId=?1 order by reportVersion desc",job.id).firstResult();
        // Mientras siga INCOMPLETE a ambos lados, los hechos de un turno ya cerrado pueden seguir moviéndose en origen
        // (p.ej. M01 recalculado contra shift_occurrence en vivo) sin que cambie ninguna conclusión reportable; versionar
        // en cada reintento infla attempts/almacenamiento sin fin. Solo se compara la huella completa cuando el reporte
        // está o estuvo AVAILABLE (ahí sí es una corrección real sobre un informe publicado, y debe versionar siempre).
        boolean stable="INCOMPLETE".equals(snapshot.path("status").asText())&&(previous==null||!"AVAILABLE".equals(previous.status));
        ObjectNode fingerprint=stable?stabilityFingerprint(snapshot):snapshot.deepCopy();
        if(!stable)fingerprint.remove("dataCutoffAt");
        String digest=sha(fingerprint.toString().getBytes(StandardCharsets.UTF_8));
        if(previous!=null&&digest.equals(previous.sourceSha256)) {job.status=previous.status;job.lastError="INCOMPLETE".equals(job.status)?"Persisten los pendientes del snapshot vigente":null;return;}
        AutomaticReport report=new AutomaticReport();report.id=UUID.randomUUID();report.instanceCountryId=job.instanceCountryId;report.jobId=job.id;
        report.reportVersion=previous==null?1:previous.reportVersion+1;report.calculationSnapshotId=UUID.randomUUID();report.generatedAt=now;
        report.sourceSha256=digest;report.status=snapshot.path("status").asText();
        snapshot.put("reportVersion",report.reportVersion).put("calculationSnapshotId",report.calculationSnapshotId.toString()).put("generatedAt",ReportingSource.local(now));
        report.pdfBytes=OperationalReportPdf.render(snapshot,logo);report.pdfSha256=sha(report.pdfBytes);report.snapshotJson=snapshot.toString();
        if(previous!=null)previous.status="REPLACED";
        report.persist();job.status=report.status;job.lastError="INCOMPLETE".equals(report.status)?"Fuentes o definiciones pendientes; consultar motivos de integridad":null;
    }
    /**
     * Huella reducida para un informe que sigue INCOMPLETE: solo lo que distingue una conclusión reportable distinta
     * (estado operacional, motivos de integridad, estado del logo, versión de plantilla/algoritmo). Deliberadamente
     * excluye D01…D10, NDO y cobertura/consignas: su deriva numérica mientras falta la misma fuente no es un cambio real.
     */
    private ObjectNode stabilityFingerprint(ObjectNode snapshot) {
        ObjectNode out=mapper.createObjectNode();
        out.put("templateVersion",snapshot.path("templateVersion").asText(null)).put("ndoVersion",snapshot.path("ndoVersion").asText(null));
        out.put("countryCode",snapshot.path("countryCode").asText(null)).put("status",snapshot.path("status").asText(null));
        ArrayNode reasons=out.putArray("reasons");snapshot.path("reasons").forEach(reasons::add);
        ArrayNode companies=out.putArray("companies");
        for(JsonNode c:snapshot.path("companies")) {
            ObjectNode cc=companies.addObject().put("id",c.path("id").asText(null)).put("operationStatus",c.path("operationStatus").asText(null))
                .put("logoStatus",c.path("logoStatus").asText(null)).put("logoVersion",c.path("logoVersion").asText(null));
            ArrayNode integrity=cc.putArray("integrityReasons");c.path("integrityReasons").forEach(integrity::add);
        }
        return out;
    }
    private boolean lastNightAvailable(AutomaticReportJob weekly) {
        List<AutomaticReportJob> jobs=AutomaticReportJob.list("instanceCountryId=?1 and operationalDate=?2 and shiftType='NIGHT'",weekly.instanceCountryId,weekly.operationalDate.plusDays(6));
        return jobs.size()==8&&jobs.stream().allMatch(j->"AVAILABLE".equals(j.status));
    }
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void failed(UUID id,Instant now) {
        AutomaticReportJob job=em.find(AutomaticReportJob.class,id,LockModeType.PESSIMISTIC_WRITE);if(job==null||"AVAILABLE".equals(job.status))return;
        job.status="FAILED";job.nextAttemptAt=now.plus(Duration.ofMinutes(15));job.lastError="Error de generación; revisar el registro técnico del servidor";
    }
    private byte[] corporateLogo() {
        if(corporateLogoPath.isEmpty()||corporateLogoPath.get().isBlank())return null;
        try{byte[] bytes=Files.readAllBytes(Path.of(corporateLogoPath.get()));return javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes))==null?null:bytes;}
        catch(java.io.IOException|java.nio.file.InvalidPathException e){return null;}
    }
    private void enrich(ObjectNode snapshot,ReportingPeriod period,UUID companyId) {
        snapshot.put("pm14From",period.date().minusDays(14).toString()).put("pm14To",period.date().minusDays(1).toString());
        for(JsonNode c:snapshot.path("companies"))for(String type:ReportingSource.types(period))
            addHistory((ArrayNode)c.path("byType").path(type).path("metrics"),UUID.fromString(c.path("id").asText()),period.date(),type);
        ObjectNode metrics=snapshot.putObject("metrics");
        for(String type:ReportingSource.types(period)) {
            ArrayNode rows=metrics.putArray(type);
            for(int i=0;i<10;i++) {
                ObjectNode metric=consolidate(mapper,snapshot.path("companies"),type,i,"WEEK".equals(period.type()));
                if(i==8) {
                    ObjectNode components=metric.putObject("components");
                    for(String field:List.of("FHT","Disponible","Exceso")) {
                        double component=0;boolean known=snapshot.path("companies").size()>0;
                        for(JsonNode c:snapshot.path("companies")){JsonNode n=c.path("byType").path(type).path("metrics").path(i).path("components").path(field);known&=n.isNumber();component+=n.asDouble();}
                        components.put(field,known?component:null);
                    }
                }
                rows.add(metric);
            }
            addHistory(rows,companyId,period.date(),type);
        }
        // Recompute totals only when every contributing source has a known numerator and denominator.
        ObjectNode totals=snapshot.putObject("totals");
        totals.set("coverage",ReportingCalculations.total(mapper,snapshot.path("companies"),"coverage",ReportingSource.COVERAGE));
        totals.set("consignments",ReportingCalculations.total(mapper,snapshot.path("companies"),"consignments",ReportingSource.CONSIGNMENTS));
        ArrayNode sorted=mapper.createArrayNode();List<JsonNode> list=new ArrayList<>();snapshot.path("companies").forEach(list::add);
        list.sort(Comparator.<JsonNode,Double>comparing(c->number(c.path("ndo").path("value")),Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(c->number(c.path("ndo").path("dimensions").path(0).path("rate")),Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(c->number(c.path("ndo").path("dimensions").path(6).path("x")),Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(c->c.path("name").asText()));
        int rank=0;for(JsonNode c:list){if(c.path("ndo").path("value").isNumber())((ObjectNode)c).put("position",++rank);else((ObjectNode)c).putNull("position");sorted.add(c);}snapshot.set("companies",sorted);
    }
    private static final List<String> AUXILIARY_COUNTS=List.of("openAtCutoff","pointsEvaluated","pointsUnfulfilled","ausenciaDefinitiva");
    /**
     * Tarjeta Dxx del ámbito del informe. Los índices (RATIO) se recalculan desde Σnumerador/Σdenominador; nunca se
     * suman ni promedian porcentajes de compañía (§4.1.2, §4 pág. 3 regla 10). En un consolidado de varias compañías
     * tampoco puede sobrevivir el numerador/denominador ni los recuentos auxiliares de la primera compañía copiada:
     * se suman si todas las compañías contribuyentes los conocen y quedan ND en caso contrario.
     */
    static ObjectNode consolidate(ObjectMapper mapper,JsonNode companies,String type,int i,boolean week) {
        ObjectNode metric=null;double sum=0,numerator=0,denominator=0;boolean valid=true,numeratorKnown=true,denominatorKnown=true;int contributors=0;
        Map<String,Double> auxiliary=new LinkedHashMap<>();Set<String> auxiliaryUnknown=new HashSet<>();
        for(JsonNode c:companies) {
            JsonNode m=c.path("byType").path(type).path("metrics").path(i);
            if(metric==null)metric=m.deepCopy();
            if("SIN OPERACIÓN".equals(c.path("operationStatus").asText()))continue;
            contributors++;
            if(!m.path("value").isNumber()&&!(m.path("denominator").isNumber()&&m.path("denominator").asDouble()==0))valid=false;
            numeratorKnown&=m.path("numerator").isNumber();denominatorKnown&=m.path("denominator").isNumber();
            sum+=m.path("value").asDouble();numerator+=m.path("numerator").asDouble();denominator+=m.path("denominator").asDouble();
            for(String field:AUXILIARY_COUNTS) {
                if(m.path(field).isNumber())auxiliary.merge(field,m.path(field).asDouble(),Double::sum);else auxiliaryUnknown.add(field);
            }
        }
        if(metric==null) {metric=mapper.createObjectNode().put("id","D%02d".formatted(i+1)).put("label",ReportingSource.LABELS[i]);valid=false;}
        metric.remove("evidence");
        boolean consolidated=companies.size()>1;
        if(!valid||contributors==0) {
            metric.putNull("value").putNull("meanPerShift");
            if(consolidated)metric.putNull("numerator").putNull("denominator");
        }
        else if("RATIO".equals(metric.path("aggregation").asText()))metric.put("value",ReportingMath.percent(numerator,denominator)).put("numerator",numerator).put("denominator",denominator);
        else {
            metric.put("value",sum);
            if("FLOW".equals(metric.path("aggregation").asText()))metric.put("meanPerShift",sum/(week?7d:1d));else metric.putNull("meanPerShift");
            if(consolidated)metric.put("numerator",numeratorKnown?numerator:null).put("denominator",denominatorKnown?denominator:null);
        }
        if(consolidated) {
            for(String field:AUXILIARY_COUNTS) {
                if(!metric.has(field)&&!auxiliary.containsKey(field))continue;
                if(contributors>0&&auxiliary.containsKey(field)&&!auxiliaryUnknown.contains(field))metric.put(field,auxiliary.get(field));else metric.putNull(field);
            }
            if(metric.has("pointsUnfulfilledPct")||auxiliary.containsKey("pointsEvaluated")) {
                JsonNode evaluated=metric.path("pointsEvaluated"),unfulfilled=metric.path("pointsUnfulfilled");
                metric.put("pointsUnfulfilledPct",evaluated.isNumber()&&unfulfilled.isNumber()?ReportingMath.percent(unfulfilled.asDouble(),evaluated.asDouble()):null);
            }
        }
        return metric;
    }
    private void addHistory(ArrayNode metrics,UUID company,LocalDate before,String type) {
        String scopeKey=company==null?"NATIONAL":company.toString();
        List<?> rows=em.createNativeQuery("""
                select j.operational_date,r.snapshot_json from automatic_report r join automatic_report_job j on j.id=r.job_id
                where j.instance_country_id=:tenant and j.scope_key=:scope and j.shift_type=:type
                  and j.operational_date<:before and r.status<>'REPLACED'
                  and r.report_version=(select max(previous.report_version) from automatic_report previous where previous.job_id=r.job_id)
                order by j.operational_date desc,r.generated_at desc
                """)
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("scope",scopeKey).setParameter("type",type)
                .setParameter("before",before).setMaxResults(366).getResultList();
        List<ObjectNode> history=new ArrayList<>();
        for(Object result:rows) {
            Object[] row=(Object[])result;
            try{history.add((ObjectNode)mapper.readTree(row[1].toString()));}
            catch(java.io.IOException e){throw new IllegalStateException("Invalid persisted report snapshot",e);}
        }
        for(int i=0;i<metrics.size();i++) {
            ObjectNode metric=(ObjectNode)metrics.get(i);List<Double> values=new ArrayList<>();double n=0,d=0;
            boolean ratio="RATIO".equals(metric.path("aggregation").asText());
            for(ObjectNode h:history) {
                JsonNode previous=h.path("metrics").path(type).path(i);
                if (!previous.path("value").isNumber()) continue;
                if (ratio&&(!previous.path("numerator").isNumber()||!previous.path("denominator").isNumber()||previous.path("denominator").asDouble()<=0)) continue;
                values.add(previous.path("value").asDouble());
                if (ratio) {n+=previous.path("numerator").asDouble();d+=previous.path("denominator").asDouble();}
                if (values.size()==14) break;
            }
            metric.put("pm14Valid",values.size());
            Double pm=ReportingMath.pm14(values);
            if(ratio)pm=pm!=null?ReportingMath.percent(n,d):null;
            metric.put("pm14",pm);
        }
    }
    static Double number(JsonNode v){return v.isNumber()?v.doubleValue():null;}
    public static String sha(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
}
