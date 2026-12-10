package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;

/** Local source adapter. Unconfirmed business contracts remain ND, never inferred from a UI label. */
@ApplicationScoped
public class ReportingSource {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject jakarta.enterprise.inject.Instance<ReportingEvidenceProvider> evidenceProviders;
    @Inject ReportingConsignmentSource consignmentSource;
    static final String[] LABELS={"Puntos sin cobertura","Puntos sin cobertura idónea - Índice de Desempeño",
        "Puntos sin cobertura idónea - Índice de Compatibilidad","Faltos registrados","Relevos tardíos",
        "Incumplimiento de consignas","Incidentes críticos abiertos","Incumplimiento de ruta de supervisión",
        "Factor hombre","Rotación de personal"};
    static final String[] COVERAGE={"Faltos","Faltos (%)","Puestos sin cobertura","Puestos sin cobertura (%)",
        "Puestos con faltos relevados","Puestos con faltos relevados (%)","Tiempo promedio de relevo de faltos","Tiempo máximo","Tiempo mínimo"};
    static final String[] CONSIGNMENTS={"Consignas proyectadas","Consignas no ejecutadas","No ejecutadas (%)","Consignas ejecutadas","Ejecutadas (%)",
        "Evaluadas por VISINT","Evaluadas VISINT (%)","Rechazadas por VISINT","Rechazadas VISINT (%)",
        "Evaluadas por COMANDO","Evaluadas COMANDO (%)","Rechazadas por COMANDO","Rechazadas COMANDO (%)","Sanciones SGI","Sanciones SGI (%)"};

    public List<Company> companies() {
        // CORE's business type is authoritative. No fixed database UUIDs or display-name lookup.
        return Company.<Company>list("instanceCountryId=?1 and companyType='SECURITY' order by name",tenant.instanceCountryId());
    }

