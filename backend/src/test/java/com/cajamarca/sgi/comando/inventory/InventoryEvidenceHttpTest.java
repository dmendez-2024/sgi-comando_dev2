package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.cajamarca.sgi.comando.operator.OperatorFixtures;
import com.cajamarca.sgi.comando.storage.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.*;

@QuarkusTest @TestProfile(InventoryEvidenceHttpTest.Profile.class)
class InventoryEvidenceHttpTest {
    public static class Profile implements QuarkusTestProfile {
        @Override public Map<String,String> getConfigOverrides(){return Map.of("quarkus.scheduler.enabled","false","quarkus.http.host","0.0.0.0");}
    }
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject StorageService storage;
    @Inject InventoryEvidenceUrls urls;
    @Inject ObjectMapper mapper;
    static final Path JPG=Path.of("src/test/resources/fixtures/sample.jpg");
    UUID assignment,asset;

    @BeforeEach void setup() {
        // Seed the fixture's company, operational post and employee on an empty migrated database too.
        QuarkusTransaction.requiringNew().run(()-> {
            em.createNativeQuery("""
                insert into company(id,instance_country_id,code,name,status,created_at,updated_at)
                values('20000000-0000-0000-0000-000000000001',:t,'URL-COMPANY','URL test company','ACTIVE',now(),now())
                on conflict(id) do nothing
                """).setParameter("t",tenant.instanceCountryId()).executeUpdate();
            em.createNativeQuery("""
                insert into point(id,instance_country_id,service_id,code,name,province,city,client_name,company_id,
                  operational_assignment_status,status,created_at,updated_at)
                select '94000000-0000-0000-0000-000000000002',:t,service_id,'URL-POINT','URL test point','Guayas','Guayaquil',
                  'URL test','20000000-0000-0000-0000-000000000001','ASSIGNED','ACTIVE',now(),now() from point limit 1
                on conflict(id) do nothing
                """).setParameter("t",tenant.instanceCountryId()).executeUpdate();
            em.createNativeQuery("""
                insert into post(id,instance_country_id,point_id,code,name,format,fhe,tier,config_status,created_at,updated_at)
                values(:post,:t,'94000000-0000-0000-0000-000000000002','URL-POST','URL test post','24/7',12,'II','TO_CONFIGURE',now(),now())
                on conflict(id) do nothing
                """).setParameter("post",OperatorFixtures.POST_GGTT01).setParameter("t",tenant.instanceCountryId()).executeUpdate();
            em.createNativeQuery("""
                insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,persona_id,full_name,
                  role_code,employment_status,required_change,updated_from_source_at,created_at,updated_at)
                select gen_random_uuid(),:t,gen_random_uuid(),'20000000-0000-0000-0000-000000000001',:persona,
                  'URL test agent','AGENTE','ACTIVE',false,now(),now(),now()
                where not exists(select 1 from employee_operational_snapshot where instance_country_id=:t and persona_id=:persona)
                """).setParameter("t",tenant.instanceCountryId()).setParameter("persona",OperatorFixtures.AGENT_PERSONA_ID).executeUpdate();
        });
        assignment=OperatorFixtures.ensureAgentAssignment(em);asset=UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()->em.createNativeQuery("""
            insert into inventory_expected_asset(id,instance_country_id,post_id,asset_id,code,description,expected_condition,
              assignment_status,critical,source_version,source_payload,active,fetched_at,created_at,updated_at)
            values(:id,:t,:post,:asset,:code,'URL test','UNKNOWN','ASSIGNED',false,'url-test','{}',true,now(),now(),now())
            """).setParameter("id",UUID.randomUUID()).setParameter("t",tenant.instanceCountryId())
            .setParameter("post",OperatorFixtures.POST_GGTT01).setParameter("asset",asset)
            .setParameter("code","ACT-URL-"+asset).executeUpdate());
    }

    @Test void uploadPersistsAndReturnsUrlBeforeAnyReliefAndAnonymousUrlReadsTheExactImage() throws Exception {
        UUID event=UUID.randomUUID(),client=UUID.randomUUID();
        var meta=mapper.createObjectNode().put("uploadBatchId",UUID.randomUUID().toString()).put("eventId",event.toString())
            .put("assignmentId",assignment.toString()).put("targetType","INVENTORY_ASSET").put("targetId",asset.toString());
        meta.putArray("items").addObject().put("clientEvidenceId",client.toString()).put("capturedAt",Instant.now().toString())
            .put("source","CAMERA").put("sha256",Digests.sha256Hex(Files.readAllBytes(JPG)));
        var response=OperatorFixtures.as("agente").multiPart("metadata",meta.toString())
            .multiPart("files",client+".jpg",Files.readAllBytes(JPG),"image/jpeg").post("/api/v1/operator/evidences")
            .then().statusCode(200).body("results[0].status",is("STORED")).extract().response();
        String url=response.path("results[0].photoUrl");
        String photoId=response.path("results[0].evidenceId");
        String photoPath=InventoryEvidenceUrls.PHOTO_PATH+photoId+"/photo";
        String[] saved=QuarkusTransaction.requiringNew().call(()-> {
            Object[] row=(Object[])em.createNativeQuery("select object_key,photo_url from evidence_object where client_evidence_id=:client")
                .setParameter("client",client).getSingleResult();
            Number reports=(Number)em.createNativeQuery("select count(*) from inventory_report where relief_event_id=:event").setParameter("event",event).getSingleResult();
            assertEquals(0,reports.intValue(),"Saving a URL must not depend on a relief or RRMM report");
            return new String[]{row[0].toString(),row[1].toString()};
        });
        assertEquals(url,saved[1]);assertEquals("https://sgi.example/test"+photoPath,url);
        assertFalse(url.contains("/evidence/"));
        byte[] bytes=given().get(photoPath).then().statusCode(200).contentType("image/jpeg")
            .header("Cache-Control","no-store").extract().asByteArray();
        assertArrayEquals(Files.readAllBytes(JPG),bytes);
        assertArrayEquals(bytes,given().get("/"+saved[0]).then().statusCode(200).extract().asByteArray());
        String proxy=System.getenv("SGI_TEST_PHOTO_PROXY_URL");
        if (proxy!=null) assertArrayEquals(bytes,given().baseUri(proxy).port(80).get(photoPath).then().statusCode(200).contentType("image/jpeg").extract().asByteArray());
        // An older saved URL is upgraded on an idempotent retry, while its object-key route still reads the same file.
        QuarkusTransaction.requiringNew().run(()->em.createNativeQuery("update evidence_object set photo_url=:url where client_evidence_id=:client")
            .setParameter("url","https://sgi.example/test/"+saved[0]).setParameter("client",client).executeUpdate());
        OperatorFixtures.as("agente").multiPart("metadata",meta.toString())
            .multiPart("files",client+".jpg",Files.readAllBytes(JPG),"image/jpeg").post("/api/v1/operator/evidences")
            .then().statusCode(200).body("results[0].status",is("ALREADY_STORED")).body("results[0].photoUrl",is(url));
        given().get(InventoryEvidenceUrls.PHOTO_PATH+UUID.randomUUID()+"/photo").then().statusCode(404);
    }

    @Test void doesNotExposeOtherEvidenceTypesOrAnotherTenantsImage() throws Exception {
        for (boolean otherTenant:new boolean[]{false,true}) {
            UUID event=UUID.randomUUID(),id=UUID.randomUUID();
            String key="evidence/2026/11/"+event+"/"+id+".jpg";
            byte[] bytes=Files.readAllBytes(JPG);storage.put(storage.evidenceBucket(),key,bytes,"image/jpeg");
            QuarkusTransaction.requiringNew().run(()-> {
                EvidenceObject e=new EvidenceObject();e.id=id;e.instanceCountryId=otherTenant?UUID.randomUUID():tenant.instanceCountryId();
                e.clientEvidenceId=UUID.randomUUID();e.uploadBatchId=UUID.randomUUID();e.eventId=event;e.assignmentId=assignment;
                e.employeeId=UUID.randomUUID();e.username="url-test";e.targetType=otherTenant?"INVENTORY_ASSET":"PATROL_CHECKPOINT";
                e.targetId=asset;e.bucket=storage.evidenceBucket();e.objectKey=key;e.photoUrl="https://sgi.example/test/"+key;
                e.contentType="image/jpeg";e.sizeBytes=bytes.length;e.sha256=Digests.sha256Hex(bytes);e.capturedAt=Instant.now();
                e.source="CAMERA";e.status="STORED";e.receivedAt=Instant.now();e.persist();
            });
            given().get("/"+key).then().statusCode(404);
            given().get(InventoryEvidenceUrls.PHOTO_PATH+id+"/photo").then().statusCode(404);
        }
    }
}
