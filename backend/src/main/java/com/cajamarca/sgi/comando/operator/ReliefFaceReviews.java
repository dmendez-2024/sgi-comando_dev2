package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.execution.*;
import com.cajamarca.sgi.comando.storage.*;
import com.cajamarca.sgi.comando.visint.VisualReviewService;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;

/**
 * Rostro del agente entrante en el relevo (entrant_face) como ejecución RELIEF_FACE_CAPTURED con una revisión VISINT FACE:
 * VISINT compara la foto con la foto del empleado en DHO (la misma de Asignaciones). Se activa por instancia (país) desde
 * la base ({@link com.cajamarca.sgi.comando.settings.VisintFaceSettings}, tabla operational_setting; encendida por defecto desde V168).
 * Igual que las fotos del puesto, nunca bloquea el relevo: el resultado solo se informa en Operación.
 */
@ApplicationScoped
public class ReliefFaceReviews {
    public static final String TYPE = "RELIEF_FACE_CAPTURED";
    public static final String PURPOSE = "entrant_face";

    @Inject EntityManager em;
    @Inject StorageService storage;
    @Inject VisualReviewService reviews;
    @Inject com.cajamarca.sgi.comando.settings.VisintFaceSettings settings;

    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(ReliefFaceReviews.class);

    /** Relevo ya guardado: datos para registrar la revisión de rostro después de confirmarlo. */
    public record ReliefReceived(UUID tenant, UUID reliefId, UUID assignmentId, UUID shiftId, UUID pointId, UUID postId, UUID employee,
                                 String username, Instant executedAt, JsonNode batch) {}

    /** true si la instancia tiene activa la validación del rostro en el relevo (parámetro de base). */
    public boolean enabled(UUID tenant) { return settings.enabled(tenant); }

    /**
     * Se ejecuta solo si el relevo se confirmó (AFTER_SUCCESS) y en su propia transacción: si falla el registro de la foto o de la
     * revisión (MinIO, base de datos, etc.), el relevo ya quedó guardado y el error solo se deja en el log. El parámetro de
     * activación se vuelve a leer dentro de esa transacción (enqueue).
     */
    void onReliefReceived(@jakarta.enterprise.event.Observes(during=jakarta.enterprise.event.TransactionPhase.AFTER_SUCCESS) ReliefReceived r) {
        enqueueSafely(r);
    }

    /** Registra la revisión de rostro en una transacción nueva; nunca lanza. Devuelve el estado o ERROR si no se pudo registrar. */
    public String enqueueSafely(ReliefReceived r) {
        try {
            return io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(() -> enqueue(r.tenant(), r.reliefId(), r.assignmentId(), r.shiftId(),
                r.pointId(), r.postId(), r.employee(), r.username(), r.executedAt(), r.batch()));
        } catch (RuntimeException e) {
            LOG.warnf("relief_face_review_not_registered relief=%s employee=%s error=%s", r.reliefId(), r.employee(), e.getMessage());
            return "ERROR";
        }
    }

    /**
     * Registra la foto del rostro del entrante y encola su revisión en la transacción en curso.
     * Devuelve QUEUED_FOR_VISINT, o NOT_REQUESTED si está desactivado o el relevo no trae la foto.
     */
    @SuppressWarnings("unchecked")
    public String enqueue(UUID tenant, UUID reliefId, UUID assignmentId, UUID shiftId, UUID pointId, UUID postId, UUID employee, String username,
                          Instant executedAt, JsonNode batch) {
        if (!settings.enabled(tenant)) return "NOT_REQUESTED";
        List<Object[]> photos = em.createNativeQuery("""
            select id,sha256,bucket,object_key,size_bytes,content from operator_relief_evidence
            where instance_country_id=:t and event_id=:e and purpose=:p""")
            .setParameter("t", tenant).setParameter("e", reliefId).setParameter("p", PURPOSE).setMaxResults(1).getResultList();
        if (photos.isEmpty()) return "NOT_REQUESTED";
        Object[] p = photos.get(0);
        UUID photoId = (UUID) p[0];
        JsonNode event = batch.path("events").path(0);
        Double lat = event.path("latitude").isNumber() ? event.path("latitude").asDouble() : null;
        Double lng = event.path("longitude").isNumber() ? event.path("longitude").asDouble() : null;
        Double acc = event.path("accuracyM").isNumber() ? event.path("accuracyM").asDouble() : null;

        EvidenceObject o = new EvidenceObject();
        o.id = UUID.randomUUID(); o.instanceCountryId = tenant; o.clientEvidenceId = photoId; o.uploadBatchId = ReliefContract.uuid(batch, "batchId");
        o.eventId = reliefId; o.assignmentId = assignmentId; o.employeeId = employee; o.username = username;
        o.targetType = StandardReferenceImage.POST_CONFIG; o.targetId = postId;
        if (p[3] != null) {
            // La foto ya está en MinIO (la subió el PUT del relevo): se referencia el mismo objeto, sin copiarlo.
            o.bucket = (String) p[2]; o.objectKey = (String) p[3]; o.contentType = ReliefEvidencePhotos.CONTENT_TYPE; o.sizeBytes = ((Number) p[4]).longValue();
        } else {
            // Foto antigua guardada en content: se sube una copia.
            byte[] bytes = (byte[]) p[5];
            String ct = Optional.ofNullable(ImageSniffer.detect(bytes)).orElse("image/jpeg");
            ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
            o.bucket = storage.evidenceBucket();
            o.objectKey = String.format("evidence/%04d/%02d/%s/%s.%s", now.getYear(), now.getMonthValue(), reliefId, o.id, ImageSniffer.extension(ct));
            o.contentType = ct; o.sizeBytes = bytes.length;
            storage.put(o.bucket, o.objectKey, bytes, ct);
        }
        o.sha256 = ((String) p[1]).trim(); o.capturedAt = executedAt;
        o.latitude = lat; o.longitude = lng; o.accuracyM = acc; o.flags = "";
        o.source = "CAMERA"; o.status = "ATTACHED"; o.receivedAt = Instant.now();
        o.persist();

        TaskExecution x = new TaskExecution();
        x.id = UUID.randomUUID(); x.instanceCountryId = tenant; x.executionType = TYPE; x.assignmentId = assignmentId; x.shiftOccurrenceId = shiftId;
        x.pointId = pointId; x.postId = postId; x.employeeId = employee; x.username = username;
        x.targetType = StandardReferenceImage.POST_CONFIG; x.targetId = postId; x.protocolVersionNo = 0;
        x.groupId = reliefId; x.reliefEvidenceId = photoId; x.executedAt = executedAt; x.receivedAt = Instant.now();
        x.latitude = lat; x.longitude = lng; x.accuracyM = acc;
        x.batchId = ReliefContract.uuid(batch, "batchId"); x.correlationId = ReliefContract.uuid(batch, "correlationId"); x.deviceId = ReliefContract.text(batch, "deviceId");
        x.payloadHash = o.sha256; x.payloadJson = "{\"purpose\":\"" + PURPOSE + "\"}"; x.status = "RECEIVED";
        x.persistAndFlush();
        em.createNativeQuery("insert into task_execution_evidence(task_execution_id,evidence_id,sort_order) values(:t,:e,1)")
            .setParameter("t", x.id).setParameter("e", o.id).executeUpdate();
        // La referencia es el propio agente entrante: su foto en DHO.
        return reviews.enqueueFace(x, employee, settings.threshold(tenant)).status;
    }
}
