package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.settings.SanctionSettings;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.jboss.logging.Logger;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * Convierte en sanción las faltas del agente: al cerrar el turno sincronizado, y las consignas con rango específico apenas termina su rango:
 * patrulla no ejecutada (operator_shift_patrol_omission) y consigna no cumplida (consignment_compliance
 * NO_CUMPLIDA con origen SHIFT_SYNC_COMPLETION). Entran al mismo circuito: DHO y plazo para impugnar.
 * Todo se maneja por base (SanctionSettings, sanction.system.*): encendido (apagado por defecto), frecuencia,
 * lote, antigüedad máxima de las faltas (para no sancionar historia al encenderlo), criticidades y zona horaria.
 */
@ApplicationScoped
public class SystemSanctionDetector {
    private static final Logger LOG = Logger.getLogger(SystemSanctionDetector.class);
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject SanctionService sanctions;
    @Inject SanctionSettings settings;

    private volatile Instant lastRun = Instant.EPOCH;

    /*
     * Cobertura tardía (misma regla y tolerancia que Consola, console.non_compliance.late_coverage_grace_minutes): si el agente
     * quedó asignado después del inicio del turno, no se sanciona lo que vencía antes de esa hora más la tolerancia.
     */
    static final String ASSIGNED_SINCE = com.cajamarca.sgi.comando.operation.NonComplianceResource.ASSIGNED_SINCE;
    static final String LATE_PATROL = com.cajamarca.sgi.comando.operation.NonComplianceResource.reachable(ASSIGNED_SINCE, "sh.starts_at", "o.window_end");
    static final String LATE_SHIFT = com.cajamarca.sgi.comando.operation.NonComplianceResource.reachable(ASSIGNED_SINCE, "sh.starts_at", "sh.ends_at");
    static final String LATE_RANGE = com.cajamarca.sgi.comando.operation.NonComplianceResource.reachable("s.assigned_since", "s.shift_start", "s.due_at");
    static final String LATE_WINDOW = com.cajamarca.sgi.comando.operation.NonComplianceResource.reachable("s.assigned_since", "s.shift_start", "s.window_end");

    private int lateGrace() {
        return com.cajamarca.sgi.comando.operation.NonComplianceResource.lateCoverageGraceMinutes(em, tenant.instanceCountryId());
    }

