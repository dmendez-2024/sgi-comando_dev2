package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.operator.ReliefUniformReviews;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.util.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Un relevo es un solo caso de la Consola aunque VISINT observe varias de sus fotos, con una sola decisión del monitorista. */
@QuarkusTest
class ReliefSingleCaseTest {
    @Inject EntityManager em;
    UUID relief;
    final List<UUID> executions = new ArrayList<>();

    @BeforeEach void setUp() { relief = UUID.randomUUID(); }

    @AfterEach void clean() {
        QuarkusTransaction.requiringNew().run(() -> {
            em.createNativeQuery("delete from incident_notification where id=:id").setParameter("id", relief).executeUpdate();
            em.createNativeQuery("delete from visual_review where task_execution_id in (:x)").setParameter("x", executions).executeUpdate();
            em.createNativeQuery("delete from task_execution where id in (:x)").setParameter("x", executions).executeUpdate();
        });
    }

    /** Una foto del relevo rechazada por VISINT; devuelve el id de la revisión. */
    UUID rejected(String executionType, String validationType, int minutesAgo) {
        UUID execution = UUID.randomUUID(), review = UUID.randomUUID();
        executions.add(execution);
        QuarkusTransaction.requiringNew().run(() -> {
            assertEquals(1, em.createNativeQuery("""
                insert into task_execution select n.* from (select x.* from task_execution x join visual_review v on v.task_execution_id=x.id join point p on p.id=x.point_id join user_operational_scope o on o.scope_id=p.company_id and o.username='coord' where x.execution_type='RELIEF_STATION_CAPTURED'
                      order by x.executed_at desc, x.id limit 1) t cross join lateral jsonb_populate_record(cast(null as task_execution), to_jsonb(t) || jsonb_build_object('id',cast(:id as text),'group_id',cast(:g as text),
                  'execution_type',cast(:type as text),'patrol_execution_id',null,'relief_evidence_id',null,'executed_at',now())) n""")
                .setParameter("id", execution.toString()).setParameter("g", relief.toString()).setParameter("type", executionType).executeUpdate());
            em.createNativeQuery("""
                insert into visual_review(id,instance_country_id,task_execution_id,status,standard_target_type,standard_target_id,standard_image_version,
                  simulated,attempts,validation_type,correlation_id,created_at,reviewed_at,reason_code,findings)
                select :id,instance_country_id,id,'FAILED','POST_CONFIG',target_id,1,true,1,:v,:id,now(),now()-make_interval(mins=>:m),'FAIL_NO_MATCH','prueba'
                from task_execution where id=:x""").setParameter("id", review).setParameter("x", execution).setParameter("v", validationType)
                .setParameter("m", minutesAgo).executeUpdate();
        });
        return review;
    }

    String code(UUID review) { return "VIS-" + review.toString().substring(0, 8).toUpperCase(Locale.ROOT); }

    io.restassured.path.json.JsonPath page(String query) {
        return as("coord").queryParam("query", query).get("/api/visint/exceptions/page").then().statusCode(200).extract().jsonPath();
    }

    long decided(String decision) {
        return QuarkusTransaction.requiringNew().call(() -> ((Number) em.createNativeQuery(
            "select count(*) from visual_review where task_execution_id in (:x) and monitor_decision=:d").setParameter("x", executions).setParameter("d", decision).getSingleResult()).longValue());
    }

