package com.cajamarca.sgi.comando.lpr;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.TestIdentTokenVerifier;
import com.cajamarca.sgi.comando.storage.Digests;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/** LPR_SGI_COM_0001_v001 de punta a punta: token de IDENT, rol, validación, guardado en PostgreSQL y MinIO, repeticiones. */
@QuarkusTest
@TestProfile(LprReadingHttpTest.Profile.class)
class LprReadingHttpTest {
    /** IDENT encendido para la web: el proveedor entra con un token de SGI_COM. */
    public static class Profile implements QuarkusTestProfile {
        @Override public Map<String, String> getConfigOverrides() {
            return Map.of("quarkus.scheduler.enabled", "false", "sgi.ident.enabled", "true");
        }
    }

    static final String PATH = "/api/v1/integrations/lpr/readings";
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject StorageService storage;

    private String token(String role, UUID pe) {
        return token(role, pe, Instant.now().plus(Duration.ofMinutes(10)));
    }

    private String token(String role, UUID pe, Instant expires) {
        Map<String, Object> c = new HashMap<>();
        c.put("aud", "SGI_COM");
        c.put("exp", expires.getEpochSecond());
        c.put("sub", "lpr-" + UUID.randomUUID());
        c.put("email", "proveedor.lpr@cajamarca.test");
        c.put("groups", List.of(role));
        c.put("active_instance_country_id", pe.toString());
        return "Bearer " + TestIdentTokenVerifier.token(c);
    }

    private ObjectNode reading() throws Exception {
        ObjectNode b = LprReadingParserTest.example();
        String now = Instant.now().toString();
        b.put("id", "it" + UUID.randomUUID().toString().replace("-", "").substring(0, 18));
        b.put("detected", now);
        b.withObject("/bbox_list/car_metadata").put("time_detection", now);
        b.withObject("/bbox_list/license_plate").put("time_detection", now);
        return b;
    }

    private io.restassured.response.Response post(String auth, ObjectNode body, String key) {
        var r = given().contentType("application/json").body(body.toString());
        if (auth != null) r.header("Authorization", auth);
        if (key != null) r.header("Idempotency-Key", key);
        return r.when().post(PATH);
    }

