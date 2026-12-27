package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.execution.*;
import com.cajamarca.sgi.comando.operations.PointEntity;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import java.time.*;
import java.util.*;

/**
 * Envía a VISINT las revisiones pendientes: una llamada síncrona por revisión (foto del agente contra las fotos estándar enviadas).
 * PASS → PASSED, FAIL → FAILED, ERROR → ERROR_FINAL. Si VISINT no responde se reintenta con espera creciente.
 */
@ApplicationScoped
public class VisualReviewWorker {
    private static final Logger LOG = Logger.getLogger(VisualReviewWorker.class);
    @Inject EntityManager em;
    @Inject VisintClient visint;
    @Inject FaceReferenceSource faceReferences;
    @ConfigProperty(name="sgi.visint.worker-enabled") boolean enabled;
    @ConfigProperty(name="sgi.visint.max-attempts") int maxAttempts;
    /** Umbral por defecto de la instancia (operational_setting): solo para revisiones antiguas sin umbral guardado. */
    @Inject com.cajamarca.sgi.comando.settings.VisintMatchSettings matchSettings;

    @Scheduled(every="2s", delayed="10s", concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (!enabled) return;
        try { processDue(); } catch (RuntimeException e) { LOG.warn("Revisión VISINT pendiente: " + e.getMessage()); }
    }

