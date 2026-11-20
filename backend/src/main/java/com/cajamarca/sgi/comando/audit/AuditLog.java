package com.cajamarca.sgi.comando.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Módulo de auditoría (tabla audit_event): cada decisión sobre una sanción o un incidente queda con quién la tomó,
 * su rol, si fue humana o automática y el cambio de estado. Lo consulta la pantalla Auditoría (AuditResource).
 *
 * Campos que lee la pantalla desde payload_json: action, actor, actorRole, human, previousStatus, resultingStatus, comment.
 */
@ApplicationScoped
public class AuditLog {
    public static final String ENTITY_SANCTION = "SANCTION";
    public static final String ENTITY_INCIDENT = "INCIDENT";

    @Inject EntityManager em;
    @Inject ObjectMapper mapper;

    /** Una entrada de auditoría. {@code details} agrega datos propios del módulo (se guardan junto a los comunes). */
    public void record(UUID tenant, String entityType, UUID entityId, String eventType, String action, String actor,
                       String actorRole, boolean human, String previousStatus, String resultingStatus, String comment,
                       Map<String, Object> details) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", action);
        payload.put("actor", actor);
        payload.put("actorRole", actorRole);
        payload.put("human", human);
        payload.put("previousStatus", previousStatus);
        payload.put("resultingStatus", resultingStatus);
        payload.put("comment", comment);
        if (details != null) details.forEach(payload::putIfAbsent);
        String json;
        try { json = mapper.writeValueAsString(payload); }
        catch (JsonProcessingException error) { throw new IllegalStateException("No se pudo serializar la auditoría", error); }
        em.createNativeQuery("""
            insert into audit_event(instance_country_id,event_type,entity_type,entity_id,actor_id,occurred_at,payload_json)
            values(:tenant,:type,:entity,:id,null,:at,:payload)
            """)
            .setParameter("tenant", tenant).setParameter("type", eventType).setParameter("entity", entityType)
            .setParameter("id", entityId).setParameter("at", Instant.now()).setParameter("payload", json).executeUpdate();
    }

    /** true si la entidad ya tiene alguno de esos eventos (para registrar una decisión una sola vez). */
    public boolean exists(UUID tenant, String entityType, UUID entityId, java.util.Collection<String> eventTypes) {
        Number n = (Number) em.createNativeQuery("""
            select count(*) from audit_event
            where instance_country_id=:tenant and entity_type=:entity and entity_id=:id and event_type in (:types)
            """).setParameter("tenant", tenant).setParameter("entity", entityType).setParameter("id", entityId)
            .setParameter("types", eventTypes).getSingleResult();
        return n.longValue() > 0;
    }
}
