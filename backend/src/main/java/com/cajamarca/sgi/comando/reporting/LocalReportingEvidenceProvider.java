package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Reconciles only facts whose local source contract is explicit and auditable. */
@ApplicationScoped
public class LocalReportingEvidenceProvider implements ReportingEvidenceProvider {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ReportingSource source;

    @Override
    public void contribute(ObjectNode snapshot,ReportingPeriod period,Instant cutoff) {
        Instant from=period.date().atStartOfDay(ReportingPeriod.ZONE).toInstant();
        for(JsonNode companyNode:snapshot.path("companies")) {
            ObjectNode company=(ObjectNode)companyNode;
            UUID companyId=UUID.fromString(company.path("id").asText());
            // A NIGHT shift may end after midnight. Use this company's selected occurrences, not the calendar boundary.
            Instant periodEnd=selectedEnd(period,companyId);
            Instant to=cutoff.isBefore(periodEnd)?cutoff:periodEnd;
            if(!to.isAfter(from))continue;
            Coverage coverage=coverage(companyId,period,from,to);
            // Faltos y M04: misma regla que la tarjeta del dashboard (ReportingSource.confirmedAbsences), no depende de los eventos de cobertura.
            ReportingSource.AbsenceCounts absences=source.confirmedAbsences(companyId,
                source.shifts(companyId,period).stream().map(ReportingSource.Shift::id).toList(),cutoff);
            if(coverage.events()>0)applyCoverage(company,coverage);
            if(coverage.events()>0||absences.agentTurns()>0){
                applyAbsences(company,absences);
                ReportingCalculations.coverage((ObjectNode)company.path("coverage"));
            }
            applyConfirmedDimensions(company,companyId,period,to);
        }
    }

    @SuppressWarnings("unchecked")
    private Instant selectedEnd(ReportingPeriod period,UUID companyId) {
        String shifts=shiftPredicate(period);
        List<?> rows=em.createNativeQuery("""
            select max(s.ends_at)
            from shift_occurrence s
            join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
            where s.instance_country_id=:tenant and s.required=true
              and p.company_id=:company
              and (s.starts_at at time zone 'America/Guayaquil')::date>=:from
              and (s.starts_at at time zone 'America/Guayaquil')::date<:to and """+shifts)
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("company",companyId).setParameter("from",period.date()).setParameter("to",period.endDate()).getResultList();
        Object value=rows.isEmpty()?null:rows.get(0);
        if (value instanceof Instant instant) return instant;
        if (value instanceof java.time.OffsetDateTime offset) return offset.toInstant();
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant();
        return period.endDate().atStartOfDay(ReportingPeriod.ZONE).toInstant();
    }

