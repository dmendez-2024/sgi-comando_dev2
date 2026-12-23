package com.cajamarca.sgi.comando.visint;

import java.time.Instant;
import java.util.*;

/** Contrato con VISINT: una llamada síncrona por ejecución que compara la foto del agente con las fotos estándar del Hito (1 a 5). */
public interface VisintPort {
    /** La foto que tomó el agente (una por Hito). */
    record EvidenceRef(UUID evidenceId, String bucket, String objectKey, String sha256, String contentType, Instant capturedAt, Double latitude, Double longitude) {}
    /** Una foto estándar del Hito, en su posición (1..5). */
    record StandardRef(UUID imageId, int position, String bucket, String objectKey, String sha256, String contentType) {}
    /**
     * Imagen de referencia que no está en MinIO y se envía tal cual (p. ej. la foto del empleado consultada en DHO para validar
     * el rostro). No se persiste: se obtiene al enviar la revisión.
     */
    record InlineRef(UUID referenceId, String contentType, byte[] content, String sha256) {}

    /**
     * serviceId: ronda de patrulla; activityId: Hito. attempt: número de intento (1, 2…). matchThreshold: umbral de decisión (0 a 1) que fija SGI.
     * validationType: qué valida VISINT ({@link ValidationType}; viaja en el campo domain). inlineReference: referencia fuera de MinIO (solo FACE); si viene, standards va vacío.
     */
    record ReviewRequest(UUID reviewId, int attempt, UUID taskExecutionId, String taskType, UUID employeeId, UUID companyId,
                         UUID pointId, UUID postId, UUID serviceId, UUID activityId, EvidenceRef evidence, List<StandardRef> standards, UUID correlationId,
                         double matchThreshold, String validationType, InlineRef inlineReference, EvidenceRef sideEvidence) {
        /** Sin foto de perfil (todo menos Porte). */
        public ReviewRequest(UUID reviewId, int attempt, UUID taskExecutionId, String taskType, UUID employeeId, UUID companyId,
                             UUID pointId, UUID postId, UUID serviceId, UUID activityId, EvidenceRef evidence, List<StandardRef> standards, UUID correlationId,
                             double matchThreshold, String validationType, InlineRef inlineReference) {
            this(reviewId, attempt, taskExecutionId, taskType, employeeId, companyId, pointId, postId, serviceId, activityId, evidence, standards, correlationId,
                matchThreshold, validationType, inlineReference, null);
        }
        /** Validación de sitio contra fotos estándar (todas las tareas anteriores a FACE). */
        public ReviewRequest(UUID reviewId, int attempt, UUID taskExecutionId, String taskType, UUID employeeId, UUID companyId,
                             UUID pointId, UUID postId, UUID serviceId, UUID activityId, EvidenceRef evidence, List<StandardRef> standards, UUID correlationId,
                             double matchThreshold) {
            this(reviewId, attempt, taskExecutionId, taskType, employeeId, companyId, pointId, postId, serviceId, activityId, evidence, standards, correlationId,
                matchThreshold, ValidationType.SITE, null, null);
        }
    }
    /**
     * result: "PASS" (cumple), "FAIL" (no cumple) o "ERROR" (VISINT no pudo evaluar).
     * matchedStandardImageId: foto estándar que coincidió (matchedReferenceId); reasonCode y modelVersion tal como los devuelve VISINT.
     * quality* / match*: puntajes de VISINT (quality.valid/score, match.compatible/score), solo informativos; null si no vienen.
     */
    record ReviewResult(String externalId, String result, String findings, UUID matchedStandardImageId, String reasonCode, String modelVersion,
                        Boolean qualityValid, Double qualityScore, Boolean matchCompatible, Double matchScore, String detail) {
        /** Sin detalle por punto (todo menos Porte). */
        public ReviewResult(String externalId, String result, String findings, UUID matchedStandardImageId, String reasonCode, String modelVersion,
                            Boolean qualityValid, Double qualityScore, Boolean matchCompatible, Double matchScore) {
            this(externalId, result, findings, matchedStandardImageId, reasonCode, modelVersion, qualityValid, qualityScore, matchCompatible, matchScore, null);
        }
        /** Sin puntajes (VISINT simulado). */
        ReviewResult(String externalId, String result, String findings, UUID matchedStandardImageId, String reasonCode, String modelVersion) {
            this(externalId, result, findings, matchedStandardImageId, reasonCode, modelVersion, null, null, null, null);
        }
    }

    /** Llamada síncrona. Lanza VisintUnavailableException si VISINT no responde, responde TIMEOUT/PROCESSING o algo inválido (se reintenta). */
    ReviewResult review(ReviewRequest request);
}
