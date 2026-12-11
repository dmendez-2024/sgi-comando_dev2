package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Envía a SIC:DHO la constancia electrónica (PDF firmado) de cada Comunicado Oficial, por persona_id, con reintentos.
 * La firma del agente no espera a DHO: CommunicationOfficialService deja la acción en PENDING y este proceso la envía.
 * Encendido con SGI_COMMUNICATION_DHO_SIGNED_ENABLED=true; apagado, las constancias esperan en cola.
 * Mismo esquema que SanctionDeliveryWorker: reserva en una transacción, llamada a DHO fuera de ella, resultado en otra.
 */
@ApplicationScoped
public class CommunicationDhoSignedWorker {
    private static final Logger LOG = Logger.getLogger(CommunicationDhoSignedWorker.class);

    public static final String PENDING = "PENDING";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    /** Reserva mientras se envía, para que otro ciclo o instancia no tome la misma constancia. */
    static final long CLAIM_SECONDS = 180;
    static final int MAX_ERROR = 500;

    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject TenantContext tenant;
    @Inject StorageService storage;
    @Inject DhoSignedNoticeAdapter dho;

    @ConfigProperty(name = "sgi.communication.dho-signed.enabled", defaultValue = "false") boolean enabled;
    @ConfigProperty(name = "sgi.communication.dho-signed.max-attempts", defaultValue = "10") int maxAttempts;
    @ConfigProperty(name = "sgi.communication.dho-signed.batch-size", defaultValue = "20") int batchSize;

    /** Deja la constancia en cola para DHO; se llama en la misma transacción que guarda la firma. */
    public static void queue(CommunicationOfficialAction action, Instant now) {
        if (action.dhoDeliveryStatus != null) return;
        action.dhoDeliveryStatus = PENDING;
        action.dhoEventId = UUID.randomUUID();
        action.dhoAttempts = 0;
        action.dhoNextAttemptAt = now;
        action.dhoLastError = null;
        action.dhoLastHttpStatus = null;
        action.dhoSentAt = null;
    }

    @Scheduled(every = "${sgi.communication.dho-signed.every:60s}", delayed = "30s",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        try { processDue(); }
        catch (RuntimeException error) { LOG.warnf("communication_dho_signed_pending code=%s", errorCode(error)); }
    }

    public int processDue() {
        if (!enabled) return 0;
        int processed = 0;
        int limit = Math.max(1, Math.min(batchSize, 100));
        while (processed < limit && deliverOne()) processed++;
        return processed;
    }

    boolean deliverOne() {
        Claim claim = QuarkusTransaction.requiringNew().call(this::claimNext);
        if (claim == null) return false;
        send(claim);
        return true;
    }

    /** Constancia reservada para un intento: el cuerpo listo para DHO, o el resultado si no se pudo armar. */
    record Claim(UUID actionId, int attempt, JsonNode payload, Outcome localOutcome) {}

    /** Resultado de un intento: estado siguiente y código de error (null si salió bien). */
    record Outcome(String status, String errorCode) {}

    @SuppressWarnings("unchecked")
    Claim claimNext() {
        List<Object> due = em.createNativeQuery("""
            select a.id from communication_official_action a
            where a.instance_country_id=:tenant and a.dho_delivery_status='PENDING'
              and a.dho_next_attempt_at<=current_timestamp
            order by a.dho_next_attempt_at,a.created_at,a.id
            limit 1 for update skip locked
            """).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        if (due.isEmpty()) return null;
        UUID id = due.getFirst() instanceof UUID u ? u : UUID.fromString(due.getFirst().toString());
        return claim(em.find(CommunicationOfficialAction.class, id));
    }

    /** Dentro de la transacción de la reserva: arma el cuerpo y aparta la constancia hasta que termine el envío. */
    private Claim claim(CommunicationOfficialAction a) {
        int attempt = a.dhoAttempts + 1;
        a.dhoNextAttemptAt = Instant.now().plusSeconds(CLAIM_SECONDS);
        try {
            CommunicationChatMessage source = CommunicationChatMessage.findById(a.chatMessageId);
            if (source == null) return new Claim(a.id, attempt, null, new Outcome(FAILED, "SOURCE_MESSAGE_NOT_FOUND"));
            Long personaId = source.personaId != null ? source.personaId : personaId(a.instanceCountryId, a.employeeId);
            if (personaId == null)
                // La ficha del agente aún no trae persona_id de DHO: se reintenta cuando llegue la sincronización.
                return new Claim(a.id, attempt, null, new Outcome(PENDING, "AGENT_PERSONA_ID_MISSING"));
            CommunicationAttachment file = a.signedEventId == null ? null : CommunicationAttachment.<CommunicationAttachment>find(
                "chatMessageId=?1 and contentType=?2", a.signedEventId, CommunicationConfig.PDF).firstResult();
            if (file == null) return new Claim(a.id, attempt, null, new Outcome(FAILED, "SIGNED_PDF_NOT_FOUND"));
            byte[] bytes = storage.read(file.bucket, file.objectKey);
            return new Claim(a.id, attempt, mapper.valueToTree(payload(a, source, personaId, file, bytes)), null);
        } catch (IllegalArgumentException error) {
            return new Claim(a.id, attempt, null, new Outcome(FAILED, "INVALID_LOCAL_PAYLOAD"));
        } catch (RuntimeException error) {
            return new Claim(a.id, attempt, null, new Outcome(PENDING, errorCode(error)));
        }
    }

