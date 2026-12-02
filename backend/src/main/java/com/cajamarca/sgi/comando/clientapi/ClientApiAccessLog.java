package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Registro de cada consulta del CCC en {@code client_api_access} (V195): quién (X-User-Subject, X-User-Email, rol,
 * persona), qué interfaz, con qué correlación y cómo terminó. Va en su propia transacción: un error al registrar no
 * cambia la respuesta, y una respuesta de error también queda registrada.
 */
@ApplicationScoped
public class ClientApiAccessLog {
    private static final Logger LOG = Logger.getLogger(ClientApiAccessLog.class);

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @ConfigProperty(name = "sgi.client-api.access-retention-days", defaultValue = "90") int retentionDays;

    /** Datos de una consulta para el registro. Los textos se recortan al largo de la columna. */
    record Entry(UUID tenant, String interfaceId, int httpStatus, String errorCode, String correlationId, String serviceClientId,
                 String subject, String email, String role, String personaId, UUID pointId, String resourceId,
                 Integer resultCount, long durationMs) {}

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    void insert(Entry e) {
        em.createNativeQuery("""
            insert into client_api_access(instance_country_id,occurred_at,interface_id,http_status,error_code,correlation_id,
              service_client_id,user_subject,user_email,user_role,user_persona_id,point_id,resource_id,result_count,duration_ms)
            values(:t,:at,:interface,:status,:code,:corr,:client,:subject,:email,:role,:persona,:point,:resource,:count,:ms)
            """)
            .setParameter("t", e.tenant()).setParameter("at", Instant.now()).setParameter("interface", cut(e.interfaceId(), 40))
            .setParameter("status", (short) e.httpStatus()).setParameter("code", cut(e.errorCode(), 40))
            .setParameter("corr", cut(e.correlationId(), 80)).setParameter("client", cut(e.serviceClientId(), 120))
            .setParameter("subject", cut(e.subject(), 120)).setParameter("email", cut(e.email(), 254))
            .setParameter("role", cut(e.role(), 40)).setParameter("persona", cut(e.personaId(), 64))
            .setParameter("point", e.pointId()).setParameter("resource", cut(e.resourceId(), 80))
            .setParameter("count", e.resultCount()).setParameter("ms", (int) Math.min(Integer.MAX_VALUE, Math.max(0, e.durationMs())))
            .executeUpdate();
    }

    /** Registra sin propagar errores: la auditoría caída no debe tumbar la consulta (queda el log de la aplicación). */
    void record(Entry e) {
        if (e.tenant() == null) return;
        try { insert(e); }
        catch (RuntimeException ex) {
            LOG.warnf("[SGI-CLT-API] no se pudo registrar la consulta %s corr=%s: %s", e.interfaceId(), e.correlationId(), ex.getMessage());
        }
    }

    /** Purga de registros antiguos (sgi.client-api.access-retention-days; 0 = no purgar). */
    @Scheduled(every = "6h", delayed = "10m", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    void purge() {
        if (retentionDays <= 0) return;
        int n = em.createNativeQuery("delete from client_api_access where instance_country_id=:t and occurred_at<:limit")
            .setParameter("t", tenant.instanceCountryId()).setParameter("limit", Instant.now().minus(Duration.ofDays(retentionDays)))
            .executeUpdate();
        if (n > 0) LOG.infof("[SGI-CLT-API] purga de client_api_access: %d registros de más de %d días", n, retentionDays);
    }

    private static String cut(String v, int max) {
        if (v == null) return null;
        return v.length() <= max ? v : v.substring(0, max);
    }
}
