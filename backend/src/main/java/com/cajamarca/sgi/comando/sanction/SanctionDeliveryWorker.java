package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.operation.DhoSanctionAdapter;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Envía a SIC:DHO las sanciones aprobadas (registroComando v2), una por empleado, con reintentos.
 * Se enciende por base, por instancia: operational_setting 'sanction.dho_v2.enabled' (por defecto 'false').
 * Se lee en cada ciclo, así que un cambio en la base rige sin reiniciar.
 */
@ApplicationScoped
public class SanctionDeliveryWorker {
    private static final Logger LOG = Logger.getLogger(SanctionDeliveryWorker.class);

    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject TenantContext tenant;
    @Inject DhoSanctionAdapter dho;
    @Inject StorageService storage;
    @Inject SanctionEvidence evidence;
    @Inject SanctionSettings settings;

    @ConfigProperty(name = "sgi.dho.sanction.v2.max-attempts", defaultValue = "10") int maxAttempts;
    @ConfigProperty(name = "sgi.dho.sanction.v2.batch-size", defaultValue = "20") int batchSize;

    @Scheduled(every = "${sgi.dho.sanction.v2.every:30s}", delayed = "20s",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        try { processDue(); }
        catch (RuntimeException error) { LOG.warnf("sanction_delivery_pending code=%s", errorCode(error)); }
    }

    public int processDue() {
        if (!v2Enabled()) return 0;
        int processed = 0;
        int limit = Math.max(1, Math.min(batchSize, 100));
        while (processed < limit && QuarkusTransaction.requiringNew().call(this::deliverOne)) processed++;
        return processed;
    }

    @SuppressWarnings("unchecked")
    boolean deliverOne() {
        List<Object> due = em.createNativeQuery("""
            select s.id from sanction s
            where s.instance_country_id=:tenant and s.delivery_status='PENDING'
              and s.delivery_next_attempt_at<=current_timestamp
            order by s.delivery_next_attempt_at,s.created_at,s.id
            limit 1 for update skip locked
            """).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (due.isEmpty()) return false;
        UUID id = due.getFirst() instanceof UUID u ? u : UUID.fromString(due.getFirst().toString());
        deliver(SanctionEntity.findById(id));
        return true;
    }

