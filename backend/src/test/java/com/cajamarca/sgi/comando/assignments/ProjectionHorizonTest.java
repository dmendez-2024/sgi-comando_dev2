package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.arc.ClientProxy;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.security.identity.SecurityIdentity;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;

import java.lang.reflect.Proxy;
import java.security.Principal;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Proyección a 56 días y «Publicar» de punta a punta contra PostgreSQL. La proyección abre sus propias transacciones,
 * así que los datos se confirman (Compañía de prueba con código aleatorio, en una fecha lejana). Datos de prueba.
 */
@QuarkusTest
class ProjectionHorizonTest {
    @Inject com.cajamarca.sgi.comando.smc.SkillProfiles skillProfiles;
    @Inject TenantContext tenant; @Inject EntityManager em; @Inject ObjectMapper mapper;
    @Inject AssignmentPublicationService publications; @Inject PointResponsibilityService responsibilities;
    @Inject AssignmentOverlapGuard overlapGuard;
    private static final ZoneId ZONE=AssignmentPublicationService.ZONE;
    /** Día 1 del horizonte: un lunes, así el día 56 es el domingo de la octava semana. */
    private static final LocalDate DAY1=LocalDate.of(2099,3,4).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

    @BeforeEach void time(){ClientProxy.unwrap(publications).clock=Clock.fixed(DAY1.atTime(6,0).atZone(ZONE).toInstant(),ZONE);}
    @AfterEach void resetClock(){ClientProxy.unwrap(publications).clock=Clock.systemUTC();}

    @Test void projectsOneCycleThenPublishesEightWeeksEmptyingAVacationCell() {
        // Puesto de Monitoreo 24/7, rotación 6-2 (ciclo de 8 días). Ana trabaja el turno de día en las posiciones 1 a 6.
        Ids ids=QuarkusTransaction.requiringNew().call(this::fixture);
        AssignmentResource r=resource(ids.company(),"coordinador");
        UUID planId=QuarkusTransaction.requiringNew().call(()->r.week(ids.company(),DAY1.toString(),null).plan().id());
        QuarkusTransaction.requiringNew().run(()->{
            for(int day=1;day<=6;day++){
                ShiftOccurrenceEntity s=dayShift(ids.post(),DAY1.plusDays(day-1));
                try(var response=r.assign(new AssignmentResource.AssignRequest(planId,s.id,ids.ana(),null,"Cambio de planificación"))){
                    assertEquals(200,response.getStatus(),()->String.valueOf(response.getEntity()));
                }
            }
        });

        AssignmentResource.ProjectionResponse projection=r.project(planId);
        assertEquals(DAY1,projection.from());assertEquals(DAY1.plusDays(55),projection.to());
        assertEquals(0,projection.failed(),()->projection.problems().toString());
        assertEquals(36,projection.assigned(),"Días 9 a 56: seis ciclos de 8 días, 6 turnos cada uno");
        assertEquals(0,projection.removed());
        QuarkusTransaction.requiringNew().run(()->{
            for(int day=1;day<=56;day++){
                int position=1+Math.floorMod(day-1,8);
                assertEquals(position<=6?ids.ana():null,occupant(ids.post(),DAY1.plusDays(day-1)),"Día "+day+" (posición "+position+")");
            }
        });
        assertEquals(0,r.project(planId).assigned(),"Guardar otra vez sin cambios no proyecta nada");

        // Ana sale de vacaciones el día 20 (posición 4) después de proyectar: al publicar, ese turno queda vacío con su motivo.
        LocalDate vacation=DAY1.plusDays(19);
        QuarkusTransaction.requiringNew().run(()->{
            ShiftOccurrenceEntity s=dayShift(ids.post(),vacation);
            EmployeeUnavailabilitySnapshot u=new EmployeeUnavailabilitySnapshot();u.instanceCountryId=tenant.instanceCountryId();u.employeeId=ids.ana();u.type="VACATION";
            u.startsAt=s.startsAt;u.endsAt=s.endsAt;u.sourceStatus="ACTIVE";u.updatedFromSourceAt=publications.now();u.persist();
        });

        AssignmentResource.HorizonPublishResponse published=r.publishHorizon(planId);
        assertEquals(8,published.weeks().size(),()->published.weeks().toString());
        assertTrue(published.weeks().stream().allMatch(w->"PUBLISHED".equals(w.result())),()->published.weeks().toString());
        assertEquals(1,published.problems().size(),()->published.problems().toString());
        assertEquals(vacation,published.problems().getFirst().date());
        QuarkusTransaction.requiringNew().run(()->{
            assertEquals(8,AssignmentPlanEntity.count("instanceCountryId=?1 and companyId=?2 and status='PUBLISHED'",tenant.instanceCountryId(),ids.company()));
            assertNull(occupant(ids.post(),vacation),"El turno de vacaciones queda vacío");
            assertEquals(ids.ana(),occupant(ids.post(),vacation.plusDays(1)),"El resto del patrón sigue");
            assertEquals(1,AssignmentEventEntity.count("eventType='ASSIGNMENT_REMOVED' and reason like ?1 and shiftOccurrenceId=?2",
                AssignmentResource.PUBLISH_REMOVAL_REASON+"%",dayShift(ids.post(),vacation).id));
        });

        // Lo vaciado al publicar no cuenta como edición: guardar otra vez no reprograma a Ana ni toca el resto.
        AssignmentResource.ProjectionResponse again=r.project(planId);
        assertEquals(0,again.assigned()+again.removed(),()->again.toString());
        AssignmentResource.HorizonPublishResponse republished=r.publishHorizon(planId);
        assertTrue(republished.weeks().stream().allMatch(w->"UNCHANGED".equals(w.result())),()->republished.weeks().toString());
    }

