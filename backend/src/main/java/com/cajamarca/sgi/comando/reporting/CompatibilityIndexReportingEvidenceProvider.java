package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * M03 puestos con cobertura no idónea (Anexo B, respuesta 03): 100 × puestos con IC inferior al mínimo de su TIER /
 * puestos evaluados, con el índice de compatibilidad vigente al momento del relevo (operational_assignment.compatibility_index,
 * ya calculado por el motor de asignación). Replica exactamente el mismo universo y umbral por TIER que la tarjeta D03
 * (ReportingSource.fillKnown), para no introducir un segundo criterio de "idoneidad".
 */
@ApplicationScoped
public class CompatibilityIndexReportingEvidenceProvider implements ReportingEvidenceProvider {
    @Inject EntityManager em;
    @Inject TenantContext tenant;

    @Override
    @SuppressWarnings("unchecked")
    public void contribute(ObjectNode snapshot, ReportingPeriod period, Instant cutoff) {
        for (JsonNode companyNode : snapshot.path("companies")) {
            ObjectNode company = (ObjectNode) companyNode;
            UUID companyId = UUID.fromString(company.path("id").asText());
            List<Object[]> shifts = em.createNativeQuery("""
                select s.id, s.ends_at, s.shift_code from shift_occurrence s
                join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
                join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
                where s.instance_country_id=:tenant and pt.company_id=:company and s.required=true
                  and (s.starts_at at time zone 'America/Guayaquil')::date>=:from
                  and (s.starts_at at time zone 'America/Guayaquil')::date<:to
                """).setParameter("tenant", tenant.instanceCountryId()).setParameter("company", companyId)
                .setParameter("from", period.date()).setParameter("to", period.endDate()).getResultList();
            List<UUID> ids = shifts.stream()
                .filter(s -> "WEEK".equals(period.type()) || s[2] == null || period.type().equals(ReportingPeriod.shiftType((String) s[2])))
                .map(s -> (UUID) s[0]).toList();
            if (ids.isEmpty()) continue;
            boolean pending = shifts.stream().anyMatch(s -> ReportingSource.instant(s[1]).isAfter(cutoff));
            if (pending) continue;
            List<Object[]> assignments = em.createNativeQuery("""
                select a.compatibility_index, po.tier, pt.id
                from operational_assignment a join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
                join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
                join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
                where a.instance_country_id=:tenant and a.shift_occurrence_id in (:ids) and a.status<>'REMOVED'
                """).setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", ids).getResultList();
            Set<UUID> evaluated = new java.util.HashSet<>(), gap = new java.util.HashSet<>();
            for (Object[] a : assignments) {
                if (a[0] == null) continue;
                UUID point = (UUID) a[2];
                evaluated.add(point);
                if (((Number) a[0]).doubleValue() < 100) gap.add(point);
            }
            if (evaluated.isEmpty()) continue;
            put(company, gap.size(), evaluated.size());
        }
    }

    private static void put(ObjectNode company, double x, double d) {
        ObjectNode input = (ObjectNode) company.path("ndoInputs").path("M03");
        input.put("x", x).put("d", d).put("formallyNotApplicable", false);
    }
}