    static CommunicationSignedNoticePayload payload(CommunicationOfficialAction a, CommunicationChatMessage source,
                                                    Long personaId, CommunicationAttachment file, byte[] bytes) {
        return new CommunicationSignedNoticePayload(
            a.dhoEventId, a.instanceCountryId, personaId, a.employeeId,
            source.messageId != null ? source.messageId : source.id, source.id, source.text,
            source.sentAt, a.signedAt,
            new CommunicationSignedNoticePayload.Document(file.originalName, file.contentType, bytes.length, file.sha256,
                Base64.getEncoder().encodeToString(bytes)));
    }

    /** Llama a DHO fuera de toda transacción y luego registra el resultado. */
    private void send(Claim claim) {
        IntegrationResult result = null;
        Outcome outcome = claim.localOutcome();
        if (outcome == null) {
            try {
                result = dho.send(claim.payload());
                outcome = outcome(result, mapper);
            } catch (IllegalArgumentException error) {
                outcome = new Outcome(FAILED, "INVALID_LOCAL_PAYLOAD");
            } catch (RuntimeException error) {
                outcome = new Outcome(PENDING, errorCode(error));
            }
        }
        Integer http = result == null ? null : result.statusCode;
        Outcome finalOutcome = outcome;
        QuarkusTransaction.requiringNew().run(() -> {
            CommunicationOfficialAction a = em.find(CommunicationOfficialAction.class, claim.actionId(), LockModeType.PESSIMISTIC_WRITE);
            if (a != null) record(a, claim.attempt(), http, finalOutcome, Instant.now(), maxAttempts);
        });
    }

    /** Cómo leer la respuesta de DHO: 2xx es recibido (salvo success=false); 408, 429 y 5xx se reintentan. */
    static Outcome outcome(IntegrationResult result, ObjectMapper mapper) {
        if (result.statusCode >= 200 && result.statusCode < 300) {
            if (result.body != null && !result.body.isBlank()) {
                try {
                    JsonNode response = mapper.readTree(result.body);
                    if (response != null && response.has("success") && !response.path("success").asBoolean())
                        return new Outcome(FAILED, withDetail("DHO_REJECTED", response));
                } catch (Exception ignored) {
                    // Un 2xx basta aunque el cuerpo no sea JSON.
                }
            }
            return new Outcome(SENT, null);
        }
        JsonNode response = null;
        try { if (result.body != null && !result.body.isBlank()) response = mapper.readTree(result.body); }
        catch (Exception ignored) { /* sin detalle */ }
        String code = withDetail("DHO_HTTP_" + result.statusCode, response);
        if (result.statusCode == 408 || result.statusCode == 429 || result.statusCode >= 500) return new Outcome(PENDING, code);
        return new Outcome(FAILED, code);
    }

    /** Aplica el resultado de un intento. */
    static void record(CommunicationOfficialAction a, int attempt, Integer httpStatus, Outcome outcome, Instant now, int maxAttempts) {
        a.dhoAttempts = Math.max(a.dhoAttempts, attempt);
        a.dhoLastHttpStatus = httpStatus;
        a.dhoLastError = outcome.errorCode();
        if (SENT.equals(outcome.status())) {
            a.dhoDeliveryStatus = SENT;
            a.dhoSentAt = now;
            a.dhoNextAttemptAt = null;
        } else if (FAILED.equals(outcome.status()) || attempt >= Math.max(1, maxAttempts)) {
            a.dhoDeliveryStatus = FAILED;
            a.dhoNextAttemptAt = null;
            if (a.dhoLastError == null) a.dhoLastError = "MAX_ATTEMPTS_REACHED";
        } else {
            a.dhoDeliveryStatus = PENDING;
            a.dhoNextAttemptAt = now.plusSeconds(backoffSeconds(attempt));
        }
        LOG.infof("communication_dho_signed action=%s event=%s status=%s http=%s attempt=%d error=%s",
            a.id, a.dhoEventId, a.dhoDeliveryStatus, httpStatus, attempt, a.dhoLastError);
    }

    static long backoffSeconds(int attempt) {
        return Math.min(3600L, 30L << Math.min(Math.max(attempt - 1, 0), 7));
    }

    private static String withDetail(String code, JsonNode response) {
        String detail = "";
        if (response != null && response.isObject())
            for (String field : new String[]{"message", "mensaje", "error", "detail"}) {
                JsonNode v = response.path(field);
                if (v.isValueNode() && !v.asText().isBlank()) { detail = v.asText().replaceAll("\\s+", " ").trim(); break; }
            }
        String out = detail.isEmpty() ? code : code + ": " + detail;
        return out.length() <= MAX_ERROR ? out : out.substring(0, MAX_ERROR - 1) + "…";
    }

    private static Long personaId(UUID tenant, UUID employeeId) {
        EmployeeOperationalSnapshot e = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and employeeId=?2", tenant, employeeId).firstResult();
        return e == null ? null : e.personaId;
    }

    static String errorCode(Throwable error) {
        return error instanceof InterconnectionException integration ? integration.code() : "DELIVERY_FAILURE";
    }
}
