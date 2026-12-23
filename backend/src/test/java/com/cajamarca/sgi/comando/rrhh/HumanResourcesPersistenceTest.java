package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.TestTransaction;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static org.hamcrest.Matchers.*;

@QuarkusTest @TestProfile(HumanResourcesPersistenceTest.Profile.class)
class HumanResourcesPersistenceTest {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject RrhhEmployeeSyncService master;
    @Inject com.cajamarca.sgi.comando.smc.SmcSkillPointsService smc;
    final long personId=System.nanoTime();
    final UUID company=UUID.randomUUID(),peer=UUID.randomUUID(),employee=UUID.randomUUID(),blocked=UUID.randomUUID(),foreign=UUID.randomUUID();
    final UUID cp=UUID.randomUUID(),plan=UUID.randomUUID(),draft=UUID.randomUUID();
    final String prefix="HR-"+UUID.randomUUID().toString().substring(0,8),user=prefix+"-coord";
    final List<UUID> shifts=new ArrayList<>();
    public static class Profile implements QuarkusTestProfile {
        @Override public Map<String,String> getConfigOverrides(){return Map.of("quarkus.scheduler.enabled","false","sgi.smc.enabled","false",
            "sgi.ident.enabled","false","sgi.ident.publish-roles.enabled","false","sgi.core.catalog-base-url","http://127.0.0.1:1",
            "sgi.interconnections.core-resolver-url","http://127.0.0.1:1");}
    }
    void sql(String sql,Object...args){var q=em.createNativeQuery(sql);for(int i=0;i<args.length;i++)q.setParameter(i+1,args[i]);q.executeUpdate();}
    @BeforeEach void setup(){QuarkusTransaction.requiringNew().run(()->{
        UUID country=tenant.instanceCountryId();
        for(UUID c:List.of(company,peer))sql("insert into company(id,instance_country_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE',now(),now())",c,country,prefix+c.toString().substring(0,4));
        String hash=io.quarkus.elytron.security.common.BcryptUtil.bcryptHash(com.cajamarca.sgi.comando.operator.OperatorFixtures.PASSWORD);
        sql("insert into app_user(id,username,password_hash,roles,display_name,instance_country_id,active) values(?1,?2,?3,'COORDINADOR_COMPANIA',?2,?4,true)",UUID.randomUUID(),user,hash,country);
        sql("insert into user_operational_scope(id,instance_country_id,username,scope_type,scope_id,created_at,updated_at) values(?1,?2,?3,'COMPANY',?4,now(),now())",UUID.randomUUID(),country,user,company);
        for(UUID e:List.of(employee,blocked,foreign))sql("insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,id_score,identification_number,corporate_email,mobile_phone,required_change,updated_from_source_at,created_at,updated_at) values(?1,?2,?3,?4,?5,'AGENTE','ACTIVE',8.5,?6,'persona@example.test','+593991234567',false,now(),now(),now())",UUID.randomUUID(),country,e,e.equals(foreign)?peer:company,prefix+(e.equals(employee)?" Álvarez":" Zeta"),prefix+e.toString().substring(0,8));
        sql("insert into employee_unavailability_snapshot(id,instance_country_id,employee_id,type,starts_at,ends_at,source_ref,source_status,updated_from_source_at,created_at,updated_at) values(?1,?2,?3,'VACATION',?4,?5,?6,'ACTIVE',now(),now(),now())",UUID.randomUUID(),country,blocked,Instant.parse("2026-12-08T00:00:00Z"),Instant.parse("2026-12-09T00:00:00Z"),prefix);
        sql("update employee_operational_snapshot set persona_id=?1 where employee_id=?2",personId,employee);
        receivePh("4",Instant.parse("2026-12-17T15:00:00Z"));
        sql("insert into coordination_post(id,instance_country_id,company_id,code,name,post_type,format,rotation,shift_start_time,day_mask,status,configuration_locked,updated_by_username,created_at,updated_at) values(?1,?2,?3,?4,?4,'MONITORING','12/7','6-2','07:00',127,'ACTIVE',false,'test',now(),now())",cp,country,company,prefix);
        for(UUID p:List.of(plan,draft))sql("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,?4,?5,now(),now())",p,country,company,LocalDate.parse(p.equals(plan)?"2026-12-07":"2026-12-14"),p.equals(plan)?"PUBLISHED":"DRAFT");
        shift(plan,employee,null,"2026-12-07T00:00:00Z","2026-12-07T12:00:00Z","ASSIGNED"); // only 7 h within week
        shift(plan,employee,blocked,"2026-12-08T12:00:00Z","2026-12-09T00:00:00Z","ASSIGNED"); // actual employee wins
        shift(plan,employee,null,"2026-12-09T12:00:00Z","2026-12-10T00:00:00Z","REMOVED");
        shift(draft,employee,null,"2026-12-10T12:00:00Z","2026-12-11T00:00:00Z","ASSIGNED"); // drafts excluded
    });}
    UUID receivePh(String access,Instant at){
        var m=new com.fasterxml.jackson.databind.ObjectMapper();
        var body=m.createObjectNode();var skills=body.putArray("skills");
        for(String name:List.of("Asistencia","Control de Acceso","Patrullas Operativas","Criterio Operativo","Condición Táctica","Porte Cajamarca","Liderazgo","Atención al Cliente"))
            skills.addObject().put("skill",name).put("ph",new java.math.BigDecimal(name.equals("Control de Acceso")?access:"0"));
        UUID event=UUID.randomUUID();body.put("calculatedAt",at.toString()).put("eventId",event.toString());
        smc.receive(new com.cajamarca.sgi.comando.smc.SmcSkillPointsService.Event(event,tenant.instanceCountryId(),personId,LocalDate.parse("2026-12-17"),java.time.YearMonth.of(2026,12),at),body);
        return event;
    }
    @Test void sameLivePhPrecisionAndSourceInHumanResourcesAndAssignments(){
        final UUID[] source=new UUID[1];
        QuarkusTransaction.requiringNew().run(()->source[0]=receivePh("3.999",Instant.parse("2026-12-17T16:00:00Z")));
        for(String path:List.of("/api/human-resources/"+employee,"/api/assignments/employees/"+employee)) {
            String root=path.contains("human-resources")?"person.":"";
            as(user).queryParam("weekStart","2026-12-07").get(path).then().statusCode(200)
                .body(root+"skills.find { it.code == 'ACCESS' }.level",is(3.999f))
                .body(root+"skills.find { it.code == 'PATROL' }.level",is(0))
                .body(root+"skillsSource.system",is("SMC")).body(root+"skillsSource.eventId",is(source[0].toString()));
        }
        as(user).queryParam("weekStart","2026-12-07").queryParam("skill","ACCESS").queryParam("skillFrom","3.999").queryParam("skillTo","3.999")
            .get("/api/human-resources").then().statusCode(200).body("total",is(1));
        as(user).queryParam("weekStart","2026-12-07").get("/api/human-resources/"+blocked).then().statusCode(200)
            .body("person.skills.size()",is(0)).body("person.skillsSource",nullValue());
    }
    void shift(UUID p,UUID original,UUID actual,String start,String end,String status){
        UUID s=UUID.randomUUID();shifts.add(s);
        sql("insert into shift_occurrence(id,instance_country_id,coordination_post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,true,now(),now())",s,tenant.instanceCountryId(),cp,Instant.parse(start),Instant.parse(end));
        sql("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,actual_employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,?7,now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),p,s,original,actual,status);
    }
    @AfterEach void cleanup(){QuarkusTransaction.requiringNew().run(()->{
        sql("delete from operational_assignment where assignment_plan_id in (?1,?2)",plan,draft);
        for(UUID s:shifts)sql("delete from shift_occurrence where id=?1",s);
        sql("delete from assignment_plan where id in (?1,?2)",plan,draft);sql("delete from coordination_post where id=?1",cp);
        sql("delete from employee_unavailability_snapshot where source_ref=?1",prefix);sql("delete from smc_skill_points_current where employee_id=?1",employee);sql("delete from smc_skill_points_event where employee_id=?1",employee);
        sql("delete from employee_operational_snapshot where company_id in (?1,?2)",company,peer);
        sql("delete from user_operational_scope where username=?1",user);sql("delete from app_user where username=?1",user);
        sql("delete from company where id in (?1,?2)",company,peer);
    });}
    @Test void scopedSummaryPaginationSearchAndDetailUseActualPublishedShifts(){
        as(user).queryParam("weekStart","2026-12-10").queryParam("size",1).get("/api/human-resources").then().statusCode(200)
            .body("weekStart",is("2026-12-07")).body("total",is(2)).body("items.size()",is(1))
            .body("summary.people",is(2)).body("summary.available",is(0)).body("summary.toVerify",is(1)).body("items[0].assignedHours",is(7.0f));
        as(user).queryParam("weekStart","2026-12-07").queryParam("size",1).queryParam("page",1).get("/api/human-resources").then().statusCode(200)
            .body("items[0].id",is(blocked.toString())).body("items[0].assignedHours",is(12.0f)).body("items[0].available",is(false));
        as(user).queryParam("weekStart","2026-12-07").queryParam("q","alvarez").queryParam("skill","ACCESS").get("/api/human-resources").then().statusCode(200)
            .body("total",is(1)).body("summary.people",is(1));
        as(user).queryParam("weekStart","2026-12-07").get("/api/human-resources/"+employee).then().statusCode(200)
            .body("person.corporateEmail",is("persona@example.test")).body("history.size()",is(1));
        as(user).queryParam("weekStart","2026-12-07").get("/api/human-resources/"+foreign).then().statusCode(403);
        as(user).queryParam("weekStart","2026-12-07").queryParam("companyId",peer).get("/api/human-resources").then().statusCode(403);
        as(user).queryParam("weekStart","invalid").get("/api/human-resources").then().statusCode(400);
        as(user).queryParam("weekStart","2026-12-07").queryParam("size",501).get("/api/human-resources").then().statusCode(400);
    }
    @Test void dateColumnsPersistAndFiltersApplyBeforeSummaryAndPagination(){
        LocalDate today=LocalDate.now(HumanResourcesResource.ZONE),start=today.minusMonths(18);
        QuarkusTransaction.requiringNew().run(()->sql("update employee_operational_snapshot set birth_date=?1,employment_start_date=?2 where employee_id=?3",today.minusYears(30),start,employee));
        as(user).queryParam("weekStart","2026-12-07").queryParam("ageFrom",30).queryParam("ageTo",30)
            .get("/api/human-resources").then().statusCode(200).body("total",is(1)).body("summary.people",is(1)).body("items[0].ageYears",is(30));
        for(String unit:List.of("DAYS","MONTHS","YEARS")){
            long count=switch(unit){case "DAYS"->ChronoUnit.DAYS.between(start,today);case "MONTHS"->18;default->1;};
            as(user).queryParam("weekStart","2026-12-07").queryParam("serviceFrom",count).queryParam("serviceTo",count).queryParam("serviceUnit",unit)
                .get("/api/human-resources").then().statusCode(200).body("total",is(1)).body("items[0].id",is(employee.toString()));
        }
        as(user).queryParam("weekStart","2026-12-07").queryParam("ageTo",0).get("/api/human-resources").then().statusCode(200).body("total",is(0));
        as(user).queryParam("weekStart","2026-12-07").get("/api/human-resources/"+employee).then().statusCode(200)
            .body("person.birthDate",is(today.minusYears(30).toString())).body("person.employmentStartDate",is(start.toString()));
        for(Map<String,String> invalid:List.of(Map.of("ageFrom","-1"),Map.of("ageTo","2.5"),Map.of("ageFrom","31","ageTo","30"),
            Map.of("serviceFrom","4","serviceTo","3"),Map.of("serviceUnit","HOURS"),Map.of("serviceFrom","2147483648")))
            as(user).queryParam("weekStart","2026-12-07").queryParams(invalid).get("/api/human-resources").then().statusCode(400);
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,()->QuarkusTransaction.requiringNew().run(()->
            sql("update employee_operational_snapshot set birth_date=?1,employment_start_date=?2 where employee_id=?3",today,today.minusDays(1),employee)));
    }
    @Test @TestTransaction void sourceDatesPersistAndOmittedDatesKeepStoredValues(){
        long persona=8_000_000_000L+Integer.toUnsignedLong(UUID.randomUUID().hashCode());
        UUID id=master.internalEmployeeId(tenant.instanceCountryId(),persona);
        LocalDate birth=LocalDate.parse("1990-01-15"),start=LocalDate.parse("2020-06-01");
        Instant at=Instant.now();
        String companyCode=prefix+company.toString().substring(0,4);
        master.synchronize(new RrhhEmployeeEventResource.EmployeeEventRequest(persona,persona,null,"Persona prueba fechas","AGENTE","ACTIVE",at,
            null,companyCode,null,null,null,null,null,null,null,birth,start),UUID.randomUUID().toString());
        em.flush();em.clear();
        EmployeeOperationalSnapshot saved=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),id).firstResult();
        org.junit.jupiter.api.Assertions.assertEquals(birth,saved.birthDate);
        org.junit.jupiter.api.Assertions.assertEquals(start,saved.employmentStartDate);
        master.synchronize(new RrhhEmployeeEventResource.EmployeeEventRequest(persona,persona,null,"Persona prueba fechas","AGENTE","ACTIVE",at.plusSeconds(1),
            null,companyCode,null,null,null,null,null,null,null),UUID.randomUUID().toString());
        em.flush();em.clear();
        saved=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),id).firstResult();
        org.junit.jupiter.api.Assertions.assertEquals(birth,saved.birthDate);
        org.junit.jupiter.api.Assertions.assertEquals(start,saved.employmentStartDate);
    }
}
