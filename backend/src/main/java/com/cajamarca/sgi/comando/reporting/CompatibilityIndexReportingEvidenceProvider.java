package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * M03 puntos con cobertura no idónea por compatibilidad (Anexo B, respuesta 03): 100 × puntos con algún puesto cuyo
 * agente que lo cubrió tenía IC vigente al relevo menor a 100 / puntos evaluados. Usa la misma población y regla que
 * la tarjeta D03 (ReportingSource.icCoverageRows) y que /api/dashboard/suitability: el IC sale solo del relevo y, sin
 * IC guardado, cuenta como 0 (insuficiente).
 */
@ApplicationScoped
public class CompatibilityIndexReportingEvidenceProvider implements ReportingEvidenceProvider {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ReportingSource source;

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
            Set<UUID> evaluated = new HashSet<>(), gap = new HashSet<>();
            for (Object[] r : source.icCoverageRows(ids, cutoff)) {
                UUID point = (UUID) r[0];
                evaluated.add(point);
                if (Boolean.TRUE.equals(r[1])) gap.add(point);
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