    /** Latido fijo; el intervalo real (sanction.system.interval_seconds) se decide con la base en cada latido. */
    @Scheduled(every = "30s", delayed = "90s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        try {
            SanctionSettings.SystemFaults config = QuarkusTransaction.requiringNew()
                .call(() -> settings.systemFaults(tenant.instanceCountryId()));
            Instant now = Instant.now();
            if (!config.enabled() || now.isBefore(lastRun.plus(config.interval()))) return;
            lastRun = now;
            detect(config);
        } catch (RuntimeException error) {
            LOG.warnf("system_sanction_detect_pending error=%s", error.getClass().getSimpleName());
        }
    }

    public int detect(SanctionSettings.SystemFaults config) {
        int created = 0;
        while (config.patrolEnabled() && created < config.batchSize() && QuarkusTransaction.requiringNew().call(() -> patrolWindowOne(config))) created++;
        while (config.patrolEnabled() && created < config.batchSize() && QuarkusTransaction.requiringNew().call(() -> patrolOne(config))) created++;
        while (config.consignmentShiftEnabled() && created < config.batchSize() && QuarkusTransaction.requiringNew().call(() -> consignmentOne(config))) created++;
        while (config.consignmentRangeEnabled() && created < config.batchSize() && QuarkusTransaction.requiringNew().call(() -> rangeOne(config))) created++;
        return created;
    }

    boolean patrolOne(SanctionSettings.SystemFaults config) {
        List<?> rows = em.createNativeQuery("""
            select o.id,o.employee_id,o.point_id,o.post_id,o.window_start,o.window_end,pd.name
            from operator_shift_patrol_omission o
            join operator_shift_sync ss on ss.instance_country_id=o.instance_country_id and ss.assignment_id=o.assignment_id
            join patrol_definition pd on pd.id=o.patrol_definition_id and pd.instance_country_id=o.instance_country_id
            join operational_assignment a on a.id=o.assignment_id and a.instance_country_id=o.instance_country_id
            join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            where o.instance_country_id=:tenant and ss.completed_at is not null and o.created_at>=:since
              and %s
              and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=o.instance_country_id and rs.assignment_id=o.assignment_id)
              and not exists(select 1 from sanction s where s.instance_country_id=o.instance_country_id
                  and s.origin_type='SYSTEM' and s.origin_id=o.id and s.employee_id=o.employee_id)
            order by o.created_at,o.id
            limit 1 for update of o skip locked
            """.formatted(LATE_PATROL)).setParameter("tenant", tenant.instanceCountryId()).setParameter("since", Instant.now().minus(config.lookback()))
            .setParameter("lateCoverageGrace", lateGrace()).getResultList();
        if (rows.isEmpty()) return false;
        Object[] r = (Object[]) rows.getFirst();
        Instant from = instant(r[4]), to = instant(r[5]);
        String description = truncate("No ejecutó la patrulla \"%s\" programada entre %s y %s."
            .formatted(r[6], local(from, config), local(to, config)));
        sanctions.createFromSystem(new SanctionService.SystemSanction(tenant.instanceCountryId(),
            SanctionRules.DETAIL_PATROL_OMISSION, uuid(r[0]), uuid(r[1]), uuid(r[2]), uuid(r[3]),
            config.patrolSeverity(), description, to));
        return true;
    }

    boolean consignmentOne(SanctionSettings.SystemFaults config) {
        List<?> rows = em.createNativeQuery("""
            select cc.id,cc.employee_id,p.point_id,p.id,coalesce(cc.occurred_at,cc.created_at),c.code,c.title
            from consignment_compliance cc
            join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
            join operational_assignment a on a.id=cc.assignment_id and a.instance_country_id=cc.instance_country_id
            join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
            where cc.instance_country_id=:tenant and cc.result='NO_CUMPLIDA' and cc.created_at>=:since
              and c.application_type<>'CALENDAR'
              and cast(cc.payload_json as jsonb)->>'source'='SHIFT_SYNC_COMPLETION'
              and %s
              and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=cc.instance_country_id and rs.assignment_id=cc.assignment_id)
              and not exists(select 1 from sanction s where s.instance_country_id=cc.instance_country_id
                  and s.origin_type='SYSTEM' and s.origin_id=cc.id and s.employee_id=cc.employee_id)
            order by cc.created_at,cc.id
            limit 1 for update of cc skip locked
            """.formatted(LATE_SHIFT)).setParameter("tenant", tenant.instanceCountryId()).setParameter("since", Instant.now().minus(config.lookback()))
            .setParameter("lateCoverageGrace", lateGrace()).getResultList();
        if (rows.isEmpty()) return false;
        Object[] r = (Object[]) rows.getFirst();
        String description = truncate("No cumplió la consigna %s \"%s\" durante su turno.".formatted(r[5], r[6]));
        sanctions.createFromSystem(new SanctionService.SystemSanction(tenant.instanceCountryId(),
            SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE, uuid(r[0]), uuid(r[1]), uuid(r[2]), uuid(r[3]),
            config.consignmentSeverity(), description, instant(r[4])));
        return true;
    }

    /**
     * Consigna con rango específico (calendario con hora desde / hasta): se sanciona apenas llega al fin de su rango sin que el
     * agente asignado la haya registrado, sin esperar el cierre del turno. Misma ventana y mismas condiciones que el cumplimiento
     * del Dashboard (rango dentro del turno, vigencia, alcance por Puesto). Una consigna cumple si hay un registro de cumplimiento
     * o una foto de evidencia dentro del rango. Idempotente por (SYSTEM, id estable de consigna + asignación + fin del rango, empleado).
     * Las consignas «todo el tiempo» (hasta terminar el turno) siguen sancionándose al cerrar el turno ({@link #consignmentOne}).
     * Si el agente no registró el relevo de ese turno, la consigna no se sanciona: el relevo es lo único que se penaliza.
     */
    boolean rangeOne(SanctionSettings.SystemFaults config) {
        Instant now = Instant.now();
        List<?> rows = em.createNativeQuery("""
            with slots as (
                select c.id as consignment_id, c.code, c.title, a.id as assignment_id,
                       coalesce(a.actual_employee_id,a.employee_id) as employee_id, p.id as point_id, po.id as post_id,
                       sh.id as shift_id, sh.starts_at as shift_start, sh.ends_at as shift_end, %s as assigned_since,
                       (d.day::date+c.application_time_from) at time zone :zone as window_start,
                       (d.day::date+c.application_time_to
                           + case when c.application_time_to<=c.application_time_from then interval '1 day' else interval '0 day' end)
                           at time zone :zone as due_at
                from consignment c
                join consignment_protocol cp on cp.id=c.protocol_id and cp.instance_country_id=c.instance_country_id
                    and cp.point_id=c.point_id and cp.status='ACTIVO'
                join point p on p.id=c.point_id and p.instance_country_id=c.instance_country_id and p.status='ACTIVE'
                join post po on po.point_id=p.id and po.instance_country_id=p.instance_country_id
                join shift_occurrence sh on sh.post_id=po.id and sh.instance_country_id=po.instance_country_id
                    and sh.required=true and sh.starts_at<:now and sh.ends_at>=:since
                join operational_assignment a on a.shift_occurrence_id=sh.id and a.instance_country_id=sh.instance_country_id
                    and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
                cross join lateral generate_series(
                    (sh.starts_at at time zone :zone)::date,
                    ((sh.ends_at-interval '1 microsecond') at time zone :zone)::date,
                    interval '1 day') as d(day)
                where c.instance_country_id=:tenant and c.status='VIGENTE' and c.application_type='CALENDAR'
                  and c.application_time_from is not null and c.application_time_to is not null
                  and (c.scope_type='POINT' or exists (
                      select 1 from consignment_post_scope cps
                      where cps.consignment_id=c.id and cps.instance_country_id=c.instance_country_id and cps.post_id=po.id))
                  and jsonb_exists(c.application_days_json::jsonb, case extract(isodow from d.day::date)::int
                      when 1 then 'MON' when 2 then 'TUE' when 3 then 'WED' when 4 then 'THU'
                      when 5 then 'FRI' when 6 then 'SAT' else 'SUN' end)
            )
            select md5(s.consignment_id::text||':'||s.assignment_id::text||':'||s.due_at::text)::uuid,
                   s.employee_id, s.point_id, s.post_id, s.due_at, s.code, s.title, s.window_start
            from slots s
            where s.window_start>=s.shift_start and s.due_at<=s.shift_end and s.window_start<s.due_at
              and s.due_at<=:now and s.due_at>=:since and %s
              and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=:tenant and rs.assignment_id=s.assignment_id)
              and exists (select 1 from consignment c where c.id=s.consignment_id
                  and (c.validity_from is null or c.validity_from<=s.due_at)
                  and (c.validity_until is null or c.validity_until>=s.window_start))
              and not exists (select 1 from consignment_compliance cc
                  where cc.instance_country_id=:tenant and cc.consignment_id=s.consignment_id and cc.assignment_id=s.assignment_id
                    and cc.confirmed_at>=s.window_start and cc.confirmed_at<=s.due_at)
              and not exists (select 1 from consignment_evidence ce
                  join task_execution te on te.target_id=ce.id and te.instance_country_id=ce.instance_country_id
                      and te.target_type='CONSIGNMENT_EVIDENCE' and te.shift_occurrence_id=s.shift_id
                  where ce.instance_country_id=:tenant and ce.consignment_id=s.consignment_id
                    and te.executed_at>=s.window_start and te.executed_at<=s.due_at)
              and not exists (select 1 from sanction sn where sn.instance_country_id=:tenant and sn.origin_type='SYSTEM'
                  and sn.employee_id=s.employee_id
                  and sn.origin_id=md5(s.consignment_id::text||':'||s.assignment_id::text||':'||s.due_at::text)::uuid)
            order by s.due_at, s.consignment_id
            limit 1
            """.formatted(ASSIGNED_SINCE, LATE_RANGE)).setParameter("tenant", tenant.instanceCountryId()).setParameter("zone", config.zone().getId())
            .setParameter("now", now).setParameter("since", now.minus(config.lookback())).setParameter("lateCoverageGrace", lateGrace()).getResultList();
        if (rows.isEmpty()) return false;
        Object[] r = (Object[]) rows.getFirst();
        Instant from = instant(r[7]), to = instant(r[4]);
        String description = truncate("No cumplió la consigna %s \"%s\" en su rango de %s a %s."
            .formatted(r[5], r[6], local(from, config), local(to, config)));
        sanctions.createFromSystem(new SanctionService.SystemSanction(tenant.instanceCountryId(),
            SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE, uuid(r[0]), uuid(r[1]), uuid(r[2]), uuid(r[3]),
            config.consignmentRangeSeverity(), description, to));
        return true;
    }

    /**
     * Patrulla programada «sin nada hecho»: el agente asignado no inició la patrulla dentro de su ventana. Se sanciona apenas
     * termina la ventana, sin esperar el cierre del turno: se deja la omisión (la misma fila y el mismo id que escribe el cierre
     * del turno, así Consola la muestra como «Patrulla no ejecutada» y el cierre no la duplica) y se crea la sanción.
     * Si el agente tampoco registró el relevo de ese turno, la patrulla no se sanciona: el relevo es lo único que se penaliza.
     * La omisión requiere un registro de sincronización preparado; si todavía no existe, se omite la ventana y se revisa en otro ciclo.
     * Una patrulla iniciada que no se completó NO entra aquí: queda en Consola como «Patrulla incompleta» para que el monitor
     * decida y genere la sanción.
     */
    boolean patrolWindowOne(SanctionSettings.SystemFaults config) {
        Instant now = Instant.now();
        UUID tenantId = tenant.instanceCountryId();
        List<?> rows = em.createNativeQuery("""
            with slots as (
                select d.id as definition_id, d.name, a.id as assignment_id, coalesce(a.actual_employee_id,a.employee_id) as employee_id,
                       po.point_id, po.id as post_id, sh.id as shift_id, sh.starts_at as shift_start, sh.ends_at as shift_end,
                       %s as assigned_since,
                       (g.day::date+d.window_start) at time zone :zone as window_start,
                       ((case when d.window_end>d.window_start then g.day::date else g.day::date+1 end)+d.window_end) at time zone :zone as window_end
                from patrol_definition d
                join patrol_protocol pr on pr.id=d.protocol_id and pr.instance_country_id=d.instance_country_id and pr.status='ACTIVO'
                join patrol_protocol_post_scope s on s.protocol_id=pr.id and s.instance_country_id=pr.instance_country_id
                join post po on po.id=s.post_id and po.instance_country_id=s.instance_country_id
                join shift_occurrence sh on sh.post_id=po.id and sh.instance_country_id=po.instance_country_id
                    and sh.required=true and sh.starts_at<:now and sh.ends_at>=:since
                join operational_assignment a on a.shift_occurrence_id=sh.id and a.instance_country_id=sh.instance_country_id
                    and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
                join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
                    and ap.status in ('PUBLISHED','CLOSED')
                cross join lateral generate_series(
                    ((sh.starts_at at time zone :zone)::date-1)::timestamp,
                    ((sh.ends_at-interval '1 microsecond') at time zone :zone)::date::timestamp,
                    interval '1 day') as g(day)
                where d.instance_country_id=:tenant and d.status='ACTIVO' and d.structure_type='CLOSED' and d.schedule_type='PROGRAMMED'
                  and d.window_start is not null and d.window_end is not null and d.window_start<>d.window_end
            )
            select s.definition_id, s.name, s.assignment_id, s.employee_id, s.point_id, s.post_id, s.shift_id, s.window_start, s.window_end
            from slots s
            join operator_shift_sync sync on sync.instance_country_id=:tenant and sync.assignment_id=s.assignment_id
            where s.window_start>=s.shift_start and s.window_end<=s.shift_end and s.window_end<=:now and s.window_end>=:since
              and %s
              and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=:tenant and rs.assignment_id=s.assignment_id)
              and not exists (select 1 from patrol_execution pe
                  left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
                  where pe.instance_country_id=:tenant and pe.assignment_id=s.assignment_id
                    and coalesce(pe.patrol_definition_id,pp.patrol_definition_id)=s.definition_id
                    and pe.started_at>=s.window_start and pe.started_at<s.window_end)
              and not exists (select 1 from operator_shift_patrol_omission o
                  join sanction sn on sn.instance_country_id=o.instance_country_id and sn.origin_type='SYSTEM' and sn.origin_id=o.id
                  where o.instance_country_id=:tenant and o.assignment_id=s.assignment_id and o.patrol_definition_id=s.definition_id
                    and o.window_start=s.window_start)
            order by s.window_end, s.definition_id
            limit 1 for key share of sync skip locked
            """.formatted(ASSIGNED_SINCE, LATE_WINDOW)).setParameter("tenant", tenantId).setParameter("zone", config.zone().getId())
            .setParameter("now", now).setParameter("since", now.minus(config.lookback())).setParameter("lateCoverageGrace", lateGrace()).getResultList();
        if (rows.isEmpty()) return false;
        Object[] r = (Object[]) rows.getFirst();
        UUID definition = uuid(r[0]), assignment = uuid(r[2]), employee = uuid(r[3]);
        Instant from = instant(r[7]), to = instant(r[8]);
        // Mismo id que el cierre del turno (ShiftSyncService): UUID.nameUUIDFromBytes(tenant:asignación:PATROL:patrulla:inicio).
        UUID omission = UUID.nameUUIDFromBytes((tenantId + ":" + assignment + ":PATROL:" + definition + ":" + from)
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        em.createNativeQuery("""
            insert into operator_shift_patrol_omission(id,instance_country_id,assignment_id,employee_id,
                patrol_definition_id,point_id,post_id,shift_id,window_start,window_end)
            values(:id,:t,:a,:e,:d,:point,:post,:shift,:from,:to)
            on conflict do nothing
            """).setParameter("id", omission).setParameter("t", tenantId).setParameter("a", assignment).setParameter("e", employee)
            .setParameter("d", definition).setParameter("point", uuid(r[4])).setParameter("post", uuid(r[5]))
            .setParameter("shift", uuid(r[6])).setParameter("from", from).setParameter("to", to).executeUpdate();
        String description = truncate("No ejecutó la patrulla \"%s\" programada entre %s y %s."
            .formatted(r[1], local(from, config), local(to, config)));
        sanctions.createFromSystem(new SanctionService.SystemSanction(tenantId,
            SanctionRules.DETAIL_PATROL_OMISSION, omission, employee, uuid(r[4]), uuid(r[5]),
            config.patrolSeverity(), description, to));
        return true;
    }

    private static String local(Instant at, SanctionSettings.SystemFaults config) { return HOUR.format(at.atZone(config.zone())); }

    static String truncate(String text) { return text.length() <= 500 ? text : text.substring(0, 497) + "..."; }

    private static UUID uuid(Object v) { return v instanceof UUID u ? u : UUID.fromString(v.toString()); }

    private static Instant instant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }
}
