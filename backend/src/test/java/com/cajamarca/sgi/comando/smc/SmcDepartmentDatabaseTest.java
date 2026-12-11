package com.cajamarca.sgi.comando.smc;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import com.cajamarca.sgi.comando.interconnections.*;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class SmcDepartmentDatabaseTest {
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    final UUID pe=UUID.randomUUID(),shift=UUID.randomUUID(),post=UUID.randomUUID();
    final Instant now=Instant.parse("2026-11-27T15:00:00Z");
    SmcDepartmentPublisher publisher() {var p=new SmcDepartmentPublisher();p.em=em;p.mapper=mapper;return p;}
    void fixtures() {
        for(String ddl:List.of(
            "assignment_plan(instance_country_id uuid,status text,week_start date,published_snapshot_json text)",
            "shift_occurrence(id uuid,instance_country_id uuid,post_id uuid,starts_at timestamptz,ends_at timestamptz)",
            "relief_event(instance_country_id uuid,shift_occurrence_id uuid,post_id uuid,planned_at timestamptz,executed_at timestamptz)",
            "operational_assignment(id uuid,instance_country_id uuid,shift_occurrence_id uuid,status text)",
            "consignment_compliance(assignment_id uuid,instance_country_id uuid,confirmed_at timestamptz)",
            "task_execution(instance_country_id uuid,shift_occurrence_id uuid,status text,executed_at timestamptz)",
            "patrol_execution(instance_country_id uuid,assignment_id uuid,started_at timestamptz)",
            "operator_operational_report(instance_country_id uuid,assignment_id uuid,occurred_at timestamptz,report_type text,status text,source text)",
            "operator_panic_alarm(instance_country_id uuid,triggered_at timestamptz,acknowledged_at timestamptz)"))
            em.createNativeQuery("create temp table "+ddl+" on commit drop").executeUpdate();
        em.createNativeQuery("create temp table smc_department_delivery (like public.smc_department_delivery including all) on commit drop").executeUpdate();
    }
    void insert(String table,Object... args) {
        var q=em.createNativeQuery("insert into "+table+" values("+String.join(",",Collections.nCopies(args.length,"?"))+")");
        for(int i=0;i<args.length;i++)q.setParameter(i+1,args[i]);q.executeUpdate();
    }
    @Test void enabledPublisherRequiresConfiguredInterconnection() {
        var p=publisher();p.enabled=true;p.allPoints=true;p.name=Optional.of("Departamento de prueba");
        p.interconnection=Optional.empty();
        var error=assertThrows(jakarta.ws.rs.ServiceUnavailableException.class,p::publish);
        assertTrue(error.getMessage().contains("SGI_SMC_DEPARTMENT_INTERCONNECTION_ID"));
        p.enabled=false;assertFalse(p.publish().enabled());
    }
    @Test void periodUsesCalendarMonthInEcuadorWithExclusiveBoundary() {
        var p=SmcDepartmentPublisher.period(Instant.parse("2026-12-01T04:59:59Z"));
        assertEquals(YearMonth.of(2026,11),p.id());
        assertEquals(Instant.parse("2026-11-01T05:00:00Z"),p.start());
        assertEquals(Instant.parse("2026-12-01T05:00:00Z"),p.end());
        assertEquals(YearMonth.of(2026,12),SmcDepartmentPublisher.period(p.end()).id());
        assertEquals(YearMonth.of(2027,1),SmcDepartmentPublisher.period(Instant.parse("2027-01-01T05:00:00Z")).id());
        assertEquals(Instant.parse("2024-03-01T05:00:00Z"),SmcDepartmentPublisher.period(Instant.parse("2024-02-29T12:00:00Z")).end());
    }
    @Test void usesPublishedUnassignedShiftAndSameValidPanicSet() {
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();Instant start=Instant.parse("2026-11-26T12:00:00Z"),end=start.plusSeconds(3600);
            insert("shift_occurrence",shift,pe,post,start,end);
            String snapshot="{\"shifts\":[{\"shiftOccurrenceId\":\""+shift+"\",\"targetType\":\"OPERATIONAL\",\"startsAt\":\""+start+"\",\"endsAt\":\""+end+"\"}]}";
            insert("assignment_plan",pe,"PUBLISHED",LocalDate.parse("2026-11-23"),snapshot);
            insert("operator_operational_report",pe,null,start,"INCIDENT","FINALIZED","SGI_OPERADOR_LOCAL");
            insert("operator_operational_report",pe,null,start,"INCIDENT","CONFIRMED","SGI_COMANDO");
            insert("operator_panic_alarm",pe,start,start.plusSeconds(750));
            insert("operator_panic_alarm",pe,start,start.minusSeconds(1));
            var totals=publisher().calculate(pe,SmcDepartmentPublisher.period(now),now);
            assertEquals(1,totals.path("coverage").path("expected").asInt());
            assertEquals(0,totals.path("coverage").path("covered").asInt());
            assertTrue(totals.path("patrols").path("expected").isNull());
            assertEquals(1,totals.path("novelties").path("required").asInt());
            assertEquals(1,totals.path("novelties").path("closed").asInt());
            assertEquals(1,totals.path("response").path("events").asInt());
            assertEquals(12.5,totals.path("response").path("totalMinutes").asDouble(),0.0001);
            insert("relief_event",pe,shift,post,start,start.plusSeconds(20));
            assertEquals(1,publisher().calculate(pe,SmcDepartmentPublisher.period(now),now).path("coverage").path("covered").asInt());
        });
    }
    @Test void includesShiftStartedBeforeCutoffEvenWhenItEndsAfterCutoff() {
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();Instant start=Instant.parse("2026-12-01T04:30:00Z"),end=Instant.parse("2026-12-01T08:30:00Z");
            Instant cutoff=Instant.parse("2026-12-01T04:59:30Z");
            insert("shift_occurrence",shift,pe,post,start,end);
            String snapshot="{\"shifts\":[{\"shiftOccurrenceId\":\""+shift+"\",\"targetType\":\"OPERATIONAL\",\"startsAt\":\""+start+"\",\"endsAt\":\""+end+"\"}]}";
            insert("assignment_plan",pe,"PUBLISHED",LocalDate.parse("2026-11-30"),snapshot);
            var totals=publisher().calculate(pe,SmcDepartmentPublisher.period(cutoff),cutoff);
            assertEquals(1,totals.path("coverage").path("expected").asInt());
            assertEquals(0,totals.path("coverage").path("covered").asInt());
        });
    }
    @Test void malformedShiftIdentifierLeavesCoverageUnknownWithoutFailingPublication() {
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            String snapshot="{\"shifts\":[{\"shiftOccurrenceId\":\"no-es-un-uuid\",\"targetType\":\"OPERATIONAL\",\"startsAt\":\"2026-11-26T12:00:00Z\",\"endsAt\":\"2026-11-26T13:00:00Z\"}]}";
            insert("assignment_plan",pe,"PUBLISHED",LocalDate.parse("2026-11-23"),snapshot);
            var totals=publisher().calculate(pe,SmcDepartmentPublisher.period(now),now);
            assertTrue(totals.path("coverage").path("expected").isNull());
            assertTrue(totals.path("coverage").path("covered").isNull());
        });
    }
    @Test void patrolTotalsIncludeUnassignedShiftAndUseHistoricalScope() {
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            em.createNativeQuery("create temp table patrol_protocol_history_capture(singleton boolean,started_at timestamptz) on commit drop").executeUpdate();
            em.createNativeQuery("create temp table patrol_protocol_history(id bigint,instance_country_id uuid,protocol_id uuid,post_id uuid,event_type text,status text,occurred_at timestamptz) on commit drop").executeUpdate();
            em.createNativeQuery("create temp table patrol_definition(id uuid,instance_country_id uuid,protocol_id uuid,structure_type text,schedule_type text,window_start time,window_end time) on commit drop").executeUpdate();
            em.createNativeQuery("create temp table patrol_plan(id uuid,instance_country_id uuid,patrol_definition_id uuid) on commit drop").executeUpdate();
            em.createNativeQuery("alter table patrol_execution add column patrol_definition_id uuid, add column patrol_plan_id uuid, add column finished_at timestamptz, add column result text").executeUpdate();
            Instant before=Instant.parse("2026-11-01T00:00:00Z"), start=Instant.parse("2026-11-26T12:00:00Z"),end=start.plusSeconds(3600);
            UUID secondShift=UUID.randomUUID(),secondPost=UUID.randomUUID(),protocol=UUID.randomUUID(),definition=UUID.randomUUID(),assignment=UUID.randomUUID();
            insert("patrol_protocol_history_capture",true,before);
            insert("shift_occurrence",shift,pe,post,start,end);
            insert("shift_occurrence",secondShift,pe,secondPost,start,end);
            String snapshot="{\"shifts\":[{\"shiftOccurrenceId\":\""+shift+"\",\"targetType\":\"OPERATIONAL\",\"startsAt\":\""+start+"\",\"endsAt\":\""+end+"\"},{\"shiftOccurrenceId\":\""+secondShift+"\",\"targetType\":\"OPERATIONAL\",\"startsAt\":\""+start+"\",\"endsAt\":\""+end+"\"}]}";
            insert("assignment_plan",pe,"PUBLISHED",LocalDate.parse("2026-11-23"),snapshot);
            insert("patrol_definition",definition,pe,protocol,"CLOSED","PROGRAMMED",LocalTime.of(7,0),LocalTime.of(8,0));
            insert("patrol_protocol_history",1L,pe,protocol,null,"BASELINE","ACTIVO",before);
            insert("patrol_protocol_history",2L,pe,protocol,post,"SCOPE_ADDED",null,before);
            insert("patrol_protocol_history",3L,pe,protocol,secondPost,"SCOPE_ADDED",null,before);
            insert("patrol_protocol_history",4L,pe,protocol,secondPost,"SCOPE_REMOVED",null,end.plusSeconds(1));
            insert("operational_assignment",assignment,pe,shift,"PUBLISHED");
            insert("patrol_execution",pe,assignment,start.plusSeconds(60),definition,null,start.plusSeconds(300),"COMPLETA");
            var totals=publisher().calculate(pe,SmcDepartmentPublisher.period(now),now);
            assertEquals(2,totals.path("patrols").path("expected").asInt());
            assertEquals(1,totals.path("patrols").path("completed").asInt());
            em.createNativeQuery("update patrol_protocol_history_capture set started_at=:started").setParameter("started",start).executeUpdate();
            var partial=publisher().calculate(pe,SmcDepartmentPublisher.period(now),now);
            assertEquals(2,partial.path("patrols").path("expected").asInt());
            assertEquals(1,partial.path("patrols").path("completed").asInt());
            em.createNativeQuery("update patrol_protocol_history_capture set started_at=:started").setParameter("started",start.plusSeconds(1)).executeUpdate();
            var afterWindow=publisher().calculate(pe,SmcDepartmentPublisher.period(now),now);
            assertEquals(0,afterWindow.path("patrols").path("expected").asInt());
            assertEquals(0,afterWindow.path("patrols").path("completed").asInt());
            em.createNativeQuery("update patrol_protocol_history_capture set started_at=:started").setParameter("started",now.plusSeconds(1)).executeUpdate();
            assertTrue(publisher().calculate(pe,SmcDepartmentPublisher.period(now),now).path("patrols").path("expected").isNull());
        });
    }
    @Test void missingSourceAndPendingRevisionNeverProduceZerosOrDuplicates() {
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var p=publisher();Instant current=Instant.now();var period=SmcDepartmentPublisher.period(current);
            var totals=p.calculate(pe,period,current);
            assertTrue(totals.path("coverage").path("expected").isNull());
            assertTrue(totals.path("response").path("events").isNull());
            assertEquals(1,p.prepare(pe,"Seguridad Física",period,current));
            assertEquals(0,p.prepare(pe,"Seguridad Física",period,current));
            assertEquals(1,((Number)em.createNativeQuery("select count(*) from smc_department_delivery").getSingleResult()).intValue());
            em.createNativeQuery("update smc_department_delivery set status='SENT'").executeUpdate();
            assertEquals(0,p.prepare(pe,"Seguridad Física",period,current));
            insert("operator_panic_alarm",pe,current.minusSeconds(60),current);
            assertEquals(1,p.prepare(pe,"Seguridad Física",period,current));
            assertEquals(2,((Number)em.createNativeQuery("select max(revision) from smc_department_delivery").getSingleResult()).intValue());
        });
    }
    @Test void retriesTransientFailureWithSameEventAndStoresReceipt() {
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var p=publisher();Instant current=Instant.now();var period=SmcDepartmentPublisher.period(current);
            p.interconnection=Optional.of("SGI_COM_SMC_0003_v001");p.interfaceId=Optional.empty();
            var calls=new java.util.concurrent.atomic.AtomicInteger();var previous=new java.util.concurrent.atomic.AtomicReference<String>();
            p.executor=new GenericInterconnectionExecutor(){
                @Override public IntegrationResult execute(String id,String iface,IntegrationRequest request) {
                    if(calls.incrementAndGet()==1)previous.set(request.idempotencyKey);
                    else assertEquals(previous.get(),request.idempotencyKey);
                    var result=new IntegrationResult();result.statusCode=calls.get()==1?503:201;
                    result.body=calls.get()==1?"{}":"{\"accepted\":true,\"smcMetricId\":\"15\",\"revision\":1}";return result;
                }
            };
            assertEquals(1,p.prepare(pe,"Seguridad Física",period,current));
            assertTrue(p.deliver(pe,period));
            assertEquals("PENDING",em.createNativeQuery("select status from smc_department_delivery").getSingleResult());
            em.createNativeQuery("update smc_department_delivery set next_attempt_at=current_timestamp").executeUpdate();
            assertTrue(p.deliver(pe,period));
            Object[] result=(Object[])em.createNativeQuery("select status,attempts,smc_metric_id from smc_department_delivery").getSingleResult();
            assertEquals("SENT",result[0]);assertEquals(2,((Number)result[1]).intValue());assertEquals("15",result[2]);
        });
    }
}