    public ObjectNode capture(ReportingPeriod period, UUID companyId, Instant cutoff) {
        ObjectNode out=mapper.createObjectNode();
        out.put("templateVersion","SGI-REP-001-v2.1").put("ndoVersion",ReportingMath.VERSION)
            .put("operationalDate",period.date().toString()).put("shiftType",period.type())
            .put("scheduledAt",local(period.scheduledAt())).put("dataCutoffAt",local(cutoff));
        Object country=em.createNativeQuery("select country_iso_alpha2 from instance_country_context where singleton_key=1").getSingleResult();
        out.put("countryCode",country==null?"ND":country.toString());
        ArrayNode companies=out.putArray("companies"), reasons=out.putArray("reasons");
        List<Company> catalog=companies();
        if(companyId==null&&catalog.size()!=7)reasons.add("CATALOGO_INCOMPLETO: se requieren las siete compañías operativas de CORE; encontradas "+catalog.size());
        Instant start=null,end=null;
        for(Company c:catalog) {
            if(companyId!=null&&!companyId.equals(c.id))continue;
            ObjectNode row=companies.addObject().put("id",c.id.toString()).put("name",c.name).put("code",c.code);
            ArrayNode integrityReasons=row.putArray("integrityReasons");
            boolean usableLogo=usableLogo(c.logoDataUrl);
            row.put("logoDataUrl",usableLogo?c.logoDataUrl:null).put("logoVersion",c.sourceVersion);
            row.put("logoStatus",usableLogo?"AVAILABLE":"LOGO_PENDIENTE");
            List<Shift> shifts=shifts(c.id,period);
            for(Shift s:shifts) {if(start==null||s.start.isBefore(start))start=s.start;if(end==null||s.end.isAfter(end))end=s.end;}
            boolean unknown=shifts.stream().anyMatch(s->s.type==null);
            boolean pending=shifts.stream().anyMatch(s->s.end.isAfter(cutoff));
            row.put("operationStatus",shifts.isEmpty()?"SIN OPERACIÓN":unknown?"TIPO_TURNO_PENDIENTE":pending?"PENDIENTE":"CERRADO");
            if (unknown) integrityReasons.add("TIPO_TURNO_PENDIENTE: existen turnos requeridos con un código no clasificado; los demás tipos se conservan con sus datos confirmados.");
            if (pending) integrityReasons.add("CIERRE_PENDIENTE: existen turnos requeridos cuyo fin es posterior al corte del informe.");
            row.put("requiredShifts",shifts.size());
            ArrayNode evidence=row.putArray("shiftEvidence");
            shifts.forEach(s->evidence.addObject().put("sourceEventId",s.id.toString()).put("shiftId",s.id.toString())
                .put("pointId",s.point.toString()).put("postId",s.post.toString()).put("startsAt",local(s.start)).put("endsAt",local(s.end)).put("shiftType",s.type));
            ObjectNode byType=row.putObject("byType");
            for(String type:types(period)) {
                List<Shift> selected=shifts.stream().filter(s->type.equals(s.type)).toList();
                ObjectNode values=byType.putObject(type);
                ArrayNode cards=values.putArray("metrics");
                for(int i=0;i<10;i++) {
                    ObjectNode metric=cards.addObject().put("id","D%02d".formatted(i+1)).put("label",LABELS[i]);
                    metric.putNull("value").putNull("numerator").putNull("denominator").putNull("meanPerShift");
                    metric.put("unit",Set.of(1,2,5,7,9).contains(i)?"%":i==8?"composición":"recuento");
                    metric.put("aggregation",i==6?"STOCK":Set.of(1,2,5,7,9).contains(i)?"RATIO":i==8?"COMPOSITION":"FLOW");
                    metric.put("reason","Contrato o fuente no confirmada para el período y corte solicitados");
                    metric.put("pm14Valid",0).putNull("pm14");
                    metric.put("pm14From",period.date().minusDays(14).toString()).put("pm14To",period.date().minusDays(1).toString());
                    if(i==8)metric.putObject("components").putNull("FHT").putNull("Disponible").putNull("Exceso");
                }
                if (selected.isEmpty()) {
                    setReason(cards,"No hay turnos requeridos clasificados como "+type+" para el período.");
                } else if (selected.stream().anyMatch(s->s.end.isAfter(cutoff))) {
                    setReason(cards,"El turno "+type+" sigue en curso al corte; las métricas definitivas se regenerarán tras su cierre.");
                } else {
                    // A pending or unclassified shift of the other type must not erase this closed type.
                    fillKnown(cards,selected,c.id,period,cutoff,type);
                }
            }
            ObjectNode coverage=row.putObject("coverage"); for(String label:COVERAGE)coverage.putNull(label);
            ObjectNode consignments=row.putObject("consignments");for(String label:CONSIGNMENTS)consignments.putNull(label);
            fillSanctions(consignments,c.id,period,cutoff);
            row.put("coverageReason","Pendiente contrato de ausencias confirmadas, intervalos efectivos y hito inicial de relevo (§13)");
            row.put("consignmentsReason","Sanciones tomadas de incident_sanction_employee; permanece pendiente la decisión definitiva VISINT/COMANDO (§13)");
            double minutes=shifts.stream().mapToDouble(s->Duration.between(s.start,s.end).toSeconds()/60d).sum();
            ObjectNode inputs=row.putObject("ndoInputs");
            for(int i=1;i<=10;i++)inputs.putObject("M%02d".formatted(i)).putNull("x").put("d",i==1?minutes:null).put("formallyNotApplicable",false);
            row.putNull("criticalGapAtLeast15Minutes");
            row.put("sourceContractVersion","LOCAL-SGI-REP-2.1.1");
        }
        out.put("periodStart",start==null?null:local(start)).put("periodEnd",end==null?null:local(end));
        for(ReportingEvidenceProvider provider:evidenceProviders)provider.contribute(out,period,cutoff);
        boolean complete=companies.size()>0&&reasons.isEmpty();
        List<String> missingNdo=new ArrayList<>(),missingConsignments=new ArrayList<>();
        for(JsonNode c:companies) {
            ObjectNode row=(ObjectNode)c;
            ReportingCalculations.coverage((ObjectNode)row.path("coverage"));
            ReportingCalculations.funnel((ObjectNode)row.path("consignments"));
            ReportingMath.Score score=ReportingCalculations.score(row);row.set("ndo",mapper.valueToTree(score));
            boolean ndoKnown=score.value()!=null;
            boolean consignmentsKnown=ReportingCalculations.consistentFunnel(row.path("consignments"));
            if (!ndoKnown) missingNdo.add(row.path("code").asText(row.path("name").asText()));
            if (!consignmentsKnown) missingConsignments.add(row.path("code").asText(row.path("name").asText()));
            complete &= ndoKnown&&consignmentsKnown&&"CERRADO".equals(row.path("operationStatus").asText());
            for(String type:types(period))for(JsonNode metric:row.path("byType").path(type).path("metrics")) {
                if("D09".equals(metric.path("id").asText())) {
                    for(String component:List.of("FHT","Disponible","Exceso"))complete&=metric.path("components").path(component).isNumber();
                } else complete&=metric.path("value").isNumber()||metric.path("denominator").isNumber()&&metric.path("denominator").asDouble()==0;
            }
            for(String label:COVERAGE)complete&=!row.path("coverage").path(label).isNull()&&!row.path("coverage").path(label).isMissingNode();
        }
        out.put("status",complete?"AVAILABLE":"INCOMPLETE");
        if(!complete) {
            if (!missingNdo.isEmpty()) reasons.add("NDO_NO_EVALUABLE: faltan hechos/exposiciones confirmados para M01…M10 en "+String.join(", ",missingNdo)+"; no se sustituyen por las tarjetas del dashboard");
            if (!missingConsignments.isEmpty()) reasons.add("CONSIGNAS_PENDIENTES: falta conciliar instancias exigibles o decisiones definitivas VISINT/COMANDO en "+String.join(", ",missingConsignments));
        }
        ObjectNode national=mapper.createObjectNode();ObjectNode nationalInputs=national.putObject("ndoInputs");
        boolean capKnown=true,cap=false;
        for(int i=1;i<=10;i++) {
            String id="M%02d".formatted(i);double x=0,d=0;boolean known=companies.size()>0,na=true;
            for(JsonNode c:companies) {JsonNode n=c.path("ndoInputs").path(id);known&=n.path("x").isNumber()&&n.path("d").isNumber();x+=n.path("x").asDouble();d+=n.path("d").asDouble();na&=n.path("formallyNotApplicable").asBoolean(false);}
            ObjectNode n=nationalInputs.putObject(id);n.put("x",known?x:null).put("d",known?d:null).put("formallyNotApplicable",na);
        }
        for(JsonNode c:companies){capKnown&=c.path("criticalGapAtLeast15Minutes").isBoolean();cap|=c.path("criticalGapAtLeast15Minutes").asBoolean(false);}
        national.put("criticalGapAtLeast15Minutes",capKnown?cap:null);
        national.put("operationStatus",companies.isEmpty()?"SIN OPERACIÓN":"CERRADO");
        out.set("ndo",companyId==null?mapper.valueToTree(ReportingCalculations.score(national)):companies.path(0).path("ndo"));
        return out;
    }

