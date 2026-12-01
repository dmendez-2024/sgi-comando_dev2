package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.storage.StandardReferenceImage;
import jakarta.annotation.security.PermitAll;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Recalcula con domain=credential las revisiones de Bitácora hechas antes de que ese campo existiera (validation_type = SITE).
 * Cada una pasa a CREDENTIAL y vuelve a la cola: el worker la reenvía a VISINT con las mismas fotos guardadas y se queda
 * con el nuevo resultado. Se omiten las que ya tienen decisión del monitorista y las que no tienen fotos estándar.
 * Es repetible: lo ya recalculado deja de cumplir el filtro. Sin autenticación por pedido expreso: retirar cuando termine la migración.
 */
@Path("/api/visint/recompute-credential")
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class VisintRecomputeResource {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @jakarta.inject.Inject jakarta.persistence.EntityManager em;
    static final int DEFAULT_LIMIT = 200, MAX_LIMIT = 1000;

    /** Con dryRun=true solo cuenta; no cambia nada. */
    @POST
    @Transactional
    public Map<String, Object> recompute(@QueryParam("instanceCountryId") UUID instanceCountryId,
                                         @QueryParam("from") String from, @QueryParam("to") String to,
                                         @QueryParam("limit") Integer limit, @QueryParam("dryRun") @DefaultValue("false") boolean dryRun) {
        if (instanceCountryId == null) throw new BadRequestException("instanceCountryId es obligatorio");
        int max = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(limit, MAX_LIMIT));
        StringBuilder q = new StringBuilder("instanceCountryId=?1 and standardTargetType=?2 and validationType=?3 and monitorDecision is null and id in (select s.reviewId from VisualReviewStandard s)");
        List<Object> args = new ArrayList<>(List.of(instanceCountryId, StandardReferenceImage.LOGBOOK_FIELD, ValidationType.SITE));
        if (from != null && !from.isBlank()) { q.append(" and createdAt>=?").append(args.size() + 1); args.add(parse(from).atStartOfDay(ZONE).toInstant()); }
        if (to != null && !to.isBlank()) { q.append(" and createdAt<?").append(args.size() + 1); args.add(parse(to).plusDays(1).atStartOfDay(ZONE).toInstant()); }
        q.append(" order by createdAt");

        long pending = VisualReview.count(q.toString(), args.toArray());
        List<VisualReview> batch = VisualReview.find(q.toString(), args.toArray()).page(0, max).list();
        int requeued = 0, relabeled = 0;
        for (VisualReview r : batch) {
            boolean waiting = "QUEUED_FOR_VISINT".equals(r.status) || "ERROR_RETRYABLE".equals(r.status);
            if (dryRun) { if (waiting) relabeled++; else requeued++; continue; }
            if (!waiting) backup(r);
            r.validationType = ValidationType.CREDENTIAL;
            if (waiting) { relabeled++; continue; } // todavía no tiene veredicto: el worker la enviará ya como credential
            // attempts no se reinicia: requestId = <revisión>-<intento>, y VISINT devolvería guardado el resultado del mismo requestId.
            r.status = "QUEUED_FOR_VISINT";
            r.nextAttemptAt = Instant.now();
            r.lastError = null; r.result = null; r.findings = null; r.matchedStandardImageId = null; r.reasonCode = null;
            r.modelVersion = null; r.qualityValid = null; r.qualityScore = null; r.matchCompatible = null; r.matchScore = null;
            r.visintExternalId = null; r.requestedAt = null; r.reviewedAt = null;
            requeued++;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dryRun", dryRun);
        out.put("coincidenciasTotales", pending);
        out.put("revisadasEnEstaLlamada", batch.size());
        out.put("reenviadasAVisint", requeued);
        out.put("soloReetiquetadasPorEstarEnCola", relabeled);
        out.put("pendientesParaOtraLlamada", Math.max(0, pending - batch.size()));
        return out;
    }

    /** Guarda en visual_review_recompute_history lo que la revisión tenía antes de borrarle el resultado (se copia en SQL, sin pasar por parámetros nulos). */
    private void backup(VisualReview r) {
        em.createNativeQuery("""
            insert into visual_review_recompute_history(id,review_id,instance_country_id,reason,old_validation_type,new_validation_type,old_status,
              old_result,old_findings,old_matched_standard_image_id,old_reason_code,old_model_version,old_quality_valid,old_quality_score,
              old_match_compatible,old_match_score,old_visint_external_id,old_attempts,old_last_error,old_requested_at,old_reviewed_at)
            select gen_random_uuid(),v.id,v.instance_country_id,'RECOMPUTE_CREDENTIAL',v.validation_type,:newType,v.status,
              v.result,v.findings,v.matched_standard_image_id,v.reason_code,v.model_version,v.quality_valid,v.quality_score,
              v.match_compatible,v.match_score,v.visint_external_id,v.attempts,v.last_error,v.requested_at,v.reviewed_at
            from visual_review v where v.id=:id""")
            .setParameter("newType", ValidationType.CREDENTIAL).setParameter("id", r.id).executeUpdate();
    }

    private static LocalDate parse(String value) {
        try { return LocalDate.parse(value.trim()); }
        catch (RuntimeException e) { throw new BadRequestException("Fecha inválida (use AAAA-MM-DD): " + value); }
    }
}