    private Coverage coverage(UUID company,ReportingPeriod period,Instant from,Instant to) {
        String shifts=shiftPredicate(period);
        Object[] obligations=(Object[])em.createNativeQuery("""
            select count(distinct a.id),count(distinct s.post_id),count(distinct p.id),
                   coalesce(sum(extract(epoch from (least(s.ends_at,:to)-greatest(s.starts_at,:from)))/60.0),0)
            from shift_occurrence s
            join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id
            left join operational_assignment a on a.shift_occurrence_id=s.id and a.instance_country_id=s.instance_country_id
              and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
            left join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
            where s.instance_country_id=:tenant and p.company_id=:company and s.required=true
              and s.starts_at<:to and s.ends_at>:from and """+shifts+"""
              and (a.id is null or ap.status in ('PUBLISHED','CLOSED'))
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("from",from).setParameter("to",to).getSingleResult();
        Object[] facts=(Object[])em.createNativeQuery("""
            select count(*),
                   count(distinct assignment_id) filter(where absence_confirmed),
                   count(distinct point_id),count(distinct e.post_id),
                   count(distinct e.post_id) filter(where absence_confirmed and uncovered_to is not null),
                   count(*) filter(where absence_confirmed and uncovered_to is not null),
                   coalesce(sum(extract(epoch from (least(coalesce(uncovered_to,:to),:to)-greatest(uncovered_from,:from)))/60.0),0),
                   coalesce(sum(extract(epoch from (uncovered_to-uncovered_from))/60.0)
                     filter(where absence_confirmed and uncovered_to is not null),0),
                   min(extract(epoch from (uncovered_to-uncovered_from))/60.0)
                     filter(where absence_confirmed and uncovered_to is not null),
                   max(extract(epoch from (uncovered_to-uncovered_from))/60.0)
                     filter(where absence_confirmed and uncovered_to is not null),
                   coalesce(bool_or(critical_post and
                     extract(epoch from (least(coalesce(uncovered_to,:to),:to)-greatest(uncovered_from,:from)))>=900),false)
            from reporting_coverage_event e
            join shift_occurrence s on s.id=e.shift_occurrence_id and s.instance_country_id=e.instance_country_id
            where e.instance_country_id=:tenant and e.company_id=:company
              and e.uncovered_from<:to and coalesce(e.uncovered_to,:to)>:from and """+shifts
            ).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("from",from).setParameter("to",to).getSingleResult();
        return new Coverage(number(facts[0]),number(facts[1]),number(facts[2]),number(facts[3]),number(facts[4]),number(facts[5]),
            decimal(facts[6]),decimal(facts[7]),nullable(facts[8]),nullable(facts[9]),Boolean.TRUE.equals(facts[10]),
            number(obligations[0]),number(obligations[1]),number(obligations[2]),decimal(obligations[3]));
    }

    private void applyCoverage(ObjectNode company,Coverage c) {
        ObjectNode coverage=(ObjectNode)company.path("coverage");
        coverage.put("Puestos sin cobertura",c.uncoveredPosts())
            .put("Puestos con faltos relevados",c.relievedPosts())
            .put("requiredDistinctPosts",c.requiredPosts()).put("completedReliefEvents",c.completedReliefs())
            .put("totalReliefMinutes",c.totalReliefMinutes());
        if(c.minimumReliefMinutes()!=null)coverage.put("Tiempo mínimo",c.minimumReliefMinutes());
        if(c.maximumReliefMinutes()!=null)coverage.put("Tiempo máximo",c.maximumReliefMinutes());
        company.put("coverageReason","Intervalos confirmados en reporting_coverage_event; no se infieren ausencias por falta de actividad");
        put(company,"M01",c.uncoveredMinutes(),c.requiredMinutes(),false);
        put(company,"M02",c.uncoveredPoints(),c.requiredPoints(),false);
        company.put("criticalGapAtLeast15Minutes",c.criticalGap());
    }

    /** Faltos (Faltos y D04) y M04 con la regla de /api/dashboard/confirmed-absences. */
    private void applyAbsences(ObjectNode company,ReportingSource.AbsenceCounts a) {
        ObjectNode coverage=(ObjectNode)company.path("coverage");
        coverage.put("Faltos",a.absences()).put("scheduledAssignments",a.agentTurns());
        put(company,"M04",a.absences(),a.agentTurns(),false);
    }

    private void applyConfirmedDimensions(ObjectNode company,UUID companyId,ReportingPeriod period,Instant to) {
        JsonNode cards=company.path("byType");
        double incidents=0,incidentDenominator=activePoints(companyId,to);boolean incidentKnown=false;
        double failedRoutes=0,requiredRoutes=0;boolean routesKnown=false;
        double lateReliefs=0,requiredReliefs=0;boolean reliefsKnown=false;
        double failedConsignments=0,requiredConsignments=0;boolean consignmentsKnown=false;
        for(String type:ReportingSource.types(period)) {
            JsonNode metrics=cards.path(type).path("metrics");
            JsonNode reliefs=metrics.path(4),consignments=metrics.path(5),incident=metrics.path(6),routes=metrics.path(7);
            if(reliefs.path("numerator").isNumber()&&reliefs.path("denominator").isNumber()){
                lateReliefs+=reliefs.path("numerator").asDouble();requiredReliefs+=reliefs.path("denominator").asDouble();reliefsKnown=true;
            }
            if(consignments.path("numerator").isNumber()&&consignments.path("denominator").isNumber()){
                failedConsignments+=consignments.path("numerator").asDouble();requiredConsignments+=consignments.path("denominator").asDouble();consignmentsKnown=true;
            }
            if(incident.path("numerator").isNumber()){
                incidents=Math.max(incidents,incident.path("numerator").asDouble());incidentKnown=true;
            }
            if(routes.path("numerator").isNumber()&&routes.path("denominator").isNumber()){
                failedRoutes+=routes.path("numerator").asDouble();requiredRoutes+=routes.path("denominator").asDouble();routesKnown=true;
            }
        }
        if(reliefsKnown)put(company,"M05",lateReliefs,requiredReliefs,requiredReliefs==0);
        if(consignmentsKnown)put(company,"M06",failedConsignments,requiredConsignments,requiredConsignments==0);
        if(incidentKnown)put(company,"M07",incidents,incidentDenominator,false);
        if(routesKnown)put(company,"M08",failedRoutes,requiredRoutes,requiredRoutes==0);
        // M03, M09 and M10 are contributed by their own ReportingEvidenceProvider (compatibility index,
        // factor humano snapshot, rotación), not here.
    }

    private long activePoints(UUID company,Instant cutoff) {
        Number value=(Number)em.createNativeQuery("""
            select count(*) from point where instance_country_id=:tenant and company_id=:company
              and upper(status)='ACTIVE' and (operational_transition_until is null or operational_transition_until<=:cutoff)
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("cutoff",cutoff).getSingleResult();
        return value.longValue();
    }

    private static void put(ObjectNode company,String id,double x,double d,boolean na) {
        ObjectNode input=(ObjectNode)company.path("ndoInputs").path(id);
        input.put("x",x).put("d",d).put("formallyNotApplicable",na&&x==0&&d==0);
    }
    private static String shiftPredicate(ReportingPeriod period) {
        return ReportingPeriod.shiftCodePredicate("s.shift_code",period.type());
    }
    private static long number(Object value){return value==null?0:((Number)value).longValue();}
    private static double decimal(Object value){return value==null?0:((Number)value).doubleValue();}
    private static Double nullable(Object value){return value==null?null:((Number)value).doubleValue();}
    record Coverage(long events,long absences,long uncoveredPoints,long uncoveredPosts,long relievedPosts,long completedReliefs,
                    double uncoveredMinutes,double totalReliefMinutes,Double minimumReliefMinutes,Double maximumReliefMinutes,
                    boolean criticalGap,long scheduledAssignments,long requiredPosts,long requiredPoints,double requiredMinutes) {}
}
