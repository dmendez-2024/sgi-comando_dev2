package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.SignedMedia;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * IF08: URL firmada de una foto que el usuario puede ver, y la lectura de los archivos de las URL firmadas
 * ({@link ClientMediaResource}).
 *
 * <p>Una foto es visible solo si es imagen ({@code STORED}/{@code ATTACHED}) y pertenece a: una novedad
 * {@code APPROVED}/{@code FINALIZED} de un punto del alcance (target_type OPERATIONAL_REPORT), o a una ejecución
 * de Bitácora, Hito de patrulla o Consigna ({@code task_execution}) de un punto del alcance. Si no, 404.</p>
 */
@ApplicationScoped
public class ClientEvidenceQueries {
    static final Duration MAX_TTL = Duration.ofMinutes(5);

    @Inject EntityManager em;
    @Inject ClientMediaSigner signer;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;
    @ConfigProperty(name = "sgi.client-api.media-url-ttl", defaultValue = "PT5M") Duration ttl;

    @Transactional
    public SignedMedia evidenceUrl(ClientRequest r, UUID evidenceId) {
        ClientSql.timeout(em, timeoutMs);
        if (r.scope().empty()) throw ClientApiException.notFound();
        Query q = ClientSql.scoped(em.createNativeQuery("""
            select e.id, e.content_type, e.size_bytes, e.sha256 from evidence_object e
            where e.instance_country_id=:t and e.id=:id and e.status in ('STORED','ATTACHED') and e.content_type like 'image/%'
              and ((e.target_type='OPERATIONAL_REPORT' and e.event_id=e.target_id and exists (
                     select 1 from operator_operational_report o
                     join point pt on pt.id=o.point_id and pt.instance_country_id=o.instance_country_id
                     where o.instance_country_id=e.instance_country_id and o.id=e.target_id and o.status in ('APPROVED','FINALIZED')
                       and""" + " " + r.scope().points("pt") + """
                   ))
                or exists (
                     select 1 from task_execution_evidence tee
                     join task_execution te on te.id=tee.task_execution_id and te.instance_country_id=e.instance_country_id
                     join point pt on pt.id=te.point_id and pt.instance_country_id=te.instance_country_id
                     where tee.evidence_id=e.id and te.target_type in ('LOGBOOK_FIELD','PATROL_CHECKPOINT','CONSIGNMENT_EVIDENCE')
                       and""" + " " + r.scope().points("pt") + """
                   ))
            """), r).setParameter("id", evidenceId);
        List<Object[]> rows = ClientSql.rows(q);
        if (rows.isEmpty()) throw ClientApiException.notFound();
        Object[] x = rows.getFirst();
        Instant expires = Instant.ofEpochSecond(r.now().plus(effectiveTtl()).getEpochSecond());
        return new SignedMedia(evidenceId, signer.url(ClientMediaSigner.EVIDENCE, evidenceId, r.subject(), expires),
            Rows.str(x[1]), Rows.longValue(x[2]), Rows.text(x[3]), expires);
    }

    Duration effectiveTtl() {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || ttl.compareTo(MAX_TTL) > 0) return MAX_TTL;
        return ttl;
    }

    // ---------- archivos de las URL firmadas ----------
    record EvidenceFile(String bucket, String objectKey, String contentType) {}
    record PlanFile(byte[] bytes, String contentType) {}

    /** Ubicación de la foto en MinIO (nunca sale de Comando); null si ya no está disponible. */
    @Transactional
    EvidenceFile evidenceFile(UUID tenant, UUID evidenceId) {
        ClientSql.timeout(em, timeoutMs);
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select e.bucket, e.object_key, e.content_type from evidence_object e
            where e.instance_country_id=:t and e.id=:id and e.status in ('STORED','ATTACHED') and e.content_type like 'image/%'
            """).setParameter("t", tenant).setParameter("id", evidenceId));
        if (rows.isEmpty()) return null;
        Object[] x = rows.getFirst();
        return new EvidenceFile(Rows.str(x[0]), Rows.str(x[1]), Rows.str(x[2]));
    }

    /** Imagen del plano ATS del paquete; null si no existe. */
    @Transactional
    PlanFile planFile(UUID tenant, UUID packageId) {
        ClientSql.timeout(em, timeoutMs);
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select ap.plan_image, ap.plan_content_type from ats_point_package ap where ap.instance_country_id=:t and ap.id=:id
            """).setParameter("t", tenant).setParameter("id", packageId));
        if (rows.isEmpty() || !(rows.getFirst()[0] instanceof byte[] bytes)) return null;
        return new PlanFile(bytes, Rows.str(rows.getFirst()[1]));
    }
}
