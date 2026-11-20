package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Convierte en sanción las faltas que el sistema registra al cerrar el turno sincronizado del agente:
 * patrulla no ejecutada (operator_shift_patrol_omission) y consigna no cumplida (consignment_compliance
 * NO_CUMPLIDA con origen SHIFT_SYNC_COMPLETION). Entran al mismo circuito: DHO y 72 h para impugnar.
 * Apagado por defecto; solo mira faltas recientes (lookback) para no sancionar historia al encenderlo.
 */
@ApplicationScoped
public class SystemSanctionDetector {
    private static final Logger LOG = Logger.getLogger(SystemSanctionDetector.class);
    private static final Set<String> SEVERITIES = Set.of("LOW", "MEDIUM", "HIGH");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject SanctionService sanctions;

    @ConfigProperty(name = "sgi.sanction.system.enabled", defaultValue = "false") boolean enabled;
    @ConfigProperty(name = "sgi.sanction.system.lookback", defaultValue = "48h") Duration lookback;
    @ConfigProperty(name = "sgi.sanction.system.patrol-severity", defaultValue = "LOW") String patrolSeverity;
    @ConfigProperty(name = "sgi.sanction.system.consignment-severity", defaultValue = "LOW") String consignmentSeverity;
    @ConfigProperty(name = "sgi.sanction.system.batch-size", defaultValue = "50") int batchSize;
    @ConfigProperty(name = "sgi.sanction.system.zone", defaultValue = "America/Guayaquil") String zone;

    @Scheduled(every = "${sgi.sanction.system.every:2m}", delayed = "90s",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (!enabled) return;
        try { detect(); }
        catch (RuntimeException error) { LOG.warnf("system_sanction_detect_pending error=%s", error.getClass().getSimpleName()); }
    }

    public int detect() {
        int created = 0;
        int limit = Math.max(1, Math.min(batchSize, 500));
        while (created < limit && QuarkusTransaction.requiringNew().call(this::patrolOne)) created++;
        while (created < limit && QuarkusTransaction.requiringNew().call(this::consignmentOne)) created++;
        return created;
    }

    boolean patrolOne() {
        List<?> rows = em.createNativeQuery("""
            select o.id,o.employee_id,o.point_id,o.post_id,o.window_start,o.window_end,pd.name
            from operator_shift_patrol_omission o
            join operator_shift_sync ss on ss.instance_country_id=o.instance_country_id and ss.assignment_id=o.assignment_id
            join patrol_definition pd on pd.id=o.patrol_definition_id and pd.instance_country_id=o.instance_country_id
            where o.instance_country_id=:tenant and ss.completed_at is not null and o.created_at>=:since
              and not exists(select 1 from sanction s where s.instance_country_id=o.instance_country_id
                  and s.origin_type='SYSTEM' and s.origin_id=o.id and s.employee_id=o.employee_id)
            order by o.created_at,o.id
            limit 1 for update of o skip locked
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("since", since()).getResultList();
        if (rows.isEmpty()) return false;
        Object[] r = (Object[]) rows.getFirst();
        Instant from = instant(r[4]), to = instant(r[5]);
        String description = truncate("No ejecutó la patrulla \"%s\" programada entre %s y %s."
            .formatted(r[6], local(from), local(to)));
        sanctions.createFromSystem(new SanctionService.SystemSanction(tenant.instanceCountryId(),
            SanctionRules.DETAIL_PATROL_OMISSION, uuid(r[0]), uuid(r[1]), uuid(r[2]), uuid(r[3]),
            severity(patrolSeverity), description, to));
        return true;
    }

    boolean consignmentOne() {
        List<?> rows = em.createNativeQuery("""
            select cc.id,cc.employee_id,p.point_id,p.id,coalesce(cc.occurred_at,cc.created_at),c.code,c.title
            from consignment_compliance cc
            join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
            join operational_assignment a on a.id=cc.assignment_id and a.instance_country_id=cc.instance_country_id
            join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
            where cc.instance_country_id=:tenant and cc.result='NO_CUMPLIDA' and cc.created_at>=:since
              and cast(cc.payload_json as jsonb)->>'source'='SHIFT_SYNC_COMPLETION'
              and not exists(select 1 from sanction s where s.instance_country_id=cc.instance_country_id
                  and s.origin_type='SYSTEM' and s.origin_id=cc.id and s.employee_id=cc.employee_id)
            order by cc.created_at,cc.id
            limit 1 for update of cc skip locked
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("since", since()).getResultList();
        if (rows.isEmpty()) return false;
        Object[] r = (Object[]) rows.getFirst();
        String description = truncate("No cumplió la consigna %s \"%s\" durante su turno.".formatted(r[5], r[6]));
        sanctions.createFromSystem(new SanctionService.SystemSanction(tenant.instanceCountryId(),
            SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE, uuid(r[0]), uuid(r[1]), uuid(r[2]), uuid(r[3]),
            severity(consignmentSeverity), description, instant(r[4])));
        return true;
    }

    private Instant since() { return Instant.now().minus(lookback); }

    private String local(Instant at) { return HOUR.format(at.atZone(ZoneId.of(zone))); }

    static String severity(String configured) {
        String value = configured == null ? "" : configured.trim().toUpperCase();
        if (!SEVERITIES.contains(value)) throw new IllegalStateException("Criticidad inválida para faltas del sistema: " + configured);
        return value;
    }

    static String truncate(String text) { return text.length() <= 500 ? text : text.substring(0, 497) + "..."; }

    private static UUID uuid(Object v) { return v instanceof UUID u ? u : UUID.fromString(v.toString()); }

    private static Instant instant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }
}
