package com.cajamarca.sgi.comando.sanction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;

/** Resolves the replacement of the sanctioned employee, from the confirmed incident coverage only. */
@ApplicationScoped
public class SanctionIncidentReplacement {
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;

    public Long personaId(SanctionEntity sanction) {
        if (!SanctionRules.ORIGIN_INCIDENT.equals(sanction.originType)) return null;
        List<?> incidents = em.createNativeQuery("""
            select payload_json from incident_notification
            where id=:id and instance_country_id=:tenant and status='FINALIZED'
            """).setParameter("id", sanction.originId).setParameter("tenant", sanction.instanceCountryId).getResultList();
        if (incidents.isEmpty()) return null;
        JsonNode body;
        try { body = mapper.readTree(incidents.getFirst().toString()); }
        catch (Exception invalidJson) { return null; }
        UUID replacement = uuid(body, "replacementEmployeeId");
        UUID assignment = uuid(body, "coverageAssignmentId");
        UUID shift = uuid(body, "targetShiftId");
        if (replacement == null || assignment == null || shift == null || replacement.equals(sanction.employeeId)) return null;
        List<?> assignments = em.createNativeQuery("""
            select employee_id from operational_assignment
            where id=:id and instance_country_id=:tenant and shift_occurrence_id=:shift
            """).setParameter("id", assignment).setParameter("tenant", sanction.instanceCountryId)
            .setParameter("shift", shift).getResultList();
        if (assignments.isEmpty()) return null;
        // New incidents preserve the effective employee before coverage. Older incidents retain the planned employee.
        UUID replaced = body.has("coverageReplacedEmployeeId") ? uuid(body, "coverageReplacedEmployeeId")
            : assignments.getFirst() == null ? null : UUID.fromString(assignments.getFirst().toString());
        if (!sanction.employeeId.equals(replaced)) return null;
        List<?> people = em.createNativeQuery("""
            select persona_id from employee_operational_snapshot
            where instance_country_id=:tenant and employee_id=:employee
            """).setParameter("tenant", sanction.instanceCountryId).setParameter("employee", replacement).getResultList();
        if (people.size() != 1 || !(people.getFirst() instanceof Number person)) return null;
        long id = person.longValue();
        return id > 0 && !Long.valueOf(id).equals(sanction.personaId) ? id : null;
    }

    private static UUID uuid(JsonNode body, String name) {
        try { return body == null ? null : UUID.fromString(body.path(name).asText()); }
        catch (IllegalArgumentException invalidId) { return null; }
    }
}
