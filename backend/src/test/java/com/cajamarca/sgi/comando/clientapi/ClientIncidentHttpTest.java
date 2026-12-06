package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.storage.Digests;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(ClientApiHttpTest.Profile.class)
class ClientIncidentHttpTest {
    static final String ROOT = "/api/v1/client/incidents";
    @Inject EntityManager em;
    @Inject TenantContext context;
    @Inject ObjectMapper mapper;
    UUID tenant, point, category, sub;
    String subject = "incident-" + UUID.randomUUID();

    @BeforeEach void fixture() {
        tenant = context.instanceCountryId();
        point = UUID.randomUUID();
        category = UUID.randomUUID();
        sub = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            UUID client = UUID.randomUUID(), service = UUID.randomUUID(), company = UUID.randomUUID();
            String code = point.toString().substring(0, 12);
            sql("insert into company(id,instance_country_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE',now(),now())", company,tenant,code);
            sql("insert into client(id,instance_country_id,code,name,commercial_status,source_system,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE','TEST',now(),now())",client,tenant,code);
            sql("insert into service(id,instance_country_id,code,name,client_name,client_id,commercial_status,config_status,source_system,created_at,updated_at) values(?1,?2,?3,?3,?3,?4,'ACTIVE','TO_CONFIGURE','TEST',now(),now())",service,tenant,code,client);
            sql("insert into point(id,instance_country_id,service_id,code,name,province,city,client_name,company_id,status,operational_assignment_status,created_at,updated_at) values(?1,?2,?3,?4,?4,'Lima','Lima','Cliente CCC',?5,'ACTIVE','ASSIGNED',now(),now())",point,tenant,service,code,company);
            UUID post = UUID.randomUUID();
            sql("insert into post(id,instance_country_id,point_id,code,name,format,fhe,tier,config_status,created_at,updated_at) values(?1,?2,?3,?4,?4,'24/7',12,'II','TO_CONFIGURE',now(),now())",post,tenant,point,code);
            sql("""
                insert into post_operational_config(id,instance_country_id,post_id,post_type,description,ats_location_key,ats_location_label,
                    skill_attendance,skill_access_control,skill_patrol,skill_judgement,skill_tactical,skill_bearing,skill_leadership,
                    skill_customer_service,config_status,updated_by_username,latitude,longitude,created_at,updated_at)
                values(gen_random_uuid(),?1,?2,'VIG','Garita','GARITA','Garita',2,2,2,2,2,2,2,2,'CONFIGURED','test',-2.2,-79.9,now(),now())
                """,tenant,post);
            sql("insert into incident_category_catalog(id,instance_country_id,system_key,name,display_order) values(?1,?2,?3,?3,1)",category,tenant,code);
            sql("insert into incident_subcategory_catalog(id,instance_country_id,category_id,name,display_order) values(?1,?2,?3,?4,1)",sub,tenant,category,code);
            sql("insert into incident_severity_catalog(id,instance_country_id,system_key,name,display_order) values(gen_random_uuid(),?1,'MODERATE','Moderado',3) on conflict do nothing",tenant);
        });
    }

    void sql(String statement, Object... values) {
        var q = em.createNativeQuery(statement);
        for (int i=0;i<values.length;i++) q.setParameter(i+1, values[i]);
        q.executeUpdate();
    }

    Map<String,String> headers(int service) { return headers(tenant,subject,service); }

    static Map<String,String> headers(UUID tenant,String subject,int service) {
        String group = "SGI_CCC_SGI_COM_%04d".formatted(service);
        var claims = ClientApiHttpTest.serviceClaims();
        claims.put("groups", List.of(group));
        return new HashMap<>(Map.of("Authorization", ClientApiHttpTest.bearer(claims),
            "X-Interconnection-Id", group+"_v001", "X-Contract-Version","v1","X-Instance-Country-Id",tenant.toString(),
            "X-User-Subject",subject,"X-User-Scope-Type","PE","X-User-Role","PRESIDENCIA",
            "X-User-Email","CCC@example.test","X-Correlation-Id","ccc-"+UUID.randomUUID()));
    }

    ObjectNode body(int count) {
        ObjectNode b = mapper.createObjectNode().put("clientRequestId", UUID.randomUUID().toString())
            .put("pointId",point.toString()).put("categoryId",category.toString()).put("subcategoryId",sub.toString())
            .put("severity","MEDIUM").put("title","Acceso principal").put("description","Se registró una novedad.")
            .put("occurredAt", Instant.now().toString()).put("photoCount",count);
        b.putObject("location").put("latitude",-2.17).put("longitude",-79.92);
        return b;
    }

    RequestSpecification createRequest(ObjectNode b, Map<String,String> h) {
        return given().headers(h).contentType("application/json").header("Idempotency-Key",b.path("clientRequestId").asText()).body(b.toString());
    }
    Response create(ObjectNode b) { return createRequest(b,headers(16)).post(ROOT); }

    @Test void validatesAuthorizationAndInput() {
        ObjectNode b = body(0);
        var h = headers(16);
        h.put("Authorization", headers(15).get("Authorization"));
        createRequest(b,h).post(ROOT).then().statusCode(401);
        h = headers(16);
        h.put("X-Interconnection-Id",headers(15).get("X-Interconnection-Id"));
        createRequest(b,h).post(ROOT).then().statusCode(400).body("code",equalTo("UNKNOWN_INTERCONNECTION"));
        h = headers(16);
        h.put("X-User-Role","CLIENTE");
        createRequest(b,h).post(ROOT).then().statusCode(403);
        h = headers(16);
        h.remove("X-User-Email");
        createRequest(b,h).post(ROOT).then().statusCode(400).body("fields[0].field",equalTo("X-User-Email"));
        given().headers(headers(16)).contentType("application/json").body(b.toString()).post(ROOT).then().statusCode(400);
        b.put("postId",UUID.randomUUID().toString());
        create(b).then().statusCode(400).body("fields[0].field",equalTo("postId"));
        b.remove("postId");
        b.put("subcategoryId",UUID.randomUUID().toString());
        create(b).then().statusCode(400).body("fields[0].field",equalTo("subcategoryId"));
        b.put("pointId",UUID.randomUUID().toString());
        create(b).then().statusCode(404);
        b.remove("location");
        create(b).then().statusCode(400).body("fields[0].field",equalTo("location.latitude"));
    }

    @Test void invalidCoordinatesTimeAndCurrentScope() {
        ObjectNode b=body(0);
        ObjectNode loc=b.withObject("/location");
        loc.put("latitude",95);
        create(b).then().statusCode(400).body("fields[0].field",equalTo("location.latitude"));
        loc.put("latitude",0).put("longitude",0);
        create(b).then().statusCode(400);
        loc.put("latitude",-2.17).put("longitude",-79.92).put("accuracyM",10001);
        create(b).then().statusCode(400).body("fields[0].field",equalTo("location.accuracyM"));
        loc.remove("accuracyM");
        b.put("occurredAt",Instant.now().minusSeconds(8*86400).toString());
        create(b).then().statusCode(400).body("fields[0].field",equalTo("occurredAt"));
        b.put("occurredAt",Instant.now().plusSeconds(361).toString());
        create(b).then().statusCode(400);
        b.put("occurredAt",Instant.now().toString());
        long persona=ClientApiHttpTest.PERSONA.incrementAndGet();
        QuarkusTransaction.requiringNew().run(() -> sql("""
            insert into user_operational_scope(id,instance_country_id,username,persona_id,scope_type,scope_id,created_at,updated_at)
            values(gen_random_uuid(),?1,'territorial',?2,'COMPANY',?3,now(),now())
            """,tenant,persona,UUID.randomUUID()));
        var h=headers(16);
        h.put("X-User-Role","COORDINADOR_COMPANIA");
        h.put("X-User-Persona-Id",String.valueOf(persona));
        createRequest(b,h).post(ROOT).then().statusCode(404);
    }

    @Test void concurrentCreateReturnsOneReceiptAndTracksOnlyItsAuthor() throws Exception {
        given().headers(headers(15)).get(ROOT+"/catalog").then().statusCode(200).body("severities.reportSeverity",hasItem("MEDIUM"));
        ObjectNode b=body(0);
        var a=CompletableFuture.supplyAsync(() -> create(b));
        Response second=create(b), first=a.join();
        assertEquals(Set.of(200,201),Set.of(first.statusCode(),second.statusCode()));
        assertEquals(mapper.readTree(first.asString()),mapper.readTree(second.asString()));
        first.then().body("location.flag", equalTo("OUT_OF_RADIUS"), "location.latitude", equalTo(-2.17f));
        String key=b.path("clientRequestId").asText(), id=first.path("id");
        String viewer="review-"+UUID.randomUUID(), password=UUID.randomUUID().toString();
        QuarkusTransaction.requiringNew().run(() -> {
            sql("""
                insert into app_user(id,instance_country_id,username,display_name,password_hash,roles)
                values(gen_random_uuid(),?1,?2,?2,?3,'COORDINADOR_COMPANIA')
                """,tenant,viewer,io.quarkus.elytron.security.common.BcryptUtil.bcryptHash(password));
            sql("""
                insert into user_operational_scope(id,instance_country_id,username,scope_type,scope_id,created_at,updated_at)
                select gen_random_uuid(),instance_country_id,?1,'COMPANY',company_id,now(),now() from point where id=?2
                """,viewer,point);
        });
        given().auth().preemptive().basic(viewer,password).get("/api/operational-reports").then().statusCode(200)
            .body("[0].reportId",equalTo(id),"[0].latitude",equalTo(-2.17f),"[0].locationFlag",equalTo("OUT_OF_RADIUS"),
                "[0].username",equalTo("ccc@example.test"));
        String path=ROOT+"/requests/"+key;
        given().headers(headers(18)).get(path).then().statusCode(200).body("status",equalTo("CONFIRMED"),"photoStatus",equalTo("NONE"));
        given().headers(headers(18)).get(ROOT+"/requests?page=0&size=1").then().body("total",equalTo(1),"items[0].id",equalTo(id));
        b.withObject("/location").put("latitude",-2.19);
        create(b).then().statusCode(409).body("code",equalTo("IDEMPOTENCY_CONFLICT"));
        subject="another-"+UUID.randomUUID();
        given().headers(headers(18)).get(path).then().statusCode(404);
        given().headers(headers(18)).get(ROOT+"/requests").then().body("total",equalTo(0));
        create(b).then().statusCode(404);
    }

    Response photo(String id, ObjectNode meta, byte[] bytes, String type) {
        return given().headers(headers(17)).multiPart("metadata",meta.toString())
            .multiPart("file","photo",bytes,type).post(ROOT+"/"+id+"/photo");
    }

    @Test void photoRetriesIsolationAndVisibilityAfterApproval() throws Exception {
        ObjectNode b=body(1);
        Response created=create(b);
        created.then().statusCode(201).body("photoStatus",equalTo("MISSING"));
        String id=created.path("id"), key=b.path("clientRequestId").asText();
        byte[] png=ClientApiHttpTest.PNG;
        ObjectNode meta=mapper.createObjectNode().put("clientEvidenceId",UUID.randomUUID().toString())
            .put("capturedAt",Instant.now().toString()).put("sha256","0".repeat(64));
        photo(id,meta,png,"image/png").then().statusCode(400).body("code",equalTo("CHECKSUM_MISMATCH"));
        meta.put("sha256",Digests.sha256Hex(png));
        photo(id,meta,png,"application/pdf").then().statusCode(415);
        photo(id,meta,new byte[5242881],"image/png").then().statusCode(413);
        String owner=subject;
        subject="another-"+UUID.randomUUID();
        photo(id,meta,png,"image/png").then().statusCode(404);
        subject=owner;
        Response uploaded=photo(id,meta,png,"image/png");
        uploaded.then().statusCode(201).body("flags",hasItem("GALLERY"));
        String evidence=uploaded.path("evidenceId");
        photo(id,meta,png,"image/png").then().statusCode(200).body("status",equalTo("ALREADY_STORED"));
        byte[] changed = Arrays.copyOf(png,png.length+1);
        meta.put("sha256",Digests.sha256Hex(changed));
        photo(id,meta,changed,"image/png").then().statusCode(409).body("code",equalTo("IDEMPOTENCY_CONFLICT"));
        meta.put("sha256",Digests.sha256Hex(png));
        meta.put("clientEvidenceId",UUID.randomUUID().toString());
        photo(id,meta,png,"image/png").then().statusCode(409).body("code",equalTo("PHOTO_LIMIT"));
        String tracking=ROOT+"/requests/"+key, media="/api/v1/client/evidence/"+evidence+"/url";
        given().headers(headers(18)).get(tracking).then().body("photoUrl",containsString(evidence),"photoStatus",equalTo("STORED"));
        String feed="/api/v1/client/operational-items?pointId="+point;
        given().headers(headers(1)).get(feed).then().statusCode(200).body("items",empty());
        given().headers(headers(8)).get(media).then().statusCode(404);
        QuarkusTransaction.requiringNew().run(() -> sql("update operator_operational_report set status='APPROVED' where id=?1",UUID.fromString(id)));
        given().headers(headers(1)).get(feed).then().statusCode(200).body("items[0].reporter.source",equalTo("SGI_CCC"));
        given().headers(headers(8)).get(media).then().statusCode(200);
        given().headers(headers(18)).get(tracking).then().body("status",equalTo("APPROVED"));
        photo(id,meta,png,"image/png").then().statusCode(409).body("code",equalTo("REPORT_CLOSED"));
        assertEquals(mapper.readTree(created.asString()),mapper.readTree(create(b).asString()));
    }
}