    /** Reclamo del 27/12/2026: con el Borrador abierto no se podía quitar a nadie en las semanas siguientes. */
    @Test void preparingTheDraftOpensEveryPublishedWeekAndUntouchedOnesCloseWithoutANewVersion() {
        Ids ids=QuarkusTransaction.requiringNew().call(this::fixture);
        AssignmentResource r=resource(ids.company(),"coordinador");
        UUID first=QuarkusTransaction.requiringNew().call(()->r.week(ids.company(),DAY1.toString(),null).plan().id());
        QuarkusTransaction.requiringNew().run(()->{
            for(int day=1;day<=6;day++)try(var response=r.assign(new AssignmentResource.AssignRequest(first,dayShift(ids.post(),DAY1.plusDays(day-1)).id,ids.ana(),null,"Cambio de planificación"))){assertEquals(200,response.getStatus());}
        });
        assertEquals(8,r.publishHorizon(first).weeks().size());
        assertEquals(Set.of(),openWeeks(ids.company()));

        QuarkusTransaction.requiringNew().run(()->assertEquals("DRAFT",r.openRevision(first).status()));
        assertEquals(Set.of(1,2,3,4,5,6,7,8),openWeeks(ids.company()),"Preparar Borrador abre las mismas semanas que Publicar");
        QuarkusTransaction.requiringNew().run(()->assertEquals("PUBLISHED",r.discardRevision(first).status()));
        assertEquals(Set.of(),openWeeks(ids.company()),"Sin cambios en ninguna semana, Descartar las cierra todas");
        QuarkusTransaction.requiringNew().run(()->r.openRevision(first));
        // Otro usuario descarta: la semana que él no abrió sigue en Borrador para quien la está editando.
        QuarkusTransaction.requiringNew().run(()->resource(ids.company(),"otro-coordinador").discardRevision(first));
        assertEquals(Set.of(2,3,4,5,6,7,8),openWeeks(ids.company()));
        QuarkusTransaction.requiringNew().run(()->r.openRevision(first));

        // Día 17: semana 3. Se quita sin haber preparado el Borrador de esa semana.
        LocalDate day17=DAY1.plusDays(16);
        QuarkusTransaction.requiringNew().run(()->{
            OperationalAssignmentEntity a=OperationalAssignmentEntity.<OperationalAssignmentEntity>find("shiftOccurrenceId=?1 and status<>'REMOVED'",dayShift(ids.post(),day17).id).singleResult();
            try(var response=r.remove(a.id)){assertEquals(204,response.getStatus());}
        });
        QuarkusTransaction.requiringNew().run(()->assertNull(occupant(ids.post(),day17)));

        // Con cambios en la semana 3, Descartar la semana 1 no cierra las demás: se pueden seguir editando.
        QuarkusTransaction.requiringNew().run(()->assertEquals("PUBLISHED",r.discardRevision(first).status()));
        assertEquals(Set.of(2,3,4,5,6,7,8),openWeeks(ids.company()));
        QuarkusTransaction.requiringNew().run(()->assertNull(occupant(ids.post(),day17),"El cambio de la semana 3 no se pierde"));

        // Publicar: el retiro se repite en su posición del ciclo (días 25, 33, 41 y 49); las semanas sin cambios no generan otra versión.
        QuarkusTransaction.requiringNew().run(()->r.openRevision(first));
        AssignmentResource.HorizonPublishResponse published=r.publishHorizon(first);
        assertEquals(List.of("UNCHANGED","UNCHANGED","PUBLISHED","PUBLISHED","PUBLISHED","PUBLISHED","PUBLISHED","UNCHANGED"),
            published.weeks().stream().map(AssignmentResource.HorizonWeekDto::result).toList(),()->published.weeks().toString());
        assertEquals(List.of(1,1,2,2,2,2,2,1),published.weeks().stream().map(AssignmentResource.HorizonWeekDto::publicationVersion).toList());
        assertEquals(Set.of(),openWeeks(ids.company()));
        QuarkusTransaction.requiringNew().run(()->{
            for(int day=1;day<=56;day++){
                int position=1+Math.floorMod(day-1,8);
                UUID expected=position>6||position==1&&day>=17?null:ids.ana();
                assertEquals(expected,occupant(ids.post(),DAY1.plusDays(day-1)),"Día "+day);
            }
        });
    }

