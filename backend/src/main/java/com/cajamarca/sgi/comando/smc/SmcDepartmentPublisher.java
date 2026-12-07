package com.cajamarca.sgi.comando.smc;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.interconnections.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.arc.Arc;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.context.ManagedExecutor;
import org.jboss.logging.Logger;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Publica agregados de la instancia completa; nunca convierte datos ausentes en cero. */
@ApplicationScoped
public class SmcDepartmentPublisher {
    private static final Logger LOG=Logger.getLogger(SmcDepartmentPublisher.class);
    static final ZoneId ZONE=ZoneId.of("America/Guayaquil");
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject GenericInterconnectionExecutor executor;
    @Inject ManagedExecutor startupExecutor;
    @ConfigProperty(name="sgi.smc.department.enabled",defaultValue="false") boolean enabled;
    @ConfigProperty(name="sgi.smc.department.all-points",defaultValue="false") boolean allPoints;
    @ConfigProperty(name="sgi.smc.department.name") Optional<String> name;
    @ConfigProperty(name="sgi.smc.department.interconnection-id") Optional<String> interconnection;
    @ConfigProperty(name="sgi.smc.department.interface-id") Optional<String> interfaceId;
    private final AtomicBoolean running=new AtomicBoolean();

    public record Publication(boolean enabled,boolean busy,int enqueued,int attempted) {}
    record Period(YearMonth id,Instant start,Instant end) {}
    static Period period(Instant now) {
        LocalDate d=now.atZone(ZONE).toLocalDate();
        YearMonth month=YearMonth.from(d); if(d.getDayOfMonth()<5) month=month.minusMonths(1);
        return new Period(month,month.atDay(5).atStartOfDay(ZONE).toInstant(),month.plusMonths(1).atDay(5).atStartOfDay(ZONE).toInstant());
    }
    void onStart(@Observes StartupEvent ignored) {
        if (!enabled) return;
        startupExecutor.execute(() -> {
            var context = Arc.container().requestContext();
            boolean activate = !context.isActive();
            if (activate) context.activate();
            try {
                LOG.info("Iniciando publicación de métricas SMC al arrancar el backend");
                tick();
            } finally {
                if (activate) context.terminate();
            }
        });
    }
    @Scheduled(every="${sgi.smc.department.every-seconds:900}s",delayed="${sgi.smc.department.every-seconds:900}s",concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    void tick() { if(enabled) try { publish(); } catch(RuntimeException e) { LOG.warnf("Métricas SMC pendientes: %s",e.getClass().getSimpleName()); } }
    @Scheduled(cron="${sgi.smc.department.final-cron:0 59 23 4 * ?}",timeZone="America/Guayaquil",concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    void finalCutoff() { tick(); }
    public Publication publish() {
        if(!enabled) return new Publication(false,false,0,0);
        if(!allPoints || name.isEmpty() || name.get().isBlank() || name.get().length()>200)
            throw new jakarta.ws.rs.ServiceUnavailableException("Configure el nombre del departamento y confirme el alcance de todos los puntos.");
        if(interconnection.isEmpty() || interconnection.get().isBlank())
            throw new jakarta.ws.rs.ServiceUnavailableException("Configure SGI_SMC_DEPARTMENT_INTERCONNECTION_ID con la interconexión registrada en CORE.");
        if(!running.compareAndSet(false,true)) return new Publication(true,true,0,0);
        try {
            UUID pe=tenant.instanceCountryId(); Instant now=Instant.now(); Period p=period(now);
            int enqueued=QuarkusTransaction.requiringNew().call(()->prepare(pe,name.get().trim(),p,now));
            int attempted=0;
            while(attempted<20 && QuarkusTransaction.requiringNew().call(()->deliver(pe,p))) attempted++;
            return new Publication(true,false,enqueued,attempted);
        } finally {running.set(false);}
    }

    int prepare(UUID pe,String department,Period p,Instant now) {
        Boolean acquired=(Boolean)em.createNativeQuery("select pg_try_advisory_xact_lock(hashtextextended(:key,0))")
            .setParameter("key",pe+":"+department+":"+p.id()).getSingleResult();
        if(!Boolean.TRUE.equals(acquired)) return 0;
        ObjectNode totals=calculate(pe,p,now);
        List<?> previous=em.createNativeQuery("""
            select revision,status,totals_json=cast(:totals as jsonb),created_at from smc_department_delivery
            where instance_country_id=:t and department=:d and period_id=:p order by revision desc limit 1
            """).setParameter("t",pe).setParameter("d",department).setParameter("p",p.id().toString())
            .setParameter("totals",totals.toString()).getResultList();
        int revision=1;
        if(!previous.isEmpty()) {
            Object[] r=(Object[])previous.getFirst();
            if(!"SENT".equals(r[1].toString())) return 0;
            revision=((Number)r[0]).intValue()+1;
            try {
                LocalDate last=time(r[3]).atZone(ZONE).toLocalDate();
                if(last.equals(now.atZone(ZONE).toLocalDate()) && Boolean.TRUE.equals(r[2])) return 0;
            } catch(Exception e) { throw new IllegalStateException("No se puede comparar la revisión anterior",e); }
        }
        UUID event=UUID.randomUUID(); ObjectNode payload=mapper.createObjectNode();
        payload.put("eventId",event.toString()).put("department",department).put("periodId",p.id().toString())
            .put("revision",revision).put("calculatedAt",now.toString());
        totals.fields().forEachRemaining(e->payload.set(e.getKey(),e.getValue()));
        payload.put("correlationId",event.toString());
        return em.createNativeQuery("""
            insert into smc_department_delivery(id,instance_country_id,department,period_id,revision,event_id,payload_json,totals_json)
            values(:id,:tenant,:department,:period,:revision,:event,cast(:payload as jsonb),cast(:totals as jsonb))
            """).setParameter("id",UUID.randomUUID()).setParameter("tenant",pe).setParameter("department",department)
            .setParameter("period",p.id().toString()).setParameter("revision",revision).setParameter("event",event)
            .setParameter("payload",payload.toString()).setParameter("totals",totals.toString()).executeUpdate();
    }

    ObjectNode calculate(UUID pe,Period period,Instant now) {
        ObjectNode totals=mapper.createObjectNode();
        ObjectNode coverage=totals.putObject("coverage"),patrols=totals.putObject("patrols"),novelties=totals.putObject("novelties"),response=totals.putObject("response");
        Object[] c=coverage(pe,period,now);
        if(c==null || ((Number)c[0]).longValue()==0) coverage.putNull("expected").putNull("covered");
        else coverage.put("expected",((Number)c[0]).longValue()).put("covered",((Number)c[1]).longValue());
        Object[] p = c==null || ((Number)c[0]).longValue()==0 ? null : patrolTotals(pe,period,now);
        if(p==null) patrols.putNull("expected").putNull("completed");
        else patrols.put("expected",((Number)p[0]).longValue()).put("completed",((Number)p[1]).longValue());
        Object[] n=(Object[])em.createNativeQuery("""
            select count(*),count(*) filter (where status='FINALIZED') from operator_operational_report
            where instance_country_id=:t and occurred_at>=:from and occurred_at<:to
              and report_type in ('INCIDENT','FINDING','VULNERABILITY')
              and status in ('CONFIRMED','APPROVED','FINALIZED') and source not in ('SGI_COMANDO','SGI_CCC')
            """).setParameter("t",pe).setParameter("from",period.start()).setParameter("to",period.end()).getSingleResult();
        if(((Number)n[0]).longValue()==0) novelties.putNull("required").putNull("closed");
        else novelties.put("required",((Number)n[0]).longValue()).put("closed",((Number)n[1]).longValue());
        Object[] a=(Object[])em.createNativeQuery("""
            select count(*),sum(extract(epoch from (acknowledged_at-triggered_at))/60.0)
            from operator_panic_alarm where instance_country_id=:t and triggered_at>=:from and triggered_at<:to
              and acknowledged_at is not null and acknowledged_at>=triggered_at
            """).setParameter("t",pe).setParameter("from",period.start()).setParameter("to",period.end()).getSingleResult();
        if(((Number)a[0]).longValue()==0) response.putNull("events").putNull("totalMinutes");
        else response.put("events",((Number)a[0]).longValue()).put("totalMinutes",new BigDecimal(a[1].toString()).setScale(3,java.math.RoundingMode.HALF_UP));
        return totals;
    }

    /** Calcula desde la captura cuando el historial comenzó dentro del período; nunca extrapola el pasado. */
    Object[] patrolTotals(UUID tenantId, Period period, Instant now) {
        Object captured=em.createNativeQuery("select started_at from patrol_protocol_history_capture where singleton=true").getSingleResult();
        Instant captureStart=time(captured);
        if(captureStart.isAfter(now) || !captureStart.isBefore(period.end())) return null;
        Instant patrolStart=captureStart.isAfter(period.start()) ? captureStart : period.start();
        return (Object[])em.createNativeQuery("""
          with shifts as (
            select distinct sh.id,sh.post_id,sh.instance_country_id,
              cast(s->>'startsAt' as timestamptz) starts_at,cast(s->>'endsAt' as timestamptz) ends_at
            from assignment_plan ap
            cross join lateral jsonb_array_elements(cast(ap.published_snapshot_json as jsonb)->'shifts') s
            join shift_occurrence sh on sh.id=case
              when s->>'shiftOccurrenceId' ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
              then cast(s->>'shiftOccurrenceId' as uuid) else null end and sh.instance_country_id=ap.instance_country_id
            where ap.instance_country_id=:t and ap.status in ('PUBLISHED','CLOSED')
              and ap.week_start>=:first and ap.week_start<:last and s->>'targetType'='OPERATIONAL'
              and cast(s->>'startsAt' as timestamptz)<:to and cast(s->>'endsAt' as timestamptz)>:from
          ), windows as (
            select distinct sh.id shift_id, sh.post_id, d.id definition_id, d.protocol_id,
              (cast(day.value as date)+d.window_start) at time zone 'America/Guayaquil' window_start,
              ((case when d.window_end>d.window_start then cast(day.value as date) else cast(day.value as date)+1 end)+d.window_end)
                at time zone 'America/Guayaquil' window_end, sh.starts_at, sh.ends_at
            from shifts sh
            join (select distinct instance_country_id,protocol_id,post_id from patrol_protocol_history
                  where event_type='SCOPE_ADDED' and post_id is not null) scope
              on scope.instance_country_id=sh.instance_country_id and scope.post_id=sh.post_id
            join patrol_definition d on d.instance_country_id=sh.instance_country_id and d.protocol_id=scope.protocol_id
              and d.structure_type='CLOSED' and d.schedule_type='PROGRAMMED'
              and d.window_start is not null and d.window_end is not null and d.window_start<>d.window_end
            cross join lateral generate_series(
              cast(cast(sh.starts_at at time zone 'America/Guayaquil' as date)-1 as timestamp),
              cast(cast((sh.ends_at-interval '1 microsecond') at time zone 'America/Guayaquil' as date) as timestamp),
              interval '1 day') day(value)
          ), expected as (
            select w.* from windows w
            where w.window_start>=w.starts_at and w.window_end<=w.ends_at
              and w.window_start>=:patrolStart and w.window_start<:to and w.window_start<=:now
              and (select h.status from patrol_protocol_history h where h.instance_country_id=:t
                   and h.protocol_id=w.protocol_id and h.event_type in ('BASELINE','STATUS')
                   and h.occurred_at<=w.window_start order by h.occurred_at desc,h.id desc limit 1)='ACTIVO'
              and (select h.event_type from patrol_protocol_history h where h.instance_country_id=:t
                   and h.protocol_id=w.protocol_id and h.post_id=w.post_id
                   and h.event_type in ('SCOPE_ADDED','SCOPE_REMOVED') and h.occurred_at<=w.window_start
                   order by h.occurred_at desc,h.id desc limit 1)='SCOPE_ADDED'
          )
          select count(*), count(*) filter (where exists (
            select 1 from operational_assignment a
            join patrol_execution pe on pe.instance_country_id=a.instance_country_id and pe.assignment_id=a.id
            left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
            where a.instance_country_id=:t and a.shift_occurrence_id=e.shift_id
              and coalesce(pe.patrol_definition_id,pp.patrol_definition_id)=e.definition_id
              and pe.started_at>=e.window_start and pe.started_at<e.window_end
              and pe.finished_at is not null and pe.finished_at<=:now and pe.result='COMPLETA'
          )) from expected e
          """).setParameter("t",tenantId).setParameter("first",period.start().atZone(ZONE).toLocalDate().minusDays(7))
            .setParameter("last",period.end().atZone(ZONE).toLocalDate()).setParameter("from",period.start())
            .setParameter("to",period.end()).setParameter("now",now).setParameter("patrolStart",patrolStart).getSingleResult();
    }

    private Object[] coverage(UUID pe,Period period,Instant now) {
        // Sin snapshots de publicación no puede reconstruirse el universo histórico, especialmente sin agente.
        long missing=((Number)em.createNativeQuery("""
            select count(*) from assignment_plan where instance_country_id=:t and status in ('PUBLISHED','CLOSED')
              and week_start>=:first and week_start<:last
              and (published_snapshot_json is null or jsonb_typeof(cast(published_snapshot_json as jsonb)->'shifts') is distinct from 'array')
            """).setParameter("t",pe).setParameter("first",period.start().atZone(ZONE).toLocalDate().minusDays(7))
            .setParameter("last",period.end().atZone(ZONE).toLocalDate()).getSingleResult()).longValue();
        if(missing>0) return null;
        long malformed=((Number)em.createNativeQuery("""
            select count(*) from assignment_plan ap
            cross join lateral jsonb_array_elements(cast(ap.published_snapshot_json as jsonb)->'shifts') s
            where ap.instance_country_id=:t and ap.status in ('PUBLISHED','CLOSED') and ap.week_start>=:first and ap.week_start<:last
              and (s->>'targetType' is null or s->>'shiftOccurrenceId' is null or s->>'startsAt' is null or s->>'endsAt' is null
                   or not exists(select 1 from shift_occurrence sh where sh.id=case
                     when s->>'shiftOccurrenceId' ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
                     then cast(s->>'shiftOccurrenceId' as uuid) else null end
                     and sh.instance_country_id=ap.instance_country_id))
            """).setParameter("t",pe).setParameter("first",period.start().atZone(ZONE).toLocalDate().minusDays(7))
            .setParameter("last",period.end().atZone(ZONE).toLocalDate()).getSingleResult()).longValue();
        if(malformed>0) return null;
        return (Object[])em.createNativeQuery("""
          with shifts as (
            select distinct sh.id,sh.instance_country_id,sh.post_id,
                cast(s->>'startsAt' as timestamptz) starts_at,cast(s->>'endsAt' as timestamptz) ends_at
            from assignment_plan ap cross join lateral jsonb_array_elements(cast(ap.published_snapshot_json as jsonb)->'shifts') s
            join shift_occurrence sh on sh.id=case
                when s->>'shiftOccurrenceId' ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
                then cast(s->>'shiftOccurrenceId' as uuid) else null end
                and sh.instance_country_id=ap.instance_country_id
            where ap.instance_country_id=:t and ap.status in ('PUBLISHED','CLOSED')
              and ap.week_start>=:first and ap.week_start<:last and s->>'targetType'='OPERATIONAL'
              and cast(s->>'startsAt' as timestamptz)>=:from and cast(s->>'startsAt' as timestamptz)<:to
              and cast(s->>'startsAt' as timestamptz)<=:now
          ), assessed as (
            select sh.id,
              exists(select 1 from relief_event r where r.instance_country_id=sh.instance_country_id and r.executed_at is not null and r.executed_at<=:now
                and (r.shift_occurrence_id=sh.id or r.shift_occurrence_id is null and r.post_id=sh.post_id and r.planned_at=sh.starts_at))
              or exists(select 1 from operational_assignment a join consignment_compliance cc on cc.assignment_id=a.id and cc.instance_country_id=a.instance_country_id
                where a.instance_country_id=sh.instance_country_id and a.shift_occurrence_id=sh.id and a.status<>'REMOVED' and cc.confirmed_at>=sh.starts_at and cc.confirmed_at<sh.ends_at and cc.confirmed_at<=:now)
              or exists(select 1 from task_execution te where te.instance_country_id=sh.instance_country_id and te.shift_occurrence_id=sh.id
                and te.status='RECEIVED' and te.executed_at>=sh.starts_at and te.executed_at<sh.ends_at and te.executed_at<=:now)
              or exists(select 1 from operational_assignment a join patrol_execution pe on pe.assignment_id=a.id and pe.instance_country_id=a.instance_country_id
                where a.instance_country_id=sh.instance_country_id and a.shift_occurrence_id=sh.id and a.status<>'REMOVED' and pe.started_at>=sh.starts_at and pe.started_at<sh.ends_at and pe.started_at<=:now)
              or exists(select 1 from operational_assignment a join operator_operational_report r on r.assignment_id=a.id and r.instance_country_id=a.instance_country_id
                where a.instance_country_id=sh.instance_country_id and a.shift_occurrence_id=sh.id and a.status<>'REMOVED' and r.occurred_at>=sh.starts_at and r.occurred_at<sh.ends_at and r.occurred_at<=:now) covered
            from shifts sh
          ) select count(*),count(*) filter(where covered) from assessed
          """).setParameter("t",pe).setParameter("first",period.start().atZone(ZONE).toLocalDate().minusDays(7))
          .setParameter("last",period.end().atZone(ZONE).toLocalDate()).setParameter("from",period.start())
          .setParameter("to",period.end()).setParameter("now",now).getSingleResult();
    }

    boolean deliver(UUID pe,Period current) {
        em.createNativeQuery("update smc_department_delivery set status='REJECTED',last_error='PERIOD_CLOSED' where instance_country_id=:t and status='PENDING' and period_id<>:p")
            .setParameter("t",pe).setParameter("p",current.id().toString()).executeUpdate();
        List<?> rows=em.createNativeQuery("""
            select id,event_id,payload_json,attempts,revision from smc_department_delivery
            where instance_country_id=:t and period_id=:p and status='PENDING' and next_attempt_at<=current_timestamp
            order by created_at,id limit 1 for update skip locked
            """).setParameter("t",pe).setParameter("p",current.id().toString()).getResultList();
        if(rows.isEmpty()) return false;
        Object[] r=(Object[])rows.getFirst(); UUID id=(UUID)r[0]; int attempts=((Number)r[3]).intValue()+1;
        String state="PENDING",error=null,receipt=null;Integer http=null;
        try {
            IntegrationRequest request=new IntegrationRequest(); request.body=mapper.readTree(r[2].toString());
            request.idempotencyKey=r[1].toString();request.correlationId=r[1].toString();
            request.requireOpenBaoCredentials=true;request.requireOAuth2ClientCredentials=true;
            request.expectedMethod="POST";request.expectedPath="/api/v1/department-metrics";
            IntegrationResult result=executor.execute(interconnection.orElseThrow().trim(),interfaceId.filter(s->!s.isBlank()).orElse(null),request);http=result.statusCode;
            JsonNode ack;
            try {ack=mapper.readTree(result.body==null?"{}":result.body);if(ack==null)ack=mapper.createObjectNode();}
            catch(Exception invalidResponse) {ack=mapper.createObjectNode();}
            if((http==200||http==201) && ack.path("accepted").isBoolean() && ack.path("accepted").asBoolean()
                && ack.hasNonNull("smcMetricId") && !ack.path("smcMetricId").asText().isBlank()
                && ack.path("smcMetricId").asText().length()<=64 && ack.path("revision").asInt(-1)==((Number)r[4]).intValue()) {
                state="SENT";receipt=ack.path("smcMetricId").asText();
            } else if(http>=400 && http<500 && http!=401 && http!=403 && http!=408 && http!=429) {
                state="REJECTED";error="HTTP_"+http+":"+ack.path("code").asText("");
            } else error=http==200||http==201?"INVALID_SMC_ACK":"HTTP_"+http;
        } catch(Exception ex) {error=ex instanceof InterconnectionException e?e.code():"DELIVERY_FAILURE";}
        if(error!=null && error.length()>1000)error=error.substring(0,1000);
        em.createNativeQuery("""
            update smc_department_delivery set status=:status,attempts=:attempts,last_status_code=:http,last_error=:error,
              smc_metric_id=:receipt,sent_at=case when :status='SENT' then current_timestamp else null end,
              next_attempt_at=:next where id=:id and instance_country_id=:t
            """).setParameter("status",state).setParameter("attempts",attempts).setParameter("http",http)
            .setParameter("error",error).setParameter("receipt",receipt)
            .setParameter("next",Instant.now().plusSeconds(SmcDeliveryOutcome.backoffSeconds(attempts)))
            .setParameter("id",id).setParameter("t",pe).executeUpdate();
        LOG.infof("smc_department_delivery event=%s status=%s http=%s attempts=%d",r[1],state,http,attempts);
        return true;
    }
    static Instant time(Object o) {return o instanceof Instant x?x:o instanceof OffsetDateTime x?x.toInstant():((java.sql.Timestamp)o).toInstant();}
}
