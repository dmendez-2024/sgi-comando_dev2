package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.UUID;

/**
 * M10 rotación de personal (Anexo B, respuesta 10): 100 × bajas del período / dotación promedio del período.
 * Bajas = employee_separation_event (incluye cierres de cliente/punto/puesto, no solo renuncia/despido).
 * Dotación = puestos PRIMARY activos en company_membership; la tabla solo contiene la cadena completa de
 * Operaciones: Seguridad Física (Director Nacional de Operaciones → Agente de Seguridad) en esta instancia,
 * por lo que no se filtra por role_code. Promedio = (dotación al inicio + dotación al cierre) / 2.
 */
@ApplicationScoped
public class PersonnelRotationReportingEvidenceProvider implements ReportingEvidenceProvider {
    @Inject EntityManager em;
    @Inject TenantContext tenant;

    @Override
    public void contribute(ObjectNode snapshot, ReportingPeriod period, Instant cutoff) {
        Instant start = period.date().atStartOfDay(ReportingPeriod.ZONE).toInstant();
        Instant end = period.endDate().atStartOfDay(ReportingPeriod.ZONE).toInstant();
        if (end.isAfter(cutoff)) return;
        for (JsonNode companyNode : snapshot.path("companies")) {
            ObjectNode company = (ObjectNode) companyNode;
            UUID companyId = UUID.fromString(company.path("id").asText());
            long separations = separations(companyId, start, end);
            Long headcountStart = headcount(companyId, start);
            Long headcountEnd = headcount(companyId, end);
            if (headcountStart == null || headcountEnd == null) continue;
            double average = (headcountStart + headcountEnd) / 2.0;
            if (average <= 0) continue;
            put(company, separations, average);
        }
    }

    private long separations(UUID company, Instant start, Instant end) {
        return ((Number) em.createNativeQuery("""
            select count(*) from employee_separation_event
            where instance_country_id=:tenant and company_id=:company and effective_at>=:start and effective_at<:end
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("company", company)
            .setParameter("start", start).setParameter("end", end).getSingleResult()).longValue();
    }

    private Long headcount(UUID company, Instant at) {
        Object value = em.createNativeQuery("""
            select count(*) from company_membership
            where instance_country_id=:tenant and company_id=:company and membership_type='PRIMARY'
              and starts_at<=:at and (ends_at is null or ends_at>:at)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("company", company)
            .setParameter("at", at).getSingleResult();
        return value == null ? null : ((Number) value).longValue();
    }

    private static void put(ObjectNode company, double x, double d) {
        ObjectNode input = (ObjectNode) company.path("ndoInputs").path("M10");
        input.put("x", x).put("d", d).put("formallyNotApplicable", false);
    }
}
