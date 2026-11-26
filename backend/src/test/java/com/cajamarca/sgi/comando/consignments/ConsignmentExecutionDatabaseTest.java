package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ConsignmentExecutionDatabaseTest {
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    final UUID tenant=UUID.randomUUID(),company=UUID.randomUUID(),otherCompany=UUID.randomUUID();
    final UUID point=UUID.randomUUID(),post=UUID.randomUUID(),employee=UUID.randomUUID();
    final UUID protocol=UUID.randomUUID(),consignment=UUID.randomUUID(),assignment=UUID.randomUUID(),shift=UUID.randomUUID();
    final UUID plan=UUID.randomUUID(),patrol=UUID.randomUUID();

    ConsignmentExecutionResource resource(Set<UUID> companies){
        var resource=new ConsignmentExecutionResource();resource.em=em;resource.mapper=mapper;
        resource.tenant=new TenantContext(){@Override public UUID instanceCountryId(){return tenant;}};
        resource.scope=new OperationalScopeService(){@Override public Set<UUID> allowedCompanyIdsForCompanyRoles(){return companies;}};
        return resource;
    }
    ConsignmentExecutionResource.Filters filters(){
        var f=new ConsignmentExecutionResource.Filters();f.dateFrom="2026-11-25";f.dateTo="2026-11-25";return f;
    }
    void sql(String sql,Object... args){
        var q=em.createNativeQuery(sql);for(int i=0;i<args.length;i++)q.setParameter(i+1,args[i]);q.executeUpdate();
    }
    void fixtures(){
        // Isolated tables shadow the real schema. No production or shared fixture rows are modified.
        for(String table:List.of("operator_consignment_review_request","consignment_compliance","consignment","consignment_protocol",
            "operational_assignment","shift_occurrence","post","point","company","employee_operational_snapshot",
            "operator_relief_submission","relief_event","operator_relief_evidence","operator_post_closure",
            "patrol_execution","patrol_plan","patrol_definition","patrol_protocol","patrol_checkpoint_execution","task_execution","patrol_checkpoint"))
            sql("create temp table "+table+" on commit drop as select * from public."+table+" with no data");
        try{
            String migration=Files.readString(Path.of("src/main/resources/db/migration/V187__consignment_execution_inbox.sql"));
            String view=migration.substring(migration.indexOf("CREATE VIEW"),migration.indexOf(";"));
            sql(view.replace("CREATE VIEW","CREATE TEMP VIEW"));
        }catch(java.io.IOException e){throw new RuntimeException(e);}
        sql("insert into company(id,instance_country_id,name,code) values (?1,?2,'Visible','VIS'),(?3,?2,'Oculta','HID')",company,tenant,otherCompany);
        sql("insert into point(id,instance_country_id,company_id,name,client_name,city) values (?1,?2,?3,'Punto','Cliente','Guayaquil')",point,tenant,company);
        sql("insert into post(id,instance_country_id,point_id,name) values (?1,?2,?3,'Puesto')",post,tenant,point);
        sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?2,'Agente')",employee,tenant);
        sql("insert into shift_occurrence(id,instance_country_id,post_id) values (?1,?2,?3)",shift,tenant,post);
        sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id) values (?1,?2,?3)",assignment,tenant,shift);
        sql("insert into consignment_protocol(id,instance_country_id,code,name) values (?1,?2,'CP','Protocolo')",protocol,tenant);
        sql("insert into consignment(id,instance_country_id,code,title,instruction,priority) values (?1,?2,'CNS','Consigna','Instrucción','HIGH')",consignment,tenant);
        sql("""
            insert into consignment_compliance(id,instance_country_id,protocol_id,consignment_id,assignment_id,employee_id,username,result,executed_at,confirmed_at,photo_count)
            values (?1,?2,?3,?4,?5,?6,'agente','CUMPLIDA','2026-11-25 23:59:59-05','2026-11-27 12:00-05',0)
            """,UUID.randomUUID(),tenant,protocol,consignment,assignment,employee);
        sql("""
            insert into operator_consignment_review_request(id,instance_country_id,post_id,point_id,title,instruction,username,priority,submitted_at,schedule,status,scope)
            values (?1,?2,?3,?4,'Propuesta','Texto','agente','Normal','2026-11-25 12:00-05','Todo el tiempo','PENDING','Punto')
            """,UUID.randomUUID(),tenant,post,point);
        sql("insert into operator_post_closure(id,instance_country_id,post_id,employee_id,confirmed_at) values (?1,?2,?3,?4,'2026-11-25 00:00-05')",UUID.randomUUID(),tenant,post,employee);
        sql("insert into patrol_protocol(id,instance_country_id,code,name) values (?1,?2,'PP','Patrullas')",protocol,tenant);
        sql("insert into patrol_definition(id,instance_country_id,protocol_id,code,name) values (?1,?2,?3,'PAT','Patrulla')",patrol,tenant,protocol);
        sql("insert into patrol_plan(id,instance_country_id,patrol_definition_id,post_id) values (?1,?2,?3,?4)",plan,tenant,patrol,post);
        sql("insert into patrol_execution(id,instance_country_id,patrol_plan_id,employee_id,started_at,result) values (?1,?2,?3,?4,'2026-11-24 23:59:59-05','EN_CURSO')",UUID.randomUUID(),tenant,plan,employee);
        sql("insert into patrol_execution(id,instance_country_id,patrol_plan_id,employee_id,started_at,result) values (?1,?2,?3,?4,'2026-11-25 12:00-05','EN_CURSO')",UUID.randomUUID(),tenant,plan,employee);
        sql("""
            insert into relief_event(id,instance_country_id,post_id,executed_at)
            select md5('relief-'||n)::uuid,?1,?2,'2026-11-25 12:00-05'::timestamptz from generate_series(1,560) n
            """,tenant,post);
        sql("""
            insert into operator_relief_submission(id,instance_country_id,employee_id,received_at,username,context_json)
            select id,instance_country_id,?1,'2026-11-26 12:00-05'::timestamptz,'agente','{}' from relief_event
            """,employee);
    }

    @Test void paginatesAllSourcesCountsExportsAndUsesPrimaryDate(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            assertEquals(564,r.list(f,0,100).path("total").asInt());
            Set<String> ids=new HashSet<>();
            for(int page=0;page<6;page++){
                var result=r.list(f,page,100);assertEquals(564,result.path("total").asInt());
                for(var item:result.path("items"))assertTrue(ids.add(item.path("source").asText()+item.path("data").path(item.path("source").asText().equals("RELIEF")?"reliefId":"id").asText()));
            }
            assertEquals(564,ids.size());assertEquals(564,r.export(f,0,10000).size());
            Set<String> sources=new HashSet<>();for(var item:r.export(f,0,10000))sources.add(item.path("source").asText());
            assertEquals(Set.of("RELIEF","CLOSURE","COMPLIANCE","REVIEW","PATROL"),sources);
            var exported=r.export(f,0,10000);var firstPage=r.list(f,0,100).path("items");
            for(int i=0;i<100;i++)assertEquals(exported.get(i),firstPage.get(i));
        });
    }

    @Test void summaryIgnoresTableDatesAndFiltersAndScopeIsAppliedBeforeCounting(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            assertEquals(2,r.summary(null,null).path("metrics").path("patrolRunning").asInt());
            assertEquals(1,r.summary(null,null).path("metrics").path("adhocActive").asInt());
            assertEquals(1,r.summary(null,null).path("postsWithRecords").asInt());
            f.type="PATROL";assertEquals(1,r.list(f,0,20).path("total").asInt());
            f.type="ALL";f.query="VISIBLE";assertEquals(564,r.list(f,0,20).path("total").asInt());
            f.query="%";assertEquals(0,r.list(f,0,20).path("total").asInt());
            f.query="";f.company="Oculta";assertEquals(0,r.list(f,0,20).path("total").asInt());
            assertEquals(0,resource(Set.of(otherCompany)).list(filters(),0,20).path("total").asInt());
            var first=r.list(filters(),0,20).path("items").get(0).path("data").path("id").asText();
            assertEquals("COMPLIANCE",r.detail("protocol-compliance-"+first).path("source").asText());
            assertThrows(NotFoundException.class,()->resource(Set.of(otherCompany)).detail("protocol-compliance-"+first));
            assertEquals(564,r.list(filters(),99,20).path("total").asInt());
            assertEquals(0,r.list(filters(),99,20).path("items").size());
        });
    }

    @Test void validatesDatesEnumsAndPageAndReturnsEmptyWithoutScope(){
        var r=resource(Set.of());var f=filters();
        assertTrue(r.list(f,0,20).path("items").isEmpty());assertTrue(r.export(f,0,10000).isEmpty());
        assertThrows(BadRequestException.class,()->r.list(f,-1,20));assertThrows(BadRequestException.class,()->r.list(f,0,101));
        f.dateFrom="2026-11-26";assertThrows(BadRequestException.class,()->r.list(f,0,20));
        f.dateFrom="2025-11-24";assertThrows(BadRequestException.class,()->r.list(f,0,20));
        f.dateFrom="2025-11-25";assertEquals(Instant.parse("2025-11-25T05:00:00Z"),ConsignmentExecutionResource.predicate(f).parameters().get("from"));
        f.type="UNKNOWN";assertThrows(BadRequestException.class,()->r.list(f,0,20));
        f.type="ALL";f.dateFrom=null;assertThrows(BadRequestException.class,()->r.list(f,0,20));
    }

    @Test void fallsBackToReceiptAndConfirmationOnlyWhenExecutionIsMissing(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            sql("update relief_event set executed_at=null");
            assertEquals(4,r.list(f,0,20).path("total").asInt());
            sql("update consignment_compliance set executed_at=null");
            assertEquals(3,r.list(f,0,20).path("total").asInt());
            sql("update consignment_compliance set confirmed_at='2026-11-25 12:00-05'");
            assertEquals(4,r.list(f,0,20).path("total").asInt());
            f.dateFrom="2026-11-26";f.dateTo=f.dateFrom;
            assertEquals(560,r.list(f,0,20).path("total").asInt());
        });
    }

    @Test void httpContractRequiresInboxRoleAndValidatesInput(){
        String path="/api/consignments/executions";
        String admin="cns-admin-"+UUID.randomUUID(),client="cns-client-"+UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()->{
            String password=io.quarkus.elytron.security.common.BcryptUtil.bcryptHash(com.cajamarca.sgi.comando.operator.OperatorFixtures.PASSWORD);
            for(String user:List.of(admin,client))sql("""
                insert into app_user(id,username,password_hash,roles,display_name,instance_country_id,active)
                values (?1,?2,?3,?4,'Prueba Consignas',?5,true)
                """,UUID.randomUUID(),user,password,user.equals(admin)?"PRESIDENTE":"CLIENTE",tenant);
        });
        try{
        given().get(path).then().statusCode(401);
        as(client).get(path+"/summary").then().statusCode(403);
        as(admin).get(path).then().statusCode(400);
        as(admin).get(path+"?dateFrom=2026-11-25&dateTo=2026-11-25&size=1").then().statusCode(200)
            .body("page",is(0)).body("size",is(1)).body("total",greaterThanOrEqualTo(0)).body("items.size()",lessThanOrEqualTo(1));
        as(admin).get(path+"/summary").then().statusCode(200)
            .body("postsWithRecords",greaterThanOrEqualTo(0)).body("metrics.patrolRunning",greaterThanOrEqualTo(0));
        as(admin).get(path+"/export?dateFrom=2026-11-25&dateTo=2026-11-25&company=__absent_test_company__")
            .then().statusCode(200).body("size()",is(0));
        as(admin).get(path+"/item/absent-id").then().statusCode(404);
        }finally{QuarkusTransaction.requiringNew().run(()->sql("delete from app_user where username in (?1,?2)",admin,client));}
    }
}