    /** El domingo en la noche y el lunes están en semanas distintas: el choque se ve al editar, no al publicar. */
    @Test void draftsOfNeighbouringWeeksAreCheckedTogether() {
        Ids ids=QuarkusTransaction.requiringNew().call(this::fixture);
        AssignmentResource r=resource(ids.company(),"coordinador");
        UUID first=QuarkusTransaction.requiringNew().call(()->r.week(ids.company(),DAY1.toString(),null).plan().id());
        LocalDate sunday=DAY1.plusDays(6),monday=DAY1.plusDays(7);
        // Ana queda publicada el lunes de la semana 2.
        UUID second=QuarkusTransaction.requiringNew().call(()->r.week(ids.company(),monday.toString(),null).plan().id());
        assertEquals(200,assign(r,second,shift(ids.post(),monday,"T1"),ids.ana()));
        assertEquals(8,r.publishHorizon(first).weeks().size());
        QuarkusTransaction.requiringNew().run(()->r.openRevision(first));

        assertEquals(409,assign(r,first,shift(ids.post(),sunday,"T2"),ids.ana()),"Domingo en la noche seguido del lunes publicado");
        QuarkusTransaction.requiringNew().run(()->{
            OperationalAssignmentEntity a=OperationalAssignmentEntity.<OperationalAssignmentEntity>find("shiftOccurrenceId=?1 and status<>'REMOVED'",shift(ids.post(),monday,"T1").id).singleResult();
            try(var response=r.remove(a.id)){assertEquals(204,response.getStatus());}
        });
        assertEquals(List.of(),QuarkusTransaction.requiringNew().call(()->blockersOf(r,first,ids,shift(ids.post(),sunday,"T2"))),"Retirada del lunes en su Borrador, el domingo queda libre");
        assertEquals(200,assign(r,first,shift(ids.post(),sunday,"T2"),ids.ana()));
        assertEquals(List.of("AUTO_RELEVO"),QuarkusTransaction.requiringNew().call(()->blockersOf(r,second,ids,shift(ids.post(),monday,"T1"))));
        assertEquals(409,assign(r,second,shift(ids.post(),monday,"T1"),ids.ana()),"El lunes choca con el domingo que está en el Borrador de otra semana");
    }
    private static List<String> blockersOf(AssignmentResource r,UUID plan,Ids ids,ShiftOccurrenceEntity s){
        return r.evaluate(plan,ids.ana()).stream().filter(e->e.shiftOccurrenceId().equals(s.id)).flatMap(e->e.blockers().stream()).map(AssignmentResource.ValidationProblem::code).toList();
    }
    private int assign(AssignmentResource r,UUID plan,ShiftOccurrenceEntity s,UUID employee){
        return QuarkusTransaction.requiringNew().call(()->{
            try(var response=r.assign(new AssignmentResource.AssignRequest(plan,s.id,employee,null,"Cambio de planificación"))){return response.getStatus();}
        });
    }
    private ShiftOccurrenceEntity shift(UUID post,LocalDate date,String code){
        return QuarkusTransaction.joiningExisting().call(()->ShiftOccurrenceEntity.<ShiftOccurrenceEntity>find("instanceCountryId=?1 and coordinationPostId=?2 and localDate=?3 and shiftCode=?4",tenant.instanceCountryId(),post,date,code).singleResult());
    }