    /**
     * Envía ya una sanción puntual (simulador de pruebas), sin esperar al ciclo. Respeta la bandera
     * sanction.dho_v2.enabled: si está apagada no envía. Devuelve la sanción tal como quedó.
     */
    public SanctionEntity deliverNow(UUID sanctionId) {
        if (!v2Enabled()) return null;
        return QuarkusTransaction.requiringNew().call(() -> {
            SanctionEntity s = em.find(SanctionEntity.class, sanctionId, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            if (s != null && SanctionRules.DELIVERY_PENDING.equals(s.deliveryStatus)) deliver(s);
            return s;
        });
    }

    /** Bandera sanction.dho_v2.enabled de la instancia actual, leída de la base en cada llamada. */
    public boolean v2Enabled() {
        return QuarkusTransaction.requiringNew().call(() -> settings.dhoV2Enabled(tenant.instanceCountryId()));
    }

    void deliver(SanctionEntity s) {
        int attempt = s.deliveryAttempts + 1;
        IntegrationResult result = null;
        SanctionDeliveryOutcome outcome;
        try {
            if (s.personaId == null) s.personaId = personaId(s.instanceCountryId, s.employeeId);
            if (s.personaId == null) {
                // La ficha del agente aún no trae persona_id de DHO: se reintenta cuando llegue la sincronización.
                outcome = new SanctionDeliveryOutcome(SanctionRules.DELIVERY_PENDING, "AGENT_PERSONA_ID_MISSING", null);
            } else {
                SanctionDhoPayload payload = SanctionDhoPayload.of(s, place(s), evidences(s), Instant.now());
                JsonNode json = mapper.valueToTree(payload);
                result = dho.sendSanction(json);
                outcome = SanctionDeliveryOutcome.from(result, mapper);
            }
        } catch (IllegalArgumentException error) {
            outcome = new SanctionDeliveryOutcome(SanctionRules.DELIVERY_FAILED, "INVALID_LOCAL_PAYLOAD", null);
        } catch (RuntimeException error) {
            outcome = new SanctionDeliveryOutcome(SanctionRules.DELIVERY_PENDING, errorCode(error), null);
        }

        Instant now = Instant.now();
        s.deliveryAttempts = attempt;
        s.deliveryLastHttpStatus = result == null ? null : result.statusCode;
        s.deliveryLastError = outcome.errorCode();
        s.updatedAt = now;
        if (SanctionRules.DELIVERY_SENT.equals(outcome.status())) {
            s.deliveryStatus = SanctionRules.DELIVERY_SENT;
            s.deliverySentAt = now;
            s.deliveryNextAttemptAt = null;
            if (outcome.dhoSanctionId() != null && s.dhoSanctionId == null) s.dhoSanctionId = outcome.dhoSanctionId();
        } else if (SanctionRules.DELIVERY_FAILED.equals(outcome.status()) || attempt >= Math.max(1, maxAttempts)) {
            s.deliveryStatus = SanctionRules.DELIVERY_FAILED;
            s.deliveryNextAttemptAt = null;
            if (s.deliveryLastError == null) s.deliveryLastError = "MAX_ATTEMPTS_REACHED";
        } else {
            s.deliveryStatus = SanctionRules.DELIVERY_PENDING;
            s.deliveryNextAttemptAt = now.plusSeconds(backoffSeconds(attempt));
        }
        LOG.infof("sanction_delivery sanction=%s event=%s status=%s http=%s attempt=%d",
            s.id, s.deliveryEventId, s.deliveryStatus, s.deliveryLastHttpStatus, attempt);
    }

    private SanctionDhoPayload.Place place(SanctionEntity s) {
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery("""
            select p.name,po.name,p.client_name,co.name
            from point p
            left join post po on po.id=:post and po.instance_country_id=p.instance_country_id
            left join company co on co.id=p.company_id and co.instance_country_id=p.instance_country_id
            where p.id=:point and p.instance_country_id=:tenant
            """).setParameter("point", s.pointId).setParameter("post", s.postId)
            .setParameter("tenant", s.instanceCountryId).getResultList();
        if (rows.isEmpty()) throw new IllegalArgumentException("Punto de la sanción no encontrado");
        Object[] r = rows.getFirst();
        return new SanctionDhoPayload.Place(str(r[0]), str(r[1]), str(r[2]), str(r[3]));
    }

    /** Hasta 3 imágenes de la sanción (supervisión o incidente), en base64. */
    private List<SanctionDhoPayload.Evidencia> evidences(SanctionEntity s) {
        List<SanctionDhoPayload.Evidencia> out = new ArrayList<>();
        int position = 1;
        for (EvidenceObject o : evidence.images(s.instanceCountryId, s.originType, s.originId)) {
            byte[] bytes = storage.read(o.bucket, o.objectKey);
            String extension = o.objectKey.contains(".") ? o.objectKey.substring(o.objectKey.lastIndexOf('.')) : "";
            out.add(new SanctionDhoPayload.Evidencia("sancion_" + position++ + extension, o.contentType,
                Base64.getEncoder().encodeToString(bytes), o.sha256, o.capturedAt, o.latitude, o.longitude));
        }
        return out;
    }

    private static Long personaId(UUID tenant, UUID employeeId) {
        EmployeeOperationalSnapshot e = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and employeeId=?2", tenant, employeeId).firstResult();
        return e == null ? null : e.personaId;
    }

    static long backoffSeconds(int attempt) {
        return Math.min(3600L, 30L << Math.min(Math.max(attempt - 1, 0), 7));
    }

    static String errorCode(Throwable error) {
        return error instanceof InterconnectionException integration ? integration.code() : "DELIVERY_FAILURE";
    }

    private static String str(Object v) { return v == null ? null : v.toString(); }
}
