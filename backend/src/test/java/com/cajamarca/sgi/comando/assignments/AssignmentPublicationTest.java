package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.arc.ClientProxy;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.WebApplicationException;
import org.junit.jupiter.api.*;
import java.lang.reflect.Proxy;
import java.security.Principal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class AssignmentPublicationTest {
    @Inject com.cajamarca.sgi.comando.smc.SkillProfiles skillProfiles;
    @Inject TenantContext tenant; @Inject EntityManager em; @Inject ObjectMapper mapper;
    @Inject AssignmentPublicationService publications; @Inject PointResponsibilityService responsibilities;
    @Inject AssignmentOverlapGuard overlapGuard;
    private static final ZoneId ZONE=AssignmentPublicationService.ZONE;
    private static final LocalDate MONDAY=LocalDate.of(2098,6,9).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    @BeforeEach void time(){clock(MONDAY.atTime(12,0));}
    @AfterEach void resetClock(){ClientProxy.unwrap(publications).clock=Clock.systemUTC();}
    void clock(LocalDateTime date){ClientProxy.unwrap(publications).clock=Clock.fixed(date.atZone(ZONE).toInstant(),ZONE);}

    @Test @TestTransaction void initialPublishKeepsThePersonOnAShiftThatAlreadyEnded() {
        Fixture f=fixture();
        f.plan.status="DRAFT";
        f.today.endsAt=publications.now().minusSeconds(3600);
        f.activeToday.status="DRAFT";
        em.flush();
        AssignmentResource publisher=resource(f,"publisher",true);publisher.overlapGuard=overlapGuard;
        var result=publisher.publish(f.plan.id);
        em.flush();
        assertEquals("PUBLISHED",f.plan.status);
        assertEquals("PUBLISHED",f.activeToday.status);
        assertEquals(f.first.employeeId,f.activeToday.effectiveEmployeeId());
        assertEquals(0,result.expiredChanges());
        assertEquals(0,AssignmentEventEntity.count("assignmentPlanId=?1 and eventType='ASSIGNMENT_REVISION_EXPIRED'",f.plan.id));
        assertTrue(publications.active(f.plan).stream().anyMatch(a->a.id.equals(f.activeToday.id)));
    }
    @Test @TestTransaction void draftIsIsolatedAndPublishPreservesTodayNightIdentityHistoryAndAuthors() {
        Fixture f=fixture();String original=publications.historicalSnapshot(f.plan.id,1);
        AssignmentResource editor=resource(f,"asistente",true);editor.openRevision(f.plan.id);
        assign(editor,f,f.tomorrow,f.second.employeeId);
        assertEquals(f.first.employeeId,f.activeTomorrow.effectiveEmployeeId());
        assertEquals(f.second.employeeId,publications.overlay(f.plan,publications.active(f.plan)).stream().filter(a->a.shiftOccurrenceId.equals(f.tomorrow.id)).findFirst().orElseThrow().effectiveEmployeeId());
        assertEquals("PUBLISHED",f.plan.status);assertEquals(1,f.plan.publicationVersion);
        var readOnly=resource(f,"presidente",false).week(f.company.id,f.plan.weekStart.toString(),null);
        assertEquals("PUBLISHED",readOnly.plan().status());
        assertEquals(f.first.employeeId,readOnly.assignments().stream().filter(a->a.shiftOccurrenceId().equals(f.tomorrow.id)).findFirst().orElseThrow().effectiveEmployeeId());
        UUID stable=f.activeTomorrow.id;
        var result=resource(f,"coordinador",true).publish(f.plan.id);em.flush();
        assertEquals(2,result.publicationVersion());assertEquals(stable,f.activeTomorrow.id);
        assertEquals(f.second.employeeId,f.activeTomorrow.effectiveEmployeeId());
        assertEquals(f.first.employeeId,f.activeToday.effectiveEmployeeId());assertEquals(f.first.employeeId,f.activeNight.effectiveEmployeeId());
        assertEquals(original,publications.historicalSnapshot(f.plan.id,1));
        var history=publications.history(f.plan.id);assertEquals(2,history.size());assertTrue(history.getFirst().active());assertFalse(history.getLast().active());
        assertEquals("asistente",history.getFirst().modifiedBy());assertEquals("coordinador",history.getFirst().publishedBy());
        assertEquals(1,PublicationEntities.Publication.count("planId=?1 and active=true",f.plan.id));
        assertEquals(2,resource(f,"coordinador",true).publish(f.plan.id).publicationVersion(),"Reintentar no genera otra versión");
    }
    @Test @TestTransaction void protectsStartedShiftAllowsTonightAndRequiresExplicitRevision() {
        Fixture f=fixture();AssignmentResource r=resource(f,"coord",true);
        // Sin Borrador abierto, reasignar un turno ocupado y aún no iniciado se aplica directo: el plan sigue publicado sin volver a publicar.
        assign(r,f,f.tomorrow,f.second.employeeId);em.flush();
        assertEquals(f.second.employeeId,f.activeTomorrow.effectiveEmployeeId());
        assertEquals("PUBLISHED",f.plan.status);assertNull(publications.openRevision(f.plan.id));assertEquals(2,f.plan.publicationVersion);
        assertEquals(1,AssignmentEventEntity.count("assignmentPlanId=?1 and eventType='REASSIGNMENT_CREATED'",f.plan.id));
        r.openRevision(f.plan.id);
        assertEquals(409,assertThrows(WebApplicationException.class,()->assign(r,f,f.today,f.second.employeeId)).getResponse().getStatus(),"El turno de hoy 08:00 ya empezó");
        assertEquals(409,assertThrows(WebApplicationException.class,()->r.remove(f.activeToday.id)).getResponse().getStatus());
        assign(r,f,f.night,f.second.employeeId);
        assertEquals(f.second.employeeId,publications.overlay(f.plan,publications.active(f.plan)).stream().filter(a->a.shiftOccurrenceId.equals(f.night.id)).findFirst().orElseThrow().effectiveEmployeeId(),
            "El turno de hoy 20:00 aún no empieza: se cambia en el Borrador");
        assertEquals(f.first.employeeId,f.activeToday.effectiveEmployeeId());assertEquals(1,publications.entries(publications.openRevision(f.plan.id)).size());
        r.publish(f.plan.id);em.flush();assertEquals(f.second.employeeId,f.activeNight.effectiveEmployeeId());
    }
    @Test @TestTransaction void marginClosesTonightsShiftBeforeItStarts() {
        Fixture f=fixture();AssignmentResource r=resource(f,"coord",true);r.openRevision(f.plan.id);
        clock(MONDAY.atTime(19,30));
        assertEquals(409,assertThrows(WebApplicationException.class,()->assign(r,f,f.night,f.second.employeeId)).getResponse().getStatus(),"A las 19:30 el turno de 20:00 está dentro del margen de 60 minutos");
    }
    @Test @TestTransaction void delayedPublicationAuditsExpiredChangesAndAppliesOnlyTheFollowingDay() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);
        assign(r,f,f.tomorrow,f.second.employeeId);assign(r,f,f.dayAfter,f.second.employeeId);
        clock(MONDAY.plusDays(1).atTime(12,0));
        var result=resource(f,"publisher",true).publish(f.plan.id);
        assertEquals(1,result.expiredChanges());
        assertEquals(2,result.publicationVersion());assertEquals(f.first.employeeId,f.activeTomorrow.effectiveEmployeeId());
        assertEquals(f.second.employeeId,f.activeDayAfter.effectiveEmployeeId());
        assertEquals(1,AssignmentEventEntity.count("assignmentPlanId=?1 and eventType='ASSIGNMENT_REVISION_EXPIRED'",f.plan.id));
        assertEquals(MONDAY.plusDays(1),publications.history(f.plan.id).getFirst().effectiveFrom());
    }
    @Test @TestTransaction void discardDoesNotChangeOperationOrDeleteModificationAudit() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);assign(r,f,f.tomorrow,f.second.employeeId);r.discardRevision(f.plan.id);em.flush();
        assertNull(publications.openRevision(f.plan.id));assertEquals(1,f.plan.publicationVersion);assertEquals(f.first.employeeId,f.activeTomorrow.effectiveEmployeeId());
        assertEquals(1,AssignmentEventEntity.count("assignmentPlanId=?1 and eventType='ASSIGNMENT_REVISION_CHANGED'",f.plan.id));
    }
    @Test @TestTransaction void removalIsOnlyEffectiveAfterPublishing() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);r.remove(f.activeTomorrow.id);
        assertEquals("PUBLISHED",f.activeTomorrow.status);assertTrue(publications.overlay(f.plan,publications.active(f.plan)).stream().noneMatch(a->a.shiftOccurrenceId.equals(f.tomorrow.id)));
        r.publish(f.plan.id);assertEquals("REMOVED",f.activeTomorrow.status);assertEquals(f.first.employeeId,f.activeToday.effectiveEmployeeId());
    }
    @Test @TestTransaction void revalidatesAbsenceBeforePublishingAndDoesNotPartiallyApply() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);assign(r,f,f.tomorrow,f.second.employeeId);assign(r,f,f.dayAfter,f.second.employeeId);
        EmployeeUnavailabilitySnapshot u=new EmployeeUnavailabilitySnapshot();u.instanceCountryId=tenant.instanceCountryId();u.employeeId=f.second.employeeId;u.type="VACATION";
        u.startsAt=f.dayAfter.startsAt;u.endsAt=f.dayAfter.endsAt;u.sourceStatus="ACTIVE";u.updatedFromSourceAt=publications.now();u.persist();em.flush();
        assertEquals(409,assertThrows(WebApplicationException.class,()->r.publish(f.plan.id)).getResponse().getStatus());
        assertEquals(1,f.plan.publicationVersion);assertEquals(f.first.employeeId,f.activeTomorrow.effectiveEmployeeId());assertEquals(f.first.employeeId,f.activeDayAfter.effectiveEmployeeId());
    }
    @Test @TestTransaction void changeInAnotherShiftDoesNotInvalidateDraft() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);assign(r,f,f.tomorrow,f.second.employeeId);
        f.activeDayAfter.status="REMOVED";em.flush();
        assertFalse(publications.stale(f.plan,publications.openRevision(f.plan.id)),"Otro turno de la semana cambió: el Borrador sigue vigente");
        r.publish(f.plan.id);em.flush();
        assertEquals(2,f.plan.publicationVersion);assertEquals(f.second.employeeId,f.activeTomorrow.effectiveEmployeeId());
    }
    @Test @TestTransaction void staleDraftCannotOverwriteOperationalChangeOfItsOwnShift() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);assign(r,f,f.tomorrow,f.second.employeeId);
        f.activeTomorrow.status="REMOVED";em.flush();
        WebApplicationException error=assertThrows(WebApplicationException.class,()->r.publish(f.plan.id));
        assertEquals(409,error.getResponse().getStatus());
        assertTrue(error.getResponse().getEntity().toString().contains("Otra persona cambió un turno"),"Nombra el turno en conflicto");
        assertEquals(1,f.plan.publicationVersion);
        assign(r,f,f.tomorrow,f.second.employeeId);
        assertFalse(publications.stale(f.plan,publications.openRevision(f.plan.id)),"Reasignar el turno confirma el cambio sobre lo vigente");
        r.publish(f.plan.id);em.flush();assertEquals(2,f.plan.publicationVersion);
    }
    /** Leer un Borrador cuesta lo mismo con pocos o con muchos cambios: el margen y los turnos no se consultan cambio por cambio. */
    @Test @TestTransaction void aLargerDraftDoesNotAddQueries() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);
        CoordinationPost post=coordinationPost(f);List<ShiftOccurrenceEntity> shifts=new ArrayList<>();
        for(int i=0;i<40;i++)shifts.add(extraShift(post,MONDAY.plusDays(1+i%6),i%20,"X"+i));
        propose(f,shifts.subList(0,2));
        long overlay=statements(()->publications.overlay(plan(f),publications.active(plan(f))));
        long conflicts=statements(()->publications.conflicts(plan(f),publications.openRevision(f.plan.id),null));
        propose(f,shifts.subList(2,40));
        assertEquals(40,publications.entries(publications.openRevision(f.plan.id)).size());
        assertEquals(overlay,statements(()->publications.overlay(plan(f),publications.active(plan(f)))),"Ver el Borrador");
        assertEquals(conflicts,statements(()->publications.conflicts(plan(f),publications.openRevision(f.plan.id),null)),"Comprobar si quedó desactualizado");
    }
    private AssignmentPlanEntity plan(Fixture f){return AssignmentPlanEntity.findById(f.plan.id);}
    private void propose(Fixture f,List<ShiftOccurrenceEntity> shifts){
        for(ShiftOccurrenceEntity s:shifts)publications.save(plan(f),s,f.second.employeeId,null,null,List.of(),"editor","Cambio de planificación");
        em.flush();
    }
    /** Consultas de una lectura desde una sesión vacía. El menor de tres intentos descarta las de tareas en segundo plano. */
    private long statements(Runnable read){
        var stats=em.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        try{
            long least=Long.MAX_VALUE;
            for(int i=0;i<3;i++){em.flush();em.clear();stats.clear();read.run();least=Math.min(least,stats.getPrepareStatementCount());}
            return least;
        }finally{stats.setStatisticsEnabled(false);}
    }
    @Test @TestTransaction void companyScopeProtectsRevisionAndPublicationHistory() {
        Fixture f=fixture();AssignmentResource outsider=resource(f,"outsider",false);
        outsider.scope=new AssignmentScopeService(){@Override public Set<UUID> allowedCompanyIds(){return Set.of();}@Override public boolean canEditCompany(UUID id){return false;}};
        assertEquals(403,assertThrows(WebApplicationException.class,()->outsider.openRevision(f.plan.id)).getResponse().getStatus());
        assertEquals(403,assertThrows(WebApplicationException.class,()->outsider.publicationHistory(f.plan.id)).getResponse().getStatus());
        assertEquals(403,assertThrows(WebApplicationException.class,()->outsider.publicationSnapshot(f.plan.id,1)).getResponse().getStatus());
    }
    @Test @TestTransaction void migrationPreservesExistingLiveAssignmentsAndCreatesV1() throws Exception {
        Fixture f=fixture();String schema="pv_upgrade_"+UUID.randomUUID().toString().replace("-","");
        String migration=java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V210__assignment_publication_versions.sql"));
        em.unwrap(org.hibernate.Session.class).doWork(connection->{try(var statement=connection.createStatement()){
            statement.execute("create schema "+schema);
            for(String table:List.of("assignment_plan","shift_occurrence","operational_assignment")){
                statement.execute("create table "+schema+"."+table+" (like public."+table+" including all)");
                statement.execute("insert into "+schema+"."+table+" select * from public."+table);
            }
            statement.execute("alter table "+schema+".assignment_plan drop column publication_version");
            statement.execute("set local search_path to "+schema+",public");
            statement.execute(migration);
            statement.execute("set local search_path to public");
        }});
        Number versions=(Number)em.createNativeQuery("select count(*) from "+schema+".assignment_publication where assignment_plan_id=:p and version=1 and active").setParameter("p",f.plan.id).getSingleResult();
        assertEquals(1,versions.intValue());
        UUID employee=(UUID)em.createNativeQuery("select employee_id from "+schema+".operational_assignment where id=:id").setParameter("id",f.activeToday.id).getSingleResult();
        assertEquals(f.first.employeeId,employee);assertEquals(f.first.employeeId,f.activeToday.effectiveEmployeeId());
    }
    @Test void httpWorkflowKeepsReaderOnV1UntilCoordinatorPublishesV2() {
        String editor="pv-editor-"+UUID.randomUUID().toString().substring(0,8),publisher="pv-publisher-"+UUID.randomUUID().toString().substring(0,8),reader="pv-reader-"+UUID.randomUUID().toString().substring(0,8);
        Fixture f=io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->{
            Fixture created=fixture();user(editor,"ASISTENTE_COORDINACION",created.company.id);user(publisher,"COORDINADOR_COMPANIA",created.company.id);user(reader,"PRESIDENTE",created.company.id);return created;
        });
        String base="/api/assignments/plans/"+f.plan.id;
        given().auth().preemptive().basic(editor,"PublicationTest!2026").post(base+"/revision").then().statusCode(200).body("status",equalTo("DRAFT")).body("publicationVersion",equalTo(1));
        given().auth().preemptive().basic(editor,"PublicationTest!2026").contentType("application/json").body(Map.of("planId",f.plan.id,"shiftOccurrenceId",f.tomorrow.id,"employeeId",f.second.employeeId))
            .post("/api/assignments/assign").then().statusCode(200).body("status",equalTo("DRAFT"));
        given().auth().preemptive().basic(reader,"PublicationTest!2026").queryParam("companyId",f.company.id).queryParam("weekStart",MONDAY.toString()).get("/api/assignments/week")
            .then().statusCode(200).body("plan.status",equalTo("PUBLISHED")).body("assignments.find { it.shiftOccurrenceId == '"+f.tomorrow.id+"' }.effectiveEmployeeId",equalTo(f.first.employeeId.toString()));
        given().auth().preemptive().basic(reader,"PublicationTest!2026").post(base+"/revision").then().statusCode(403);
        given().auth().preemptive().basic(publisher,"PublicationTest!2026").post(base+"/publish").then().statusCode(200).body("publicationVersion",equalTo(2));
        given().auth().preemptive().basic(reader,"PublicationTest!2026").get(base+"/publications").then().statusCode(200)
            .body("[0].active",equalTo(true)).body("[0].publishedBy",equalTo(publisher)).body("[0].modifiedBy",equalTo(editor)).body("[1].active",equalTo(false));
    }
    /** Ana descarta (o publica) el Borrador y Pedro, con la pantalla sin actualizar, sigue editando: nada llega a lo publicado sin pulsar Publicar. */
    @Test void aChangeFromAScreenWhoseDraftWasClosedIsRejectedInsteadOfPublished() {
        String ana="pv-ana-"+UUID.randomUUID().toString().substring(0,8),pedro="pv-pedro-"+UUID.randomUUID().toString().substring(0,8),password="PublicationTest!2026";
        Fixture f=io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->{Fixture created=fixture();user(ana,"COORDINADOR_COMPANIA",created.company.id);user(pedro,"COORDINADOR_COMPANIA",created.company.id);return created;});
        String base="/api/assignments/plans/"+f.plan.id;
        Map<String,Object> change=Map.of("planId",f.plan.id,"shiftOccurrenceId",f.tomorrow.id,"employeeId",f.second.employeeId,"draft",true);
        for(String close:List.of("discard","publish")){
            given().auth().preemptive().basic(ana,password).post(base+"/revision").then().statusCode(200).body("status",equalTo("DRAFT"));
            if("discard".equals(close))given().auth().preemptive().basic(ana,password).delete(base+"/revision").then().statusCode(200).body("status",equalTo("PUBLISHED"));
            else given().auth().preemptive().basic(ana,password).post(base+"/publish").then().statusCode(200);
            long version=version(f),events=events(f);
            given().auth().preemptive().basic(pedro,password).contentType("application/json").body(change).post("/api/assignments/assign")
                .then().statusCode(409).body("problems[0].code",equalTo("REVISION_CERRADA")).body("problems[0].message",containsString("Preparar Borrador"));
            given().auth().preemptive().basic(pedro,password).contentType("application/json").body(Map.of("operations",List.of(Map.of("planId",f.plan.id,"shiftOccurrenceId",f.tomorrow.id,"employeeId",f.second.employeeId),
                    Map.of("planId",f.plan.id,"shiftOccurrenceId",f.dayAfter.id,"assignmentId",f.activeDayAfter.id)))).post("/api/assignments/batch")
                .then().statusCode(200).body("results.ok",contains(false,false)).body("results.error.problems.code.flatten()",contains("REVISION_CERRADA","REVISION_CERRADA"));
            given().auth().preemptive().basic(pedro,password).delete("/api/assignments/"+f.activeTomorrow.id).then().statusCode(409).body("problems[0].code",equalTo("REVISION_CERRADA"));
            assertEquals(version,version(f),"No se publicó otra versión tras "+close);assertEquals(events,events(f),"No quedó ningún cambio registrado tras "+close);
        }
        // Con el Borrador abierto otra vez, el mismo cambio queda en él; y desde una pantalla que muestra lo publicado se sigue aplicando directo.
        given().auth().preemptive().basic(ana,password).post(base+"/revision").then().statusCode(200);
        given().auth().preemptive().basic(pedro,password).contentType("application/json").body(change).post("/api/assignments/assign").then().statusCode(200).body("status",equalTo("DRAFT"));
        given().auth().preemptive().basic(ana,password).delete(base+"/revision").then().statusCode(200);
        Map<String,Object> direct=new HashMap<>(change);direct.put("draft",false);
        given().auth().preemptive().basic(pedro,password).contentType("application/json").body(direct).post("/api/assignments/assign").then().statusCode(200).body("status",equalTo("REASSIGNED"));
    }
    /** «Guardar borrador» repite el ciclo celda por celda: si otra persona publica la semana en ese momento, la celda va a un Borrador y no a lo publicado. */
    @Test void aProjectedCellThatWaitsForAPublicationGoesToADraftInsteadOfTheLiveWeek() throws Exception {
        Fixture f=io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->{Fixture created=fixture();created.plan.status="DRAFT";return created;});
        var locked=new java.util.concurrent.CountDownLatch(1);var threads=java.util.concurrent.Executors.newFixedThreadPool(2);
        try{
            var publishing=threads.submit(()->io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().run(()->{
                em.createNativeQuery("select id from assignment_plan where id=:id for update").setParameter("id",f.plan.id).getResultList();
                locked.countDown();
                try{Thread.sleep(1000);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                em.createNativeQuery("update assignment_plan set status='PUBLISHED' where id=:id").setParameter("id",f.plan.id).executeUpdate();
            }));
            assertTrue(locked.await(20,java.util.concurrent.TimeUnit.SECONDS));
            var op=new CycleProjection.Op("fila",f.tomorrow.localDate,f.tomorrow.id,CycleProjection.Action.ASSIGN,f.second.employeeId,f.first.employeeId);
            var projected=threads.submit(()->io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->{
                try(var response=resource(f,"pedro",true).projectionAssign(f.plan.id,op,"pedro")){return response.getStatus();}
            }));
            publishing.get(30,java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(200,projected.get(30,java.util.concurrent.TimeUnit.SECONDS));
        }finally{threads.shutdownNow();}
        io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().run(()->{
            assertNotNull(publications.openRevision(f.plan.id),"El cambio quedó en un Borrador");
            assertEquals(f.first.employeeId,OperationalAssignmentEntity.<OperationalAssignmentEntity>findById(f.activeTomorrow.id).employeeId,"Lo publicado no cambió");
        });
    }
    private long version(Fixture f){return io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->(long)AssignmentPlanEntity.<AssignmentPlanEntity>findById(f.plan.id).publicationVersion);}
    private long events(Fixture f){return io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->AssignmentEventEntity.count("assignmentPlanId=?1",f.plan.id));}
    @Test void aWeekLockedByAnotherOperationAnswers409InsteadOfWaiting() throws Exception {
        String coordinator="pv-lock-"+UUID.randomUUID().toString().substring(0,8);
        Fixture f=io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->{Fixture created=fixture();user(coordinator,"COORDINADOR_COMPANIA",created.company.id);return created;});
        var locked=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        var holder=java.util.concurrent.Executors.newSingleThreadExecutor();
        try{
            var held=holder.submit(()->io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().run(()->{
                em.createNativeQuery("select id from assignment_plan where id=:id for update").setParameter("id",f.plan.id).getResultList();
                locked.countDown();
                try{release.await(60,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            }));
            assertTrue(locked.await(20,java.util.concurrent.TimeUnit.SECONDS),"La otra operación tomó la semana");
            long start=System.nanoTime();
            given().auth().preemptive().basic(coordinator,"PublicationTest!2026").post("/api/assignments/plans/"+f.plan.id+"/publish")
                .then().statusCode(409).body("problems[0].code",equalTo("SEMANA_OCUPADA")).body("problems[0].message",containsString("Intente de nuevo"));
            long seconds=Duration.ofNanos(System.nanoTime()-start).toSeconds();
            assertTrue(seconds<10,"Responde al vencer la espera de bloqueo (3 s en pruebas) en lugar de quedarse esperando: "+seconds+" s");
            release.countDown();held.get(30,java.util.concurrent.TimeUnit.SECONDS);
            given().auth().preemptive().basic(coordinator,"PublicationTest!2026").post("/api/assignments/plans/"+f.plan.id+"/publish")
                .then().statusCode(200).body("publicationVersion",equalTo(1));
        }finally{release.countDown();holder.shutdownNow();}
    }
    /** Herramientas masivas: un lote aplica cada celda por separado; las que no proceden se informan en su posición y no deshacen las demás. */
    @Test void batchAppliesEachCellOnItsOwnAndReportsTheOnesThatCannot() {
        String coordinator="pv-batch-"+UUID.randomUUID().toString().substring(0,8),password="PublicationTest!2026";
        record Data(Fixture f,ShiftOccurrenceEntity overlapping){}
        Data d=io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().call(()->{
            Fixture created=fixture();user(coordinator,"COORDINADOR_COMPANIA",created.company.id);
            // Otro Puesto con un turno el mismo día que "tomorrow" (10:00-18:00) y que se cruza con él.
            return new Data(created,extraShift(coordinationPost(created),MONDAY.plusDays(1),12,"X"));
        });
        Fixture f=d.f();
        given().auth().preemptive().basic(coordinator,password).post("/api/assignments/plans/"+f.plan.id+"/revision").then().statusCode(200);
        List<Map<String,Object>> operations=List.of(
            Map.of("planId",f.plan.id,"shiftOccurrenceId",f.tomorrow.id,"employeeId",f.second.employeeId),
            Map.of("planId",f.plan.id,"shiftOccurrenceId",d.overlapping().id,"employeeId",f.second.employeeId),
            Map.of("planId",f.plan.id,"shiftOccurrenceId",UUID.randomUUID(),"employeeId",f.second.employeeId),
            Map.of("planId",f.plan.id,"shiftOccurrenceId",f.dayAfter.id,"assignmentId",f.activeDayAfter.id),
            Map.of("planId",f.plan.id));
        given().auth().preemptive().basic(coordinator,password).contentType("application/json").body(Map.of("operations",operations))
            .post("/api/assignments/batch").then().statusCode(200)
            .body("results.ok",contains(true,false,false,true,false))
            .body("results.status",contains(200,409,404,204,400))
            .body("results[0].assignment.effectiveEmployeeId",equalTo(f.second.employeeId.toString()))
            .body("results[1].error.problems[0].code",equalTo("OVERLAP"));
        // Las celdas aplicadas quedaron guardadas aunque otras del mismo lote fallaron.
        given().auth().preemptive().basic(coordinator,password).queryParam("companyId",f.company.id).queryParam("weekStart",MONDAY.toString()).get("/api/assignments/week")
            .then().statusCode(200)
            .body("assignments.find { it.shiftOccurrenceId == '"+f.tomorrow.id+"' }.effectiveEmployeeId",equalTo(f.second.employeeId.toString()))
            .body("assignments.findAll { it.shiftOccurrenceId == '"+f.dayAfter.id+"' }",empty())
            .body("assignments.findAll { it.shiftOccurrenceId == '"+d.overlapping().id+"' }",empty());
        List<Map<String,Object>> tooMany=Collections.nCopies(AssignmentResource.BATCH_MAX+1,Map.of("planId",f.plan.id));
        given().auth().preemptive().basic(coordinator,password).contentType("application/json").body(Map.of("operations",tooMany))
            .post("/api/assignments/batch").then().statusCode(400);
    }
    @Test void withOpenRevisionAnOccupiedShiftOrAnEditableEmptyShiftGoesToTheDraft() {
        assertTrue(AssignmentResource.proposesInRevision(true,true));
        assertTrue(AssignmentResource.proposesInRevision(true,false),"Un turno ocupado dentro del margen ya lo rechaza la validación previa; no se cubre directo");
        assertTrue(AssignmentResource.proposesInRevision(false,true),"Cubrir un turno vacío que aún se puede editar es una propuesta del Borrador");
        assertFalse(AssignmentResource.proposesInRevision(false,false),"Un turno vacío que ya empezó o está dentro del margen se cubre al instante");
    }
    @Test @TestTransaction void withOpenRevisionCoveringAnEmptyShiftStaysInTheDraftUntilPublishing() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);
        ShiftOccurrenceEntity empty=shift(coordinationPost(f),MONDAY.plusDays(3),10,8);em.flush();
        assign(r,f,empty,f.second.employeeId);
        assertEquals(0,OperationalAssignmentEntity.count("assignmentPlanId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'",f.plan.id,empty.id),"Lo publicado no cambia hasta Publicar");
        assertEquals(0,AssignmentEventEntity.count("assignmentPlanId=?1 and eventType='POST_PUBLICATION_ASSIGNMENT'",f.plan.id));
        assertEquals(f.second.employeeId,publications.overlay(f.plan,publications.active(f.plan)).stream().filter(a->a.shiftOccurrenceId.equals(empty.id)).findFirst().orElseThrow().effectiveEmployeeId());
        assertEquals(List.of(empty.id),r.week(f.company.id,f.plan.weekStart.toString(),null).plan().revisionShiftIds());
        var result=r.publish(f.plan.id);em.flush();
        assertEquals(2,result.publicationVersion(),"La cobertura entra en la versión que crea Publicar");
        OperationalAssignmentEntity published=OperationalAssignmentEntity.find("assignmentPlanId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'",f.plan.id,empty.id).firstResult();
        assertEquals("POST_PUBLISH_ASSIGNED",published.status);assertEquals(f.second.employeeId,published.effectiveEmployeeId());
    }
    @Test @TestTransaction void withOpenRevisionAnUrgentEmptyShiftIsCoveredAtOnce() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);
        ShiftOccurrenceEntity urgent=shift(coordinationPost(f),MONDAY,12,4);em.flush(); // ya empezó: 12:00 con el reloj en 12:00
        assign(r,f,urgent,f.second.employeeId);
        OperationalAssignmentEntity covered=OperationalAssignmentEntity.find("assignmentPlanId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'",f.plan.id,urgent.id).firstResult();
        assertNotNull(covered,"La cobertura urgente no espera a Publicar");assertEquals(f.second.employeeId,covered.effectiveEmployeeId());
        assertTrue(publications.entries(publications.openRevision(f.plan.id)).isEmpty());
    }
    @Test @TestTransaction void agentLeavingAShiftInTheDraftCanTakeAnotherAtTheSameTime() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);
        ShiftOccurrenceEntity first=shift(coordinationPost(f),MONDAY.plusDays(3),19,12),other=shift(coordinationPost(f),MONDAY.plusDays(3),19,12);em.flush();
        assign(r,f,first,f.second.employeeId);   // 1. Pedro a un puesto vacío
        assign(r,f,first,f.first.employeeId);    // 2. Ana lo reemplaza
        assign(r,f,other,f.second.employeeId);   // 3. Pedro a otro puesto vacío a la misma hora: sin cruce en el Borrador
        r.publish(f.plan.id);em.flush();
        assertEquals(f.first.employeeId,OperationalAssignmentEntity.<OperationalAssignmentEntity>find("assignmentPlanId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'",f.plan.id,first.id).firstResult().effectiveEmployeeId());
        assertEquals(f.second.employeeId,OperationalAssignmentEntity.<OperationalAssignmentEntity>find("assignmentPlanId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'",f.plan.id,other.id).firstResult().effectiveEmployeeId());
    }
    @Test @TestTransaction void withdrawingTheDraftCoverOfAnEmptyShiftLeavesNothingPending() {
        Fixture f=fixture();AssignmentResource r=resource(f,"editor",true);r.openRevision(f.plan.id);
        ShiftOccurrenceEntity empty=shift(coordinationPost(f),MONDAY.plusDays(3),10,8);em.flush();
        assign(r,f,empty,f.second.employeeId);
        UUID proposal=publications.entries(publications.openRevision(f.plan.id)).getFirst().id;
        try(var response=r.remove(proposal)){assertEquals(204,response.getStatus());}em.flush();
        assertTrue(r.week(f.company.id,f.plan.weekStart.toString(),null).plan().revisionShiftIds().isEmpty());
        r.publish(f.plan.id);em.flush();
        assertEquals(0,OperationalAssignmentEntity.count("assignmentPlanId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'",f.plan.id,empty.id));
    }
    @Test @TestTransaction void lightVersionsRebuildEveryVersionExactlyAcrossFullCheckpoints() {
        Fixture f=fixture();CoordinationPost extra=coordinationPost(f);
        Map<Integer,AssignmentPublicationService.Content> expected=new HashMap<>();expected.put(1,publications.content(f.plan));
        List<OperationalAssignmentEntity> added=new ArrayList<>();
        for(int i=0;i<45;i++){
            switch(i%5){
                case 0 -> {f.activeTomorrow.actualEmployeeId=i%2==0?f.second.employeeId:f.first.employeeId;f.activeTomorrow.status="REASSIGNED";f.activeTomorrow.actualAssignedAt=publications.now().plusSeconds(i);}
                case 1 -> added.add(assignment(f.plan,extraShift(extra,MONDAY.plusDays(2),i%24,"X"+i),f.second));            // turno y asignación nuevos
                case 2 -> {if(!added.isEmpty())added.removeFirst().status="REMOVED";}                                // asignación retirada
                case 3 -> f.dayAfter.endsAt=f.dayAfter.endsAt.plusSeconds(60);                                     // turno cambiado
                default -> f.activeDayAfter.warningJson="[\"Aviso "+i+"\"]";
            }
            em.flush();publications.capture(f.plan,"actor-"+i,"Reasignación posterior a publicación",null);em.flush();
            expected.put(f.plan.publicationVersion,publications.content(f.plan));
        }
        assertEquals(46,f.plan.publicationVersion);
        for(var e:expected.entrySet())assertSameContent(e.getValue(),publications.historicalSnapshot(f.plan.id,e.getKey()),"V"+e.getKey());
        assertEquals("FULL",kind(f,1));assertEquals("DELTA",kind(f,2));assertEquals("DELTA",kind(f,20));
        assertEquals("FULL",kind(f,21),"Cada 20 versiones se guarda la foto completa");assertEquals("DELTA",kind(f,22));assertEquals("FULL",kind(f,41));
        assertEquals(46,publications.history(f.plan.id).size());
        assertEquals(1,PublicationEntities.Publication.count("planId=?1 and active=true",f.plan.id));
    }
    @Test @TestTransaction void versionedPublicationKeepsExactCompatibilityEvidence() throws Exception {
        Fixture f=fixture();
        f.activeTomorrow.compatibilityEvidenceJson="{\"source\":{\"system\":\"SMC\",\"eventId\":\"first-event\"},\"ph\":0.024,\"required\":4}";
        em.flush();publications.capture(f.plan,"coord","Evaluación PH",null);em.flush();
        int recorded=f.plan.publicationVersion;
        String original=f.activeTomorrow.compatibilityEvidenceJson;
        f.activeTomorrow.compatibilityEvidenceJson="{\"ph\":3.999,\"required\":3}";
        em.flush();publications.capture(f.plan,"coord","Nueva evaluación PH",null);em.flush();
        var snapshot=mapper.readTree(publications.historicalSnapshot(f.plan.id,recorded));
        for(var a:snapshot.path("assignments"))if(a.path("assignmentId").asText().equals(f.activeTomorrow.id.toString()))
            assertEquals(original,a.path("compatibilityEvidenceJson").asText());
        assertTrue(publications.historicalSnapshot(f.plan.id,recorded).contains("first-event"));
    }
    @Test @TestTransaction void oneChangeInABigWeekWeighsLittleAndKeepsTheNameOfItsTime() {
        Fixture f=fixture();CoordinationPost extra=coordinationPost(f);
        for(int i=0;i<400;i++)assignment(f.plan,extraShift(extra,MONDAY.plusDays(3+i%4),i%24,"X"+i),f.first);
        em.flush();publications.capture(f.plan,"carga","Publicación de revisión",null);em.flush();
        f.activeTomorrow.actualEmployeeId=f.second.employeeId;f.activeTomorrow.status="REASSIGNED";em.flush();
        publications.capture(f.plan,"coord","Reasignación posterior a publicación",null);em.flush();
        String stored=stored(f,3),rebuilt=publications.historicalSnapshot(f.plan.id,3);
        assertEquals("DELTA",kind(f,3));
        assertTrue(stored.length()<5_000,"Una reasignación guarda solo su cambio: "+stored.length()+" caracteres");
        assertTrue(rebuilt.length()>stored.length()*50,"La foto completa de la semana es mucho más grande: "+rebuilt.length());
        assertSameContent(publications.content(f.plan),rebuilt,"V3");
        f.second.fullName="Pedro Renombrado";em.flush();
        publications.capture(f.plan,"rrhh","Actualización de datos",null);em.flush();
        assertEquals("Pedro",employeeNameOn(publications.historicalSnapshot(f.plan.id,3),f.tomorrow.id),"Una versión vieja muestra el nombre de su fecha");
        assertEquals("Pedro Renombrado",employeeNameOn(publications.historicalSnapshot(f.plan.id,4),f.tomorrow.id));
    }
    @Test @TestTransaction void migratedFullVersionsStayReadableAndTheNextChangesBuildOnThem() {
        Fixture f=fixture();
        String legacy="{\"planId\":\""+f.plan.id+"\",\"assignments\":[{\"id\":\""+f.activeToday.id+"\",\"employee_id\":\""+f.first.employeeId+"\"}],\"shifts\":[{\"id\":\""+f.today.id+"\"}]}";
        forgetPublications(f);
        em.createNativeQuery("update assignment_publication set snapshot_json=:j where assignment_plan_id=:p and version=1").setParameter("j",legacy).setParameter("p",f.plan.id).executeUpdate();
        publications.capture(f.plan,"coord","Reasignación posterior a publicación",null);em.flush();
        AssignmentPublicationService.Content v2=publications.content(f.plan);
        f.activeTomorrow.actualEmployeeId=f.second.employeeId;f.activeTomorrow.status="REASSIGNED";em.flush();
        publications.capture(f.plan,"coord","Reasignación posterior a publicación",null);em.flush();
        assertEquals(legacy,publications.historicalSnapshot(f.plan.id,1),"Las versiones existentes se leen sin migrarlas");
        assertSameContent(v2,publications.historicalSnapshot(f.plan.id,2),"V2");
        assertSameContent(publications.content(f.plan),publications.historicalSnapshot(f.plan.id,3),"V3");
    }
    @Test @TestTransaction void aMissingVersionFailsClearlyAndTheNextCaptureStartsAFullPhoto() {
        Fixture f=fixture();
        f.activeTomorrow.actualEmployeeId=f.second.employeeId;f.activeTomorrow.status="REASSIGNED";em.flush();
        publications.capture(f.plan,"coord","Reasignación posterior a publicación",null);em.flush();
        f.activeDayAfter.actualEmployeeId=f.second.employeeId;f.activeDayAfter.status="REASSIGNED";em.flush();
        publications.capture(f.plan,"coord","Reasignación posterior a publicación",null);em.flush();
        forgetPublications(f);
        em.createNativeQuery("delete from assignment_publication where assignment_plan_id=:p and version=2").setParameter("p",f.plan.id).executeUpdate();
        WebApplicationException error=assertThrows(WebApplicationException.class,()->publications.historicalSnapshot(f.plan.id,3));
        assertEquals(409,error.getResponse().getStatus());
        assertTrue(error.getResponse().getEntity().toString().contains("falta la versión V2"),()->String.valueOf(error.getResponse().getEntity()));
        f.activeToday.warningJson="[\"Aviso\"]";em.flush();
        publications.capture(f.plan,"coord","Reasignación posterior a publicación",null);em.flush();
        assertEquals("FULL",kind(f,4),"Sin historial completo, la siguiente versión vuelve a guardar la foto completa");
        assertSameContent(publications.content(f.plan),publications.historicalSnapshot(f.plan.id,4),"V4");
    }
    private ShiftOccurrenceEntity extraShift(CoordinationPost p,LocalDate d,int hour,String code){ShiftOccurrenceEntity s=new ShiftOccurrenceEntity();s.instanceCountryId=tenant.instanceCountryId();s.coordinationPostId=p.id;s.localDate=d;
        s.startsAt=d.atTime(hour,0).atZone(ZONE).toInstant();s.endsAt=s.startsAt.plusSeconds(3600);s.shiftCode=code;s.shiftName=code;s.required=true;s.persist();return s;}
    private void forgetPublications(Fixture f){em.flush();PublicationEntities.Publication.<PublicationEntities.Publication>list("planId",f.plan.id).forEach(em::detach);}
    private String kind(Fixture f,int version){return (String)em.createNativeQuery("select snapshot_kind from assignment_publication where assignment_plan_id=:p and version=:v").setParameter("p",f.plan.id).setParameter("v",version).getSingleResult();}
    private String stored(Fixture f,int version){return (String)em.createNativeQuery("select snapshot_json from assignment_publication where assignment_plan_id=:p and version=:v").setParameter("p",f.plan.id).setParameter("v",version).getSingleResult();}
    private String employeeNameOn(String snapshot,UUID shift){
        try{for(var a:mapper.readTree(snapshot).path("assignments"))if(shift.toString().equals(a.path("shiftOccurrenceId").asText()))return a.path("employeeName").asText();}
        catch(Exception e){throw new AssertionError(e);}
        throw new AssertionError("Sin asignación para el turno "+shift);
    }
    private void assertSameContent(AssignmentPublicationService.Content expected,String snapshot,String label){
        try{
            var node=mapper.readTree(snapshot);
            assertEquals(keyed(expected.assignments()),keyed(node.path("assignments")),label+": asignaciones");
            assertEquals(keyed(expected.shifts()),keyed(node.path("shifts")),label+": turnos");
        }catch(java.io.IOException e){throw new AssertionError(e);}
    }
    private static Map<String,com.fasterxml.jackson.databind.JsonNode> keyed(com.fasterxml.jackson.databind.JsonNode array){
        Map<String,com.fasterxml.jackson.databind.JsonNode> out=new HashMap<>();
        for(var item:array)out.put((item.hasNonNull("assignmentId")?item.get("assignmentId"):item.get("id")).asText(),item);
        return out;
    }
    private CoordinationPost coordinationPost(Fixture f){
        CoordinationPost post=new CoordinationPost();post.instanceCountryId=tenant.instanceCountryId();post.companyId=f.company.id;post.code="PV-"+UUID.randomUUID().toString().substring(0,10);
        post.name="Monitoreo "+post.code;post.postType="MONITORING";post.format="24/7";post.rotation="6-2";post.shiftStartTime=LocalTime.of(8,0);post.dayMask=127;post.status="ACTIVE";post.configurationLocked=true;post.updatedByUsername="fixture";post.persist();return post;
    }
    private void user(String username,String role,UUID company) {
        var user=new com.cajamarca.sgi.comando.security.AppUser();user.id=UUID.randomUUID();user.instanceCountryId=tenant.instanceCountryId();user.username=username;user.displayName=username;
        user.passwordHash=io.quarkus.elytron.security.common.BcryptUtil.bcryptHash("PublicationTest!2026");user.roles=role;user.active=true;user.persist();
        var scope=new com.cajamarca.sgi.comando.territory.UserOperationalScope();scope.instanceCountryId=tenant.instanceCountryId();scope.username=username;scope.scopeType="COMPANY";scope.scopeId=company;scope.persist();
    }
    private void assign(AssignmentResource r,Fixture f,ShiftOccurrenceEntity s,UUID employee) {
        try(var response=r.assign(new AssignmentResource.AssignRequest(f.plan.id,s.id,employee,null,"Cambio de planificación"))){assertEquals(200,response.getStatus(),()->String.valueOf(response.getEntity()));}em.flush();
    }
    private AssignmentResource resource(Fixture f,String actor,boolean editable) {
        AssignmentResource r=new AssignmentResource();r.skillProfiles=skillProfiles;r.em=em;r.tenant=tenant;r.mapper=mapper;r.publications=publications;r.pointResponsibilities=responsibilities;r.rolePolicy=new AssignmentRolePolicy();r.overlapGuard=overlapGuard;
        r.scope=new AssignmentScopeService(){@Override public Set<UUID> allowedCompanyIds(){return Set.of(f.company.id);}@Override public boolean canEditCompany(UUID id){return editable&&f.company.id.equals(id);}};
        r.identity=(SecurityIdentity)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{SecurityIdentity.class},(proxy,method,args)->{
            if(method.getName().equals("isAnonymous")||method.getName().equals("hasRole"))return false;if(method.getName().equals("getPrincipal"))return (Principal)()->actor;throw new UnsupportedOperationException(method.getName());});return r;
    }
    private Fixture fixture() {
        Company c=new Company();c.instanceCountryId=tenant.instanceCountryId();c.code="PV-"+UUID.randomUUID().toString().substring(0,10);c.name=c.code;c.status="ACTIVE";c.sourceSystem="TEST";c.companyType="SECURITY";c.versionNumber=1;c.persist();
        EmployeeOperationalSnapshot a=employee(c,"Ana"),b=employee(c,"Pedro");
        CoordinationPost post=new CoordinationPost();post.instanceCountryId=tenant.instanceCountryId();post.companyId=c.id;post.code="PV-"+UUID.randomUUID().toString().substring(0,10);
        post.name="Monitoreo";post.postType="MONITORING";post.format="24/7";post.rotation="6-2";post.shiftStartTime=LocalTime.of(8,0);post.dayMask=127;post.status="ACTIVE";post.configurationLocked=true;post.updatedByUsername="fixture";post.persist();
        AssignmentPlanEntity plan=new AssignmentPlanEntity();plan.instanceCountryId=tenant.instanceCountryId();plan.companyId=c.id;plan.weekStart=MONDAY;plan.status="PUBLISHED";plan.publishedSnapshotJson="{\"fixture\":true}";plan.persist();
        ShiftOccurrenceEntity today=shift(post,MONDAY,8,8),night=shift(post,MONDAY,20,12),tomorrow=shift(post,MONDAY.plusDays(1),10,8),dayAfter=shift(post,MONDAY.plusDays(2),10,8);
        OperationalAssignmentEntity t=assignment(plan,today,a),n=assignment(plan,night,a),next=assignment(plan,tomorrow,a),later=assignment(plan,dayAfter,a);em.flush();
        Fixture f=new Fixture(c,plan,today,night,tomorrow,dayAfter,t,n,next,later,a,b);
        resource(f,"reader",false).week(c.id,plan.weekStart.toString(),null);em.flush();
        publications.capture(plan,"initial-publisher","Publicación inicial",null);em.flush();return f;
    }
    private EmployeeOperationalSnapshot employee(Company c,String name){EmployeeOperationalSnapshot e=new EmployeeOperationalSnapshot();e.instanceCountryId=tenant.instanceCountryId();e.employeeId=UUID.randomUUID();e.companyId=c.id;e.fullName=name;e.roleCode="MONITOR";e.employmentStatus="ACTIVE";e.updatedFromSourceAt=publications.now();e.persist();return e;}
    private ShiftOccurrenceEntity shift(CoordinationPost p,LocalDate d,int hour,int duration){ShiftOccurrenceEntity s=new ShiftOccurrenceEntity();s.instanceCountryId=tenant.instanceCountryId();s.coordinationPostId=p.id;s.localDate=d;s.startsAt=d.atTime(hour,0).atZone(ZONE).toInstant();s.endsAt=s.startsAt.plusSeconds(duration*3600L);s.shiftCode=hour==20?"N":"D";s.shiftName=s.shiftCode;s.required=true;s.persist();return s;}
    private OperationalAssignmentEntity assignment(AssignmentPlanEntity plan,ShiftOccurrenceEntity s,EmployeeOperationalSnapshot employee){OperationalAssignmentEntity a=new OperationalAssignmentEntity();a.instanceCountryId=tenant.instanceCountryId();a.assignmentPlanId=plan.id;a.shiftOccurrenceId=s.id;a.employeeId=employee.employeeId;a.status="PUBLISHED";a.warningJson="[]";a.assignedByUsername="initial-editor";a.assignedAt=publications.now();a.persist();return a;}
    private record Fixture(Company company,AssignmentPlanEntity plan,ShiftOccurrenceEntity today,ShiftOccurrenceEntity night,ShiftOccurrenceEntity tomorrow,ShiftOccurrenceEntity dayAfter,
        OperationalAssignmentEntity activeToday,OperationalAssignmentEntity activeNight,OperationalAssignmentEntity activeTomorrow,OperationalAssignmentEntity activeDayAfter,EmployeeOperationalSnapshot first,EmployeeOperationalSnapshot second){}
}
