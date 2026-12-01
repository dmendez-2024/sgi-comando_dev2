package com.cajamarca.sgi.comando.coordination;

import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.operations.*;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class CoordinationPostShiftTest {
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject CoordinationPostShiftService shifts;
    @Inject AssignmentResource assignments;

    @Test @TestTransaction
    void activationAddsTodayCellsToPublishedPlanWithoutChangingPublicationOrExistingCells() {
        Company c = company(); AssignmentPlanEntity plan = plan(c, 0, "PUBLISHED");
        AssignmentPlanEntity future = plan(c, 1, "PUBLISHED");
        CoordinationResource resource = resource();
        CoordinationPost old = create(resource,c,"MONITORING","24/7",127);
        activate(resource,old); em.flush();
        ShiftOccurrenceEntity existing = cell(old,today(),"T1");
        UUID existingId = existing.id;
        // Model an already assigned cell: admission must leave the assignment untouched.
        EmployeeOperationalSnapshot employee = new EmployeeOperationalSnapshot();
        employee.instanceCountryId=tenant.instanceCountryId(); employee.employeeId=UUID.randomUUID();
        employee.companyId=c.id; employee.fullName="Monitor prueba"; employee.roleCode="MONITOR";
        employee.employmentStatus="ACTIVE"; employee.updatedFromSourceAt=Instant.now(); employee.persist();
        OperationalAssignmentEntity assignment = new OperationalAssignmentEntity();
        assignment.instanceCountryId=tenant.instanceCountryId(); assignment.assignmentPlanId=plan.id;
        assignment.shiftOccurrenceId=existingId; assignment.employeeId=employee.employeeId;
        assignment.status="PUBLISHED"; assignment.assignedByUsername="test"; assignment.assignedAt=Instant.now(); assignment.persist();
        CoordinationPost post = create(resource,c,"MONITORING","24/7",127);
        assertEquals(0, count(post)); activate(resource,post); em.flush();
        assertNotNull(cell(post,today(),"T1"));
        ShiftOccurrenceEntity night = cell(post,today(),"T2"); assertNotNull(night);
        assertEquals(today().plusDays(1),night.endsAt.atZone(ZONE).toLocalDate());
        assertNotNull(cell(post,future.weekStart,"T1"));
        assertEquals(existingId,cell(old,today(),"T1").id);
        assertEquals("PUBLISHED",assignment.status); assertEquals(employee.employeeId,assignment.employeeId);
        assertEquals("PUBLISHED",plan.status); assertEquals("original",plan.publishedSnapshotJson);
        assertEquals(7,plan.publishedAssignedShifts);
        assertEquals(0,ShiftOccurrenceEntity.count("coordinationPostId=?1 and localDate<?2",post.id,today()));
        long count=count(post); activate(resource,post); em.flush(); assertEquals(count,count(post));
        assertEquals(count,AssignmentEventEntity.count("eventType='SHIFT_CREATED_FOR_COORDINATION_POST' and shiftOccurrenceId in (select s.id from ShiftOccurrenceEntity s where s.coordinationPostId=?1)",post.id));
    }

    @Test @TestTransaction
    void calendarAndClosedWeeksAreRespected() {
        Company c=company(); plan(c,0,"PUBLISHED"); AssignmentPlanEntity closed=plan(c,1,"CLOSED");
        plan(c,2,"DRAFT");
        int mask=127 & ~(1 << (today().getDayOfWeek().getValue()-1))
                & ~(1 << (today().plusDays(1).getDayOfWeek().getValue()-1));
        CoordinationResource resource=resource(); CoordinationPost post=create(resource,c,"MONITORING","12/5",mask);
        activate(resource,post); em.flush();
        assertNull(cell(post,today(),"T1"));
        assertEquals(0,ShiftOccurrenceEntity.count("coordinationPostId=?1 and localDate>=?2 and localDate<?3",post.id,closed.weekStart,closed.weekStart.plusDays(7)));
        for(ShiftOccurrenceEntity cell:ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list("coordinationPostId=?1",post.id)) {
            assertTrue((mask & (1 << (cell.localDate.getDayOfWeek().getValue()-1))) != 0);
            assertEquals("T1",cell.shiftCode);
        }
        assertTrue(count(post)>0);
    }

    @Test @TestTransaction
    void draftAndInactivePostsDoNotGenerateCells() {
        Company c=company(); plan(c,0,"PUBLISHED"); CoordinationResource resource=resource();
        CoordinationPost post=create(resource,c,"MONITORING","24/7",127);
        shifts.ensureForPost(post); assertEquals(0,count(post));
        resource.savePost(post.id,new CoordinationResource.SavePostRequest(post.name,post.format,"06:00",post.dayMask,"INACTIVE"));
        em.flush(); assertEquals(0,count(post));
    }

    @Test @TestTransaction
    void supervisionRequiresPublishedRouteAndPinsNewPublishedCellsToIt() {
        Company c=company(); plan(c,0,"PUBLISHED"); CoordinationResource resource=resource();
        CoordinationPost post=create(resource,c,"SUPERVISION","12/7",127);
        assertThrows(BadRequestException.class,()->activate(resource,post));
        SupervisionRoute route=route(post); shifts.ensureForPost(post); assertEquals(0,count(post));
        resource.publishRoute(route.id); assertEquals(0,count(post)); // Post is still a draft.
        activate(resource,post); em.flush();
        ShiftOccurrenceEntity cell=cell(post,today(),"T1"); assertNotNull(cell);
        assertEquals(route.id,cell.supervisionRouteId);
        // Publishing another route must not rewrite existing cells or their assigned route.
        SupervisionRoute next=route(post); next.versionNo=2;
        resource.publishRoute(next.id); em.flush();
        assertEquals(route.id,cell.supervisionRouteId);
        assertEquals(1,ShiftOccurrenceEntity.count("coordinationPostId=?1 and localDate=?2",post.id,today()));
    }

    @Test @TestTransaction
    void noPlanYetStillSeedsCurrentWeekAndDraftReadsNeverCreatePastDates() throws Exception {
        Company c=company(); CoordinationResource resource=resource();
        CoordinationPost post=create(resource,c,"MONITORING","24/7",127);
        activate(resource,post); em.flush(); assertNotNull(cell(post,today(),"T1"));
        assertEquals(0,AssignmentPlanEntity.count("companyId=?1",c.id));
        plan(c,0,"DRAFT");
        var method=AssignmentResource.class.getDeclaredMethod("materializeCoordinationShifts",UUID.class,LocalDate.class);
        method.setAccessible(true); method.invoke(io.quarkus.arc.ClientProxy.unwrap(assignments),c.id,week()); em.flush();
        assertEquals(0,ShiftOccurrenceEntity.count("coordinationPostId=?1 and localDate<?2",post.id,today()));
        assertEquals(2,ShiftOccurrenceEntity.count("coordinationPostId=?1 and localDate=?2",post.id,today()));
    }

    private CoordinationResource resource() {
        CoordinationResource r=new CoordinationResource(); r.tenant=tenant; r.entityManager=em; r.coordinationShifts=shifts;
        r.scope=new OperationalScopeService(){
            @Override public String username(){return "coordination-test";}
            @Override public Set<UUID> allowedCompanyIds(){return Set.of();}
            @Override public boolean countryWide(){return true;}
        };
        r.identity=(SecurityIdentity)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{SecurityIdentity.class},
                (proxy,method,args)-> {if(method.getName().equals("getRoles"))return Set.of("DIRECTOR_NACIONAL");
                    throw new UnsupportedOperationException(method.getName());});
        return r;
    }
    private Company company() {
        Company c=new Company(); c.instanceCountryId=tenant.instanceCountryId(); c.code="CT-"+UUID.randomUUID().toString().substring(0,8);
        c.name=c.code; c.status="ACTIVE"; c.sourceSystem="TEST"; c.companyType="COORDINATION"; c.alwaysActive=true; c.versionNumber=1; c.persist(); return c;
    }
    private AssignmentPlanEntity plan(Company c,int weeks,String status) {
        AssignmentPlanEntity p=new AssignmentPlanEntity(); p.instanceCountryId=tenant.instanceCountryId(); p.companyId=c.id;
        p.weekStart=week().plusWeeks(weeks); p.status=status; p.publishedSnapshotJson="original"; p.publishedAssignedShifts=7;
        p.persist(); return p;
    }
    private CoordinationPost create(CoordinationResource r,Company c,String type,String format,int mask) {
        var dto=r.createPost(new CoordinationResource.CreatePostRequest(c.id,type,"Puesto prueba",format,"06:00",mask));
        return CoordinationPost.findById(dto.id());
    }
    private void activate(CoordinationResource r,CoordinationPost p) {
        r.savePost(p.id,new CoordinationResource.SavePostRequest(p.name,p.format,"06:00",p.dayMask,"ACTIVE"));
    }
    private SupervisionRoute route(CoordinationPost p) {
        String suffix=UUID.randomUUID().toString().substring(0,8);
        ClientEntity client=new ClientEntity(); client.instanceCountryId=tenant.instanceCountryId(); client.code="CL-"+suffix;
        client.name="Cliente"; client.commercialStatus="ACTIVE"; client.sourceSystem="TEST"; client.persist();
        ServiceEntity service=new ServiceEntity(); service.instanceCountryId=tenant.instanceCountryId(); service.code="SE-"+suffix;
        service.name="Servicio"; service.clientId=client.id; service.clientName=client.name; service.commercialStatus="ACTIVE";
        service.configStatus="TO_CONFIGURE"; service.sourceSystem="TEST"; service.persist();
        PointEntity point=new PointEntity(); point.instanceCountryId=tenant.instanceCountryId(); point.serviceId=service.id;
        point.code="PT-"+suffix; point.name="Punto"; point.clientName=client.name; point.city="Guayaquil"; point.province="Guayas";
        point.status="ACTIVE"; point.operationalAssignmentStatus="PENDING"; point.persist();
        SupervisionRoute r=new SupervisionRoute(); r.id=UUID.randomUUID(); r.instanceCountryId=tenant.instanceCountryId();
        r.seriesId=r.id; r.coordinationPostId=p.id; r.code="RU-"+suffix; r.name="Ruta"; r.versionNo=1;
        r.status="DRAFT"; r.updatedByUsername="test"; r.persist();
        SupervisionRoutePoint rp=new SupervisionRoutePoint(); rp.instanceCountryId=tenant.instanceCountryId(); rp.routeId=r.id;
        rp.pointId=point.id; rp.sortOrder=1; rp.pointCodeSnapshot=point.code; rp.pointNameSnapshot=point.name; rp.persist(); return r;
    }
    private long count(CoordinationPost p){return ShiftOccurrenceEntity.count("coordinationPostId=?1",p.id);}
    private ShiftOccurrenceEntity cell(CoordinationPost p,LocalDate date,String code) {
        return ShiftOccurrenceEntity.find("coordinationPostId=?1 and localDate=?2 and shiftCode=?3",p.id,date,code).firstResult();
    }
    private LocalDate today(){return LocalDate.now(ZONE);}
    private LocalDate week(){return today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));}
}
