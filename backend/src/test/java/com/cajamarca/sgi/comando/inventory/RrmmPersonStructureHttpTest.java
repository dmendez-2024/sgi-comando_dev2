package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(RrmmPersonStructureHttpTest.Profile.class)
class RrmmPersonStructureHttpTest {
    public static class Profile implements QuarkusTestProfile {
        @Override public Map<String,String> getConfigOverrides() { return Map.of(
            "quarkus.scheduler.enabled","false","sgi.rrmm.inbound.credential-ref","rrmm-structure-test"); }
    }
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    static final AtomicLong PERSON=new AtomicLong(System.currentTimeMillis());
    UUID t,z1,z2,r1,r2,r3,a,b,c,client1,client2,point1,point2;
    long person;

    @BeforeEach void seed() {
        t=tenant.instanceCountryId();person=PERSON.incrementAndGet();
        QuarkusTransaction.requiringNew().run(()-> {
            z1=zone();z2=zone();r1=region(z1);r2=region(z1);r3=region(z2);
            a=company(z1,r1);b=company(z1,r1);c=company(z2,r3);
            sql("insert into company_region(id,instance_country_id,company_id,region_id,created_at,updated_at) values(?1,?2,?3,?4,now(),now())",UUID.randomUUID(),t,a,r2);
            employee(person,c,"Coordinador de Compañía",t);
            client1=client(t);client2=client(t);
            point1=point(a,client1,"ACTIVE","ASSIGNED");point2=point(a,client1,"ACTIVE","ASSIGNED");
            post(point1,t);post(point1,t);point(a,client2,"ACTIVE","ASSIGNED");
            point(a,client1,"INACTIVE","ASSIGNED");point(a,client1,"ACTIVE","PENDING");
            point(b,client1,"ACTIVE","ASSIGNED");point(c,client1,"ACTIVE","ASSIGNED");
            post(point1,UUID.randomUUID()); // A malformed cross-instance link must never be exposed.
        });
    }

    @Test void nestsOnlyGrantedCompanyAndGroupsClientsByIdInsteadOfName() throws Exception {
        grant(person,"COMPANY",a,t);grant(person,"COMPANY",a,UUID.randomUUID());
        JsonNode root=read(person);assertEquals(person,root.path("personaId").asLong());
        assertEquals(Set.of(a),companyIds(root));
        JsonNode company=root.path("companies").get(0),clients=company.path("clients");
        assertEquals(2,clients.size(),"Same client name does not merge distinct IDs");
        int points=0,posts=0;boolean emptyPosts=false;
        for (JsonNode cl:clients) for(JsonNode p:cl.path("points")) {
            points++;posts+=p.path("posts").size();emptyPosts|=p.path("posts").isEmpty();
        }
        assertEquals(3,points,"Inactive and unassigned points are excluded");
        assertEquals(2,posts,"Foreign-instance post is excluded");assertTrue(emptyPosts);
        // Existing endpoints remain callable under the same interconnection.
        request().get("/api/v1/integration/rrmm/companies/"+a+"/points").then().statusCode(200);
        request().get("/api/v1/integration/rrmm/points/"+point1+"/posts").then().statusCode(200);
    }

    @Test void regionScopeUsesEveryCompanyRegionAndZoneScopeUsesItsCompanies() throws Exception {
        grant(person,"REGION",r2,t);assertEquals(Set.of(a),companyIds(read(person)),"Secondary region grants are authoritative");
        long zonal=PERSON.incrementAndGet();
        QuarkusTransaction.requiringNew().run(()->employee(zonal,c,"Director Zonal",t));
        grant(zonal,"ZONE",z1,t);assertEquals(Set.of(a,b),companyIds(read(zonal)));
    }

    @Test void noScopeNeverFallsBackToEmploymentCompanyOrAnotherInstance() throws Exception {
        grant(person,"COUNTRY",null,UUID.randomUUID());
        assertTrue(read(person).path("companies").isEmpty());
        grant(person,"COUNTRY",null,t);
        assertTrue(companyIds(read(person)).containsAll(Set.of(a,b,c)));
    }