    /** Semanas del horizonte (1 a 8) con un Borrador de revisión abierto. */
    private Set<Integer> openWeeks(UUID company){
        return QuarkusTransaction.requiringNew().call(()->{
            Set<Integer> open=new TreeSet<>();
            for(AssignmentPlanEntity p:AssignmentPlanEntity.<AssignmentPlanEntity>list("instanceCountryId=?1 and companyId=?2",tenant.instanceCountryId(),company))
                if(publications.openRevision(p.id)!=null)open.add(1+(int)(java.time.temporal.ChronoUnit.DAYS.between(DAY1,p.weekStart)/7));
            return open;
        });
    }

    private record Ids(UUID company,UUID post,UUID ana){}
    private Ids fixture(){
        Company c=new Company();c.instanceCountryId=tenant.instanceCountryId();c.code="PH-"+UUID.randomUUID().toString().substring(0,10);c.name=c.code;c.status="ACTIVE";c.sourceSystem="TEST";c.companyType="SECURITY";c.versionNumber=1;c.persist();
        EmployeeOperationalSnapshot ana=new EmployeeOperationalSnapshot();ana.instanceCountryId=tenant.instanceCountryId();ana.employeeId=UUID.randomUUID();ana.companyId=c.id;ana.fullName="Ana Prueba";
        ana.roleCode="MONITOR";ana.employmentStatus="ACTIVE";ana.updatedFromSourceAt=publications.now();ana.persist();
        CoordinationPost post=new CoordinationPost();post.instanceCountryId=tenant.instanceCountryId();post.companyId=c.id;post.code="PH-"+UUID.randomUUID().toString().substring(0,10);
        post.name="Monitoreo";post.postType="MONITORING";post.format="24/7";post.rotation="6-2";post.shiftStartTime=LocalTime.of(8,0);post.dayMask=127;post.status="ACTIVE";post.configurationLocked=true;post.updatedByUsername="fixture";post.persist();
        return new Ids(c.id,post.id,ana.employeeId);
    }
    private ShiftOccurrenceEntity dayShift(UUID post,LocalDate date){
        return ShiftOccurrenceEntity.<ShiftOccurrenceEntity>find("instanceCountryId=?1 and coordinationPostId=?2 and localDate=?3 and shiftCode='T1'",tenant.instanceCountryId(),post,date).singleResult();
    }
    private UUID occupant(UUID post,LocalDate date){
        ShiftOccurrenceEntity s=dayShift(post,date);
        AssignmentPlanEntity plan=AssignmentPlanEntity.<AssignmentPlanEntity>find("instanceCountryId=?1 and weekStart=?2 and id in (select a.assignmentPlanId from OperationalAssignmentEntity a where a.shiftOccurrenceId=?3) ",
            tenant.instanceCountryId(),date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),s.id).firstResult();
        if(plan==null)return null;
        List<OperationalAssignmentEntity> active=publications.active(plan);
        if("PUBLISHED".equals(plan.status))active=publications.overlay(plan,active);
        return active.stream().filter(a->a.shiftOccurrenceId.equals(s.id)).map(OperationalAssignmentEntity::effectiveEmployeeId).findFirst().orElse(null);
    }
    private AssignmentResource resource(UUID company,String actor){
        AssignmentResource r=new AssignmentResource();r.skillProfiles=skillProfiles;r.em=em;r.tenant=tenant;r.mapper=mapper;r.publications=publications;r.pointResponsibilities=responsibilities;r.rolePolicy=new AssignmentRolePolicy();r.overlapGuard=overlapGuard;
        r.scope=new AssignmentScopeService(){@Override public Set<UUID> allowedCompanyIds(){return Set.of(company);}@Override public boolean canEditCompany(UUID id){return company.equals(id);}};
        r.identity=(SecurityIdentity)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{SecurityIdentity.class},(proxy,method,args)->{
            if(method.getName().equals("isAnonymous")||method.getName().equals("hasRole"))return false;if(method.getName().equals("getPrincipal"))return (Principal)()->actor;throw new UnsupportedOperationException(method.getName());});
        return r;
    }
}