    @SuppressWarnings("unchecked")
    public int processDue() {
        List<UUID> due = QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
            "select id from visual_review where status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE') and validation_type<>'UNIFORM' and next_attempt_at<=now() order by next_attempt_at limit 20")
            .getResultList());
        int done = 0;
        for (UUID id : due) {
            // Cada revisión es independiente: un error inesperado en una (datos, DHO, MinIO…) no frena a las demás del lote.
            try {
                if (QuarkusTransaction.requiringNew().call(() -> processOne(id))) done++;
            } catch (RuntimeException e) {
                LOG.warnf("visual_review_failed review=%s error=%s", id, e.getMessage());
                try { QuarkusTransaction.requiringNew().run(() -> failUnexpectedly(id, e)); }
                catch (RuntimeException ignored) { LOG.warnf("visual_review_failure_not_recorded review=%s", id); }
            }
        }
        return done;
    }

    /**
     * Porte va aparte: una inspección puede tardar minutos y no debe frenar rostro, sitio ni credenciales. La llamada se hace
     * fuera de transacción (la general dura 60 s).
     */
    @Scheduled(every="5s", delayed="15s", concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    void uniformTick() {
        if (!enabled) return;
        try { processUniformDue(); } catch (RuntimeException e) { LOG.warn("Revisión VISINT de porte pendiente: " + e.getMessage()); }
    }

    @SuppressWarnings("unchecked")
    public int processUniformDue() {
        List<UUID> due = QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
            "select id from visual_review where status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE') and validation_type='UNIFORM' and next_attempt_at<=now() order by next_attempt_at limit 5")
            .getResultList());
        int done = 0;
        for (UUID id : due) {
            try {
                VisintPort.ReviewRequest request = QuarkusTransaction.requiringNew().call(() -> claimUniform(id));
                if (request == null) continue;
                VisintPort.ReviewResult res = null;
                VisintUnavailableException unavailable = null;
                try { res = visint.review(request); }
                catch (VisintUnavailableException e) { unavailable = e; }
                VisintPort.ReviewResult result = res;
                VisintUnavailableException failure = unavailable;
                QuarkusTransaction.requiringNew().run(() -> {
                    VisualReview r = VisualReview.findById(id);
                    if (r == null || !("QUEUED_FOR_VISINT".equals(r.status) || "ERROR_RETRYABLE".equals(r.status))) return;
                    if (failure != null) retryLater(r, failure);
                    else apply(r, result, List.of());
                });
                done++;
            } catch (RuntimeException e) {
                LOG.warnf("visual_review_failed review=%s error=%s", id, e.getMessage());
                try { QuarkusTransaction.requiringNew().run(() -> failUnexpectedly(id, e)); }
                catch (RuntimeException ignored) { LOG.warnf("visual_review_failure_not_recorded review=%s", id); }
            }
        }
        return done;
    }

    /** Marca el intento y aparta la revisión mientras dura la llamada; null si ya no hay nada que enviar. */
    @SuppressWarnings("unchecked")
    VisintPort.ReviewRequest claimUniform(UUID id) {
        if (em.createNativeQuery("select id from visual_review where id=:id and status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE') and next_attempt_at<=now() for update skip locked")
            .setParameter("id", id).getResultList().isEmpty()) return null;
        VisualReview r = VisualReview.findById(id);
        TaskExecution x = TaskExecution.findById(r.taskExecutionId);
        List<UUID> photoIds = em.createNativeQuery("select evidence_id from task_execution_evidence where task_execution_id=:t order by sort_order")
            .setParameter("t", x.id).getResultList();
        if (photoIds.size() < 2) {
            r.status = "ERROR_FINAL"; r.nextAttemptAt = null; r.lastError = "Porte necesita la foto de frente y la de perfil";
            return null;
        }
        PointEntity point = PointEntity.findById(x.pointId);
        r.attempts++;
        r.requestedAt = Instant.now();
        r.nextAttemptAt = Instant.now().plus(Duration.ofMinutes(5));
        return new VisintPort.ReviewRequest(r.id, r.attempts, x.id, x.targetType, x.employeeId, point == null ? null : point.companyId,
            x.pointId, x.postId, serviceId(x), x.targetId, ref(photoIds.get(0)), List.of(), r.correlationId, 0, ValidationType.UNIFORM, null, ref(photoIds.get(1)));
    }

    private static VisintPort.EvidenceRef ref(UUID evidenceId) {
        EvidenceObject o = EvidenceObject.findById(evidenceId);
        return new VisintPort.EvidenceRef(o.id, o.bucket, o.objectKey, o.sha256, o.contentType, o.capturedAt, o.latitude, o.longitude);
    }

    private void apply(VisualReview r, VisintPort.ReviewResult res, List<VisintPort.StandardRef> standards) {
        r.visintExternalId = cut(res.externalId(), 120);
        r.result = res.result();
        r.findings = cut(res.findings(), 1000);
        r.matchedStandardImageId = res.matchedStandardImageId() != null && standards.stream().anyMatch(s -> s.imageId().equals(res.matchedStandardImageId())) ? res.matchedStandardImageId() : null;
        r.reasonCode = cut(res.reasonCode(), 60);
        r.modelVersion = cut(res.modelVersion(), 120);
        r.qualityValid = res.qualityValid(); r.qualityScore = res.qualityScore();
        r.matchCompatible = res.matchCompatible(); r.matchScore = res.matchScore();
        r.detailJson = res.detail();
        r.status = switch (res.result()) { case "PASS" -> "PASSED"; case "FAIL" -> "FAILED"; default -> "ERROR_FINAL"; };
        r.reviewedAt = Instant.now();
        r.nextAttemptAt = null;
        r.lastError = null;
    }

    private void retryLater(VisualReview r, VisintUnavailableException e) {
        r.lastError = cut(e.getMessage() == null ? "VISINT no disponible" : e.getMessage(), 500);
        if (r.attempts >= maxAttempts) { r.status = "ERROR_FINAL"; r.nextAttemptAt = null; }
        else { r.status = "ERROR_RETRYABLE"; r.nextAttemptAt = Instant.now().plus(backoff(r.attempts)); }
    }

    /** Error no previsto al procesar: cuenta como intento y sigue la regla de reintentos (con espera), igual que VISINT sin respuesta. */
    void failUnexpectedly(UUID id, RuntimeException e) {
        VisualReview r = VisualReview.findById(id);
        if (r == null || !("QUEUED_FOR_VISINT".equals(r.status) || "ERROR_RETRYABLE".equals(r.status))) return;
        r.attempts++;
        r.lastError = cut("Error interno al enviar a VISINT: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), 500);
        if (r.attempts >= maxAttempts) { r.status = "ERROR_FINAL"; r.nextAttemptAt = null; }
        else { r.status = "ERROR_RETRYABLE"; r.nextAttemptAt = Instant.now().plus(backoff(r.attempts)); }
    }

    @SuppressWarnings("unchecked")
    boolean processOne(UUID id) {
        if (em.createNativeQuery("select id from visual_review where id=:id and status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE') for update skip locked")
            .setParameter("id", id).getResultList().isEmpty()) return false;
        VisualReview r = VisualReview.findById(id);
        TaskExecution x = TaskExecution.findById(r.taskExecutionId);
        List<UUID> photoIds = em.createNativeQuery("select evidence_id from task_execution_evidence where task_execution_id=:t order by sort_order")
            .setParameter("t", x.id).setMaxResults(1).getResultList();
        List<VisintPort.StandardRef> standards = VisualReviewStandard.of(r.id).stream()
            .map(s -> new VisintPort.StandardRef(s.standardImageId, s.position, s.bucket, s.objectKey, s.sha256, s.contentType)).toList();
        // FACE no lleva fotos estándar: la referencia es la foto del empleado en DHO, que se consulta en cada intento.
        boolean face = ValidationType.FACE.equals(r.validationType);
        if (photoIds.isEmpty() || (!face && standards.isEmpty()) || (face && r.referenceEmployeeId == null)) {
            r.status = "ERROR_FINAL"; r.nextAttemptAt = null;
            r.lastError = photoIds.isEmpty() ? "La ejecución no tiene foto del agente"
                : face ? "La revisión de rostro no indica el empleado de referencia" : "La revisión no tiene fotos estándar";
            return true;
        }
        EvidenceObject o = EvidenceObject.findById(photoIds.get(0));
        VisintPort.EvidenceRef photo = new VisintPort.EvidenceRef(o.id, o.bucket, o.objectKey, o.sha256, o.contentType, o.capturedAt, o.latitude, o.longitude);
        PointEntity point = PointEntity.findById(x.pointId);
        r.attempts++;
        r.requestedAt = Instant.now();
        try {
            VisintPort.InlineRef reference = null;
            if (face) {
                reference = faceReferences.reference(r.instanceCountryId, r.referenceEmployeeId);
                r.referenceSha256 = reference.sha256();
            }
            VisintPort.ReviewResult res = visint.review(new VisintPort.ReviewRequest(r.id, r.attempts, x.id, x.targetType, x.employeeId,
                point == null ? null : point.companyId, x.pointId, x.postId, serviceId(x), x.targetId, photo, face ? List.of() : standards, r.correlationId,
                r.matchThreshold != null ? r.matchThreshold : matchSettings.threshold(r.instanceCountryId), ValidationType.of(r.validationType), reference));
            apply(r, res, standards);
        } catch (FaceReferenceSource.MissingReferenceException e) {
            // Sin foto en DHO no hay con qué comparar: no es una falla temporal y no se reintenta.
            r.status = "ERROR_FINAL"; r.nextAttemptAt = null;
            r.lastError = cut(e.getMessage(), 500);
        } catch (VisintUnavailableException e) {
            retryLater(r, e);
        }
        return true;
    }

    /** Servicio que se informa a VISINT: la ronda (Patrullas), la consigna (Consignas), el registro del visitante (Bitácora) o el relevo. */
    static UUID serviceId(TaskExecution x) {
        if ("CONSIGNMENT_EVIDENCE".equals(x.targetType)) {
            com.cajamarca.sgi.comando.consignments.ConsignmentEvidence e = com.cajamarca.sgi.comando.consignments.ConsignmentEvidence.findById(x.targetId);
            return e == null ? x.groupId : e.consignmentId;
        }
        return x.patrolExecutionId != null ? x.patrolExecutionId : x.groupId;
    }

    /** 30 s, 60 s, 120 s, 240 s… con tope de 10 minutos. */
    static Duration backoff(int attempt) { return Duration.ofSeconds(Math.min(600, 30L << Math.max(0, attempt - 1))); }
    private static String cut(String s, int max) { return s == null ? null : s.substring(0, Math.min(max, s.length())); }
}