    @Test void authenticatesAndValidatesHeadersBeforeExposingTheSubject() {
        String path=path(person);
        given().get(path).then().statusCode(401);
        given().header("Authorization","Bearer wrong").get(path).then().statusCode(401);
        given().header("Authorization","Bearer rrmm-test-only").get(path).then().statusCode(400);
        request("v2","SIC_RRMM_SGI_COM_0001_v001").get(path).then().statusCode(400);
        request("v1","wrong").get(path).then().statusCode(400);
        request().get(path(0)).then().statusCode(400);
        request().get(path(Long.MAX_VALUE)).then().statusCode(404);
        long inactive=PERSON.incrementAndGet(),foreign=PERSON.incrementAndGet();
        QuarkusTransaction.requiringNew().run(()-> {
            employee(inactive,c,"Coordinador de Compañía",t);
            sql("update employee_operational_snapshot set employment_status='INACTIVE' where persona_id=?1",inactive);
            employee(foreign,c,"Coordinador de Compañía",UUID.randomUUID());
        });
        request().get(path(inactive)).then().statusCode(404);
        request().get(path(foreign)).then().statusCode(404);
    }

    @Test void monitorNeedsAPublishedCurrentShiftBeforeSeeingTheCountry() throws Exception {
        QuarkusTransaction.requiringNew().run(()->sql("update employee_operational_snapshot set role_code='Monitor' where persona_id=?1 and instance_country_id=?2",person,t));
        assertTrue(read(person).path("companies").isEmpty());
        // An on-shift fixture uses the same tables/conditions as the console's MonitorShiftScope.
        UUID cp=UUID.randomUUID(),shift=UUID.randomUUID(),plan=UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()-> {
            sql("""
                insert into coordination_post(id,instance_country_id,company_id,code,name,post_type,format,rotation,
                  shift_start_time,day_mask,status,updated_by_username,created_at,updated_at)
                values(?1,?2,?3,?4,'RRMM monitor','MONITORING','24/7','6-2','06:00',127,'ACTIVE','test',now(),now())
                """,cp,t,a,"M-"+cp.toString().substring(0,18));
            sql("""
                insert into shift_occurrence(id,instance_country_id,coordination_post_id,starts_at,ends_at,required,created_at,updated_at)
                values(?1,?2,?3,now()-interval '1 hour',now()+interval '1 hour',true,now(),now())
                """,shift,t,cp);
            sql("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                values(?1,?2,?3,date_trunc('week',now())::date,'DRAFT',now(),now())
                """,plan,t,a);
            sql("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,
                  status,created_at,updated_at)
                select ?1,?2,?3,?4,employee_id,'PUBLISHED',now(),now() from employee_operational_snapshot
                where instance_country_id=?2 and persona_id=?5
                """,UUID.randomUUID(),t,plan,shift,person);
        });
        assertTrue(read(person).path("companies").isEmpty(),"Draft plans confer no visibility");
        QuarkusTransaction.requiringNew().run(()->sql("update assignment_plan set status='PUBLISHED' where id=?1",plan));
        assertTrue(companyIds(read(person)).containsAll(Set.of(a,b,c)));
        QuarkusTransaction.requiringNew().run(()->sql("update shift_occurrence set starts_at=now()-interval '2 hours',ends_at=now()-interval '1 hour' where id=?1",shift));
        assertTrue(read(person).path("companies").isEmpty(),"Expired shift revokes country visibility");
    }

    private io.restassured.specification.RequestSpecification request() { return request("v1","SIC_RRMM_SGI_COM_0001_v001"); }
    private io.restassured.specification.RequestSpecification request(String version,String interconnection) { return given()
        .header("Authorization","Bearer rrmm-test-only").header("X-Correlation-Id","rrmm-structure-check")
        .header("X-Interconnection-Id",interconnection).header("X-Contract-Version",version); }
    private static String path(long p) { return "/api/v1/integration/rrmm/persons/"+p+"/operational-structure"; }
    private JsonNode read(long p) throws Exception { return mapper.readTree(request().get(path(p)).then().statusCode(200)
        .header("X-Correlation-Id","rrmm-structure-check").header("Cache-Control","no-store").extract().asString()); }
    private Set<UUID> companyIds(JsonNode root) { Set<UUID> out=new HashSet<>();root.path("companies").forEach(c->out.add(UUID.fromString(c.path("companyId").asText())));return out; }
    private void sql(String query,Object... args) {var q=em.createNativeQuery(query);for(int i=0;i<args.length;i++)q.setParameter(i+1,args[i]);q.executeUpdate();}
    private UUID zone() { UUID id=UUID.randomUUID();sql("insert into territory_zone(id,instance_country_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE',now(),now())",id,t,id.toString().substring(0,20));return id; }
    private UUID region(UUID zone) { UUID id=UUID.randomUUID();sql("insert into territory_region(id,instance_country_id,zone_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?4,?4,'ACTIVE',now(),now())",id,t,zone,id.toString().substring(0,20));return id; }
    private UUID company(UUID zone,UUID region) { UUID id=UUID.randomUUID();sql("insert into company(id,instance_country_id,code,name,status,zone_id,region_id,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE',?4,?5,now(),now())",id,t,id.toString().substring(0,20),zone,region);sql("insert into company_region(id,instance_country_id,company_id,region_id,created_at,updated_at) values(?1,?2,?3,?4,now(),now())",UUID.randomUUID(),t,id,region);return id; }
    private UUID client(UUID tenantId) { UUID id=UUID.randomUUID();sql("insert into client(id,instance_country_id,code,name,commercial_status,source_system,created_at,updated_at) values(?1,?2,?3,'Same client name','ACTIVE','TEST',now(),now())",id,tenantId,id.toString());return id; }
    private UUID point(UUID company,UUID client,String status,String operational) { UUID service=UUID.randomUUID(),id=UUID.randomUUID();sql("insert into service(id,instance_country_id,code,name,client_name,client_id,commercial_status,config_status,source_system,created_at,updated_at) values(?1,?2,?3,'RRMM service','Same client name',?4,'ACTIVE','TO_CONFIGURE','TEST',now(),now())",service,t,service.toString(),client);sql("insert into point(id,instance_country_id,service_id,code,name,province,city,client_name,company_id,status,operational_assignment_status,created_at,updated_at) values(?1,?2,?3,?4,'RRMM point','Guayas','Guayaquil','Same client name',?5,?6,?7,now(),now())",id,t,service,id.toString(),company,status,operational);return id; }
    private void post(UUID point,UUID tenantId) {UUID id=UUID.randomUUID();sql("insert into post(id,instance_country_id,point_id,code,name,format,fhe,tier,config_status,created_at,updated_at) values(?1,?2,?3,?4,'RRMM post','24/7',12,'II','TO_CONFIGURE',now(),now())",id,tenantId,point,id.toString());}
    private void employee(long persona,UUID company,String role,UUID tenantId) {sql("insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,persona_id,full_name,role_code,employment_status,required_change,updated_from_source_at,created_at,updated_at) values(?1,?2,?3,?4,?5,'RRMM subject',?6,'ACTIVE',false,now(),now(),now())",UUID.randomUUID(),tenantId,UUID.randomUUID(),company,persona,role);}
    private void grant(long persona,String type,UUID scope,UUID tenantId) {QuarkusTransaction.requiringNew().run(()->sql("insert into user_operational_scope(id,instance_country_id,username,persona_id,scope_type,scope_id,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,now(),now())",UUID.randomUUID(),tenantId,"rrmm-"+UUID.randomUUID(),persona,type,scope));}
}
