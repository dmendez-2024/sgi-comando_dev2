package com.cajamarca.sgi.comando.obsint;

import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ObsintManagerialResourceTest {
    @Test void sameRolesAsAdHocReportingCanOpenTheLibrary() {
        as("coord").get("/api/reports/obsint").then().statusCode(200);
        as("monitor").get("/api/reports/obsint").then().statusCode(403);
        as("supervisor").get("/api/reports/obsint").then().statusCode(403);
        as("presidente").get("/api/reports/obsint/options").then().statusCode(200).body("proposedWeeklyCut", not(emptyString()));
        as("don").get("/api/reports/obsint?periodicity=WEEK&from=2026-12-01&to=2026-12-10").then().statusCode(200);
        as("dnacional").get("/api/reports/obsint?periodicity=MONTH&from=2026-11-01&to=2026-12-10").then().statusCode(200);
        as("presidente").get("/api/reports/obsint?from=2026-12-10&to=2026-12-01").then().statusCode(400);
    }
}
