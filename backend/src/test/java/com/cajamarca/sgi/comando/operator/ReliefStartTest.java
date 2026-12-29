package com.cajamarca.sgi.comando.operator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.nio.file.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.*;
import static org.hamcrest.Matchers.*;

/**
 * Hito de inicio del relevo (RELIEF_STARTED): un inicio por asignación, idempotente y sin 409; tolera llegar después
 * del relevo completo y el relevo completo no lo exige.
 */
@QuarkusTest
class ReliefStartTest {
    @Inject EntityManager em;
    final ObjectMapper m = new ObjectMapper();
    static final Path JPG = Path.of("src/test/resources/fixtures/sample.jpg");
    static final String TENANT = "11111111-1111-1111-1111-111111111111";
    static final String COMPANY = "20000000-0000-0000-0000-000000000001";
    UUID agent, otherAgent;
    final List<UUID> created = new ArrayList<>();

    @BeforeEach void setUp() {
        ensureAgentAssignment(em);
        QuarkusTransaction.requiringNew().run(() -> {
            agent = (UUID) em.createNativeQuery("select employee_id from employee_operational_snapshot where instance_country_id=cast(:t as uuid) and persona_id=:p")
                .setParameter("t", TENANT).setParameter("p", AGENT_PERSONA_ID).getSingleResult();
            otherAgent = (UUID) em.createNativeQuery("select employee_id from employee_operational_snapshot where instance_country_id=cast(:t as uuid) and company_id=cast(:c as uuid) and employee_id<>:a order by full_name limit 1")
                .setParameter("t", TENANT).setParameter("c", COMPANY).setParameter("a", agent).getSingleResult();
        });
    }

