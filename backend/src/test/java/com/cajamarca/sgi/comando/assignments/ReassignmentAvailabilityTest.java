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

    @Test @TestTransaction
    void automaticReliefBlockUsesOnlyEffectiveAgent() {
        Fixture f=fixture(today()); AssignmentResource r=resource(f);
        assertTrue(hasBlocker(r,f,f.adjacent,f.original,"AUTO_RELEVO"));
        reassign(r,f,f.replacement,"Cambio");
        assertFalse(hasBlocker(r,f,f.adjacent,f.original,"AUTO_RELEVO"));
        assertTrue(hasBlocker(r,f,f.adjacent,f.replacement,"AUTO_RELEVO"));
    }

    /** Consola: quien trabajó el turno anterior puede doblar en el turno pegado; el cruce de horario sigue bloqueando. */
    @Test @TestTransaction
    void consoleCoverageLetsTheOutgoingAgentDoubleButNotOverlap() {
        Fixture f=fixture(today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusDays(2)); AssignmentResource r=resource(f);
        // Asignaciones (planificación) mantiene la regla de no encadenar turnos.
        assertTrue(hasBlocker(r,f,f.adjacent,f.original,"AUTO_RELEVO"));
        try(Response overlap=operationalAssign(r,new AssignmentResource.AssignRequest(f.plan.id,f.overlap.id,f.original.employeeId,null,"Cruce"))) {
            assertEquals(409,overlap.getStatus());
        }
        try(Response doubled=operationalAssign(r,new AssignmentResource.AssignRequest(f.plan.id,f.adjacent.id,f.original.employeeId,null,"Dobla turno"))) {
            assertEquals(200,doubled.getStatus(),()->String.valueOf(doubled.getEntity()));
        }
        em.flush();
        assertEquals(1,OperationalAssignmentEntity.count("shiftOccurrenceId=?1 and status<>'REMOVED'",f.adjacent.id));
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
        AssignmentResource r=new AssignmentResource(); r.tenant=tenant; r.em=em; r.mapper=mapper; r.overlapGuard=overlapGuard;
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