    @Test void theReliefIsOneRowFoundByAnyOfItsCodes() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1), porte = rejected("RELIEF_STATION_CAPTURED", "SITE", 2);
        for (UUID review : List.of(face, porte)) {
            var p = page(code(review));
            assertEquals(1, p.getInt("total"));
            assertEquals(face.toString(), p.getString("items[0].reviewId"), "la fila es la misma con cualquiera de los códigos");
            assertEquals(Set.of("FACE", "SITE"), new HashSet<>(p.getList("items[0].relief.validationType")));
            assertEquals(1, as("coord").queryParam("query", code(review)).get("/api/visint/exceptions/pending/summary").then().statusCode(200)
                .extract().jsonPath().getInt("human"), "la tarjeta cuenta lo mismo que la bandeja");
        }
    }

    @Test void oneDecisionClosesEveryObservationOnScreen() {
        UUID station = rejected("RELIEF_STATION_CAPTURED", "SITE", 3), face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1), porte = rejected(ReliefUniformReviews.TYPE, "UNIFORM", 2);
        var r = as("coord").contentType("application/json").body(Map.of("decision", "CONFIRMED", "comment", "Se llamó al agente", "seen", List.of(station, face, porte)))
            .post("/api/visint/exceptions/" + face + "/decision").then().statusCode(200).extract().jsonPath();
        assertEquals("CONFIRMED", r.getString("monitorDecision"));
        assertEquals("APPROVED", r.getString("consoleStatus"));
        // El porte está oculto en la Consola: no se decide con el relevo ni sale en su historial.
        assertEquals(2, decided("CONFIRMED"));
        String history = as("coord").get("/api/console/cases/visint:" + face + "/timeline").then().statusCode(200).extract().asString();
        assertTrue(history.contains("Observó 2 de 2 fotos del relevo") && !history.contains("porte"), history);
    }

    @Test void anObservationThatArrivesLaterStaysPending() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 2), porte = rejected("RELIEF_STATION_CAPTURED", "SITE", 1);
        var r = as("coord").contentType("application/json").body(Map.of("decision", "DISMISSED", "comment", "Sí es el agente", "seen", List.of(face)))
            .post("/api/visint/exceptions/" + face + "/decision").then().statusCode(200).extract().jsonPath();
        assertNull(r.getString("monitorDecision"));
        assertEquals(1, decided("DISMISSED"));
        var p = page(code(face));
        assertEquals(porte.toString(), p.getString("items[0].reviewId"));
        assertEquals("PENDING", p.getString("items[0].consoleStatus"));
    }

    /** Una foto llega después de decidir la otra: se decide aparte, y manda la que no cumple, con su autor y su comentario. */
    @Test void aLateObservationIsDecidedFromTheSameOpenCase() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 2), porte = rejected("RELIEF_STATION_CAPTURED", "SITE", 1);
        decide(face, "CONFIRMED", "No es el agente", List.of(face));
        assertEquals(1, as("coord").queryParam("query", code(face)).get("/api/visint/exceptions/pending/summary").then().extract().jsonPath().getInt("human"),
            "la tarjeta también lo encuentra por la foto ya decidida");
        // La pantalla sigue con el código de la primera foto y ya ve las dos.
        var r = decide(face, "DISMISSED", "El porte es correcto", List.of(face, porte));
        assertEquals("CONFIRMED", r.getString("monitorDecision"));
        assertEquals("No es el agente", r.getString("monitorComment"));
        assertEquals(1, decided("DISMISSED"));
        String history = as("coord").get("/api/console/cases/visint:" + porte + "/timeline").then().statusCode(200).extract().asString();
        assertTrue(history.contains("No es el agente") && history.contains("El porte es correcto"), "cada decisión con su comentario");
    }

    /** «Incidente emitido» dice el nombre de la persona, no su usuario. */
    /** El porte está oculto en la Consola: un relevo observado solo por su porte no aparece en la bandeja ni en la tarjeta. */
    @Test void aPorteOnlyReliefIsHidden() {
        UUID porte = rejected(ReliefUniformReviews.TYPE, "UNIFORM", 1);
        assertEquals(0, page(code(porte)).getInt("total"));
        assertEquals(0, as("coord").queryParam("query", code(porte)).get("/api/visint/exceptions/pending/summary").then().statusCode(200)
            .extract().jsonPath().getInt("human"));
    }

    @Test void theIssuedIncidentNamesThePerson() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into incident_notification(id,instance_country_id,code,status,created_by,updated_by,payload_json,created_at,updated_at)
            select :id,instance_country_id,:code,'FINALIZED','coord','coord',:payload,now(),now() from visual_review where id=:r""")
            .setParameter("id", relief).setParameter("code", "INC-PRUEBA-" + relief.toString().substring(0, 8)).setParameter("r", face)
            .setParameter("payload", "{\"visintReviewId\":\"" + face + "\"}").executeUpdate());
        var events = as("coord").get("/api/console/cases/visint:" + face + "/timeline").then().statusCode(200).extract().asString();
        String name = (String) em.createNativeQuery("select display_name from app_user where username='coord' limit 1").getSingleResult();
        String issued = events.substring(events.indexOf("Incidente emitido"));
        assertTrue(issued.contains(name) && !issued.contains("\"coord\""), issued);
    }

    /** Fotos revisadas a ambos lados de la medianoche: el estado sale de todas y el caso está solo en el día de su fila. */
    @Test void theCaseIsWholeAcrossMidnight() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1), porte = rejected("RELIEF_STATION_CAPTURED", "SITE", 2 * 24 * 60);
        String today = java.time.LocalDate.now(java.time.ZoneId.of("America/Guayaquil")).toString(), before = java.time.LocalDate.now(java.time.ZoneId.of("America/Guayaquil")).minusDays(2).toString();
        var p = as("coord").queryParam("query", code(porte)).queryParam("from", today).queryParam("to", today).get("/api/visint/exceptions/page").then().statusCode(200).extract().jsonPath();
        assertEquals(1, p.getInt("total"));
        assertEquals(face.toString(), p.getString("items[0].reviewId"));
        assertEquals(0, as("coord").queryParam("query", code(porte)).queryParam("from", before).queryParam("to", before).get("/api/visint/exceptions/page").then().extract().jsonPath().getInt("total"));
    }

    io.restassured.path.json.JsonPath decide(UUID review, String decision, String comment, List<UUID> seen) {
        return as("coord").contentType("application/json").body(Map.of("decision", decision, "comment", comment, "seen", seen))
            .post("/api/visint/exceptions/" + review + "/decision").then().statusCode(200).extract().jsonPath();
    }
}
