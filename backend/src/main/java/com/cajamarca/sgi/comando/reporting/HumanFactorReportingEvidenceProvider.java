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
 * M09 exceso de factor humano (Anexo B, respuesta 09): FHE (dashboard_human_factor_snapshot.required_personnel)
 * frente al personal NARE asignado a la compañía (dashboard_human_factor_workforce_snapshot.assigned_personnel),
 * capturados por HumanFactorSnapshotScheduler en los cortes 00:00/07:00/19:00 hora local. "Exceso es FHE &lt;
 * Personal Asignado"; x = max(0, asignado-FHE). d usa FHE como dotación autorizada: es la única cantidad de
 * "autorización de personal" con fuente confirmada; no existe otra tabla de dotación aprobada en persona-turnos.
 */
@ApplicationScoped
public class HumanFactorReportingEvidenceProvider implements ReportingEvidenceProvider {
    @Inject EntityManager em;
    @Inject TenantContext tenant;

    @Override
    public void contribute(ObjectNode snapshot, ReportingPeriod period, Instant cutoff) {
        Instant boundary = boundary(period);
        if (boundary.isAfter(cutoff)) return;
        for (JsonNode companyNode : snapshot.path("companies")) {
            ObjectNode company = (ObjectNode) companyNode;
            UUID companyId = UUID.fromString(company.path("id").asText());
            Double fhe = fhe(companyId, boundary);
            Long assigned = assigned(companyId, boundary);
            if (fhe == null || assigned == null) continue;
            put(company, Math.max(0, assigned - fhe), fhe);
        }
    }

    /** Corte de captura más cercano al cierre del período (scheduler fijo a 00/07/19 hora local). */
    private Instant boundary(ReportingPeriod period) {
        ZonedDateTime local = period.date().atStartOfDay(ReportingPeriod.ZONE);
        return switch (period.type()) {
            case "DAY" -> local.withHour(19).toInstant();
            case "NIGHT" -> local.plusDays(1).withHour(7).toInstant();
            default -> local.plusDays(7).withHour(7).toInstant(); // WEEK: tras el nocturno domingo→lunes
        };
    }

    private Double fhe(UUID company, Instant boundary) {
        Object value = em.createNativeQuery("""
            select sum(required_personnel) from dashboard_human_factor_snapshot
            where instance_country_id=:tenant and captured_at=:boundary and company_id=:company
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("boundary", boundary)
            .setParameter("company", company).getSingleResult();
        return value == null ? null : ((Number) value).doubleValue();
    }

    private Long assigned(UUID company, Instant boundary) {
        Object value = em.createNativeQuery("""
            select max(assigned_personnel) from dashboard_human_factor_workforce_snapshot
            where instance_country_id=:tenant and captured_at=:boundary and company_id=:company
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("boundary", boundary)
            .setParameter("company", company).getSingleResult();
        return value == null ? null : ((Number) value).longValue();
    }

    private static void put(ObjectNode company, double x, double d) {
        ObjectNode input = (ObjectNode) company.path("ndoInputs").path("M09");
        input.put("x", x).put("d", d).put("formallyNotApplicable", false);
    }
}
