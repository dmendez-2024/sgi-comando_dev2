package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.Principal;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class ReassignmentAvailabilityTest {
    private static final ZoneId ZONE=ZoneId.of("America/Guayaquil");
    @Inject com.cajamarca.sgi.comando.smc.SkillProfiles skillProfiles;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject PointResponsibilityService responsibilities;
    @Inject AssignmentReleaseService release;
    @Inject AssignmentPublicationService publications;
    @Inject AssignmentOverlapGuard overlapGuard;

    @Test @TestTransaction
    void successiveReassignmentsFreePreviousAgentsAndKeepOriginalPublicationAndEvents() {
        Fixture f=fixture(today()); AssignmentResource resource=resource(f);
        assertTrue(hasBlocker(resource,f,f.overlap,f.original,"OVERLAP"));
        reassign(resource,f,f.replacement,"Primera sustitución");
        assertEquals(f.original.employeeId,f.assignment.employeeId);
        assertEquals(f.replacement.employeeId,f.assignment.effectiveEmployeeId());
        assertFalse(hasBlocker(resource,f,f.overlap,f.original,"OVERLAP"));
        assertTrue(hasBlocker(resource,f,f.overlap,f.replacement,"OVERLAP"));
        reassign(resource,f,f.third,"Segunda sustitución");
        assertFalse(hasBlocker(resource,f,f.overlap,f.original,"OVERLAP"));
        assertFalse(hasBlocker(resource,f,f.overlap,f.replacement,"OVERLAP"));
        assertTrue(hasBlocker(resource,f,f.overlap,f.third,"OVERLAP"));
        var evaluations=resource.evaluate(f.plan.id,f.original.employeeId);
        assertTrue(evaluations.stream().filter(e->e.shiftOccurrenceId().equals(f.overlap.id))
                .flatMap(e->e.blockers().stream()).noneMatch(p->p.code().equals("OVERLAP")));
        var occupied=resource.evaluate(f.plan.id,f.third.employeeId);
        assertTrue(occupied.stream().filter(e->e.shiftOccurrenceId().equals(f.overlap.id))
                .flatMap(e->e.blockers().stream()).anyMatch(p->p.code().equals("OVERLAP")));
        // The original employee can actually be saved on another overlapping shift.
        try(Response response=operationalAssign(resource,new AssignmentResource.AssignRequest(f.plan.id,f.overlap.id,f.original.employeeId,null,"Otro puesto"))) {
            assertEquals(200,response.getStatus());
        }
        assertEquals(f.publication,f.plan.publishedSnapshotJson);
        assertEquals("PUBLISHED",f.plan.status); assertEquals(1,f.plan.publishedAssignedShifts);
        assertEquals(f.original.employeeId,f.assignment.employeeId);
        assertEquals(f.third.employeeId,f.assignment.actualEmployeeId);
        assertEquals(1,OperationalAssignmentEntity.count("shiftOccurrenceId=?1",f.shift.id));
        List<AssignmentEventEntity> events=AssignmentEventEntity.list("assignmentId=?1 and eventType='REASSIGNMENT_CREATED'",f.assignment.id);
        assertEquals(2,events.size());
        assertTrue(events.stream().anyMatch(e->f.original.employeeId.equals(e.originalEmployeeId)&&f.replacement.employeeId.equals(e.newEmployeeId)&&"Primera sustitución".equals(e.reason)));
        assertTrue(events.stream().anyMatch(e->f.replacement.employeeId.equals(e.originalEmployeeId)&&f.third.employeeId.equals(e.newEmployeeId)&&"Segunda sustitución".equals(e.reason)));
        assertTrue(events.stream().allMatch(e->"reassignment-test".equals(e.actorUsername)&&e.occurredAt!=null));
    }

    /** Consola › Notificar Incidente: el turno en curso de un Puesto de Monitoreo o de Supervisión pasa a otra persona del mismo cargo. */
    @Test @TestTransaction
    void laConsolaReasignaPuestosDeMonitoreoYDeSupervision() {
        for(String type:List.of("MONITORING","SUPERVISION")) {
            Fixture f=fixture(today()); AssignmentResource r=resource(f); r.coverageRolePolicy=permiso();
            CoordinationPost post=CoordinationPost.findById(f.shift.coordinationPostId); UUID route=null;
            if("SUPERVISION".equals(type)) {
                post.postType=type; route=publishedRoute(post); f.shift.supervisionRouteId=route;
                for(var person:List.of(f.original,f.replacement)) person.roleCode="Supervisor de Seguridad";
            } else f.third.roleCode="Supervisor de Seguridad";
            em.flush();
            try { assertEquals(f.replacement.employeeId,r.assignCoordinationCoverage(post.id,f.shift.id,f.replacement.employeeId,"Consola · Inasistencia efectiva · INC-1").effectiveEmployeeId(),type); }
            catch(jakarta.ws.rs.WebApplicationException e){fail(type+": "+e.getResponse().getEntity());}
            assertEquals(f.original.employeeId,f.assignment.employeeId,"La publicación original no cambia");
            assertEquals(f.replacement.employeeId,f.assignment.effectiveEmployeeId());
            assertEquals("REASSIGNED",f.assignment.status);
            assertEquals(route,f.shift.supervisionRouteId,"El turno conserva su Ruta");
            // Repetir el guardado no crea otra reasignación.
            r.assignCoordinationCoverage(post.id,f.shift.id,f.replacement.employeeId,"Consola · Inasistencia efectiva · INC-1");
            assertEquals(1,AssignmentEventEntity.count("assignmentId=?1 and eventType='REASSIGNMENT_CREATED'",f.assignment.id));
            // Otro cargo no puede cubrirlo: un monitor en Supervisión ni un supervisor en Monitoreo.
            assertEquals(409,assertThrows(jakarta.ws.rs.WebApplicationException.class,
                    ()->r.assignCoordinationCoverage(post.id,f.shift.id,f.third.employeeId,"Consola · Inasistencia efectiva · INC-1")).getResponse().getStatus(),type);
            assertEquals(f.replacement.employeeId,f.assignment.effectiveEmployeeId());
        }
    }

    @Test @TestTransaction
    void laConsolaRechazaUnTurnoDeOtroPuestoTerminadoOFueraDeLaCompania() {
        Fixture f=fixture(today()); AssignmentResource r=resource(f); r.coverageRolePolicy=permiso(); UUID post=f.shift.coordinationPostId;
        assertThrows(jakarta.ws.rs.BadRequestException.class,()->r.assignCoordinationCoverage(f.overlap.coordinationPostId,f.shift.id,f.replacement.employeeId,"Consola"));
        assertThrows(jakarta.ws.rs.BadRequestException.class,()->r.assignCoordinationCoverage(null,f.shift.id,f.replacement.employeeId,"Consola"));
        r.operationalScope=new com.cajamarca.sgi.comando.territory.OperationalScopeService(){@Override public void requireCompanyForCompanyRoles(UUID id){throw new jakarta.ws.rs.ForbiddenException();}};
        assertThrows(jakarta.ws.rs.ForbiddenException.class,()->r.assignCoordinationCoverage(post,f.shift.id,f.replacement.employeeId,"Consola"));
        AssignmentResource again=resource(f); again.coverageRolePolicy=permiso();
        f.plan.status="DRAFT"; em.flush();
        assertEquals(409,assertThrows(jakarta.ws.rs.WebApplicationException.class,()->again.assignCoordinationCoverage(post,f.shift.id,f.replacement.employeeId,"Consola")).getResponse().getStatus());
        f.plan.status="PUBLISHED"; f.shift.startsAt=Instant.now().minusSeconds(7200); f.shift.endsAt=Instant.now().minusSeconds(60); em.flush();
        assertEquals(409,assertThrows(jakarta.ws.rs.WebApplicationException.class,()->again.assignCoordinationCoverage(post,f.shift.id,f.replacement.employeeId,"Consola")).getResponse().getStatus());
        assertEquals(f.original.employeeId,f.assignment.effectiveEmployeeId());
    }

    private static com.cajamarca.sgi.comando.operation.IncidentCoverageRolePolicy permiso() {
        return new com.cajamarca.sgi.comando.operation.IncidentCoverageRolePolicy(){
            @Override public void requireCurrentShiftPermission(){} @Override public void requireFutureShiftPermission(){}
        };
    }
    private UUID publishedRoute(CoordinationPost post) {
        String suffix=UUID.randomUUID().toString().substring(0,8);
        var client=new com.cajamarca.sgi.comando.operations.ClientEntity(); client.instanceCountryId=tenant.instanceCountryId(); client.code="CL-"+suffix;
        client.name="Cliente"; client.commercialStatus="ACTIVE"; client.sourceSystem="TEST"; client.persist();
        var service=new com.cajamarca.sgi.comando.operations.ServiceEntity(); service.instanceCountryId=tenant.instanceCountryId(); service.code="SE-"+suffix;
        service.name="Servicio"; service.clientId=client.id; service.clientName=client.name; service.commercialStatus="ACTIVE";
        service.configStatus="TO_CONFIGURE"; service.sourceSystem="TEST"; service.persist();
        var point=new com.cajamarca.sgi.comando.operations.PointEntity(); point.instanceCountryId=tenant.instanceCountryId(); point.serviceId=service.id;
        point.code="PT-"+suffix; point.name="Punto"; point.clientName=client.name; point.city="Guayaquil"; point.province="Guayas";
        point.status="ACTIVE"; point.operationalAssignmentStatus="PENDING"; point.persist();
        var route=new com.cajamarca.sgi.comando.coordination.SupervisionRoute(); route.id=UUID.randomUUID(); route.instanceCountryId=tenant.instanceCountryId();
        route.seriesId=route.id; route.coordinationPostId=post.id; route.code="RU-"+suffix; route.name="Ruta"; route.versionNo=1;
        route.status="ACTIVE"; route.updatedByUsername="test"; route.persist();
        var stop=new com.cajamarca.sgi.comando.coordination.SupervisionRoutePoint(); stop.instanceCountryId=tenant.instanceCountryId(); stop.routeId=route.id;
        stop.pointId=point.id; stop.sortOrder=1; stop.pointCodeSnapshot=point.code; stop.pointNameSnapshot=point.name; stop.persist();
        return route.id;
    }

    /** Paso como se lee: tipo, quién, agente, agente anterior, motivo. */
    private static String line(AssignmentHistory.Step s){return s.kind()+"|"+s.actor()+"|"+s.agentName()+"|"+s.previousAgentName()+(s.sameAgent()?" (el mismo)":"")+"|"+s.reason();}
    private static List<String> lines(List<AssignmentHistory.Step> steps){return steps.stream().map(ReassignmentAvailabilityTest::line).toList();}

    @Test @TestTransaction
    void elHistorialDiceQuienAsignoCadaVezYQuienTeniaElTurno() {
        Fixture f=fixture(today()); AssignmentResource r=resource(f); UUID t=tenant.instanceCountryId();
        // Los usuarios guardados son correos: el historial dice el nombre de la persona.
        EmployeeOperationalSnapshot planner=employee(f.company,"Ana Planificadora");planner.corporateEmail="publisher";
        EmployeeOperationalSnapshot editor=employee(f.company,"Luis Coordinador");editor.corporateEmail="reassignment-test";em.flush();
        String initial="INITIAL|Ana Planificadora|Original|null|null";
        assertEquals(List.of(initial),lines(r.compatibilityDetails(f.assignment.id).history()));

        reassign(r,f,f.replacement,"Permiso médico");
        reassign(r,f,f.third,"Segunda sustitución");
        List<String> published=List.of("REASSIGNMENT|Luis Coordinador|Tercero|Reemplazo|Segunda sustitución",
            "REASSIGNMENT|Luis Coordinador|Reemplazo|Original|Permiso médico",initial);
        var history=r.compatibilityDetails(f.assignment.id).history();
        assertEquals(published,lines(history));
        assertEquals(f.assignment.assignedAt,history.getLast().at());

        // El cambio propuesto en un Borrador va primero y no se confunde con la asignación inicial.
        OperationalAssignmentEntity draft=new OperationalAssignmentEntity();draft.id=f.assignment.id;draft.actualEmployeeId=f.original.employeeId;
        draft.assignedByUsername="reassignment-test";draft.assignedAt=Instant.now();
        assertEquals("DRAFT|Luis Coordinador|Original|Tercero|null",line(AssignmentHistory.steps(em,t,f.assignment,draft).getFirst()));
        assertEquals(published,lines(AssignmentHistory.steps(em,t,f.assignment,draft)).subList(1,4));
        assertEquals(List.of("DRAFT|Luis Coordinador|Original|null|null"),lines(AssignmentHistory.steps(em,t,null,draft)),"turno vacío en lo publicado");
    }

    @Test @TestTransaction
    void elHistorialDistingueElSorteoElTurnoCubiertoYLoQueNoTieneRegistro() {
        Fixture f=fixture(today()); UUID t=tenant.instanceCountryId(); OperationalAssignmentEntity a=f.assignment; Instant base=Instant.now().minusSeconds(600);
        // Sin asignación inicial: se cubrió un turno vacío, luego el sorteo lo cambió y alguien volvió a guardar al mismo agente.
        a.employeeId=null;a.assignedByUsername=null;a.assignedAt=null;a.actualEmployeeId=f.replacement.employeeId;a.actualAssignedByUsername="qa";a.actualAssignedAt=base.plusSeconds(120);em.flush();
        event(f,"POST_PUBLICATION_ASSIGNMENT",null,f.original,"qa",base);
        event(f,"POSITION_DRAW_APPLIED",f.original,f.replacement,"SISTEMA:SORTEO",base.plusSeconds(60));
        event(f,"REASSIGNMENT_CREATED",f.replacement,f.replacement,"qa",base.plusSeconds(120));
        assertEquals(List.of("REASSIGNMENT|qa|Reemplazo|Reemplazo (el mismo)|null","REASSIGNMENT|SGI|Reemplazo|Original|null","LATER|qa|Original|null|null"),
            lines(AssignmentHistory.steps(em,t,a,null)));
        assertEquals(2,AssignmentHistory.moves(em,t,a.id).size(),"la Consola no cuenta el sorteo");
        // Datos anteriores a los registros: queda lo que dice la fila.
        a.actualEmployeeId=f.third.employeeId;a.actualAssignedByUsername=null;a.reassignmentReason="Mal asignado";em.flush();
        assertEquals("REASSIGNMENT|—|Tercero|Reemplazo|Mal asignado",line(AssignmentHistory.steps(em,t,a,null).getFirst()));
    }

    @Test @TestTransaction
    void elHistorialDiceQuienRetiroAlAgenteYQuienCubrioDespues() {
        Fixture f=fixture(today()); UUID t=tenant.instanceCountryId(); Instant base=Instant.now().minusSeconds(600);
        // Luis retira al agente de la programación y Eva cubre el turno con una fila nueva.
        f.assignment.status="REMOVED";em.flush();
        OperationalAssignmentEntity cover=new OperationalAssignmentEntity();cover.instanceCountryId=t;cover.assignmentPlanId=f.plan.id;cover.shiftOccurrenceId=f.shift.id;
        cover.actualEmployeeId=f.third.employeeId;cover.status="POST_PUBLISH_ASSIGNED";cover.actualAssignedByUsername="eva";cover.actualAssignedAt=base.plusSeconds(60);cover.persist();em.flush();
        event(f,"ADELANTO_RELEASED",f.original,null,"luis",base);
        event(f,"POST_PUBLICATION_ASSIGNMENT",null,f.third,"eva",base.plusSeconds(60));
        List<String> expected=List.of("LATER|eva|Tercero|Original|null","RELEASED|luis|Original|null|null","INITIAL|publisher|Original|null|null");
        assertEquals(expected,lines(AssignmentHistory.steps(em,t,cover,null)));
        assertEquals("luis",AssignmentHistory.moves(em,t,cover.id).getFirst().releasedBy());
        assertEquals(expected,lines(AssignmentHistory.steps(em,t,f.assignment,null)),"la fila retirada no inventa un cambio");
    }

    @Test @TestTransaction
    void unaPropuestaSobreUnTurnoLiberadoConservaSuHistorial() {
        Fixture f=fixture(today()); UUID t=tenant.instanceCountryId();
        f.assignment.status="REMOVED";em.flush();
        OperationalAssignmentEntity draft=new OperationalAssignmentEntity();draft.assignmentPlanId=f.plan.id;draft.shiftOccurrenceId=f.shift.id;
        draft.actualEmployeeId=f.third.employeeId;draft.assignedByUsername="eva";draft.assignedAt=Instant.now();
        assertEquals(List.of("DRAFT|eva|Tercero|null|null"),lines(AssignmentHistory.steps(em,t,null,draft)),"retirado antes de publicar");
        event(f,"ADELANTO_RELEASED",f.original,null,"luis",Instant.now().minusSeconds(600));
        assertEquals(List.of("DRAFT|eva|Tercero|null|null","RELEASED|luis|Original|null|null","INITIAL|publisher|Original|null|null"),
            lines(AssignmentHistory.steps(em,t,null,draft)));
    }

    @Test @TestTransaction
    void laLiberacionPorTransferenciaCuentaSoloSiYaEstabaPublicado() {
        Fixture f=fixture(today()); UUID t=tenant.instanceCountryId(); Instant base=Instant.now().minusSeconds(600);
        f.assignment.status="REMOVED";em.flush();
        OperationalAssignmentEntity cover=new OperationalAssignmentEntity();cover.instanceCountryId=t;cover.assignmentPlanId=f.plan.id;cover.shiftOccurrenceId=f.shift.id;
        cover.actualEmployeeId=f.third.employeeId;cover.status="POST_PUBLISH_ASSIGNED";cover.actualAssignedByUsername="eva";cover.actualAssignedAt=base.plusSeconds(60);cover.persist();em.flush();
        event(f,"ASSIGNMENT_RELEASED_FOR_EMPLOYEE_INACTIVATION",f.original,null,"SIC_RRHH",base);
        event(f,"POST_PUBLICATION_ASSIGNMENT",null,f.third,"eva",base.plusSeconds(60));
        assertEquals(List.of("LATER|eva|Tercero|null|null"),lines(AssignmentHistory.steps(em,t,cover,null)),"liberado cuando aún era borrador");
        em.createNativeQuery("insert into assignment_publication select (jsonb_populate_record(null::assignment_publication, to_jsonb(p) || jsonb_build_object('id',gen_random_uuid(),'instance_country_id',cast(?1 as text),'assignment_plan_id',cast(?2 as text),'version',1,'published_at',cast(?3 as text)))).* from (select * from assignment_publication limit 1) p")
            .setParameter(1,t.toString()).setParameter(2,f.plan.id.toString()).setParameter(3,base.minusSeconds(60).toString()).executeUpdate();
        assertEquals(List.of("LATER|eva|Tercero|Original|null","RELEASED|SGI|Original|null|null","INITIAL|publisher|Original|null|null"),
            lines(AssignmentHistory.steps(em,t,cover,null)));
    }
    private void event(Fixture f,String type,EmployeeOperationalSnapshot from,EmployeeOperationalSnapshot to,String actor,Instant at) {
        AssignmentEventEntity e=new AssignmentEventEntity();e.instanceCountryId=tenant.instanceCountryId();e.assignmentPlanId=f.plan.id;e.assignmentId=f.assignment.id;
        e.shiftOccurrenceId=f.shift.id;e.eventType=type;e.originalEmployeeId=from==null?null:from.employeeId;e.newEmployeeId=to==null?null:to.employeeId;
        e.actorUsername=actor;e.payloadJson="{}";e.occurredAt=at;e.persist();em.flush();
    }

    @Test @TestTransaction
    void automaticReliefBlockUsesOnlyEffectiveAgent() {
        Fixture f=fixture(today()); AssignmentResource r=resource(f);
        assertTrue(hasBlocker(r,f,f.adjacent,f.original,"AUTO_RELEVO"));
        reassign(r,f,f.replacement,"Cambio");
        assertFalse(hasBlocker(r,f,f.adjacent,f.original,"AUTO_RELEVO"));
        assertTrue(hasBlocker(r,f,f.adjacent,f.replacement,"AUTO_RELEVO"));
    }

    @Test @TestTransaction
    void currentShiftAndHoursBelongOnlyToEffectiveAgent() throws Exception {
        Fixture f=fixture(today()); AssignmentResource r=resource(f);
        reassign(r,f,f.replacement,"Cambio");
        Method current=AssignmentResource.class.getDeclaredMethod("currentAssignment",UUID.class,UUID.class,Instant.class);
        current.setAccessible(true);
        assertNull(current.invoke(r,f.original.employeeId,f.company.id,Instant.now()));
        assertSame(f.assignment,current.invoke(r,f.replacement.employeeId,f.company.id,Instant.now()));
        Method hours=AssignmentResource.class.getDeclaredMethod("assignedHoursByEmployee",UUID.class,Instant.class,Instant.class,Set.class);
        hours.setAccessible(true);
        @SuppressWarnings("unchecked") Map<UUID,Double> result=(Map<UUID,Double>)hours.invoke(r,f.plan.id,f.shift.startsAt,f.shift.endsAt,Set.of(f.original.employeeId,f.replacement.employeeId));
        assertFalse(result.containsKey(f.original.employeeId)); assertEquals(24d,result.get(f.replacement.employeeId));
        @SuppressWarnings("unchecked") Map<UUID,Double> originalOnly=(Map<UUID,Double>)hours.invoke(r,f.plan.id,f.shift.startsAt,f.shift.endsAt,Set.of(f.original.employeeId));
        assertTrue(originalOnly.isEmpty()); assertEquals(f.publication,f.plan.publishedSnapshotJson);
    }

    @Test @TestTransaction
    void transferOfOriginalAgentDoesNotRemoveReplacementShift() {
        Fixture f=fixture(today().plusDays(2)); reassign(resource(f),f,f.replacement,"Cambio");
        assertEquals(0,release.releaseForCompanyTransfer(tenant.instanceCountryId(),f.original.employeeId,f.company.id,UUID.randomUUID(),"test"));
        assertEquals("REASSIGNED",f.assignment.status);
        assertEquals(1,release.releaseForCompanyTransfer(tenant.instanceCountryId(),f.replacement.employeeId,f.company.id,UUID.randomUUID(),"test"));
        assertEquals("REMOVED",f.assignment.status);
        assertEquals(f.original.employeeId,f.assignment.employeeId);
        assertEquals(f.publication,f.plan.publishedSnapshotJson);
    }

    @Test @TestTransaction
    void inactivationOfOriginalAgentDoesNotRemoveReplacementShift() {
        Fixture f=fixture(today().plusDays(2)); reassign(resource(f),f,f.replacement,"Cambio");
        assertEquals(0,release.releaseForEmployeeInactivation(tenant.instanceCountryId(),f.original.employeeId,Instant.now(),UUID.randomUUID().toString()));
        assertEquals("REASSIGNED",f.assignment.status);
        assertEquals(1,release.releaseForEmployeeInactivation(tenant.instanceCountryId(),f.replacement.employeeId,Instant.now(),UUID.randomUUID().toString()));
        assertEquals("REMOVED",f.assignment.status);
        assertEquals(1,AssignmentEventEntity.count("assignmentId=?1 and eventType='REASSIGNMENT_CREATED'",f.assignment.id));
        assertEquals(f.publication,f.plan.publishedSnapshotJson);
    }

    @Test @TestTransaction
    void draftReplacementAndRemovedAssignmentsKeepTheirExistingBehavior() {
        Fixture f=fixture(today().plusDays(1)); f.plan.status="DRAFT";
        AssignmentResource r=resource(f); reassign(r,f,f.replacement,"Borrador");
        assertEquals(f.replacement.employeeId,f.assignment.employeeId); assertNull(f.assignment.actualEmployeeId);
        assertEquals("DRAFT",f.assignment.status);
        assertFalse(hasBlocker(r,f,f.overlap,f.original,"OVERLAP"));
        assertTrue(hasBlocker(r,f,f.overlap,f.replacement,"OVERLAP"));
        f.assignment.status="REMOVED"; em.flush();
        assertFalse(hasBlocker(r,f,f.overlap,f.replacement,"OVERLAP"));
    }

    private void reassign(AssignmentResource r,Fixture f,EmployeeOperationalSnapshot employee,String reason) {
        var request=new AssignmentResource.AssignRequest(f.plan.id,f.shift.id,employee.employeeId,null,reason);
        try(Response response="DRAFT".equals(f.plan.status)?r.assign(request):operationalAssign(r,request)) {
            assertEquals(200,response.getStatus(),()->String.valueOf(response.getEntity()));
        }
        em.flush();
    }
    /** These regressions exercise immediate incident coverage, not unpublished planning revisions. */
    private Response operationalAssign(AssignmentResource r,AssignmentResource.AssignRequest request) {
        try{Method m=AssignmentResource.class.getDeclaredMethod("assignInternal",AssignmentResource.AssignRequest.class,boolean.class);m.setAccessible(true);return (Response)m.invoke(r,request,true);}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private boolean hasBlocker(AssignmentResource r,Fixture f,ShiftOccurrenceEntity target,EmployeeOperationalSnapshot employee,String code) {
        try {
            Method method=AssignmentResource.class.getDeclaredMethod("blockers",AssignmentPlanEntity.class,ShiftOccurrenceEntity.class,EmployeeOperationalSnapshot.class);
            method.setAccessible(true);
            @SuppressWarnings("unchecked") List<AssignmentResource.ValidationProblem> problems=(List<AssignmentResource.ValidationProblem>)method.invoke(r,f.plan,target,employee);
            return problems.stream().anyMatch(p->code.equals(p.code()));
        } catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private AssignmentResource resource(Fixture f) {
        AssignmentResource r=new AssignmentResource();r.skillProfiles=skillProfiles; r.tenant=tenant; r.em=em; r.mapper=mapper; r.overlapGuard=overlapGuard;
        r.rolePolicy=new AssignmentRolePolicy(); r.pointResponsibilities=responsibilities;
        r.publications=publications;
        r.operationalScope=new com.cajamarca.sgi.comando.territory.OperationalScopeService(){@Override public void requireCompanyForCompanyRoles(UUID id){}};
        r.scope=new AssignmentScopeService(){
            @Override public Set<UUID> allowedCompanyIds(){return Set.of(f.company.id);}
            @Override public boolean canEditCompany(UUID companyId){return f.company.id.equals(companyId);}
        };
        r.identity=(SecurityIdentity)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{SecurityIdentity.class},
                (proxy,method,args)-> {if(method.getName().equals("isAnonymous")||method.getName().equals("hasRole"))return false;if(method.getName().equals("getPrincipal"))return (Principal)()->"reassignment-test";
                    throw new UnsupportedOperationException(method.getName());});
        return r;
    }
    private Fixture fixture(LocalDate date) {
        Company c=new Company(); c.instanceCountryId=tenant.instanceCountryId(); c.code="RA-"+UUID.randomUUID().toString().substring(0,8);
        c.name=c.code; c.status="ACTIVE"; c.sourceSystem="TEST"; c.companyType="SECURITY"; c.versionNumber=1; c.persist();
        EmployeeOperationalSnapshot a=employee(c,"Original"),b=employee(c,"Reemplazo"),third=employee(c,"Tercero");
        AssignmentPlanEntity plan=new AssignmentPlanEntity(); plan.instanceCountryId=tenant.instanceCountryId(); plan.companyId=c.id;
        plan.weekStart=date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); plan.status="PUBLISHED";
        String publication="{\"employeeId\":\""+a.employeeId+"\"}";
        plan.publishedSnapshotJson=publication; plan.publishedAssignedShifts=1; plan.publishedAt=Instant.now(); plan.persist();
        Instant start=date.atStartOfDay(ZONE).toInstant();
        ShiftOccurrenceEntity shift=shift(c,date,start,start.plus(Duration.ofHours(24)));
        ShiftOccurrenceEntity overlap=shift(c,date,start.plus(Duration.ofHours(1)),start.plus(Duration.ofHours(2)));
        ShiftOccurrenceEntity adjacent=shift(c,date.plusDays(1),shift.endsAt,shift.endsAt.plus(Duration.ofHours(1)));
        OperationalAssignmentEntity assignment=new OperationalAssignmentEntity(); assignment.instanceCountryId=tenant.instanceCountryId();
        assignment.assignmentPlanId=plan.id; assignment.shiftOccurrenceId=shift.id; assignment.employeeId=a.employeeId;
        assignment.status="PUBLISHED"; assignment.assignedByUsername="publisher"; assignment.assignedAt=Instant.now(); assignment.persist();
        em.flush(); return new Fixture(c,plan,shift,overlap,adjacent,assignment,a,b,third,publication);
    }
    private EmployeeOperationalSnapshot employee(Company c,String name) {
        EmployeeOperationalSnapshot e=new EmployeeOperationalSnapshot(); e.instanceCountryId=tenant.instanceCountryId();
        e.employeeId=UUID.randomUUID(); e.companyId=c.id; e.fullName=name; e.roleCode="MONITOR"; e.employmentStatus="ACTIVE";
        e.updatedFromSourceAt=Instant.now(); e.persist(); return e;
    }
    private ShiftOccurrenceEntity shift(Company c,LocalDate date,Instant start,Instant end) {
        CoordinationPost post=new CoordinationPost(); post.instanceCountryId=tenant.instanceCountryId(); post.companyId=c.id;
        post.code="MR-"+UUID.randomUUID().toString().substring(0,8); post.name="Monitoreo"; post.postType="MONITORING";
        post.format="24/7"; post.rotation="6-2"; post.shiftStartTime=LocalTime.of(6,0); post.dayMask=127;
        post.status="ACTIVE"; post.configurationLocked=true; post.updatedByUsername="test"; post.persist();
        ShiftOccurrenceEntity s=new ShiftOccurrenceEntity(); s.instanceCountryId=tenant.instanceCountryId(); s.coordinationPostId=post.id;
        s.localDate=date; s.shiftCode="T1"; s.shiftName="Turno"; s.startsAt=start; s.endsAt=end; s.required=true; s.persist(); return s;
    }
    private LocalDate today(){return LocalDate.now(ZONE);}
    private record Fixture(Company company,AssignmentPlanEntity plan,ShiftOccurrenceEntity shift,ShiftOccurrenceEntity overlap,
            ShiftOccurrenceEntity adjacent,OperationalAssignmentEntity assignment,EmployeeOperationalSnapshot original,
            EmployeeOperationalSnapshot replacement,EmployeeOperationalSnapshot third,String publication){}
}
