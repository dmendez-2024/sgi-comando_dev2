package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Imágenes de una sanción, en orden (máximo 3), sin importar su origen:
 * Supervisión → imágenes del paso 6; Incidente → "Evidencia de la sanción" (hasta 3, opcional). Un incidente
 * guardado antes de esa sección (sin la lista sanctionImages) usa las imágenes de su descripción.
 */
@ApplicationScoped
public class SanctionEvidence {
    public static final int MAX_IMAGES = 3;
    static final String SANCTION_IMAGES = "sanctionImages";

    @Inject EntityManager em;
    @Inject ObjectMapper mapper;

    public List<EvidenceObject> images(UUID tenant, String originType, UUID originId) {
        return switch (originType) {
            case SanctionRules.ORIGIN_INCIDENT -> incident(tenant, originId);
            case SanctionRules.ORIGIN_SUPERVISION -> supervision(tenant, originId);
            // La falta del sistema no tiene fotos: su evidencia es el registro del cierre de turno.
            default -> List.of();
        };
    }

    private List<EvidenceObject> supervision(UUID tenant, UUID evaluationId) {
        @SuppressWarnings("unchecked") List<Object> ids = em.createNativeQuery(
            "select evidence_id from supervisor_evaluation_sanction_image where evaluation_id=:e order by position")
            .setParameter("e", evaluationId).getResultList();
        List<EvidenceObject> out = new ArrayList<>();
        for (Object id : ids) {
            EvidenceObject o = EvidenceObject.find("id=?1 and instanceCountryId=?2 and targetType=?3",
                id, tenant, "SUPERVISOR_SANCTION_IMAGE").firstResult();
            if (o != null && out.size() < MAX_IMAGES) out.add(o);
        }
        return out;
    }

    /** Solo las imágenes que el incidente todavía referencia en la sección, en el orden en que aparecen. */
    private List<EvidenceObject> incident(UUID tenant, UUID incidentId) {
        @SuppressWarnings("unchecked") List<Object> payloads = em.createNativeQuery(
            "select payload_json from incident_notification where id=:id and instance_country_id=:t")
            .setParameter("id", incidentId).setParameter("t", tenant).getResultList();
        if (payloads.isEmpty()) return List.of();
        JsonNode payload;
        try { payload = mapper.readTree(payloads.getFirst().toString()); }
        catch (Exception e) { return List.of(); }
        boolean own = payload.has(SANCTION_IMAGES);
        JsonNode refs = payload.path(own ? SANCTION_IMAGES : "descriptionImages");
        String targetType = own ? "INCIDENT_SANCTION" : "INCIDENT_DESCRIPTION";
        List<EvidenceObject> out = new ArrayList<>();
        for (JsonNode ref : refs) {
            if (out.size() >= MAX_IMAGES) break;
            UUID client;
            try { client = UUID.fromString(ref.path("id").asText()); } catch (IllegalArgumentException e) { continue; }
            EvidenceObject o = EvidenceObject.find(
                "instanceCountryId=?1 and incidentId=?2 and clientEvidenceId=?3 and targetType=?4 and status='ATTACHED'",
                tenant, incidentId, client, targetType).firstResult();
            if (o != null) out.add(o);
        }
        return out;
    }
}
