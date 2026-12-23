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
 * Porte del agente entrante (VISINT Porte, domain=uniform): ejecución RELIEF_UNIFORM_CAPTURED con dos fotos, la de frente
 * (entrant_full) y la de perfil (entrant_side). Sin foto de perfil (app anterior) no se pide nada. Igual que el rostro, se
 * registra después de confirmar el relevo y en otra transacción: nunca lo bloquea.
 */
@ApplicationScoped
public class ReliefUniformReviews {
    public static final String TYPE = "RELIEF_UNIFORM_CAPTURED";
    public static final String FRONT = "entrant_full", SIDE = "entrant_side";

    @Inject EntityManager em;
    @Inject StorageService storage;
    @Inject VisualReviewService reviews;
    @Inject com.cajamarca.sgi.comando.settings.VisintUniformSettings settings;

    private static final org.jboss.logging.Logger LOG = org.jboss.logging.Logger.getLogger(ReliefUniformReviews.class);

    /** true si la instancia tiene activa la validación de porte en el relevo. */
    public boolean enabled(UUID tenant) { return settings.enabled(tenant); }

    void onReliefReceived(@jakarta.enterprise.event.Observes(during=jakarta.enterprise.event.TransactionPhase.AFTER_SUCCESS) ReliefFaceReviews.ReliefReceived r) {
        enqueueSafely(r);
    }

    /** Registra la revisión de porte en una transacción nueva; nunca lanza. */
    public String enqueueSafely(ReliefFaceReviews.ReliefReceived r) {
        try {
            return io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(() -> enqueue(r));
        } catch (RuntimeException e) {
            LOG.warnf("relief_uniform_review_not_registered relief=%s employee=%s error=%s", r.reliefId(), r.employee(), e.getMessage());
            return "ERROR";
        }
    }

    /** QUEUED_FOR_VISINT, o NOT_REQUESTED si está desactivado o el relevo no trae las dos fotos. */
    String enqueue(ReliefFaceReviews.ReliefReceived r) {
        if (!settings.enabled(r.tenant())) return "NOT_REQUESTED";
        Object[] front = photo(r.tenant(), r.reliefId(), FRONT), side = photo(r.tenant(), r.reliefId(), SIDE);
        if (front == null || side == null) return "NOT_REQUESTED";
        JsonNode batch = r.batch(), event = batch.path("events").path(0);
        Double lat = event.path("latitude").isNumber() ? event.path("latitude").asDouble() : null;
        Double lng = event.path("longitude").isNumber() ? event.path("longitude").asDouble() : null;
        Double acc = event.path("accuracyM").isNumber() ? event.path("accuracyM").asDouble() : null;

        EvidenceObject frontObject = evidence(r, front, lat, lng, acc), sideObject = evidence(r, side, lat, lng, acc);

        TaskExecution x = new TaskExecution();
        x.id = UUID.randomUUID(); x.instanceCountryId = r.tenant(); x.executionType = TYPE; x.assignmentId = r.assignmentId(); x.shiftOccurrenceId = r.shiftId();
        x.pointId = r.pointId(); x.postId = r.postId(); x.employeeId = r.employee(); x.username = r.username();
        x.targetType = StandardReferenceImage.POST_CONFIG; x.targetId = r.postId(); x.protocolVersionNo = 0;
        x.groupId = r.reliefId(); x.reliefEvidenceId = (UUID) front[0]; x.executedAt = r.executedAt(); x.receivedAt = Instant.now();
        x.latitude = lat; x.longitude = lng; x.accuracyM = acc;
        x.batchId = ReliefContract.uuid(batch, "batchId"); x.correlationId = ReliefContract.uuid(batch, "correlationId"); x.deviceId = ReliefContract.text(batch, "deviceId");
        x.payloadHash = frontObject.sha256; x.payloadJson = "{\"purpose\":\"" + FRONT + "\"}"; x.status = "RECEIVED";
        x.persistAndFlush();
        attach(x.id, frontObject.id, 1);
        attach(x.id, sideObject.id, 2);
        return reviews.enqueueUniform(x, r.employee()).status;
    }

    @SuppressWarnings("unchecked")
    private Object[] photo(UUID tenant, UUID reliefId, String purpose) {
        List<Object[]> rows = em.createNativeQuery("""
            select id,sha256,bucket,object_key,size_bytes,content from operator_relief_evidence
            where instance_country_id=:t and event_id=:e and purpose=:p""")
            .setParameter("t", tenant).setParameter("e", reliefId).setParameter("p", purpose).setMaxResults(1).getResultList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    private EvidenceObject evidence(ReliefFaceReviews.ReliefReceived r, Object[] p, Double lat, Double lng, Double acc) {
        EvidenceObject o = new EvidenceObject();
        o.id = UUID.randomUUID(); o.instanceCountryId = r.tenant(); o.clientEvidenceId = (UUID) p[0]; o.uploadBatchId = ReliefContract.uuid(r.batch(), "batchId");
        o.eventId = r.reliefId(); o.assignmentId = r.assignmentId(); o.employeeId = r.employee(); o.username = r.username();
        o.targetType = StandardReferenceImage.POST_CONFIG; o.targetId = r.postId();
        if (p[3] != null) {
            // La foto ya está en MinIO (la subió el PUT del relevo): se referencia el mismo objeto, sin copiarlo.
            o.bucket = (String) p[2]; o.objectKey = (String) p[3]; o.contentType = ReliefEvidencePhotos.CONTENT_TYPE; o.sizeBytes = ((Number) p[4]).longValue();
        } else {
            byte[] bytes = (byte[]) p[5];
            String ct = Optional.ofNullable(ImageSniffer.detect(bytes)).orElse("image/jpeg");
            ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
            o.bucket = storage.evidenceBucket();
            o.objectKey = String.format("evidence/%04d/%02d/%s/%s.%s", now.getYear(), now.getMonthValue(), r.reliefId(), o.id, ImageSniffer.extension(ct));
            o.contentType = ct; o.sizeBytes = bytes.length;
            storage.put(o.bucket, o.objectKey, bytes, ct);
        }
        o.sha256 = ((String) p[1]).trim(); o.capturedAt = r.executedAt();
        o.latitude = lat; o.longitude = lng; o.accuracyM = acc; o.flags = "";
        o.source = "CAMERA"; o.status = "ATTACHED"; o.receivedAt = Instant.now();
        o.persist();
        return o;
    }

    private void attach(UUID executionId, UUID evidenceId, int order) {
        em.createNativeQuery("insert into task_execution_evidence(task_execution_id,evidence_id,sort_order) values(:t,:e,:o)")
            .setParameter("t", executionId).setParameter("e", evidenceId).setParameter("o", order).executeUpdate();
    }
}
