package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.cajamarca.sgi.comando.operator.OperatorTasks;
import com.cajamarca.sgi.comando.operator.ReliefEvidencePhotos;
import com.cajamarca.sgi.comando.storage.StandardReferenceImage;
import com.cajamarca.sgi.comando.storage.StandardReferenceImages;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Fotos existentes de registros operativos, siempre limitadas al alcance de compañía del lector.
 * /references sirve lo que el agente recibe como guía: fotos estándar del destino y, en patrullas, el plano ATS del punto.
 */
@Path("/api/operation/events/{eventId}/evidences")
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class OperationalEvidenceResource {
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject EntityManager em;
    @Inject StorageService storage;
    @Inject ObjectMapper mapper;
    @Inject StandardReferenceImages references;
    @Inject ReliefEvidencePhotos reliefPhotoStore;
    @Inject com.cajamarca.sgi.comando.visint.FaceReferenceSource faceReferences;

    private static final int RELIEF = 0, LOGBOOK = 1, CONSIGNMENT_REQUEST = 2, OPERATIONAL_REPORT = 3, PATROL = 4, TASK = 5, POST_CLOSURE = 6, COMPLIANCE = 7;
    private record VisibleEvent(UUID pointId, int kind) {}
    /** target: el puesto, hito, campo o consigna al que pertenece la foto estándar (null en la foto del empleado). */
    private record Reference(UUID id, String source, String label, UUID target) {}
    private static final String EMPLOYEE_PHOTO = "EMPLOYEE_PHOTO";
    /** Para las consultas con lista cuando no hay ids que buscar. */
    private static final UUID NONE = new UUID(0, 0);

    @GET @Produces(MediaType.APPLICATION_JSON)
    public ArrayNode list(@PathParam("eventId") UUID eventId) {
        VisibleEvent event = visibleEvent(eventId);
        UUID pointId = event.pointId();
        ArrayNode result = mapper.createArrayNode();
        // Hito o campo de las fotos que no llegaron: su foto de referencia se muestra igual.
        Map<String, UUID> targets = new HashMap<>();
        List<Object[]> relief = reliefPhotos(eventId);
        // Fotos del puesto: el nombre que vio el agente (stationPhotos del contexto del relevo, de las fotos estándar del Puesto).
        List<String> stationNames = relief.isEmpty() ? List.of() : com.cajamarca.sgi.comando.operator.ReliefStationReviews.names(em, tenant.instanceCountryId(), eventId);
        for (Object[] row : relief) {
            UUID id = (UUID) row[0];
            if (row[2] != null && row[2].toString().startsWith("image/")) {
                ObjectNode node = result.addObject().put("id", id.toString()).put("source", "RELIEF").put("purpose", row[1].toString());
                String station = com.cajamarca.sgi.comando.operator.ReliefStationReviews.name(stationNames, row[1].toString());
                if (station != null) node.put("label", station);
            }
        }
        if (relief.isEmpty() && event.kind() == LOGBOOK) logbookPhotos(result, targets, eventId, pointId);
        else if (relief.isEmpty() && event.kind() == CONSIGNMENT_REQUEST) consignmentRequestPhotos(result, eventId);
        else if (relief.isEmpty() && event.kind() == OPERATIONAL_REPORT) operationalReportPhotos(result, eventId);
        else if (relief.isEmpty() && event.kind() == PATROL) patrolExecutionPhotos(result, targets, eventId, pointId);
        else if (relief.isEmpty() && event.kind() == COMPLIANCE) compliancePhotos(result, eventId, pointId);
        else if (relief.isEmpty() && pointId != null) for (Object[] row : linkedPhotos(eventId, pointId)) {
            UUID id = (UUID) row[0];
            if (row[1] != null && row[1].toString().startsWith("image/"))
                result.addObject().put("id", id.toString()).put("source", "OBJECT");
        }
        for (Object[] row : inventoryPhotos(eventId, null)) {
            if (row[1] != null && row[1].toString().startsWith("image/"))
                result.addObject().put("id", row[0].toString()).put("source", "INVENTORY").put("purpose", "inventory");
        }
        withReviews(result, targets, eventId, references(event, eventId), stationNames);
        return result;
    }

    /**
     * Resultado VISINT de cada foto del Agente (su última revisión): estado, coincidencia frente al umbral y la decisión del
     * monitorista, para que el detalle marque cuál pasó y cuál no. Y sus fotos de referencia (referenceIds, ids de /references)
     * para mostrarlas lado a lado: las que se enviaron a VISINT con esa foto o, si no se revisó, las del mismo puesto, hito o campo.
     */
    @SuppressWarnings("unchecked")
    private void withReviews(ArrayNode photos, Map<String, UUID> targets, UUID eventId, List<Reference> references, List<String> stationNames) {
        Map<UUID, ObjectNode> objects = new LinkedHashMap<>(), relief = new LinkedHashMap<>();
        photos.forEach(node -> {
            String source = node.path("source").asText();
            if ("OBJECT".equals(source)) objects.put(UUID.fromString(node.path("id").asText()), (ObjectNode) node);
            else if ("RELIEF".equals(source)) relief.put(UUID.fromString(node.path("id").asText()), (ObjectNode) node);
        });
        Map<String, List<UUID>> sent = new HashMap<>();
        if (!objects.isEmpty() || !relief.isEmpty()) {
            // La foto del relevo se guarda aparte; VISINT revisa su copia en evidence_object (client_evidence_id = la foto del relevo).
            List<Object[]> rows = em.createNativeQuery("""
                select e.id,e.client_evidence_id,e.target_id,t.execution_type,l.sort_order,v.status,v.match_score,v.match_threshold,v.monitor_decision,
                       v.reference_employee_id,(select string_agg(cast(s.standard_image_id as text),',' order by s.position) from visual_review_standard s where s.review_id=v.id),
                       t.group_id,t.payload_json,
                       case t.target_type when 'CONSIGNMENT_EVIDENCE' then (select c.name from consignment_evidence c where c.id=t.target_id and c.instance_country_id=t.instance_country_id)
                                          when 'LOGBOOK_FIELD' then (select f.name from logbook_protocol_field f where f.id=t.target_id and f.instance_country_id=t.instance_country_id) end
                from evidence_object e
                join task_execution_evidence l on l.evidence_id=e.id
                join task_execution t on t.id=l.task_execution_id and t.instance_country_id=e.instance_country_id
                left join lateral (select r.id,r.status,r.match_score,r.match_threshold,r.monitor_decision,r.reference_employee_id from visual_review r
                                    where r.instance_country_id=t.instance_country_id and r.task_execution_id=t.id order by r.created_at desc limit 1) v on true
                where e.instance_country_id=:tenant and (e.id in (:objects) or (e.event_id=:event and e.client_evidence_id in (:relief)))""")
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId)
                .setParameter("objects", objects.isEmpty() ? List.of(NONE) : List.copyOf(objects.keySet()))
                .setParameter("relief", relief.isEmpty() ? List.of(NONE) : List.copyOf(relief.keySet())).getResultList();
            for (Object[] row : rows) {
                ObjectNode node = objects.get((UUID) row[0]);
                // El caso VISINT de una sola foto la nombra como el detalle del registro: su lugar en el relevo, la evidencia de la consigna o el campo.
                if (node != null && !node.has("label")) labeled(node, row[13] != null ? row[13].toString() : reliefLabel(row[3], (Number) row[4], (UUID) row[11], row[12]));
                if (node == null) node = relief.get((UUID) row[1]);
                if (node == null) continue;
                String id = node.path("id").asText();
                if (row[2] != null && objects.containsKey((UUID) row[0])) targets.put(id, (UUID) row[2]);
                if (row[5] == null) continue;
                node.put("visintStatus", row[5].toString());
                if (row[6] instanceof Number score) node.put("matchScore", score.doubleValue());
                if (row[7] instanceof Number threshold) node.put("matchThreshold", threshold.doubleValue());
                if (row[8] != null) node.put("monitorDecision", row[8].toString());
                List<UUID> used = new ArrayList<>();
                if (row[10] != null) for (String image : row[10].toString().split(",")) used.add(UUID.fromString(image));
                else if (row[9] != null) used.add((UUID) row[9]);
                // Con cada foto del puesto se envían todas las fotos estándar del Puesto, en su orden: la de su lugar es station_N.
                int station = com.cajamarca.sgi.comando.operator.ReliefStationReviews.TYPE.equals(row[3]) ? stationIndex(purpose(row[12])) : -1;
                sent.put(id, used.size() > 1 && station >= 0 && station < used.size() ? List.of(used.get(station)) : used);
            }
        }
        if (references.isEmpty()) return;
        Set<UUID> available = references.stream().map(Reference::id).collect(Collectors.toSet());
        for (JsonNode node : photos) {
            String id = node.path("id").asText();
            List<UUID> own = sent.getOrDefault(id, List.of()).stream().filter(available::contains).toList();
            if (own.isEmpty() && targets.get(id) != null)
                own = references.stream().filter(ref -> targets.get(id).equals(ref.target())).map(Reference::id).toList();
            if (own.isEmpty() && "RELIEF".equals(node.path("source").asText())) own = stationReference(node.path("purpose").asText(), stationNames, references);
            if (own.isEmpty()) continue;
            ArrayNode ids = ((ObjectNode) node).putArray("referenceIds");
            own.forEach(ref -> ids.add(ref.toString()));
        }
    }

    /** Nombre de la foto de un caso VISINT del relevo (rostro, porte o foto del puesto), el mismo que lleva en el detalle del relevo. */
    private String reliefLabel(Object type, Number order, UUID reliefId, Object payload) {
        if (com.cajamarca.sgi.comando.operator.ReliefFaceReviews.TYPE.equals(type)) return "Rostro del agente entrante";
        // Porte: la ejecución lleva dos fotos, frente y perfil, en ese orden.
        if (com.cajamarca.sgi.comando.operator.ReliefUniformReviews.TYPE.equals(type)) return order.intValue() == 1 ? "Uniforme · frente" : "Uniforme · perfil";
        if (!com.cajamarca.sgi.comando.operator.ReliefStationReviews.TYPE.equals(type)) return null;
        return com.cajamarca.sgi.comando.operator.ReliefStationReviews.name(
            com.cajamarca.sgi.comando.operator.ReliefStationReviews.names(em, tenant.instanceCountryId(), reliefId), purpose(payload));
    }

    /** Qué foto del relevo es la de una ejecución (payload_json); vacío si no lo dice. */
    private String purpose(Object payload) {
        if (payload == null) return "";
        try { return mapper.readTree(payload.toString()).path("purpose").asText(); }
        catch (com.fasterxml.jackson.core.JsonProcessingException e) { return ""; }
    }

    /** Lugar del puesto de una foto station_N: su posición entre las fotos estándar del Puesto; -1 si no es una foto del puesto. */
    private static int stationIndex(String purpose) {
        return purpose.matches("station_[0-9]") ? purpose.charAt(purpose.length() - 1) - '0' : -1;
    }

    /**
     * Foto del puesto sin revisión VISINT: la foto estándar de su mismo lugar, solo si conserva el nombre que vio el agente en el
     * relevo. Si el puesto cambió sus fotos después, no se empareja: el detalle las muestra aparte.
     */
    private static List<UUID> stationReference(String purpose, List<String> stationNames, List<Reference> references) {
        int index = stationIndex(purpose);
        UUID post = references.stream().map(Reference::target).filter(Objects::nonNull).findFirst().orElse(null);
        if (index < 0 || post == null || index >= stationNames.size()) return List.of();
        List<com.cajamarca.sgi.comando.operator.ReliefStationReviews.Station> stations = com.cajamarca.sgi.comando.operator.ReliefStationReviews.stations(post);
        if (index >= stations.size() || !stations.get(index).title().equals(stationNames.get(index))) return List.of();
        UUID image = stations.get(index).standardImageId();
        return references.stream().map(Reference::id).filter(id -> id.equals(image)).toList();
    }

    @GET @Path("/{photoId}/content") @Produces("image/*")
    public Response content(@PathParam("eventId") UUID eventId, @PathParam("photoId") UUID photoId) {
        VisibleEvent event = visibleEvent(eventId);
        // Cada fuente consulta solo la foto pedida: no se cargan los demás archivos del evento.
        if ((event.pointId() != null && !linkedPhotos(eventId, event.pointId(), event.kind(), photoId).isEmpty()) || !inventoryPhotos(eventId, photoId).isEmpty()
            || !ownPhotos(eventId, OperatorTasks.CONSIGNMENT_REQUEST, photoId).isEmpty() || !ownPhotos(eventId, OperatorTasks.OPERATIONAL_REPORT, photoId).isEmpty()) {
            EvidenceObject object = EvidenceObject.find("id=?1 and instanceCountryId=?2 and status in ?3",
                photoId, tenant.instanceCountryId(), List.of("STORED", "ATTACHED")).firstResult();
            if (object != null && object.contentType != null && object.contentType.startsWith("image/"))
                return image(storage.read(object.bucket, object.objectKey), object.contentType);
        }
        Object[] relief = reliefPhoto(eventId, photoId);
        if (relief != null && relief[0] != null && relief[0].toString().startsWith("image/"))
            return image(reliefPhotoStore.read(relief[1], relief[2], relief[3]), relief[0].toString());
        byte[] patrol = embeddedPhoto(patrolPhotoJson(eventId, photoId));
        if (patrol != null) return image(patrol, "image/jpeg");
        throw new NotFoundException("Fotografía no encontrada");
    }

    @GET @Path("/references") @Produces(MediaType.APPLICATION_JSON)
    public ArrayNode referenceList(@PathParam("eventId") UUID eventId) {
        ArrayNode result = mapper.createArrayNode();
        for (Reference ref : references(visibleEvent(eventId), eventId))
            result.addObject().put("id", ref.id().toString()).put("source", ref.source()).put("label", ref.label());
        return result;
    }

    @GET @Path("/references/{imageId}/content") @Produces("image/*")
    public Response referenceContent(@PathParam("eventId") UUID eventId, @PathParam("imageId") UUID imageId) {
        VisibleEvent event = visibleEvent(eventId);
        Reference ref = references(event, eventId).stream().filter(r -> r.id().equals(imageId)).findFirst()
            .orElseThrow(() -> new NotFoundException("Foto de referencia no encontrada"));
        // Revisión de rostro: la referencia es la foto del empleado en DHO (la misma que usó VISINT), no una foto estándar guardada.
        if (EMPLOYEE_PHOTO.equals(ref.source())) {
            try {
                com.cajamarca.sgi.comando.visint.VisintPort.InlineRef photo = faceReferences.reference(tenant.instanceCountryId(), ref.id());
                return image(photo.content(), photo.contentType() == null ? "image/jpeg" : photo.contentType());
            } catch (RuntimeException e) {
                throw new NotFoundException("La foto del empleado no está disponible en DHO");
            }
        }
        List<Object[]> snapshot = em.createNativeQuery("select s.bucket,s.object_key,s.content_type from visual_review_standard s join visual_review r on r.id=s.review_id join task_execution te on te.id=r.task_execution_id and te.instance_country_id=r.instance_country_id where r.instance_country_id=:tenant and " + executions(event.kind(), "te") + " and s.standard_image_id=:image order by r.created_at desc")
            .setParameter("event", eventId).setParameter("tenant", tenant.instanceCountryId()).setParameter("image", imageId).setMaxResults(1).getResultList();
        if (!snapshot.isEmpty()) return image(storage.read(snapshot.get(0)[0].toString(), snapshot.get(0)[1].toString()), snapshot.get(0)[2].toString());
        StandardReferenceImage img = StandardReferenceImage.find("id=?1 and instanceCountryId=?2", imageId, tenant.instanceCountryId()).firstResult();
        if (img == null) throw new NotFoundException("Foto de referencia no encontrada");
        return image(references.read(img), img.contentType);
    }

    /** Solo metadatos de las fotos guía según el tipo de registro; los archivos se leen al servir cada una. */
    @SuppressWarnings("unchecked")
    private List<Reference> references(VisibleEvent event, UUID eventId) {
        List<Reference> out = new ArrayList<>();
        UUID t = tenant.instanceCountryId();
        // Lo que se envió a VISINT en las revisiones de este registro (copia guardada y foto DHO del rostro) y, para lo que no se
        // revisó, las vigentes: las del puesto si en el relevo solo se revisó el rostro, las de cada campo de Bitácora o evidencia de
        // la consigna sin revisión.
        if (event.kind() != PATROL) {
            out.addAll(sentToVisint(eventId, event.kind()));
            boolean partial = event.kind() == LOGBOOK || event.kind() == COMPLIANCE || (event.kind() == RELIEF && out.stream().allMatch(ref -> EMPLOYEE_PHOTO.equals(ref.source())));
            if (!out.isEmpty() && !partial) return out;
        }
        switch (event.kind()) {
            case RELIEF -> {
                List<Object> post = em.createNativeQuery("select post_id from relief_event where id=:event and instance_country_id=:tenant")
                    .setParameter("event", eventId).setParameter("tenant", t).getResultList();
                if (!post.isEmpty() && post.get(0) != null) standards(out, StandardReferenceImage.POST_CONFIG, Map.of(UUID.fromString(post.get(0).toString()), "Referencia del puesto"));
            }
            case POST_CLOSURE -> {
                List<Object> post = em.createNativeQuery("select post_id from operator_post_closure where id=:event and instance_country_id=:tenant")
                    .setParameter("event", eventId).setParameter("tenant", t).getResultList();
                if (!post.isEmpty()) standards(out, StandardReferenceImage.POST_CONFIG, Map.of(UUID.fromString(post.get(0).toString()), "Referencia del puesto"));
            }
            case PATROL -> {
                List<Object[]> checkpoints = em.createNativeQuery("""
                    select c.id,c.sequence_no,c.name from patrol_execution r
                    join patrol_plan pl on pl.id=r.patrol_plan_id and pl.instance_country_id=r.instance_country_id
                    join patrol_checkpoint c on c.patrol_definition_id=pl.patrol_definition_id and c.instance_country_id=r.instance_country_id
                    where r.id=:event and r.instance_country_id=:tenant order by c.sequence_no""")
                    .setParameter("event", eventId).setParameter("tenant", t).getResultList();
                standards(out, StandardReferenceImage.PATROL_CHECKPOINT, checkpoints.stream().collect(Collectors.toMap(
                    row -> UUID.fromString(row[0].toString()), row -> "Hito " + row[1] + " · " + row[2], (a, b) -> a, LinkedHashMap::new)));
            }
            case LOGBOOK -> {
                // Los campos declarados, los que exigen foto y no se tomó y los de la salida: el detalle muestra una fila de cada uno.
                Map<UUID, String> fields = new LinkedHashMap<>(logbookEvidenceFields(eventId));
                logbookMissingRequired(eventId, Set.copyOf(fields.keySet())).forEach(row -> fields.put(UUID.fromString(row[0].toString()), row[1].toString()));
                logbookExitEvidenceFields(eventId).forEach(fields::putIfAbsent);
                out.forEach(ref -> fields.remove(ref.target()));
                standards(out, StandardReferenceImage.LOGBOOK_FIELD, fields);
            }
            case COMPLIANCE -> {
                Map<UUID, String> evidences = complianceEvidences(eventId);
                // Solo las evidencias con foto: las demás no tienen una fila que comparar.
                evidences.keySet().retainAll(linkedPhotos(eventId, event.pointId(), COMPLIANCE, null).stream().map(row -> (UUID) row[2]).collect(Collectors.toSet()));
                out.forEach(ref -> evidences.remove(ref.target()));
                standards(out, StandardReferenceImage.CONSIGNMENT_EVIDENCE, evidences);
            }
            case TASK -> {
                List<Object[]> target = em.createNativeQuery("select target_type,target_id from task_execution where id=:event and instance_country_id=:tenant and execution_type<>'RELIEF_UNIFORM_CAPTURED'")
                    .setParameter("event", eventId).setParameter("tenant", t).getResultList();
                if (!target.isEmpty() && target.get(0)[1] != null)
                    standards(out, target.get(0)[0].toString(), Map.of(UUID.fromString(target.get(0)[1].toString()), "Foto estándar"));
            }
            default -> { }
        }
        return out;
    }

    /**
     * Ejecuciones del registro (alias t de task_execution): ella misma, las de su grupo (relevo, bitácora) o las de su ronda de patrulla.
     * El cumplimiento de una consigna no guarda sus fotos: son las de las evidencias de esa consigna en la misma asignación.
     */
    private static String executions(int kind, String t) {
        if (kind != COMPLIANCE) return "(" + t + ".id=:event or " + t + ".group_id=:event or " + t + ".patrol_execution_id=:event)";
        return "(" + t + ".target_type='CONSIGNMENT_EVIDENCE' and " + t + ".group_id=(select cc.assignment_id from consignment_compliance cc where cc.id=:event and cc.instance_country_id=:tenant) and "
            + t + ".target_id in (select ce.id from consignment_compliance cc join consignment_evidence ce on ce.consignment_id=cc.consignment_id and ce.instance_country_id=cc.instance_country_id where cc.id=:event and cc.instance_country_id=:tenant))";
    }

    /**
     * Referencias de las revisiones VISINT del registro tal como se enviaron: fotos estándar guardadas en la revisión (aunque después
     * cambien o se borren las del Hito), el modelo del documento (Bitácora) y, en el rostro, la foto del empleado en DHO.
     */
    @SuppressWarnings("unchecked")
    private List<Reference> sentToVisint(UUID eventId, int kind) {
        List<Object[]> rows = em.createNativeQuery("select r.validation_type,r.standard_target_type,r.standard_target_id,r.reference_employee_id,s.standard_image_id,s.position "
            + "from visual_review r join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id "
            + "left join visual_review_standard s on s.review_id=r.id where r.instance_country_id=:tenant and " + executions(kind, "t") + " order by r.created_at,s.position")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId).getResultList();
        List<Reference> out = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        Map<UUID, String> fieldNames = new HashMap<>();
        long standards = rows.stream().filter(r -> r[4] != null).map(r -> r[4].toString()).distinct().count();
        for (Object[] row : rows) {
            String type = row[0].toString();
            if ("FACE".equals(type)) {
                if (row[3] != null && seen.add(UUID.fromString(row[3].toString())))
                    out.add(new Reference(UUID.fromString(row[3].toString()), EMPLOYEE_PHOTO, "Foto del empleado (DHO)", null));
                continue;
            }
            if (row[4] == null || !seen.add(UUID.fromString(row[4].toString()))) continue;
            String base = kind == RELIEF ? "Referencia del puesto" : "Foto estándar";
            if ("CREDENTIAL".equals(type)) {
                base = "Modelo del documento";
                if (row[2] != null && "LOGBOOK_FIELD".equals(String.valueOf(row[1]))) {
                    UUID fieldId = UUID.fromString(row[2].toString());
                    String name = fieldNames.computeIfAbsent(fieldId, id -> {
                        List<Object> found = em.createNativeQuery("select name from logbook_protocol_field where id=:id").setParameter("id", id).getResultList();
                        return found.isEmpty() || found.get(0) == null ? "" : found.get(0).toString();
                    });
                    if (!name.isBlank()) base = name;
                }
            }
            out.add(new Reference(UUID.fromString(row[4].toString()), "STANDARD", standards > 1 ? base + " · " + row[5] : base,
                row[2] == null ? null : UUID.fromString(row[2].toString())));
        }
        return out;
    }

    /**
     * Fotos de un registro de Bitácora en el orden del formulario, cada una con el nombre de su campo (Credencial, Rostro…);
     * si la persona ya salió, primero las del ingreso y luego las de la salida («Ingreso · Rostro», «Salida · Rostro»).
     * Un campo declarado con foto que no llegó a Comando se informa como MISSING; un campo que el formulario exige con foto
     * y del que el Agente no declaró ninguna, como NOT_CAPTURED: el detalle muestra todas las fotos de la tarea, también las que faltan.
     */
    private void logbookPhotos(ArrayNode result, Map<String, UUID> targets, UUID eventId, UUID pointId) {
        Map<UUID, List<UUID>> byField = new LinkedHashMap<>();
        for (Object[] row : linkedPhotos(eventId, pointId))
            if (row[1] != null && row[1].toString().startsWith("image/"))
                byField.computeIfAbsent(row[2] == null ? null : UUID.fromString(row[2].toString()), k -> new ArrayList<>()).add((UUID) row[0]);
        Map<UUID, String> entry = logbookEvidenceFields(eventId), exit = logbookExitEvidenceFields(eventId);
        Map<String, String> origins = logbookExitOrigins(eventId);
        String entryPrefix = exit.isEmpty() ? "" : "Ingreso · ";
        // Un mismo campo en el ingreso y en la salida: la primera foto es del ingreso y las demás de la salida.
        entry.forEach((fieldId, name) -> {
            List<UUID> photos = byField.get(fieldId);
            List<UUID> own = photos == null ? null : exit.containsKey(fieldId) && photos.size() > 1 ? new ArrayList<>(photos.subList(0, 1)) : photos;
            if (photos != null) { if (own == photos) byField.remove(fieldId); else photos.remove(0); }
            logbookField(result, fieldId.toString(), entryPrefix + name, own);
            targets.put(fieldId.toString(), fieldId);
        });
        for (Object[] row : logbookMissingRequired(eventId, entry.keySet())) {
            result.addObject().put("id", row[0].toString()).put("source", "NOT_CAPTURED").put("label", entryPrefix + row[1]);
            targets.put(row[0].toString(), UUID.fromString(row[0].toString()));
        }
        exit.forEach((fieldId, name) -> {
            String origin = "LISTA_BLANCA".equals(origins.get(fieldId.toString())) ? " (de la lista autorizada)" : "";
            logbookField(result, "exit-" + fieldId, "Salida · " + name + origin, byField.remove(fieldId));
            targets.put("exit-" + fieldId, fieldId);
        });
        byField.values().forEach(photos -> photos.forEach(id -> result.addObject().put("id", id.toString()).put("source", "OBJECT")));
    }

    /** Fotos con que el Agente confirmó una consigna, en el orden de sus evidencias y cada una con el nombre de la suya. */
    private void compliancePhotos(ArrayNode result, UUID eventId, UUID pointId) {
        Map<UUID, List<UUID>> byEvidence = new HashMap<>();
        for (Object[] row : linkedPhotos(eventId, pointId, COMPLIANCE, null))
            if (row[1] != null && row[1].toString().startsWith("image/")) byEvidence.computeIfAbsent((UUID) row[2], k -> new ArrayList<>()).add((UUID) row[0]);
        complianceEvidences(eventId).forEach((evidenceId, name) -> {
            List<UUID> photos = byEvidence.getOrDefault(evidenceId, List.of());
            for (int i = 0; i < photos.size(); i++)
                result.addObject().put("id", photos.get(i).toString()).put("source", "OBJECT").put("label", photos.size() > 1 ? name + " · captura " + (i + 1) : name);
        });
    }

    /** Evidencias que pide la consigna de un cumplimiento, con su nombre y en su orden. */
    @SuppressWarnings("unchecked")
    private Map<UUID, String> complianceEvidences(UUID eventId) {
        List<Object[]> rows = em.createNativeQuery("select ce.id,ce.name from consignment_compliance cc join consignment_evidence ce on ce.consignment_id=cc.consignment_id and ce.instance_country_id=cc.instance_country_id where cc.id=:event and cc.instance_country_id=:tenant order by ce.sort_order,ce.id")
            .setParameter("event", eventId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        Map<UUID, String> out = new LinkedHashMap<>();
        rows.forEach(row -> out.put((UUID) row[0], row[1] == null ? "Fotografía" : row[1].toString()));
        return out;
    }

    /** missingId: id del lugar de una foto que no llegó (el campo; en la salida, «exit-campo», para no chocar con el del ingreso). */
    private static void logbookField(ArrayNode result, String missingId, String label, List<UUID> photos) {
        if (photos == null || photos.isEmpty()) result.addObject().put("id", missingId).put("source", "MISSING").put("label", label);
        else for (int i = 0; i < photos.size(); i++)
            result.addObject().put("id", photos.get(i).toString()).put("source", "OBJECT").put("label", photos.size() > 1 ? label + " · captura " + (i + 1) : label);
    }

    /** Campos de foto que el formulario del ingreso exige (evidence_required) y que el registro no declara: no hay foto que mostrar. */
    @SuppressWarnings("unchecked")
    private List<Object[]> logbookMissingRequired(UUID eventId, Set<UUID> declared) {
        List<Object[]> rows = em.createNativeQuery("""
            select f.id,min(f.name) from operator_logbook_record r
            join logbook_protocol_field f on f.instance_country_id=r.instance_country_id and f.protocol_id=r.protocol_id and f.accreditation_id=r.accreditation_id
            where r.id=:event and r.instance_country_id=:tenant and f.evidence_required and f.field_type in ('IMAGEN','DOCUMENTO')
            group by f.id order by min(f.section),min(f.sort_order)""")
            .setParameter("event", eventId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        return rows.stream().filter(row -> !declared.contains(UUID.fromString(row[0].toString()))).toList();
    }

    /**
     * Foto de referencia de una consigna nueva creada en SGI Operador (subida con targetType CONSIGNMENT_REQUEST).
     * Si la solicitud declara foto (hasPhoto) y el archivo aún no llegó, se informa como MISSING para que el detalle lo diga.
     */
    private void consignmentRequestPhotos(ArrayNode result, UUID eventId) {
        List<Object[]> photos = ownPhotos(eventId, OperatorTasks.CONSIGNMENT_REQUEST, null);
        for (Object[] row : photos)
            if (row[1] != null && row[1].toString().startsWith("image/"))
                result.addObject().put("id", row[0].toString()).put("source", "OBJECT").put("label", "Imagen de referencia");
        if (!photos.isEmpty()) return;
        List<?> declared = em.createNativeQuery("select has_photo from operator_consignment_review_request where id=:event and instance_country_id=:tenant")
            .setParameter("event", eventId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (!declared.isEmpty() && Boolean.TRUE.equals(declared.get(0)))
            result.addObject().put("id", eventId.toString()).put("source", "MISSING").put("label", "Imagen de referencia");
    }

    /**
     * Foto de un reporte operativo (Incidente, Hallazgo, Vulnerabilidad) de SGI Operador (subida con targetType OPERATIONAL_REPORT).
     * Si el reporte declara foto (photo_count) y el archivo aún no llegó, se informa como MISSING para que el detalle lo diga.
     */
    private void operationalReportPhotos(ArrayNode result, UUID eventId) {
        List<Object[]> photos = ownPhotos(eventId, OperatorTasks.OPERATIONAL_REPORT, null);
        for (Object[] row : photos)
            if (row[1] != null && row[1].toString().startsWith("image/"))
                result.addObject().put("id", row[0].toString()).put("source", "OBJECT").put("label", "Fotografía del reporte");
        if (!photos.isEmpty()) return;
        List<?> declared = em.createNativeQuery("select photo_count from operator_operational_report where id=:event and instance_country_id=:tenant")
            .setParameter("event", eventId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (!declared.isEmpty() && declared.get(0) instanceof Number n && n.intValue() > 0)
            result.addObject().put("id", eventId.toString()).put("source", "MISSING").put("label", "Fotografía del reporte");
    }

    /**
     * Fotos de una patrulla en el orden en que se cumplieron los Hitos, cada una con su Hito («Hito 1 · Nombre», igual que las fotos de referencia) o el punto creado en campo.
     * Un Hito en que el agente tomó foto (evidence.captured) pero sin foto unida se informa como MISSING; con stored=true si el
     * archivo sí está en Comando y solo falta unirlo.
     */
    @SuppressWarnings("unchecked")
    private void patrolExecutionPhotos(ArrayNode result, Map<String, UUID> targets, UUID eventId, UUID pointId) {
        Map<UUID, List<UUID>> byCheckpoint = new LinkedHashMap<>();
        for (Object[] row : linkedPhotos(eventId, pointId))
            if (row[1] != null && row[1].toString().startsWith("image/") && row[2] != null)
                byCheckpoint.computeIfAbsent(UUID.fromString(row[2].toString()), k -> new ArrayList<>()).add((UUID) row[0]);
        List<Object[]> executed = em.createNativeQuery("""
            select ce.id,ce.checkpoint_id,ce.evidence_json,coalesce('Hito '||c.sequence_no||' · '||c.name,ce.dynamic_name) from patrol_checkpoint_execution ce
            left join patrol_checkpoint c on c.id=ce.checkpoint_id and c.instance_country_id=ce.instance_country_id
            where ce.instance_country_id=:tenant and ce.patrol_execution_id=:event order by ce.validated_at,ce.id""")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId).getResultList();
        Set<UUID> seen = new HashSet<>(), unlinked = null;
        for (Object[] row : executed) {
            String label = row[3] == null ? null : row[3].toString(), json = (String) row[2];
            UUID checkpointId = row[1] == null ? null : UUID.fromString(row[1].toString());
            List<UUID> photos = checkpointId == null ? null : byCheckpoint.remove(checkpointId);
            if (photos != null) for (int i = 0; i < photos.size(); i++)
                labeled(result.addObject().put("id", photos.get(i).toString()).put("source", "OBJECT"), label == null || photos.size() == 1 ? label : label + " · captura " + (i + 1));
            else if (embeddedPhoto(json) != null) labeled(result.addObject().put("id", row[0].toString()).put("source", "PATROL"), label);
            // Un Hito repetido en la misma patrulla ya mostró sus fotos con la primera ejecución.
            else if (declaresPhoto(json) && (checkpointId == null || !seen.contains(checkpointId))) {
                ObjectNode missing = result.addObject().put("id", row[0].toString()).put("source", "MISSING");
                labeled(missing, label);
                // Solo se consulta si falta alguna foto.
                if (unlinked == null) unlinked = unlinkedPatrolPhotos(eventId);
                if (checkpointId != null && unlinked.contains(checkpointId)) missing.put("stored", true);
            }
            if (checkpointId != null) { seen.add(checkpointId); targets.put(row[0].toString(), checkpointId); }
        }
        byCheckpoint.values().forEach(photos -> photos.forEach(id -> result.addObject().put("id", id.toString()).put("source", "OBJECT")));
    }

    /**
     * Hitos de la ronda con una foto recibida que no quedó unida a su ejecución: la app sube primero el archivo y luego registra el
     * Hito, y ese segundo envío pudo fallar. La foto guarda la asignación y el Hito, no la ronda: solo cuenta la tomada mientras la
     * ronda estaba en curso, para no atribuirle la de otra ronda del mismo turno.
     */
    @SuppressWarnings("unchecked")
    private Set<UUID> unlinkedPatrolPhotos(UUID eventId) {
        return new HashSet<>((List<UUID>) em.createNativeQuery("""
            select distinct e.target_id from patrol_execution pe
            join evidence_object e on e.instance_country_id=pe.instance_country_id and e.assignment_id=pe.assignment_id
            where pe.id=:event and pe.instance_country_id=:tenant and e.target_type='PATROL_CHECKPOINT' and e.status='STORED'
              and e.content_type like 'image/%' and e.captured_at>=pe.started_at and (pe.finished_at is null or e.captured_at<=pe.finished_at)
              and not exists(select 1 from task_execution_evidence link where link.evidence_id=e.id)""")
            .setParameter("event", eventId).setParameter("tenant", tenant.instanceCountryId()).getResultList());
    }

    private static void labeled(ObjectNode node, String label) {
        if (label != null) node.put("label", label);
    }

    /** El Hito registra en la app que el agente tomó la foto ({"captured":true}). */
    private boolean declaresPhoto(String json) {
        if (json == null) return false;
        try { return mapper.readTree(json).path("captured").asBoolean(false); }
        catch (Exception ignored) { return false; }
    }

    /** Campos del registro de Bitácora que declaran foto (evidence_refs_json), con su nombre y en el orden del formulario. */
    private Map<UUID, String> logbookEvidenceFields(UUID eventId) {
        return logbookEvidenceFields(eventId, "evidence_refs_json");
    }

    /** Campos de la salida que declaran foto (exit_evidence_refs_json); vacío si la persona no ha salido. */
    private Map<UUID, String> logbookExitEvidenceFields(UUID eventId) {
        return logbookEvidenceFields(eventId, "exit_evidence_refs_json");
    }

    /** De dónde salió cada foto de la salida: CAMARA o LISTA_BLANCA (la foto guardada de la persona autorizada). */
    @SuppressWarnings("unchecked")
    private Map<String, String> logbookExitOrigins(UUID eventId) {
        List<Object> rows = em.createNativeQuery("select exit_evidence_origins_json from operator_logbook_record where id=:event and instance_country_id=:tenant")
            .setParameter("event", eventId).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        Map<String, String> out = new HashMap<>();
        if (!rows.isEmpty() && rows.get(0) != null) {
            try { mapper.readTree(rows.get(0).toString()).fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText())); }
            catch (Exception ignored) { out.clear(); }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, String> logbookEvidenceFields(UUID eventId, String column) {
        UUID t = tenant.instanceCountryId();
        List<Object> refs = em.createNativeQuery("select " + column + " from operator_logbook_record where id=:event and instance_country_id=:tenant")
            .setParameter("event", eventId).setParameter("tenant", t).getResultList();
        List<UUID> fieldIds = new ArrayList<>();
        if (!refs.isEmpty() && refs.get(0) != null) {
            try { mapper.readTree(refs.get(0).toString()).forEach(id -> fieldIds.add(UUID.fromString(id.asText()))); }
            catch (Exception ignored) { fieldIds.clear(); }
        }
        if (fieldIds.isEmpty()) return Map.of();
        List<Object[]> fields = em.createNativeQuery("select id,name from logbook_protocol_field where instance_country_id=:tenant and id in (:ids) order by section,sort_order")
            .setParameter("tenant", t).setParameter("ids", fieldIds).getResultList();
        return fields.stream().collect(Collectors.toMap(
            row -> UUID.fromString(row[0].toString()), row -> row[1].toString(), (a, b) -> a, LinkedHashMap::new));
    }

    /** Fotos estándar de varios destinos en una sola consulta, en el orden de los destinos y de su posición. */
    private void standards(List<Reference> out, String targetType, Map<UUID, String> labels) {
        if (labels.isEmpty()) return;
        List<StandardReferenceImage> images = StandardReferenceImage.list("instanceCountryId=?1 and targetType=?2 and targetId in ?3 order by position",
            tenant.instanceCountryId(), targetType, List.copyOf(labels.keySet()));
        labels.forEach((target, label) -> {
            List<StandardReferenceImage> own = images.stream().filter(img -> img.targetId.equals(target)).toList();
            for (StandardReferenceImage img : own)
                out.add(new Reference(img.id, "STANDARD", own.size() > 1 ? label + " · " + img.position : label, target));
        });
    }

    private static Response image(Object content, String contentType) {
        return Response.ok(content).type(contentType).header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").build();
    }

    /** Punto del registro y su tipo: el índice de la consulta que lo encontró (RELIEF, LOGBOOK, …, PATROL, TASK). */
    private VisibleEvent visibleEvent(UUID eventId) {
        String[] queries = {
            "select p.id,coalesce(p.company_id,cp.company_id) from relief_event r left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id left join point p on p.id=po.point_id and p.instance_country_id=r.instance_country_id left join coordination_post cp on cp.id=r.coordination_post_id and cp.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant",
            "select p.id,p.company_id from operator_logbook_record r join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant",
            "select p.id,p.company_id from operator_consignment_review_request r join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant",
            "select p.id,p.company_id from operator_operational_report r join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant",
            "select p.id,p.company_id from patrol_execution r join patrol_plan pl on pl.id=r.patrol_plan_id and pl.instance_country_id=r.instance_country_id join post po on po.id=pl.post_id and po.instance_country_id=r.instance_country_id join point p on p.id=po.point_id and p.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant",
            "select p.id,p.company_id from task_execution r join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant",
            "select p.id,p.company_id from operator_post_closure r join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id join point p on p.id=po.point_id and p.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant",
            "select p.id,p.company_id from consignment_compliance r join operational_assignment a on a.id=r.assignment_id and a.instance_country_id=r.instance_country_id join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=r.instance_country_id join post po on po.id=sh.post_id and po.instance_country_id=r.instance_country_id join point p on p.id=po.point_id and p.instance_country_id=r.instance_country_id where r.id=:event and r.instance_country_id=:tenant"
        };
        for (int kind = 0; kind < queries.length; kind++) {
            @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery(queries[kind]).setParameter("event", eventId)
                .setParameter("tenant", tenant.instanceCountryId()).getResultList();
            if (rows.isEmpty()) continue;
            if (rows.get(0)[1] == null) throw new NotFoundException("Registro fuera de alcance");
            scope.requireCompanyForCompanyRoles(UUID.fromString(rows.get(0)[1].toString()));
            return new VisibleEvent(rows.get(0)[0] == null ? null : UUID.fromString(rows.get(0)[0].toString()), kind);
        }
        throw new NotFoundException("Registro operativo no encontrado");
    }

    /** Solo metadatos: el contenido binario se lee únicamente al servir cada foto. */
    @SuppressWarnings("unchecked")
    private List<Object[]> reliefPhotos(UUID eventId) {
        return em.createNativeQuery("select id,purpose,content_type from operator_relief_evidence where instance_country_id=:tenant and event_id=:event order by created_at,purpose")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId).getResultList();
    }

    @SuppressWarnings("unchecked")
    private Object[] reliefPhoto(UUID eventId, UUID photoId) {
        List<Object[]> rows = em.createNativeQuery("select content_type,bucket,object_key,content from operator_relief_evidence where instance_country_id=:tenant and event_id=:event and id=:photo")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId).setParameter("photo", photoId).getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    @SuppressWarnings("unchecked")
    private String patrolPhotoJson(UUID eventId, UUID photoId) {
        List<String> rows = em.createNativeQuery("select evidence_json from patrol_checkpoint_execution where instance_country_id=:tenant and patrol_execution_id=:event and id=:photo")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId).setParameter("photo", photoId).getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Fotos de activos de inventario reportados en el relevo; con photoId solo esa foto. */
    @SuppressWarnings("unchecked")
    private List<Object[]> inventoryPhotos(UUID eventId, UUID photoId) {
        Query query = em.createNativeQuery("""
            select distinct e.id,e.content_type from evidence_object e
            join inventory_report_item_evidence link on link.evidence_id=e.id
            where e.instance_country_id=:tenant and e.event_id=:event and e.target_type='INVENTORY_ASSET' and e.status in ('STORED','ATTACHED')
            """ + (photoId == null ? "" : "and e.id=:photo ") + "order by e.id")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId);
        if (photoId != null) query.setParameter("photo", photoId);
        return query.getResultList();
    }

    /** Fotos cuyo evento es a la vez su destino (solicitud de consigna nueva, reporte operativo); con photoId solo esa foto. */
    @SuppressWarnings("unchecked")
    private List<Object[]> ownPhotos(UUID eventId, String targetType, UUID photoId) {
        Query query = em.createNativeQuery("""
            select e.id,e.content_type from evidence_object e
            where e.instance_country_id=:tenant and e.event_id=:event and e.target_id=:event and e.target_type=:type and e.status in ('STORED','ATTACHED')
            """ + (photoId == null ? "" : "and e.id=:photo ") + "order by e.captured_at,e.id")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId).setParameter("type", targetType);
        if (photoId != null) query.setParameter("photo", photoId);
        return query.getResultList();
    }

    private List<Object[]> linkedPhotos(UUID eventId, UUID pointId) {
        return linkedPhotos(eventId, pointId, TASK, null);
    }

    /** Con photoId restringe la consulta a esa foto; sin él lista todas las del evento. */
    @SuppressWarnings("unchecked")
    private List<Object[]> linkedPhotos(UUID eventId, UUID pointId, int kind, UUID photoId) {
        Query query = em.createNativeQuery("""
            select distinct e.id,e.content_type,e.target_id,task.capture_no from evidence_object e
            join task_execution_evidence link on link.evidence_id=e.id
            join task_execution task on task.id=link.task_execution_id and task.instance_country_id=e.instance_country_id
            where e.instance_country_id=:tenant and e.status in ('STORED','ATTACHED') and task.point_id=:point
              and """ + " " + executions(kind, "task") + " " + (photoId == null ? "" : "and e.id=:photo ") + "order by task.capture_no,e.id")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("event", eventId).setParameter("point", pointId);
        if (photoId != null) query.setParameter("photo", photoId);
        return query.getResultList();
    }

    private byte[] embeddedPhoto(String json) {
        if (json == null) return null;
        try {
            JsonNode data = mapper.readTree(json);
            String encoded = data.path("photoBase64").asText("");
            return encoded.isBlank() ? null : Base64.getDecoder().decode(encoded);
        } catch (Exception ignored) {
            return null;
        }
    }
}
