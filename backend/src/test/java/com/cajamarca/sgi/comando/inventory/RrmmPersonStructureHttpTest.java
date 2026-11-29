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
            "quarkus.scheduler.enabled","false","sgi.rrmm.inbound.credential-ref","rrmm-structure-test",
            "sgi.socket.source","SGI_COM","sgi.socket.event","rrmm-test"); }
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

    @Test void dependentCombosReturnOnlyTheirOwnLevelAndMatchTheNestedStructure() throws Exception {
        grant(person,"COMPANY",a,t);
        String base=personPath(person);
        JsonNode companies=comboRead(base+"/companies");
        assertEquals(1,companies.path("items").size());
        assertEquals(a.toString(),companies.path("items").get(0).path("companyId").asText());
        assertFalse(companies.path("items").get(0).has("clients"),"A combo must not fetch the complete tree");
        JsonNode clients=comboRead(clientsPath(person,a));assertEquals(2,clients.path("items").size());
        assertFalse(clients.path("items").get(0).has("points"));
        JsonNode points=comboRead(pointsPath(person,a,client1));assertEquals(2,points.path("items").size());
        assertFalse(points.path("items").get(0).has("posts"));
        JsonNode posts=comboRead(postsPath(person,a,client1,point1));assertEquals(2,posts.path("items").size());
        assertTrue(comboRead(postsPath(person,a,client1,point2)).path("items").isEmpty());
        assertEquals(read(person).path("companies").get(0).path("clients").size(),clients.path("items").size());
        // A selected client is confined to its selected company, even when both companies are visible.
        grant(person,"COMPANY",b,t);
        assertEquals(1,comboRead(pointsPath(person,b,client1)).path("items").size());
        comboCall(postsPath(person,b,client1,point1)).statusCode(404);
        comboCall(pointsPath(person,b,client2)).statusCode(404);
    }

    @Test void everyComboRechecksScopeAndRejectsForeignParentsAndRevokedAccess() throws Exception {
        grant(person,"COMPANY",a,t);
        List<String> paths=List.of(personPath(person)+"/companies",clientsPath(person,a),pointsPath(person,a,client1),postsPath(person,a,client1,point1));
        for(String path:paths) {
            given().get(path).then().statusCode(401);
            request("v2",comboId(path)).get(path).then().statusCode(400);
            comboCall(path.replace("/persons/"+person+"/","/persons/0/")).statusCode(400);
            comboCall(path.replace("/persons/"+person+"/","/persons/"+Long.MAX_VALUE+"/")).statusCode(404);
        }
        comboCall(clientsPath(person,c)).statusCode(404);
        comboCall(pointsPath(person,c,client1)).statusCode(404);
        comboCall(postsPath(person,c,client1,point1)).statusCode(404);
        comboCall(pointsPath(person,a,UUID.randomUUID())).statusCode(404);
        comboCall(postsPath(person,a,client2,point1)).statusCode(404);
        UUID inactive=QuarkusTransaction.requiringNew().call(()->point(a,client1,"INACTIVE","ASSIGNED"));
        comboCall(postsPath(person,a,client1,inactive)).statusCode(404);
        UUID foreign=QuarkusTransaction.requiringNew().call(()-> {
            UUID id=company(z1,r1);sql("update company set instance_country_id=?1 where id=?2",UUID.randomUUID(),id);return id;
        });
        comboCall(clientsPath(person,foreign)).statusCode(404);
        QuarkusTransaction.requiringNew().run(()->sql("delete from user_operational_scope where instance_country_id=?1 and persona_id=?2",t,person));
        assertTrue(comboRead(personPath(person)+"/companies").path("items").isEmpty());
        for(String path:paths.subList(1,paths.size())) comboCall(path).statusCode(404);
    }

    @Test void independentConnectionsAcceptOnlyTheirOwnReferenceOrVersionedId() {
        grant(person,"COMPANY",a,t);
        List<String> paths=List.of(personPath(person)+"/companies",clientsPath(person,a),pointsPath(person,a,client1),postsPath(person,a,client1,point1));
        List<String> ids=paths.stream().map(RrmmPersonStructureHttpTest::comboId).toList();
        for(String path:paths) {
            String expected=comboId(path);
            request("v1",expected).get(path).then().statusCode(200);
            request("v1",expected.replaceFirst("_v[0-9]+$","")).get(path).then().statusCode(200);
            request("v1","SIC_RRMM_SGI_COM_0001_v001").get(path).then().statusCode(400);
            for(String other:ids) if(!other.equals(expected)) {
                request("v1",other).get(path).then().statusCode(400);
                request("v1",other.replaceFirst("_v[0-9]+$","")).get(path).then().statusCode(400);
            }
        }
        request("v1",ids.getFirst()).get(path(person)).then().statusCode(400);
        request("v1",ids.getFirst()).get("/api/v1/integration/rrmm/companies/"+a+"/points").then().statusCode(400);
        request("v1",ids.get(3)).get("/api/v1/integration/rrmm/points/"+point1+"/posts").then().statusCode(400);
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
        assertTrue(comboRead(personPath(person)+"/companies").path("items").isEmpty());
        comboCall(clientsPath(person,a)).statusCode(404);
    }

    private io.restassured.specification.RequestSpecification request() { return request("v1","SIC_RRMM_SGI_COM_0001_v001"); }
    private io.restassured.specification.RequestSpecification request(String version,String interconnection) { return given()
        .header("Authorization","Bearer rrmm-test-only").header("X-Correlation-Id","rrmm-structure-check")
        .header("X-Interconnection-Id",interconnection).header("X-Contract-Version",version); }
    private static String path(long p) { return "/api/v1/integration/rrmm/persons/"+p+"/operational-structure"; }
    private static String comboId(String path) {
        String number=path.endsWith("/companies")?"0002":path.endsWith("/clients")?"0003":path.endsWith("/points")?"0004":path.endsWith("/posts")?"0005":null;
        if(number==null) throw new IllegalArgumentException("Not a person combo route: "+path);
        return "SIC_RRMM_SGI_COM_"+number+"_v001";
    }
    private io.restassured.response.ValidatableResponse comboCall(String path) { return request("v1",comboId(path)).get(path).then(); }
    private static String personPath(long p) { return "/api/v1/integration/rrmm/persons/"+p; }
    private static String clientsPath(long p,UUID company) { return personPath(p)+"/companies/"+company+"/clients"; }
    private static String pointsPath(long p,UUID company,UUID client) { return clientsPath(p,company)+"/"+client+"/points"; }
    private static String postsPath(long p,UUID company,UUID client,UUID point) { return pointsPath(p,company,client)+"/"+point+"/posts"; }
    private JsonNode comboRead(String path) throws Exception { return mapper.readTree(request("v1",comboId(path)).get(path).then().statusCode(200)
        .header("Cache-Control","no-store").header("X-Correlation-Id","rrmm-structure-check").extract().asString()); }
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
