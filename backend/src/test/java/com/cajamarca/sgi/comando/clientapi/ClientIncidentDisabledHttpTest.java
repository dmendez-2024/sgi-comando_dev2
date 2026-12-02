package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;

@QuarkusTest
@TestProfile(ClientIncidentDisabledHttpTest.Disabled.class)
class ClientIncidentDisabledHttpTest {
    public static class Disabled implements QuarkusTestProfile {
        public Map<String,String> getConfigOverrides() {
            return Map.of("sgi.client-api.incidents.enabled","false","quarkus.scheduler.enabled","false");
        }
    }
    @Inject TenantContext context;
    @Test void flagDisablesOnlyIncidents() {
        UUID t=context.instanceCountryId();
        String sub=UUID.randomUUID().toString(), base=ClientIncidentHttpTest.ROOT;
        given().headers(ClientIncidentHttpTest.headers(t,sub,15)).get(base+"/catalog").then().statusCode(503);
        given().headers(ClientIncidentHttpTest.headers(t,sub,16)).contentType("application/json").body("{}").post(base).then().statusCode(503);
        given().headers(ClientIncidentHttpTest.headers(t,sub,17)).multiPart("metadata","{}")
            .post(base+"/"+UUID.randomUUID()+"/photo").then().statusCode(503);
        given().headers(ClientIncidentHttpTest.headers(t,sub,18)).get(base+"/requests").then().statusCode(503);
        given().headers(ClientIncidentHttpTest.headers(t,sub,2)).get("/api/v1/client/points?size=1").then().statusCode(200);
    }
}