    @Test
    void storesOnceAndRejectsReusedIdWithOtherData() throws Exception {
        String auth = token("CLIENTE", tenant.instanceCountryId());
        ObjectNode body = reading();
        String id = body.get("id").asText();

        post(auth, body, id).then().statusCode(201)
                .header("X-Contract-Version", "v1").header("X-Correlation-Id", notNullValue())
                .body("status", is("STORED")).body("readingId", is(id));
        post(auth, body, id).then().statusCode(200).body("status", is("DUPLICATE"));

        ObjectNode changed = body.deepCopy();
        changed.put("car_color", "white");
        post(auth, changed, id).then().statusCode(409).body("code", is("READING_ID_CONFLICT"));

        Object[] row = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
                select license_plate, camera_id, image_bucket, image_key, image_sha256, plate_image_key, sender_email,
                       cast(bbox_plate as text), direction, source_created_at, point_id
                from lpr_reading where reading_id = :id""").setParameter("id", id).getSingleResult());
        assertEquals("PCX4821", row[0]);
        assertEquals(212L, ((Number) row[1]).longValue());
        assertEquals("proveedor.lpr@cajamarca.test", row[6]);
        assertTrue(row[7].toString().contains("842"));
        assertEquals(3, ((Number) row[8]).intValue());
        assertNotNull(row[9]);
        assertNull(row[10]);
        byte[] stored = storage.read(row[2].toString(), row[3].toString());
        assertEquals(Digests.sha256Hex(Base64.getDecoder().decode(body.get("image_base64").asText())), row[4].toString().trim());
        assertEquals(row[4].toString().trim(), Digests.sha256Hex(stored));
        assertTrue(storage.exists(row[2].toString(), row[5].toString()));
        assertEquals(1L, ((Number) QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
                "select count(*) from lpr_reading where reading_id = :id").setParameter("id", id).getSingleResult())).longValue());
    }

    @Test
    void storesReadingWithOnlyRequiredFields() throws Exception {
        ObjectNode body = reading();
        body.put("direction", "");
        for (String f : List.of("created", "updated", "event_type", "object_detection", "tracker_id", "pod_name", "camera_label",
                "camera_external_id", "camera_group_id", "camera_group_external_id", "client_id", "client_external_id", "vehicle_type",
                "car_type", "car_color", "car_brand", "car_model", "direction_label", "bbox_list", "occlusion", "occlusion_plate", "count_oclusion"))
            body.remove(f);
        post(token("CLIENTE", tenant.instanceCountryId()), body, body.get("id").asText()).then().statusCode(201);
    }

    @Test
    void rejectsMissingOrWrongToken() throws Exception {
        ObjectNode body = reading();
        String id = body.get("id").asText();
        post(null, body, id).then().statusCode(401).header("WWW-Authenticate", "Bearer").body("code", is("INVALID_TOKEN"));
        post(token("CLIENTE", tenant.instanceCountryId(), Instant.now().minus(Duration.ofMinutes(5))), body, id).then().statusCode(401);
        post(token("AGENTE_SEGURIDAD", tenant.instanceCountryId()), body, id).then().statusCode(403).body("code", is("ROLE_NOT_ALLOWED"));
    }

    @Test
    void rejectsInvalidPayloadAndHeaders() throws Exception {
        String auth = token("CLIENTE", tenant.instanceCountryId());
        ObjectNode body = reading();
        post(auth, body, null).then().statusCode(400).body("fields.field", hasItem("Idempotency-Key"));
        post(auth, body, "otro-id-123").then().statusCode(400).body("fields.field", hasItem("Idempotency-Key"));
        given().contentType("application/json").header("Authorization", auth).header("Idempotency-Key", body.get("id").asText())
                .header("X-Interconnection-Id", "SMC_SGI_COM_0001_v001").body(body.toString())
                .when().post(PATH).then().statusCode(400).body("code", is("INVALID_HEADER"));
        ObjectNode bad = reading();
        bad.put("license_plate", "PCX-4821");
        bad.remove("camera_id");
        post(auth, bad, bad.get("id").asText()).then().statusCode(400).body("code", is("INVALID_PAYLOAD"))
                .body("fields.field", contains("license_plate", "camera_id"));
    }

    // ---- Consulta: GET /api/v1/lpr/readings ----

    static final String QUERY = "/api/v1/lpr/readings";

    private String storeWithPlate(String plate) throws Exception {
        ObjectNode body = reading();
        body.put("license_plate", plate);
        post(token("CLIENTE", tenant.instanceCountryId()), body, body.get("id").asText()).then().statusCode(201);
        return body.get("id").asText();
    }

    private static String randomPlate() {
        return "Q" + UUID.randomUUID().toString().replace("-", "").substring(0, 7).toUpperCase(java.util.Locale.ROOT);
    }

    @Test
    void listsReadingsWithImageUrlsForAllowedRoles() throws Exception {
        String plate = randomPlate();
        String readingId = storeWithPlate(plate);
        ObjectNode sent = reading();

        for (String role : List.of("MONITOR", "PRESIDENTE", "DIRECTOR_NACIONAL"))
            given().header("Authorization", token(role, tenant.instanceCountryId())).queryParam("plate", plate.toLowerCase(java.util.Locale.ROOT))
                    .when().get(QUERY).then().statusCode(200).body("total", is(1)).body("items[0].readingId", is(readingId));

        var r = given().header("Authorization", token("MONITOR", tenant.instanceCountryId())).queryParam("plate", plate)
                .when().get(QUERY).then().statusCode(200)
                .header("Cache-Control", "no-store")
                .body("page", is(0)).body("size", is(50))
                .body("items[0].licensePlate", is(plate))
                .body("items[0].camera.id", is(212))
                .body("items[0].sentBy", is("proveedor.lpr@cajamarca.test"))
                .body("items[0].imageUrl", startsWith("https://sgi.example/test/api/v1/lpr/readings/"))
                .body("items[0].imageUrl", endsWith("/image"))
                .body("items[0].plateImageUrl", endsWith("/plate-image"))
                .body("items[0]", not(hasKey("imageKey")))
                .extract();
        String imageUrl = r.path("items[0].imageUrl"), plateUrl = r.path("items[0].plateImageUrl");
        String base = "https://sgi.example/test";

        byte[] frame = given().header("Authorization", token("MONITOR", tenant.instanceCountryId()))
                .when().get(imageUrl.substring(base.length())).then().statusCode(200).contentType("image/jpeg").extract().asByteArray();
        assertArrayEquals(Base64.getDecoder().decode(sent.get("image_base64").asText()), frame);
        byte[] crop = given().header("Authorization", token("MONITOR", tenant.instanceCountryId()))
                .when().get(plateUrl.substring(base.length())).then().statusCode(200).extract().asByteArray();
        assertArrayEquals(Base64.getDecoder().decode(sent.get("plate_base64").asText()), crop);
    }

    @Test
    void queryRejectsOtherRolesAndBadParameters() throws Exception {
        String plate = randomPlate();
        storeWithPlate(plate);
        given().when().get(QUERY).then().statusCode(401);
        given().header("Authorization", token("CLIENTE", tenant.instanceCountryId())).when().get(QUERY).then().statusCode(403);
        given().header("Authorization", token("AGENTE_SEGURIDAD", tenant.instanceCountryId())).when().get(QUERY).then().statusCode(403);

        String auth = token("MONITOR", tenant.instanceCountryId());
        given().header("Authorization", auth).queryParam("from", "ayer").queryParam("plate", "PCX-1").queryParam("size", 500)
                .when().get(QUERY).then().statusCode(400).body("code", is("INVALID_PARAMETER"))
                .body("fields.field", hasItems("from", "plate", "size"));
        given().header("Authorization", auth).queryParam("from", "2026-01-01T00:00:00Z").queryParam("to", "2026-03-01T00:00:00Z")
                .when().get(QUERY).then().statusCode(400).body("fields.field", hasItem("to"));
        given().header("Authorization", auth).queryParam("plate", plate)
                .queryParam("from", Instant.now().minus(Duration.ofDays(3)).toString())
                .queryParam("to", Instant.now().minus(Duration.ofDays(2)).toString())
                .when().get(QUERY).then().statusCode(200).body("total", is(0)).body("items", empty());
        given().header("Authorization", auth).when().get(QUERY + "/" + UUID.randomUUID() + "/image").then().statusCode(404);
        given().header("Authorization", auth).when().get(QUERY + "/no-es-uuid/plate-image").then().statusCode(404);
    }
}
