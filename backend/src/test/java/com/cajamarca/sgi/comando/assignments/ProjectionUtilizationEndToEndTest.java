package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.rrhh.*;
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
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Caso de prueba de punta a punta para el pendiente de «Proyección a 56 días» (tarjeta del dashboard, DEV): confirma
 * que, una vez publicado el horizonte completo, el corte de utilización (el mismo dato que leen Subutilización y
 * Recurso Humano) deja de mostrar «Proyección incompleta» para el colaborador, y deja registrado cuánto tarda la
 * primera proyección+publicación completa de 56 días (una transacción por celda) y el primer corte sobre esos datos.
 *
 * <p>Compañía, puesto y colaborador de prueba, en una fecha lejana; se descartan al terminar junto con sus cortes.
 */
@QuarkusTest
class ProjectionUtilizationEndToEndTest {
    @Inject com.cajamarca.sgi.comando.smc.SkillProfiles skillProfiles;
    @Inject TenantContext tenant; @Inject EntityManager em; @Inject ObjectMapper mapper;
    @Inject AssignmentPublicationService publications; @Inject PointResponsibilityService responsibilities;
    @Inject AssignmentOverlapGuard overlapGuard; @Inject UtilizationCutStore cuts; @Inject UtilizationDataService data;
    private static final ZoneId ZONE=AssignmentPublicationService.ZONE;
    /** Día 1 del horizonte: un lunes, así el día 56 es el domingo de la octava semana. Fecha lejana y al azar (también
     *  la del corte, por su restricción única instancia+fecha+franja), para no chocar con otra corrida. */
    private static final LocalDate DAY1=LocalDate.of(2200,1,1).plusDays(ThreadLocalRandom.current().nextInt(0,50_000))
        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));

    @BeforeEach void time(){ClientProxy.unwrap(publications).clock=Clock.fixed(DAY1.atTime(6,0).atZone(ZONE).toInstant(),ZONE);}
    @AfterEach void resetClock(){ClientProxy.unwrap(publications).clock=Clock.systemUTC();}

    @Test void proyectarYPublicarElHorizonteCompletaElCorteDeUtilizacion() {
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

        // Antes de proyectar: solo la semana 1 publicada (7 de 56 días). El motor ya conoce la rotación de Ana
        // (tiene turnos), pero el período no está completo: debe salir «Proyección incompleta», no un porcentaje.
        QuarkusTransaction.requiringNew().run(()->r.publishPlan(planId));
        EmployeeOperationalSnapshot ana=QuarkusTransaction.requiringNew().call(()->EmployeeOperationalSnapshot
            .<EmployeeOperationalSnapshot>find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),ids.ana()).firstResult());
        ShiftUtilization.AgentResult before=QuarkusTransaction.requiringNew()
            .call(()->data.calculate(tenant.instanceCountryId(),Set.of(ids.company()),List.of(ana),DAY1).agents().get(ids.ana()));
        assertEquals(ShiftUtilization.Status.PROYECCION_INCOMPLETA,before.p56().status(),()->before.toString());
        assertEquals(7,before.p56().publishedDays());
        assertNull(before.p56().utilization(),"Sin plan completo no hay porcentaje");

        // Proyectar el ciclo y publicar los 56 días (lo que hace el botón «Publicar»): una transacción por celda.
        long t0=System.nanoTime();
        AssignmentResource.ProjectionResponse projection=r.project(planId);
        long t1=System.nanoTime();
        assertEquals(0,projection.failed(),()->projection.problems().toString());
        AssignmentResource.HorizonPublishResponse published=r.publishHorizon(planId);
        long t2=System.nanoTime();
        assertEquals(8,published.weeks().size(),()->published.weeks().toString());
        assertTrue(published.weeks().stream().allMatch(w->"PUBLISHED".equals(w.result())||"UNCHANGED".equals(w.result())),()->published.weeks().toString());
        System.out.printf("[Proyección 56 días] project()=%d ms, publishHorizon()=%d ms (8 semanas, 1 agente)%n",
            (t1-t0)/1_000_000,(t2-t1)/1_000_000);

        // Después de publicar: el corte directo (lo que usa el motor) ya debe dar un resultado calculado y completo.
        ShiftUtilization.AgentResult after=QuarkusTransaction.requiringNew()
            .call(()->data.calculate(tenant.instanceCountryId(),Set.of(ids.company()),List.of(ana),DAY1).agents().get(ids.ana()));
        assertEquals(56,after.p56().publishedDays());
        assertEquals(ShiftUtilization.Status.CALCULADO,after.p56().status(),()->after.toString());
        assertEquals(504,after.p56().capacity(),1e-6,"7 ciclos de 6-2 (42 días activos) x 12 h");
        assertEquals(504,after.p56().scheduled(),1e-6);
        assertEquals(100.0,after.p56().utilization(),1e-6);

        // Y el corte automático (el que realmente leen Subutilización y Recurso Humano) coincide.
        long t3=System.nanoTime();
        UUID cutId=store_claimOrFail(DAY1);
        UtilizationCutStore.CutSummary summary=cuts.computeAndSave(cutId,publications.now());
        long t4=System.nanoTime();
        System.out.printf("[Proyección 56 días] corte completo del tenant de prueba: computeAndSave()=%d ms (procesados=%d, fallidos=%d)%n",
            (t4-t3)/1_000_000,summary.processed(),summary.failed());
        try {
            UtilizationCutStore.AgentSnapshot snapshot=QuarkusTransaction.requiringNew()
                .call(()->cuts.results(cutId,List.of(ids.ana())).get(ids.ana()));
            assertNotNull(snapshot,"Ana debe estar en el corte");
            assertEquals(ShiftUtilization.Status.CALCULADO,snapshot.result().p56().status());
        } finally {
            QuarkusTransaction.requiringNew().run(()->UtilizationCutEntity.deleteById(cutId));
        }
    }

    private UUID store_claimOrFail(LocalDate cutDate){
        // slot admite solo '02:00' o '14:00' (restricción de la tabla); la fecha al azar evita chocar con otra corrida.
        UUID id=cuts.claim(cutDate,"02:00",publications.now());
        assertNotNull(id,"El corte de prueba no debería chocar con uno existente (fecha al azar)");
        return id;
    }

    private record Ids(UUID company,UUID post,UUID ana){}
    private Ids fixture(){
        Company c=new Company();c.instanceCountryId=tenant.instanceCountryId();c.code="PU-"+UUID.randomUUID().toString().substring(0,10);c.name=c.code;c.status="ACTIVE";c.sourceSystem="TEST";c.companyType="SECURITY";c.versionNumber=1;c.persist();
        EmployeeOperationalSnapshot ana=new EmployeeOperationalSnapshot();ana.instanceCountryId=tenant.instanceCountryId();ana.employeeId=UUID.randomUUID();ana.companyId=c.id;ana.fullName="Ana Prueba Utilización";
        ana.roleCode="MONITOR";ana.employmentStatus="ACTIVE";ana.updatedFromSourceAt=publications.now();ana.persist();
        CoordinationPost post=new CoordinationPost();post.instanceCountryId=tenant.instanceCountryId();post.companyId=c.id;post.code="PU-"+UUID.randomUUID().toString().substring(0,10);
        post.name="Monitoreo";post.postType="MONITORING";post.format="24/7";post.rotation="6-2";post.shiftStartTime=LocalTime.of(8,0);post.dayMask=127;post.status="ACTIVE";post.configurationLocked=true;post.updatedByUsername="fixture";post.persist();
        return new Ids(c.id,post.id,ana.employeeId);
    }
    private ShiftOccurrenceEntity dayShift(UUID post,LocalDate date){
        return ShiftOccurrenceEntity.<ShiftOccurrenceEntity>find("instanceCountryId=?1 and coordinationPostId=?2 and localDate=?3 and shiftCode='T1'",tenant.instanceCountryId(),post,date).singleResult();
    }
    private AssignmentResource resource(UUID company,String actor){
        AssignmentResource r=new AssignmentResource();r.skillProfiles=skillProfiles;r.em=em;r.tenant=tenant;r.mapper=mapper;r.publications=publications;r.pointResponsibilities=responsibilities;r.rolePolicy=new AssignmentRolePolicy();r.overlapGuard=overlapGuard;
        r.scope=new AssignmentScopeService(){@Override public Set<UUID> allowedCompanyIds(){return Set.of(company);}@Override public boolean canEditCompany(UUID id){return company.equals(id);}};
        r.identity=(SecurityIdentity)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{SecurityIdentity.class},(proxy,method,args)->{
            if(method.getName().equals("isAnonymous")||method.getName().equals("hasRole"))return false;if(method.getName().equals("getPrincipal"))return (Principal)()->actor;throw new UnsupportedOperationException(method.getName());});
        return r;
    }
}