    record Shift(UUID id, UUID point, UUID post, Instant start, Instant end, String type) {}
    private static void setReason(ArrayNode cards,String reason) {
        for (JsonNode card:cards) ((ObjectNode)card).put("reason",reason);
    }
    @SuppressWarnings("unchecked")
    List<Shift> shifts(UUID company,ReportingPeriod p) {
        List<Object[]> rows=em.createNativeQuery("""
            select s.id,pt.id,po.id,s.starts_at,s.ends_at,s.shift_code
            from shift_occurrence s join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
            where s.instance_country_id=:tenant and pt.company_id=:company and s.required=true
              and (s.starts_at at time zone 'America/Guayaquil')::date>=:from
              and (s.starts_at at time zone 'America/Guayaquil')::date<:to order by s.starts_at,s.id
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("from",p.date()).setParameter("to",p.endDate()).getResultList();
        return rows.stream().map(r->new Shift((UUID)r[0],(UUID)r[1],(UUID)r[2],instant(r[3]),instant(r[4]),ReportingPeriod.shiftType((String)r[5])))
            .filter(s->"WEEK".equals(p.type())||s.type==null||p.type().equals(s.type)).toList();
    }

    @SuppressWarnings("unchecked")
    private void fillKnown(ArrayNode cards,List<Shift> shifts,UUID company,ReportingPeriod period,Instant cutoff,String type) {
        List<UUID> ids=shifts.stream().map(Shift::id).toList();
        // Snapshot raw assignment scores and relief identities; future reviews cannot rewrite this report.
        List<Object[]> assignments=em.createNativeQuery("""
            select a.id,pt.id,a.id_score,a.compatibility_index,po.tier,s.id
            from operational_assignment a join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
            where a.instance_country_id=:tenant and a.shift_occurrence_id in (:ids) and a.status<>'REMOVED'
            order by a.id
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",ids).getResultList();
        Set<UUID> evaluatedId=new HashSet<>(),gapId=new HashSet<>(),evaluatedIc=new HashSet<>(),gapIc=new HashSet<>();
        for(Object[] a:assignments){
            UUID point=(UUID)a[1];
            double minimum=switch(a[4]==null?"":a[4].toString().toUpperCase(Locale.ROOT)){case "IV"->9.5;case "III"->8.5;case "II"->7.5;default->6.5;};
            if(a[2]!=null){evaluatedId.add(point);if(((Number)a[2]).doubleValue()<minimum)gapId.add(point);}
            if(a[3]!=null){evaluatedIc.add(point);if(((Number)a[3]).doubleValue()<100)gapIc.add(point);}
        }
        ratio((ObjectNode)cards.get(1),gapId.size(),evaluatedId.size(),"/api/dashboard/suitability:idGapPct",assignments);
        ratio((ObjectNode)cards.get(2),gapIc.size(),evaluatedIc.size(),"/api/dashboard/suitability:icGapPct",assignments);
        List<UUID> requiredReliefShifts=requiredReliefShiftIds(ids);
        List<Object[]> reliefs=requiredReliefShifts.isEmpty()?List.of():em.createNativeQuery("""
            select r.id,r.planned_at,r.executed_at,r.shift_occurrence_id,s.ends_at from relief_event r
            left join shift_occurrence s on s.id=r.shift_occurrence_id and s.instance_country_id=r.instance_country_id
            where r.instance_country_id=:tenant and r.executed_at is not null and r.executed_at<=:cutoff
              and (r.shift_occurrence_id in (:ids) or r.shift_occurrence_id is null and exists
                  (select 1 from shift_occurrence s where s.id in (:ids) and s.instance_country_id=r.instance_country_id
                    and s.post_id=r.post_id and s.starts_at=r.planned_at)) order by r.id
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",requiredReliefShifts).setParameter("cutoff",cutoff).getResultList();
        long late=reliefs.stream().filter(r->r[2]!=null&&Duration.between(instant(r[4]==null?r[1]:r[4]),instant(r[2])).compareTo(Duration.ofMinutes(-10))>0).count();
        ObjectNode metric=(ObjectNode)cards.get(4);
        metric.put("value",late).put("numerator",late).put("denominator",requiredReliefShifts.size())
            .put("meanPerShift",late/("WEEK".equals(period.type())?7d:1d));
        metric.put("sourceId","/api/dashboard/metrics:lateReliefs").put("reason","Umbral operativo: el relevo debe ejecutarse hasta 10 minutos antes del fin de la asignación");
        metric.set("evidence",mapper.valueToTree(reliefs));
        fillCoverageCards(cards,shifts,cutoff,period);
        consignmentSource.fill((ObjectNode)cards.get(5),ids,cutoff);
        fillCriticalIncidents((ObjectNode)cards.get(6),company,cutoff);
        fillSupervision((ObjectNode)cards.get(7),company,period,type,cutoff);
        // D10 keeps the actual dashboard unit; the NDO's average-headcount denominator is not inferred.
        // Rotation has no approved DAY/NIGHT attribution; do not duplicate departures across both types.
    }

    @SuppressWarnings("unchecked")
    private List<UUID> requiredReliefShiftIds(List<UUID> shiftIds) {
        if (shiftIds.isEmpty()) return List.of();
        return em.createNativeQuery("""
            select distinct s.id
            from shift_occurrence s
            join operational_assignment a on a.shift_occurrence_id=s.id and a.instance_country_id=s.instance_country_id
              and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
            join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
              and ap.status in ('PUBLISHED','CLOSED')
            where s.instance_country_id=:tenant and s.id in (:ids)
              and exists (
                select 1 from shift_occurrence previous
                join operational_assignment previous_assignment on previous_assignment.shift_occurrence_id=previous.id
                  and previous_assignment.instance_country_id=previous.instance_country_id
                  and previous_assignment.status<>'REMOVED'
                  and coalesce(previous_assignment.actual_employee_id,previous_assignment.employee_id) is not null
                join assignment_plan previous_plan on previous_plan.id=previous_assignment.assignment_plan_id
                  and previous_plan.instance_country_id=previous_assignment.instance_country_id
                  and previous_plan.status in ('PUBLISHED','CLOSED')
                where previous.instance_country_id=s.instance_country_id and previous.post_id=s.post_id
                  and previous.ends_at=s.starts_at
                  and coalesce(previous_assignment.actual_employee_id,previous_assignment.employee_id)
                      <> coalesce(a.actual_employee_id,a.employee_id)
              )
            order by s.id
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",shiftIds).getResultList();
    }
    @SuppressWarnings("unchecked")
    private void fillCriticalIncidents(ObjectNode metric,UUID company,Instant cutoff) {
        List<Object[]> rows=em.createNativeQuery("""
            select r.id,r.severity,
              coalesce((select d.resulting_status from operator_operational_report_decision d
                where d.instance_country_id=r.instance_country_id and d.report_id=r.id and d.created_at<=:cutoff
                order by d.created_at desc,d.id desc limit 1),
                case when r.source in ('SGI_COMANDO','SGI_CCC') then 'CONFIRMED' else 'PENDING' end) as status_at_cutoff,
              r.occurred_at,r.source
            from operator_operational_report r
            join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
            where r.instance_country_id=:tenant and p.company_id=:company and r.report_type='INCIDENT'
              and upper(r.severity) in ('HIGH','CRITICAL') and r.created_at<=:cutoff and r.occurred_at<=:cutoff
              and coalesce((select d.resulting_status from operator_operational_report_decision d
                where d.instance_country_id=r.instance_country_id and d.report_id=r.id and d.created_at<=:cutoff
                order by d.created_at desc,d.id desc limit 1),
                case when r.source in ('SGI_COMANDO','SGI_CCC') then 'CONFIRMED' else 'PENDING' end)
                  in ('PENDING','CONFIRMED','APPROVED')
            order by r.id
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("cutoff",cutoff).getResultList();
        metric.put("value",rows.size()).put("numerator",rows.size()).put("unit","recuento").put("aggregation","STOCK")
            .put("sourceId","operator_operational_report + operator_operational_report_decision")
            .put("reason","Incidentes de criticidad alta/mayor o crítica que permanecían PENDING, CONFIRMED o APPROVED al corte");
        metric.set("evidence",mapper.valueToTree(rows));
    }
    private void fillSanctions(ObjectNode consignments,UUID company,ReportingPeriod period,Instant cutoff) {
        Instant from=period.date().atStartOfDay(ReportingPeriod.ZONE).toInstant();
        Instant to=period.endDate().atStartOfDay(ReportingPeriod.ZONE).toInstant();
        Instant effectiveTo=cutoff.isBefore(to)?cutoff:to;
        Number count=(Number)em.createNativeQuery("""
            select count(*) from incident_sanction_employee s
            join incident_notification i on i.id=s.incident_id and i.instance_country_id=s.instance_country_id
            where s.instance_country_id=:tenant and i.company_id=:company
              and s.created_at>=:from and s.created_at<:to
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("from",from).setParameter("to",effectiveTo).getSingleResult();
        consignments.put("Sanciones SGI",count.longValue());
        consignments.put("sanctionsSource","incident_sanction_employee");
    }
    @SuppressWarnings("unchecked")
    private void fillSupervision(ObjectNode metric,UUID company,ReportingPeriod period,String type,Instant cutoff) {
        List<Object[]> rows=em.createNativeQuery("""
            select s.id,s.shift_code,sr.id,count(distinct rp.point_id),count(distinct rp.point_id) filter(where exists(
              select 1 from supervisor_evaluation e join operational_assignment a on a.id=e.supervisor_assignment_id and a.instance_country_id=e.instance_country_id
              where e.instance_country_id=s.instance_country_id and a.shift_occurrence_id=s.id and a.status<>'REMOVED'
                and e.point_id=rp.point_id and e.status='COMPLETED' and e.created_at<=:cutoff and e.captured_at<=:cutoff))
            from shift_occurrence s join coordination_post cp on cp.id=s.coordination_post_id and cp.instance_country_id=s.instance_country_id and cp.post_type='SUPERVISION'
            join supervision_route sr on sr.id=s.supervision_route_id and sr.instance_country_id=s.instance_country_id and sr.status in ('ACTIVE','REPLACED')
            join supervision_route_point rp on rp.route_id=sr.id and rp.instance_country_id=sr.instance_country_id
            join point p on p.id=rp.point_id and p.instance_country_id=rp.instance_country_id and p.company_id=cp.company_id
            where s.instance_country_id=:tenant and cp.company_id=:company and s.required=true and s.ends_at<=:cutoff
              and (s.starts_at at time zone 'America/Guayaquil')::date>=:from and (s.starts_at at time zone 'America/Guayaquil')::date<:to
              and exists(select 1 from assignment_plan ap where ap.instance_country_id=s.instance_country_id and ap.company_id=cp.company_id
                and ap.week_start=date_trunc('week',s.starts_at at time zone 'America/Guayaquil')::date and ap.status in ('PUBLISHED','CLOSED'))
            group by s.id,s.shift_code,sr.id order by s.id,sr.id
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company).setParameter("cutoff",cutoff)
            .setParameter("from",period.date()).setParameter("to",period.endDate()).getResultList();
        if(rows.stream().anyMatch(r->ReportingPeriod.shiftType((String)r[1])==null)){metric.put("reason","Tipo de turno de supervisión pendiente de contrato");return;}
        List<Object[]> selected=rows.stream().filter(r->type.equals(ReportingPeriod.shiftType((String)r[1]))).toList();
        long failed=selected.stream().filter(r->((Number)r[4]).longValue()<((Number)r[3]).longValue()).count();
        metric.put("numerator",failed).put("denominator",selected.size()).put("value",ReportingMath.percent((double)failed,(double)selected.size()));
        metric.put("sourceId","/api/dashboard/supervision-route-compliance:nonCompliancePct")
            .put("reason",selected.isEmpty()?"N/A: sin rutas evaluables":"Se conserva el porcentaje oficial SGI; numerador de rutas incumplidas guardado por separado");
        metric.set("evidence",mapper.valueToTree(selected));
    }
    @SuppressWarnings("unchecked")
    private void fillCoverageCards(ArrayNode cards,List<Shift> shifts,Instant cutoff,ReportingPeriod period) {
        List<UUID> ids=shifts.stream().map(Shift::id).toList();
        List<Object[]> rows=em.createNativeQuery("""
            select s.id,p.id,(s.starts_at at time zone 'America/Guayaquil')::date,
                exists(select 1 from relief_event r where r.instance_country_id=s.instance_country_id and r.executed_at is not null
                    and r.executed_at<=:cutoff and (r.shift_occurrence_id=s.id or r.shift_occurrence_id is null and r.post_id=s.post_id and r.planned_at=s.starts_at)) as has_relief,
                exists(select 1 from operational_assignment a join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                    where a.shift_occurrence_id=s.id and a.instance_country_id=s.instance_country_id and a.status<>'REMOVED'
                      and coalesce(a.actual_employee_id,a.employee_id) is not null and ap.status in ('PUBLISHED','CLOSED')) as published_assignment,
                exists(select 1 from operational_assignment a join consignment_compliance cc on cc.assignment_id=a.id and cc.instance_country_id=a.instance_country_id
                    where a.shift_occurrence_id=s.id and a.instance_country_id=s.instance_country_id and a.status<>'REMOVED'
                      and cc.confirmed_at>=s.starts_at and cc.confirmed_at<s.ends_at and cc.confirmed_at<=:cutoff)
                or exists(select 1 from task_execution te where te.instance_country_id=s.instance_country_id and te.shift_occurrence_id=s.id
                    and te.status='RECEIVED' and te.executed_at>=s.starts_at and te.executed_at<s.ends_at and te.executed_at<=:cutoff)
                or exists(select 1 from patrol_execution pe join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
                    where a.shift_occurrence_id=s.id and a.instance_country_id=s.instance_country_id and a.status<>'REMOVED'
                      and pe.started_at>=s.starts_at and pe.started_at<s.ends_at and pe.started_at<=:cutoff)
                or exists(select 1 from operator_operational_report r join operational_assignment a on a.id=r.assignment_id and a.instance_country_id=r.instance_country_id
                    where a.shift_occurrence_id=s.id and a.instance_country_id=s.instance_country_id and a.status<>'REMOVED'
                      and r.occurred_at>=s.starts_at and r.occurred_at<s.ends_at and r.occurred_at<=:cutoff) as other_evidence
            from shift_occurrence s join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
            where s.instance_country_id=:tenant and s.id in (:ids) and s.ends_at<=:cutoff order by s.id
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",ids).setParameter("cutoff",cutoff).getResultList();
        Map<String,Set<UUID>> uncoveredByDate=new HashMap<>();long missingReliefs=0,published=0;
        for(Object[] r:rows) {
            if(!Boolean.TRUE.equals(r[3])&&!Boolean.TRUE.equals(r[5]))uncoveredByDate.computeIfAbsent(r[2].toString(),k->new HashSet<>()).add((UUID)r[1]);
            if(Boolean.TRUE.equals(r[4])){published++;if(!Boolean.TRUE.equals(r[3]))missingReliefs++;}
        }
        long uncovered=uncoveredByDate.values().stream().mapToLong(Set::size).sum();
        ObjectNode coverage=(ObjectNode)cards.get(0);coverage.put("value",uncovered).put("numerator",uncovered)
            .put("unit","WEEK".equals(period.type())?"Punto×turno":"Puntos").put("meanPerShift",uncovered/("WEEK".equals(period.type())?7d:1d))
            .put("sourceId","/api/dashboard/operational-coverage:uncoveredPoints")
            .put("reason","Regla SGI de falta de evidencia de prestación; no acredita intervalos descubiertos de M01 ni ausencias laborales");
        coverage.set("evidence",mapper.valueToTree(rows));
        ObjectNode missed=(ObjectNode)cards.get(3);missed.put("denominator",published).put("sourceId","/api/dashboard/missed-reliefs:missedReliefs")
            .put("reason","Turnos publicados sin relevo ejecutado según dashboard; no equivale a ausencia laboral confirmada de M04");
        if(published>0)missed.put("value",missingReliefs).put("numerator",missingReliefs).put("meanPerShift",missingReliefs/("WEEK".equals(period.type())?7d:1d));
        missed.set("evidence",mapper.valueToTree(rows));
    }
    private void ratio(ObjectNode metric,int x,int d,String source,List<Object[]> evidence) {
        Double value=ReportingMath.percent((double)x,(double)d);
        metric.put("numerator",x).put("denominator",d).put("value",value).put("sourceId",source);
        metric.put("reason",d==0?"N/A: sin puntos evaluados":"Valor original SGI; mapeo a NDO pendiente de validación");
        metric.set("evidence",mapper.valueToTree(evidence));
    }
    static List<String> types(ReportingPeriod p){return "WEEK".equals(p.type())?List.of("DAY","NIGHT"):List.of(p.type());}
    private static boolean usableLogo(String url) {
        if(url==null||url.length()>4_000_000||!(url.startsWith("data:image/png;base64,")||url.startsWith("data:image/jpeg;base64,")))return false;
        try{return javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(Base64.getDecoder().decode(url.substring(url.indexOf(',')+1))))!=null;}
        catch(IllegalArgumentException|java.io.IOException e){return false;}
    }
    static Instant instant(Object o){return o instanceof Instant i?i:o instanceof OffsetDateTime d?d.toInstant():((java.sql.Timestamp)o).toInstant();}
    static String local(Instant i){return i.atZone(ReportingPeriod.ZONE).toOffsetDateTime().toString();}
}
