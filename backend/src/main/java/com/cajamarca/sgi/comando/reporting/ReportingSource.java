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
                    // D07 es porcentaje desde el Anexo B #07: se consolida por Σnumerador/Σdenominador como los demás índices.
                    metric.put("unit",Set.of(1,2,5,6,7,9).contains(i)?"%":i==8?"composición":"recuento");
                    metric.put("aggregation",Set.of(1,2,5,6,7,9).contains(i)?"RATIO":i==8?"COMPOSITION":"FLOW");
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
        out.set("ndo",companyId==null?mapper.valueToTree(ReportingCalculations.score(national(mapper,companies))):companies.path(0).path("ndo"));
        if(companyId==null)rank(out.putArray("ranking"),companies);
        return out;
    }

    /**
     * §6.4: el NDO nacional se calcula desde hechos y exposiciones agregados (Σx, Σd por dimensión), nunca como
     * promedio de las notas de compañía. Un insumo desconocido en cualquier compañía deja la dimensión nacional en
     * ND (no se sustituye por cero). M07 ya llega como saldo al corte por compañía, así que su suma es el saldo
     * nacional al mismo corte y no un acumulado de turnos.
     */
    static ObjectNode national(ObjectMapper mapper,ArrayNode companies) {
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
        return national;
    }

    /**
     * §7: ranking nacional por NDO descendente, siete compañías con ND al final (nunca puntuación 0).
     * Empates (§6.4): menor tasa M01, luego menor número de incidentes críticos abiertos M07, luego nombre.
     * El reporte individual de compañía no incluye este arreglo.
     */
    static void rank(ArrayNode ranking,ArrayNode companies) {
        List<JsonNode> ranked=new ArrayList<>();
        companies.forEach(ranked::add);
        ranked.sort((a,b)->{
            JsonNode na=a.path("ndo").path("value"),nb=b.path("ndo").path("value");
            if(!na.isNumber()&&!nb.isNumber())return a.path("name").asText().compareTo(b.path("name").asText());
            if(!na.isNumber())return 1;
            if(!nb.isNumber())return -1;
            int cmp=Double.compare(nb.asDouble(),na.asDouble());
            if(cmp!=0)return cmp;
            cmp=Double.compare(m01Rate(a),m01Rate(b));
            if(cmp!=0)return cmp;
            cmp=Double.compare(m07Count(a),m07Count(b));
            if(cmp!=0)return cmp;
            return a.path("name").asText().compareTo(b.path("name").asText());
        });
        for(int pos=0;pos<ranked.size();pos++) {
            JsonNode c=ranked.get(pos);
            JsonNode ndoValue=c.path("ndo").path("value");
            ranking.addObject().put("position",pos+1).put("companyId",c.path("id").asText())
                .put("name",c.path("name").asText()).put("code",c.path("code").asText())
                .put("ndo",ndoValue.isNumber()?ndoValue.asDouble():null)
                .put("classification",c.path("ndo").path("classification").asText(null));
        }
    }
    private static double m01Rate(JsonNode company) {
        JsonNode rate=company.path("ndo").path("dimensions").path(0).path("rate");
        return rate.isNumber()?rate.asDouble():Double.MAX_VALUE;
    }
    private static double m07Count(JsonNode company) {
        JsonNode x=company.path("ndo").path("dimensions").path(6).path("x");
        return x.isNumber()?x.asDouble():Double.MAX_VALUE;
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
        // D02 (ID): misma población y regla que /api/dashboard/suitability (ver idCoverageRows).
        List<Object[]> idRows=idCoverageRows(ids,cutoff);
        Set<UUID> idPopulation=new HashSet<>(),idBelow=new HashSet<>();
        for(Object[] r:idRows){UUID post=(UUID)r[0];idPopulation.add(post);if(Boolean.TRUE.equals(r[1]))idBelow.add(post);}
        ratio((ObjectNode)cards.get(1),idBelow.size(),idPopulation.size(),"/api/dashboard/suitability:idGapPct",idRows);
        // D03 (IC) y M03: misma población y regla que /api/dashboard/suitability (ver icCoverageRows). Unidad Puntos.
        List<Object[]> icRows=icCoverageRows(ids,cutoff);
        Set<UUID> icPopulation=new HashSet<>(),icBelow=new HashSet<>();
        for(Object[] r:icRows){UUID point=(UUID)r[0];icPopulation.add(point);if(Boolean.TRUE.equals(r[1]))icBelow.add(point);}
        ratio((ObjectNode)cards.get(2),icBelow.size(),icPopulation.size(),"/api/dashboard/suitability:icGapPct",icRows);
        fillLateReliefs((ObjectNode)cards.get(4),requiredReliefShiftIds(ids),cutoff,period);
        fillCoverageCards(cards,company,shifts,cutoff,period);
        consignmentSource.fill((ObjectNode)cards.get(5),ids,cutoff);
        fillCriticalIncidents((ObjectNode)cards.get(6),company,period,type,cutoff);
        fillSupervision((ObjectNode)cards.get(7),company,period,type,cutoff);
        fillHumanFactor((ObjectNode)cards.get(8),company,period,type,cutoff);
        fillRotation((ObjectNode)cards.get(9),company,period,cutoff);
    }

    /**
     * D09 (Anexo B #09): mismo corte de snapshot que M09 (19:00 para DAY, 07:00 del día siguiente para NIGHT).
     * Disponible = personal asignado a la compañía; Exceso = max(0, asignado-FHE) ("Exceso es FHE &lt; Personal
     * Asignado"). FHT (factor humano teórico de plantilla) no tiene fuente propia confirmada en este sistema
     * (solo existe FHE); se deja ND en vez de etiquetar FHE como FHT (§4, "D09 y M09").
     */
    private void fillHumanFactor(ObjectNode metric,UUID company,ReportingPeriod period,String type,Instant cutoff) {
        LocalDate current=currentDate(period);
        Instant boundary=("DAY".equals(type)?current.atTime(19,0):current.plusDays(1).atTime(7,0)).atZone(ReportingPeriod.ZONE).toInstant();
        if(boundary.isAfter(cutoff)) {
            metric.put("reason","N/A: el corte de factor humano del turno "+type+" es posterior al cierre del informe");
            return;
        }
        Object fheValue=em.createNativeQuery("""
            select sum(required_personnel) from dashboard_human_factor_snapshot
            where instance_country_id=:tenant and captured_at=:boundary and company_id=:company
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("boundary",boundary).setParameter("company",company).getSingleResult();
        Object assignedValue=em.createNativeQuery("""
            select max(assigned_personnel) from dashboard_human_factor_workforce_snapshot
            where instance_country_id=:tenant and captured_at=:boundary and company_id=:company
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("boundary",boundary).setParameter("company",company).getSingleResult();
        if(fheValue==null||assignedValue==null) {
            metric.put("reason","ND: sin snapshot de factor humano/dotación asignada en el corte "+boundary);
            return;
        }
        double fhe=((Number)fheValue).doubleValue(),assigned=((Number)assignedValue).doubleValue();
        double exceso=Math.max(0,assigned-fhe);
        ((ObjectNode)metric.path("components")).put("Disponible",assigned).put("Exceso",exceso);
        metric.put("value",exceso).put("numerator",exceso).put("denominator",assigned)
            .put("sourceId","dashboard_human_factor_snapshot + dashboard_human_factor_workforce_snapshot")
            .put("reason","Anexo B #09: Exceso=max(0,asignado-FHE); FHT queda ND, sin fuente propia confirmada");
    }

    /**
     * D10 (Anexo B #10): "el PDF D10 expresa eventos" (recuento de bajas, no una tasa); no tiene atribución
     * Día/Noche real (una baja de personal no pertenece a un turno), así que el mismo total del período se
     * refleja en ambas tarjetas de byType en vez de inventar un reparto por turno.
     */
    private void fillRotation(ObjectNode metric,UUID company,ReportingPeriod period,Instant cutoff) {
        Instant start=period.date().atStartOfDay(ReportingPeriod.ZONE).toInstant();
        Instant end=period.endDate().atStartOfDay(ReportingPeriod.ZONE).toInstant();
        if(end.isAfter(cutoff)) {
            metric.put("reason","N/A: el período de rotación sigue en curso al corte");
            return;
        }
        long separations=((Number)em.createNativeQuery("""
            select count(*) from employee_separation_event
            where instance_country_id=:tenant and company_id=:company and effective_at>=:start and effective_at<:end
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("start",start).setParameter("end",end).getSingleResult()).longValue();
        Object startCount=em.createNativeQuery("""
            select count(*) from company_membership
            where instance_country_id=:tenant and company_id=:company and membership_type='PRIMARY'
              and starts_at<=:at and (ends_at is null or ends_at>:at)
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company).setParameter("at",start).getSingleResult();
        Object endCount=em.createNativeQuery("""
            select count(*) from company_membership
            where instance_country_id=:tenant and company_id=:company and membership_type='PRIMARY'
              and starts_at<=:at and (ends_at is null or ends_at>:at)
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company).setParameter("at",end).getSingleResult();
        double average=(((Number)startCount).longValue()+((Number)endCount).longValue())/2.0;
        metric.put("value",separations).put("numerator",separations).put("denominator",average==0?null:average)
            .put("unit","recuento").put("aggregation","FLOW")
            .put("sourceId","employee_separation_event + company_membership")
            .put("reason","Anexo B #10: bajas efectivas del período (sin atribución Día/Noche; mismo total en ambas tarjetas)");
    }
    /** Para una tarjeta de saldo/corte en un período WEEK, el "turno actual" se toma como el último día de la semana. */
    private static LocalDate currentDate(ReportingPeriod period) {
        return "WEEK".equals(period.type())?period.date().plusDays(6):period.date();
    }

    /**
     * D05: T es el inicio programado (starts_at) del turno a cubrir, no su fin. Solo un relevo ejecutado dentro de
     * T−59..T+120 responde a esa exigencia; el primero de esos (no cada reintento) decide el resultado: a tiempo si
     * ocurre hasta T−10, "ejecución tardía" si ocurre después, "ausencia definitiva" si ninguno cae en la ventana.
     * "Asignación tardía" (el tercer corte que pide el encargo) no tiene todavía un umbral confirmado en el
     * documento, así que no se infiere: solo se separan las dos causas con una definición exacta.
     */
    /**
     * D02 (ID): una fila por turno requerido de la población evaluada, con el puesto y si algún agente que
     * efectivamente cubrió el turno tenía un ID vigente al relevo menor al mínimo de su TIER (I 6,5; II 7,5; III 8,5;
     * IV 9,5; sin TIER 6,5). Misma población y misma regla que /api/dashboard/suitability: el puesto sin relevo o sin ID
     * no es incumplimiento y sigue en el denominador.
     */
    @SuppressWarnings("unchecked")
    private List<Object[]> idCoverageRows(List<UUID> ids,Instant cutoff) {
        if(ids.isEmpty())return List.of();
        return em.createNativeQuery("""
            select po.id,
                exists (select 1 from relief_event r
                    left join operational_assignment a on a.instance_country_id=s.instance_country_id and a.shift_occurrence_id=s.id
                        and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id)=r.incoming_employee_id
                        and exists (select 1 from assignment_plan ap where ap.id=a.assignment_plan_id and ap.status in ('PUBLISHED','CLOSED'))
                    where r.instance_country_id=s.instance_country_id and r.executed_at is not null
                      and r.executed_at>=s.starts_at-interval '59 minutes' and r.executed_at<=:cutoff
                      and r.incoming_employee_id is not null
                      and (r.shift_occurrence_id=s.id or (r.shift_occurrence_id is null and r.post_id=s.post_id and r.planned_at=s.starts_at))
                      and coalesce(r.incoming_id_score,a.id_score) < case upper(trim(coalesce(po.tier,'')))
                          when 'IV' then 9.5 when 'III' then 8.5 when 'II' then 7.5 else 6.5 end) as below_minimum
            from shift_occurrence s
            join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
            join service sv on sv.id=pt.service_id and sv.instance_country_id=pt.instance_country_id
            where s.instance_country_id=:tenant and s.id in (:ids) and s.required=true
              and pt.status='ACTIVE' and pt.company_id is not null and pt.operational_assignment_status is distinct from 'PENDING'
              and sv.commercial_status='ACTIVE' and po.commercial_status='ACTIVE'
              and sv.config_status='CONFIGURED' and po.config_status='CONFIGURED'
              and s.starts_at+interval '2 hours'<=:cutoff
              and (pt.operational_transition_until is null or s.starts_at>=pt.operational_transition_until)
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",ids).setParameter("cutoff",cutoff)
            .getResultList();
    }

    /**
     * D03 y M03 (IC): una fila por turno requerido de la población evaluada, con el punto y si algún agente que
     * efectivamente cubrió el turno tenía un IC vigente al relevo menor a 100. Sin IC guardado en el relevo cuenta
     * como 0 (insuficiente). Misma población que /api/dashboard/suitability; unidad Puntos (Anexo B / NDO): un punto
     * es incumplimiento si algún puesto suyo lo es.
     */
    @SuppressWarnings("unchecked")
    List<Object[]> icCoverageRows(List<UUID> ids,Instant cutoff) {
        if(ids.isEmpty())return List.of();
        return em.createNativeQuery("""
            select pt.id,
                exists (select 1 from relief_event r
                    where r.instance_country_id=s.instance_country_id and r.executed_at is not null
                      and r.executed_at>=s.starts_at-interval '59 minutes' and r.executed_at<=:cutoff
                      and r.incoming_employee_id is not null
                      and (r.shift_occurrence_id=s.id or (r.shift_occurrence_id is null and r.post_id=s.post_id and r.planned_at=s.starts_at))
                      and coalesce(r.incoming_compatibility_index,0)<100) as below_minimum
            from shift_occurrence s
            join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
            join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
            join service sv on sv.id=pt.service_id and sv.instance_country_id=pt.instance_country_id
            where s.instance_country_id=:tenant and s.id in (:ids) and s.required=true
              and pt.status='ACTIVE' and pt.company_id is not null and pt.operational_assignment_status is distinct from 'PENDING'
              and sv.commercial_status='ACTIVE' and po.commercial_status='ACTIVE'
              and sv.config_status='CONFIGURED' and po.config_status='CONFIGURED'
              and s.starts_at+interval '2 hours'<=:cutoff
              and (pt.operational_transition_until is null or s.starts_at>=pt.operational_transition_until)
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",ids).setParameter("cutoff",cutoff)
            .getResultList();
    }

    @SuppressWarnings("unchecked")
    private void fillLateReliefs(ObjectNode metric,List<UUID> requiredReliefShifts,Instant cutoff,ReportingPeriod period) {
        List<Object[]> rows=requiredReliefShifts.isEmpty()?List.of():em.createNativeQuery("""
            select s.id,s.starts_at,r.id,r.executed_at
            from shift_occurrence s
            left join relief_event r on r.instance_country_id=s.instance_country_id
              and (r.shift_occurrence_id=s.id or r.shift_occurrence_id is null and r.post_id=s.post_id and r.planned_at=s.starts_at)
              and r.executed_at is not null and r.executed_at<=:cutoff
              and r.executed_at>=s.starts_at-interval '59 minutes' and r.executed_at<=s.starts_at+interval '120 minutes'
            where s.instance_country_id=:tenant and s.id in (:ids) and s.starts_at<=:cutoff
            order by s.id,r.executed_at
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("ids",requiredReliefShifts).setParameter("cutoff",cutoff).getResultList();
        Map<UUID,Instant> earliestValidRelief=new LinkedHashMap<>();
        for(Object[] r:rows) {
            UUID shift=(UUID)r[0];
            if(r[3]==null)earliestValidRelief.putIfAbsent(shift,null);
            else earliestValidRelief.merge(shift,instant(r[3]),(a,b)->a!=null&&a.isBefore(b)?a:b);
        }
        long lateExecution=0,definitiveAbsence=0;
        for(UUID shift:requiredReliefShifts) {
            Instant t=rows.stream().filter(r->shift.equals(r[0])).map(r->instant(r[1])).findFirst().orElse(null);
            Instant valid=earliestValidRelief.get(shift);
            if(valid==null)definitiveAbsence++;
            else if(t!=null&&valid.isAfter(t.minus(Duration.ofMinutes(10))))lateExecution++;
        }
        metric.put("value",lateExecution).put("numerator",lateExecution).put("denominator",requiredReliefShifts.size())
            .put("meanPerShift",lateExecution/("WEEK".equals(period.type())?7d:1d))
            .put("ausenciaDefinitiva",definitiveAbsence)
            .put("sourceId","relief_event")
            .put("reason","T=inicio programado del turno; relevo válido en T−59..T+120, tardío si ocurre después de T−10. "
                +"Ausencia definitiva (sin relevo válido en la ventana) se reporta aparte; asignación tardía queda ND: "
                +"el encargo no fija un umbral confirmado para esa tercera causa");
        metric.set("evidence",mapper.valueToTree(rows));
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
    /**
     * D07 (Anexo B, respuesta 07): numerador = incidentes críticos abiertos al corte (severidad CRITICAL, no se
     * asciende HIGH, incluidas alarmas de pánico). Denominador = saldo que ya estaba abierto al inicio del turno
     * previo + incidentes generados desde ese inicio hasta el corte (generados cuenta aunque ya se hayan resuelto
     * dentro de la ventana: "nuevos" no es sinónimo de "todavía abiertos"). Sustituye el stock crudo anterior, que
     * coincidía con la nota de "no sumar saldos por turno" del cuerpo principal pero no con esta fórmula explícita.
     */
    @SuppressWarnings("unchecked")
    private void fillCriticalIncidents(ObjectNode metric,UUID company,ReportingPeriod period,String type,Instant cutoff) {
        Instant previousStart=previousShiftStart(period,type);
        List<Object[]> openAtCutoff=criticalIncidentsOpenAt(company,cutoff);
        List<Object[]> openAtPreviousStart=criticalIncidentsOpenAt(company,previousStart);
        List<Object[]> generatedSince=criticalIncidentsGeneratedBetween(company,previousStart,cutoff);
        long numerator=openAtCutoff.size(),denominator=openAtPreviousStart.size()+generatedSince.size();
        metric.put("numerator",numerator).put("denominator",denominator)
            .put("value",denominator==0?null:ReportingMath.percent((double)numerator,(double)denominator))
            .put("openAtCutoff",numerator)
            .put("sourceId","operator_operational_report + operator_operational_report_decision + operator_panic_alarm")
            .put("reason",denominator==0?"N/A: sin saldo inicial ni incidentes nuevos desde el turno previo"
                :"Anexo B #07: abiertos al corte / (saldo abierto al inicio del turno previo + nuevos generados en el turno previo y el actual)");
        metric.set("evidence",mapper.valueToTree(openAtCutoff));
    }
    @SuppressWarnings("unchecked")
    private List<Object[]> criticalIncidentsOpenAt(UUID company,Instant asOf) {
        return em.createNativeQuery("""
            select 'INCIDENT' as kind,r.id,r.severity,r.occurred_at,r.source
            from operator_operational_report r
            join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
            where r.instance_country_id=:tenant and p.company_id=:company and r.report_type='INCIDENT'
              and upper(r.severity)='CRITICAL' and r.created_at<=:asOf and r.occurred_at<=:asOf
              and coalesce((select d.resulting_status from operator_operational_report_decision d
                where d.instance_country_id=r.instance_country_id and d.report_id=r.id and d.created_at<=:asOf
                order by d.created_at desc,d.id desc limit 1),
                case when r.source in ('SGI_COMANDO','SGI_CCC') then 'CONFIRMED' else 'PENDING' end)
                  in ('PENDING','CONFIRMED','APPROVED')
            union all
            select 'PANIC_ALARM' as kind,a.id,'CRITICAL',a.triggered_at,'PANIC_ALARM'
            from operator_panic_alarm a
            join point p on p.id=a.point_id and p.instance_country_id=a.instance_country_id
            where a.instance_country_id=:tenant and p.company_id=:company
              and a.triggered_at<=:asOf and (a.resolved_at is null or a.resolved_at>:asOf)
            order by 1,2
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("asOf",asOf).getResultList();
    }
    @SuppressWarnings("unchecked")
    private List<Object[]> criticalIncidentsGeneratedBetween(UUID company,Instant from,Instant to) {
        return em.createNativeQuery("""
            select 'INCIDENT' as kind,r.id,r.severity,r.occurred_at,r.source
            from operator_operational_report r
            join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
            where r.instance_country_id=:tenant and p.company_id=:company and r.report_type='INCIDENT'
              and upper(r.severity)='CRITICAL' and r.occurred_at>:from and r.occurred_at<=:to
            union all
            select 'PANIC_ALARM' as kind,a.id,'CRITICAL',a.triggered_at,'PANIC_ALARM'
            from operator_panic_alarm a
            join point p on p.id=a.point_id and p.instance_country_id=a.instance_country_id
            where a.instance_country_id=:tenant and p.company_id=:company
              and a.triggered_at>:from and a.triggered_at<=:to
            order by 1,2
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("from",from).setParameter("to",to).getResultList();
    }
    /** Turno previo del contrato 07:00-19:00/19:00-07:00 (H01/D12 diurno, N12 nocturno); WEEK usa el último día. */
    private static Instant previousShiftStart(ReportingPeriod period,String type) {
        LocalDate current=currentDate(period);
        return "DAY".equals(type)?shiftWindowStart(current.minusDays(1),"NIGHT"):shiftWindowStart(current,"DAY");
    }
    private static Instant shiftWindowStart(LocalDate date,String type) {
        return ("DAY".equals(type)?date.atTime(7,0):date.atTime(19,0)).atZone(ReportingPeriod.ZONE).toInstant();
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
    /**
     * D08 (Anexo B, respuesta 08): un punto de la ruta cuenta como visitado si lo fue al menos una vez entre el
     * turno actual Y el previo (una visita duplicada no cubre otro punto); el denominador de rutas conserva las
     * rutas planificadas aunque el supervisor no haya registrado relevo (ya lo hacía: la fila de ruta no exige
     * evaluación para existir). D08 sigue siendo "rutas incumplidas / rutas exigibles" (§4.1/M08); la definición
     * de Dashboard por visitas a puntos individuales se conserva aparte, como "pointsUnfulfilled"/"pointsEvaluated".
     */
    private void fillSupervision(ObjectNode metric,UUID company,ReportingPeriod period,String type,Instant cutoff) {
        List<Object[]> rows=em.createNativeQuery("""
            select s.id,s.shift_code,sr.id,count(distinct rp.point_id),count(distinct rp.point_id) filter(where exists(
              select 1 from supervisor_evaluation e join operational_assignment a on a.id=e.supervisor_assignment_id and a.instance_country_id=e.instance_country_id
              where e.instance_country_id=s.instance_country_id and a.status<>'REMOVED'
                and a.shift_occurrence_id in (s.id,(select s2.id from shift_occurrence s2
                  where s2.instance_country_id=s.instance_country_id and s2.coordination_post_id=s.coordination_post_id
                    and s2.starts_at<s.starts_at order by s2.starts_at desc limit 1))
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
        long pointsTotal=selected.stream().mapToLong(r->((Number)r[3]).longValue()).sum();
        long pointsVisited=selected.stream().mapToLong(r->((Number)r[4]).longValue()).sum();
        metric.put("numerator",failed).put("denominator",selected.size()).put("value",ReportingMath.percent((double)failed,(double)selected.size()));
        metric.put("pointsEvaluated",pointsTotal).put("pointsUnfulfilled",pointsTotal-pointsVisited)
            .put("pointsUnfulfilledPct",ReportingMath.percent((double)(pointsTotal-pointsVisited),(double)pointsTotal));
        metric.put("sourceId","/api/dashboard/supervision-route-compliance:nonCompliancePct")
            .put("reason",selected.isEmpty()?"N/A: sin rutas evaluables":"Se conserva el porcentaje oficial SGI; numerador de rutas incumplidas guardado por separado; visita válida en turno actual o previo");
        metric.set("evidence",mapper.valueToTree(selected));
    }
    @SuppressWarnings("unchecked")
    private void fillCoverageCards(ArrayNode cards,UUID company,List<Shift> shifts,Instant cutoff,ReportingPeriod period) {
        List<UUID> ids=shifts.stream().map(Shift::id).toList();
        List<Object[]> rows=em.createNativeQuery("""
            select s.id,p.id,(s.starts_at at time zone 'America/Guayaquil')::date,
                exists(select 1 from relief_event r where r.instance_country_id=s.instance_country_id and r.executed_at is not null
                    and r.executed_at<=:cutoff and (r.shift_occurrence_id=s.id or r.shift_occurrence_id is null and r.post_id=s.post_id and r.planned_at=s.starts_at)) as has_relief,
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
        Map<String,Set<UUID>> uncoveredByDate=new HashMap<>();
        for(Object[] r:rows) {
            if(!Boolean.TRUE.equals(r[3])&&!Boolean.TRUE.equals(r[4]))uncoveredByDate.computeIfAbsent(r[2].toString(),k->new HashSet<>()).add((UUID)r[1]);
        }
        long uncovered=uncoveredByDate.values().stream().mapToLong(Set::size).sum();
        ObjectNode coverage=(ObjectNode)cards.get(0);coverage.put("value",uncovered).put("numerator",uncovered)
            .put("unit","WEEK".equals(period.type())?"Punto×turno":"Puntos").put("meanPerShift",uncovered/("WEEK".equals(period.type())?7d:1d))
            .put("sourceId","/api/dashboard/operational-coverage:uncoveredPoints")
            .put("reason","Regla SGI de falta de evidencia de prestación; no acredita intervalos descubiertos de M01 ni ausencias laborales");
        coverage.set("evidence",mapper.valueToTree(rows));
        fillAbsences((ObjectNode)cards.get(3),company,ids,cutoff,period);
    }
    /** Faltos (personas-turno con ausencia efectiva confirmada) y agentes-turno programados, con la regla de /api/dashboard/confirmed-absences. */
    record AbsenceCounts(long absences, long agentTurns) {}

    /**
     * Regla de /api/dashboard/confirmed-absences (D04 y M04): faltos = personas-turno distintas con incidente de Consola
     * FINALIZADO en modo EFECTIVO; denominador = agentes-turno asignados en planes publicados o cerrados, más esas ausencias,
     * de turnos requeridos ya iniciados al corte. Un turno sin agentes programados no tiene denominador (N/A).
     */
    @SuppressWarnings("unchecked")
    AbsenceCounts confirmedAbsences(UUID company,List<UUID> ids,Instant cutoff) {
        if(ids.isEmpty())return new AbsenceCounts(0,0);
        Object[] counts=(Object[])em.createNativeQuery("""
            with assigned_agent_turns as (
                select sh.id as shift_id,a.employee_id as employee_id
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                  and ap.status in ('PUBLISHED','CLOSED')
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id and p.status='ACTIVE'
                where a.instance_country_id=:tenant and p.company_id=:company
                  and a.status<>'REMOVED' and a.employee_id is not null and sh.required=true
                  and sh.id in (:ids) and sh.starts_at<=:cutoff
                union
                select sh.id as shift_id,a.actual_employee_id as employee_id
                from operational_assignment a
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                  and ap.status in ('PUBLISHED','CLOSED')
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
                join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id and p.status='ACTIVE'
                where a.instance_country_id=:tenant and p.company_id=:company
                  and a.status<>'REMOVED' and a.actual_employee_id is not null and sh.required=true
                  and sh.id in (:ids) and sh.starts_at<=:cutoff
            ), console_absence_turns as (
                select distinct sh.id as shift_id,person.employee_id::uuid as employee_id
                from incident_notification n
                join point p on p.id=n.point_id and p.instance_country_id=n.instance_country_id
                join shift_occurrence sh on sh.id=(n.payload_json::jsonb->>'targetShiftId')::uuid
                  and sh.instance_country_id=n.instance_country_id and sh.post_id=n.post_id
                cross join lateral jsonb_array_elements_text(
                  coalesce(n.payload_json::jsonb->'collaboratorIds','[]'::jsonb)
                ) as person(employee_id)
                where n.instance_country_id=:tenant and n.company_id=:company
                  and n.status='FINALIZED' and n.payload_json::jsonb->>'absenceMode'='EFFECTIVE'
                  and sh.required=true and sh.id in (:ids) and sh.starts_at<=:cutoff
            ), all_agent_turns as (
                select shift_id,employee_id from assigned_agent_turns
                union
                select shift_id,employee_id from console_absence_turns
            )
            select (select count(*) from console_absence_turns),
                   (select count(*) from all_agent_turns)
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("company",company)
            .setParameter("ids",ids).setParameter("cutoff",cutoff).getSingleResult();
        return new AbsenceCounts(((Number)counts[0]).longValue(),((Number)counts[1]).longValue());
    }

    /** D04 (Faltos registrados): misma regla que la tarjeta del dashboard; un turno sin agentes programados queda N/A. */
    private void fillAbsences(ObjectNode metric,UUID company,List<UUID> ids,Instant cutoff,ReportingPeriod period) {
        AbsenceCounts c=confirmedAbsences(company,ids,cutoff);
        if(c.agentTurns()==0){metric.put("reason","N/A: sin agentes-turno programados en el período");return;}
        metric.put("value",c.absences()).put("numerator",c.absences()).put("denominator",c.agentTurns())
            .put("meanPerShift",c.absences()/("WEEK".equals(period.type())?7d:1d))
            .put("sourceId","/api/dashboard/confirmed-absences")
            .put("reason","Regla de /api/dashboard/confirmed-absences: faltos = personas-turno con ausencia efectiva confirmada en Consola; denominador = agentes-turno programados de turnos iniciados");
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