    @AfterEach void removeCreatedAssignments() {
        if (created.isEmpty()) return;
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("update operational_assignment set status='REMOVED' where id in (:ids)")
            .setParameter("ids", created).executeUpdate());
    }

    /** Turno propio en GGTT01 sin turno anterior inmediato (milisegundos aleatorios), que empieza en 30 min y dura 12 h. */
    UUID assignment() {
        Instant start = Instant.now().plus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS).plusMillis(1 + new Random().nextInt(998));
        UUID shift = UUID.randomUUID(), id = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at)
                values(:id,cast(:t as uuid),:post,:s,:e,true,now(),now())""")
                .setParameter("id", shift).setParameter("t", TENANT).setParameter("post", POST_GGTT01)
                .setParameter("s", start).setParameter("e", start.plus(12, ChronoUnit.HOURS)).executeUpdate();
            em.createNativeQuery("""
                insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
                select gen_random_uuid(),s.instance_country_id,cast(:c as uuid),date_trunc('week',s.starts_at)::date,'PUBLISHED',now(),now()
                from shift_occurrence s where s.id=:s and not exists (select 1 from assignment_plan ap where ap.instance_country_id=s.instance_country_id
                  and ap.company_id=cast(:c as uuid) and ap.week_start=date_trunc('week',s.starts_at)::date)""")
                .setParameter("c", COMPANY).setParameter("s", shift).executeUpdate();
            em.createNativeQuery("""
                update assignment_plan ap set status='PUBLISHED' from shift_occurrence s where s.id=:s and ap.instance_country_id=s.instance_country_id
                  and ap.company_id=cast(:c as uuid) and ap.week_start=date_trunc('week',s.starts_at)::date and ap.status='DRAFT'""")
                .setParameter("c", COMPANY).setParameter("s", shift).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                select :id,s.instance_country_id,ap.id,s.id,:e,'PUBLISHED',now(),now() from shift_occurrence s
                join assignment_plan ap on ap.instance_country_id=s.instance_country_id and ap.company_id=cast(:c as uuid) and ap.week_start=date_trunc('week',s.starts_at)::date
                where s.id=:s""")
                .setParameter("id", id).setParameter("e", agent).setParameter("c", COMPANY).setParameter("s", shift).executeUpdate();
        });
        created.add(id);
        return id;
    }

    JsonNode context(UUID assignment) {
        return as("agente").get("/api/v1/operator/runtime?assignmentId=" + assignment).then().statusCode(200).extract().as(JsonNode.class).path("relief");
    }

    ObjectNode start(UUID assignment, JsonNode context, UUID eventId, Instant startedAt) {
        ObjectNode b = m.createObjectNode().put("batchId", UUID.randomUUID().toString()).put("correlationId", UUID.randomUUID().toString())
            .put("employeeId", agent.toString()).put("instanceCountryId", TENANT).put("deviceId", "relief-start-test").put("capturedAt", Instant.now().toString());
        b.putArray("events").addObject().put("eventId", eventId.toString()).put("type", "RELIEF_STARTED")
            .put("assignmentId", assignment.toString()).put("postId", context.path("postId").asText())
            .put("shiftOccurrenceId", context.path("shiftOccurrenceId").asText()).put("incomingEmployeeId", agent.toString())
            .put("startedAt", startedAt.toString()).put("latitude", -2.17).put("longitude", -79.92).put("accuracyM", 12.5);
        return b;
    }

    /** Relevo completo de inicio de puesto (sin saliente), con el eventId indicado. */
    ObjectNode relief(UUID assignment, JsonNode context, UUID eventId) throws Exception {
        ObjectNode b = m.createObjectNode().put("batchId", UUID.randomUUID().toString()).put("correlationId", UUID.randomUUID().toString())
            .put("employeeId", agent.toString()).put("instanceCountryId", TENANT).put("deviceId", "relief-start-test").put("capturedAt", Instant.now().toString());
        ObjectNode e = b.putArray("events").addObject().put("eventId", eventId.toString()).put("type", "RELIEF_SUBMITTED")
            .put("incomingEmployeeId", agent.toString()).put("assignmentId", assignment.toString()).put("postId", context.path("postId").asText())
            .put("shiftOccurrenceId", context.path("shiftOccurrenceId").asText()).put("configurationVersion", context.path("configurationVersion").asText())
            .put("reliefMode", "OPENING_WITHOUT_PREVIOUS_SHIFT").put("openingCause", context.path("openingCause").asText("NO_PREVIOUS_SHIFT"))
            .put("unilateral", false).put("inventoryStatus", "PENDING_SOURCE").put("executedAt", Instant.now().toString());
        ArrayNode readings = e.putArray("consignmentReadings");
        for (JsonNode item : context.path("consignments"))
            readings.addObject().put("consignmentId", item.path("consignmentId").asText()).put("version", item.path("version").asText()).put("confirmedAt", Instant.now().toString());
        ArrayNode evidence = e.putArray("evidence");
        for (String purpose : List.of("entrant_face", "entrant_full", "station_0", "station_1", "station_2")) {
            String evidenceId = as("agente").contentType("image/jpeg").body(Files.readAllBytes(JPG))
                .put("/api/v1/operator/relief-evidence/" + eventId + "/" + purpose + "?assignmentId=" + assignment)
                .then().statusCode(200).extract().path("evidenceId");
            evidence.addObject().put("purpose", purpose).put("evidenceId", evidenceId);
        }
        return b;
    }

    io.restassured.response.ValidatableResponse submit(ObjectNode batch) {
        return as("agente").contentType(ContentType.JSON).body(batch.toString()).post("/api/v1/operator/executions").then();
    }

    List<Object[]> stored(UUID assignment) {
        return QuarkusTransaction.requiringNew().call(() -> {
            @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery(
                "select id,started_at,post_id,latitude,accuracy_m,employee_id from operator_relief_start where assignment_id=:a")
                .setParameter("a", assignment).getResultList();
            return rows;
        });
    }

    @Test void startIsStoredOncePerAssignmentAndRetriesAreAcknowledged() {
        UUID assignment = assignment();
        JsonNode context = context(assignment);
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        Instant startedAt = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.SECONDS);

        submit(start(assignment, context, first, startedAt)).statusCode(200)
            .body("acknowledgedEventIds", contains(first.toString())).body("reliefId", is(first.toString()))
            .body("startedAt", is(startedAt.toString())).body("status", is("STARTED"));
        List<Object[]> rows = stored(assignment);
        Assertions.assertEquals(1, rows.size());
        Assertions.assertEquals(first, rows.get(0)[0]);
        Assertions.assertEquals(UUID.fromString(context.path("postId").asText()), rows.get(0)[2]);
        Assertions.assertEquals(agent, rows.get(0)[5]);

        // Reintento del mismo lote y otro eventId de la misma asignación: 2xx, se confirma lo recibido, no se crea otro.
        submit(start(assignment, context, first, startedAt)).statusCode(200).body("acknowledgedEventIds", contains(first.toString()));
        submit(start(assignment, context, second, startedAt.plusSeconds(30))).statusCode(200)
            .body("acknowledgedEventIds", contains(second.toString())).body("reliefId", is(first.toString()))
            .body("startedAt", is(startedAt.toString()));
        Assertions.assertEquals(1, stored(assignment).size());
    }

    @Test void completeReliefUsesTheSameEventIdAfterTheStart() throws Exception {
        UUID assignment = assignment();
        JsonNode context = context(assignment);
        UUID eventId = UUID.randomUUID();
        submit(start(assignment, context, eventId, Instant.now().minusSeconds(120))).statusCode(200);
        submit(relief(assignment, context, eventId)).statusCode(200).body("acknowledgedEventIds", contains(eventId.toString()));
        Assertions.assertEquals(1, stored(assignment).size());
        // Un inicio repetido después del relevo completo sigue siendo 2xx.
        submit(start(assignment, context, eventId, Instant.now().minusSeconds(120))).statusCode(200);
    }

    /**
     * La app perdió el id del inicio (datos borrados) y manda otro RELIEF_STARTED: se confirma el eventId recibido pero se
     * devuelve el reliefId y el startedAt del inicio guardado; la app manda el RELIEF_SUBMITTED con ese id y la bandeja
     * muestra un solo relevo completo con la hora del primer inicio.
     */
    @Test void secondStartAdoptsTheStoredReliefIdAndTheSubmissionWithThatIdCompletesIt() throws Exception {
        UUID assignment = assignment();
        JsonNode context = context(assignment);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Instant startedA = Instant.now().minusSeconds(600).truncatedTo(ChronoUnit.SECONDS);
        submit(start(assignment, context, a, startedA)).statusCode(200).body("reliefId", is(a.toString()));
        submit(start(assignment, context, b, Instant.now().minusSeconds(60))).statusCode(200)
            .body("acknowledgedEventIds", contains(b.toString())).body("reliefId", is(a.toString()))
            .body("startedAt", is(startedA.toString())).body("status", is("STARTED"));
        submit(relief(assignment, context, a)).statusCode(200).body("acknowledgedEventIds", contains(a.toString()));

        String day = java.time.LocalDate.now(java.time.ZoneId.of("America/Guayaquil")).toString();
        JsonNode page = as("presidente").get("/api/consignments/executions?type=RELIEF&query=REL-" + a.toString().substring(0, 8).toUpperCase()
                + "&dateFrom=" + java.time.LocalDate.parse(day).minusDays(1) + "&dateTo=" + day)
            .then().statusCode(200).extract().as(JsonNode.class);
        Assertions.assertEquals(1, page.path("total").asInt(), "Un solo relevo para la asignación");
        JsonNode data = page.path("items").get(0).path("data");
        Assertions.assertEquals(a.toString(), data.path("reliefId").asText());
        Assertions.assertEquals(startedA, Instant.parse(data.path("startedAt").asText()));
        Assertions.assertFalse(data.path("receivedAt").isNull(), "Relevo completo");
    }

    @Test void startArrivingAfterTheCompleteReliefIsStillStoredAndReliefNeverRequiresIt() throws Exception {
        UUID assignment = assignment();
        JsonNode context = context(assignment);
        UUID reliefId = UUID.randomUUID(), startId = UUID.randomUUID();
        // Sin inicio previo (apps anteriores): el relevo completo se acepta igual.
        submit(relief(assignment, context, reliefId)).statusCode(200);
        Assertions.assertTrue(stored(assignment).isEmpty());
        // El inicio llega después, con otro id: se guarda (completa el hito de inicio) y responde 2xx.
        Instant startedAt = Instant.now().minusSeconds(300).truncatedTo(ChronoUnit.SECONDS);
        submit(start(assignment, context, startId, startedAt)).statusCode(200).body("acknowledgedEventIds", contains(startId.toString()));
        List<Object[]> rows = stored(assignment);
        Assertions.assertEquals(1, rows.size());
        Assertions.assertEquals(startId, rows.get(0)[0]);
    }

    /** Deja en la asignación el inicio (y, si se pide, la foto del rostro) del agente que tenía el turno antes de reasignarlo. */
    void previousAgentStart(UUID assignment, JsonNode context, UUID eventId, boolean withPhoto) {
        QuarkusTransaction.requiringNew().run(() -> {
            em.createNativeQuery("""
                insert into operator_relief_start(id,instance_country_id,assignment_id,post_id,shift_occurrence_id,employee_id,username,device_id,batch_id,correlation_id,started_at,payload_json)
                values(:id,cast(:t as uuid),:a,cast(:p as uuid),cast(:s as uuid),:e,'agente.anterior','relief-start-test',gen_random_uuid(),gen_random_uuid(),now(),'{}')""")
                .setParameter("id", eventId).setParameter("t", TENANT).setParameter("a", assignment).setParameter("p", context.path("postId").asText())
                .setParameter("s", context.path("shiftOccurrenceId").asText()).setParameter("e", otherAgent).executeUpdate();
            if (withPhoto) em.createNativeQuery("""
                insert into operator_relief_evidence(id,instance_country_id,event_id,assignment_id,username,purpose,sha256,content_type,content,created_at)
                values(gen_random_uuid(),cast(:t as uuid),:ev,:a,'agente.anterior','entrant_face',repeat('a',64),'image/jpeg',decode('ffd8ffd9','hex'),now())""")
                .setParameter("t", TENANT).setParameter("ev", eventId).setParameter("a", assignment).executeUpdate();
        });
    }

    /** Turno reasignado: el nuevo agente no hereda el relevo iniciado por el anterior y puede completar el suyo. */
    @Test void reassignedAgentStartsAndCompletesTheirOwnRelief() throws Exception {
        UUID assignment = assignment();
        JsonNode context = context(assignment);
        UUID previous = UUID.randomUUID(), own = UUID.randomUUID();
        previousAgentStart(assignment, context, previous, true);

        // Con el id heredado la foto se rechaza, ahora con un motivo que el agente entiende.
        as("agente").contentType("image/jpeg").body(Files.readAllBytes(JPG))
            .put("/api/v1/operator/relief-evidence/" + previous + "/entrant_face?assignmentId=" + assignment)
            .then().statusCode(403).body(containsString("otro agente"));

        submit(start(assignment, context, own, Instant.now().minusSeconds(60))).statusCode(200).body("reliefId", is(own.toString()));
        List<Object[]> rows = stored(assignment);
        Assertions.assertEquals(1, rows.size());
        Assertions.assertEquals(own, rows.get(0)[0]);
        Assertions.assertEquals(agent, rows.get(0)[5]);
        Object[] replaced = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery(
            "select id,employee_id,replaced_by_employee_id from operator_relief_start_replaced where assignment_id=:a").setParameter("a", assignment).getSingleResult());
        Assertions.assertArrayEquals(new Object[]{previous, otherAgent, agent}, replaced);

        submit(relief(assignment, context, own)).statusCode(200).body("acknowledgedEventIds", contains(own.toString()));
        // Un reintento del inicio no vuelve a reemplazar nada.
        submit(start(assignment, context, own, Instant.now().minusSeconds(60))).statusCode(200).body("reliefId", is(own.toString()));
    }

    @Test void startIsValidatedLikeTheRelief() {
        UUID assignment = assignment();
        JsonNode context = context(assignment);
        ObjectNode wrongPost = start(assignment, context, UUID.randomUUID(), Instant.now());
        ((ObjectNode) wrongPost.path("events").get(0)).put("postId", UUID.randomUUID().toString());
        submit(wrongPost).statusCode(400).body(containsString("Puesto o turno"));

        submit(start(assignment, context, UUID.randomUUID(), Instant.now().plusSeconds(3600))).statusCode(400).body(containsString("futuro"));
        submit(start(assignment, context, UUID.randomUUID(), Instant.now().minus(2, ChronoUnit.DAYS))).statusCode(400).body(containsString("ventana"));

        ObjectNode otherIncoming = start(assignment, context, UUID.randomUUID(), Instant.now());
        ((ObjectNode) otherIncoming.path("events").get(0)).put("incomingEmployeeId", otherAgent.toString());
        submit(otherIncoming).statusCode(403);

        ObjectNode badLatitude = start(assignment, context, UUID.randomUUID(), Instant.now());
        ((ObjectNode) badLatitude.path("events").get(0)).put("latitude", 120);
        submit(badLatitude).statusCode(400);

        ObjectNode otherTenant = start(assignment, context, UUID.randomUUID(), Instant.now());
        otherTenant.put("instanceCountryId", UUID.randomUUID().toString());
        submit(otherTenant).statusCode(403);

        Assertions.assertTrue(stored(assignment).isEmpty(), "Ningún inicio inválido se guarda");
    }
}
