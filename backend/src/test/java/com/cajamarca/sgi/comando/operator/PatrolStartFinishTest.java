package com.cajamarca.sgi.comando.operator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.*;
import static org.hamcrest.Matchers.*;

/** Inicio y fin de patrulla enviados desde la cola sin conexión: hora real del teléfono y reintentos del FINISH. */
@QuarkusTest
class PatrolStartFinishTest {
    @Inject EntityManager em;
    final ObjectMapper m = new ObjectMapper();
    UUID assignment;
    Map<String,Object> ids;

    @BeforeEach void setUp() {
        assignment = ensureAgentAssignment(em);
        ids = publishPatrolWithCheckpoint(-2.17, -79.92);
    }

    ObjectNode event(String action, UUID execution, Instant executedAt) {
        ObjectNode e = m.createObjectNode().put("action", action).put("assignmentId", assignment.toString())
            .put("executionId", execution.toString()).put("patrolId", ids.get("patrolId").toString());
        if (executedAt != null) e.put("executedAt", executedAt.toString());
        if ("FINISH".equals(action)) e.putArray("checkpointResults").addObject()
            .put("checkpointId", ids.get("checkpointId").toString()).put("result", "CUMPLIDO")
            .put("validatedAt", (executedAt == null ? Instant.now() : executedAt).toString());
        return e;
    }

    ValidatableResponse send(ObjectNode e) {
        return as("agente").contentType(ContentType.JSON).body(e.toString()).post("/api/v1/operator/patrol-executions").then();
    }

    Instant column(UUID execution, String name) {
        Object v = em.createNativeQuery("select " + name + " from patrol_execution where id=:id").setParameter("id", execution).getSingleResult();
        return v instanceof Instant i ? i : v instanceof java.time.OffsetDateTime o ? o.toInstant() : ((java.sql.Timestamp) v).toInstant();
    }

    @Test void usesPhoneTimeForStartAndFinish() {
        UUID execution = UUID.randomUUID();
        Instant start = Instant.now().minus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        Instant finish = start.plus(40, ChronoUnit.MINUTES);
        send(event("START", execution, start)).statusCode(200).body("status", is("IN_PROGRESS"));
        send(event("FINISH", execution, finish)).statusCode(200).body("status", is("RECEIVED")).body("result", is("COMPLETA"));
        Assertions.assertEquals(start, column(execution, "started_at"));
        Assertions.assertEquals(finish, column(execution, "finished_at"));
    }

    @Test void repeatedFinishReturnsStateInsteadOfConflict() {
        UUID execution = UUID.randomUUID();
        Instant start = Instant.now().minus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Instant finish = start.plus(10, ChronoUnit.MINUTES);
        send(event("START", execution, start)).statusCode(200);
        send(event("FINISH", execution, finish)).statusCode(200);
        send(event("FINISH", execution, finish)).statusCode(200).body("status", is("COMPLETED")).body("result", is("COMPLETA"));
        Assertions.assertEquals(1, ((Number) em.createNativeQuery("select count(*) from patrol_checkpoint_execution where patrol_execution_id=:id")
            .setParameter("id", execution).getSingleResult()).intValue());
    }

    @Test void withoutExecutedAtUsesReceptionTime() {
        UUID execution = UUID.randomUUID();
        Instant before = Instant.now().minusSeconds(5);
        send(event("START", execution, null)).statusCode(200);
        send(event("FINISH", execution, null)).statusCode(200);
        Assertions.assertFalse(column(execution, "started_at").isBefore(before));
        Assertions.assertFalse(column(execution, "finished_at").isBefore(before));
    }

    /** Foto del Hito ya registrada en Comando (como la deja /patrol-checkpoints), sin pasar por el FINISH. */
    void recordCheckpointPhoto(UUID execution, Object checkpointId, Instant executedAt, int captureNo) {
        io.quarkus.narayana.jta.QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into task_execution(id,instance_country_id,execution_type,assignment_id,shift_occurrence_id,point_id,post_id,employee_id,
                username,target_type,target_id,protocol_id,protocol_version_no,patrol_execution_id,executed_at,received_at,latitude,longitude,
                accuracy_m,observation,batch_id,correlation_id,device_id,payload_hash,payload_json,status,capture_no)
            select gen_random_uuid(),pe.instance_country_id,'PATROL_CHECKPOINT_COMPLETED',pe.assignment_id,oa.shift_occurrence_id,po.point_id,po.id,pe.employee_id,
                'agente','PATROL_CHECKPOINT',c.id,d.protocol_id,p.version_no,pe.id,:executed,now(),-2.17,-79.92,
                6.5,'Portón revisado',gen_random_uuid(),gen_random_uuid(),'device-test',repeat('0',64),'{}','RECEIVED',:capture
            from patrol_execution pe
            join operational_assignment oa on oa.id=pe.assignment_id
            join shift_occurrence so on so.id=oa.shift_occurrence_id
            join post po on po.id=so.post_id
            join patrol_checkpoint c on c.id=:checkpoint
            join patrol_definition d on d.id=c.patrol_definition_id
            join patrol_protocol p on p.id=d.protocol_id
            where pe.id=:execution""").setParameter("executed", executedAt).setParameter("capture", captureNo)
            .setParameter("checkpoint", UUID.fromString(checkpointId.toString())).setParameter("execution", execution).executeUpdate());
    }

    ObjectNode finishWith(UUID execution, Instant finish, String result) {
        ObjectNode e = event("FINISH", execution, finish);
        if (result == null) e.putArray("checkpointResults");
        else ((ObjectNode) e.withArray("checkpointResults").get(0)).put("result", result);
        return e;
    }

    List<Object[]> checkpointRows(UUID execution) {
        @SuppressWarnings("unchecked") List<Object[]> rows = em.createNativeQuery(
            "select result,evidence_json,validated_at from patrol_checkpoint_execution where patrol_execution_id=:id order by validated_at")
            .setParameter("id", execution).getResultList();
        return rows;
    }

    @Test void recoversCheckpointWithPhotoWhenFinishArrivesEmpty() {
        UUID execution = UUID.randomUUID();
        Instant start = Instant.now().minus(90, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        send(event("START", execution, start)).statusCode(200);
        recordCheckpointPhoto(execution, ids.get("checkpointId"), start.plusSeconds(25), 1);
        send(finishWith(execution, start.plus(60, ChronoUnit.MINUTES), null)).statusCode(200)
            .body("result", is("COMPLETA")).body("persistedCheckpointCount", is(0)).body("recoveredCheckpointCount", is(1));
        List<Object[]> rows = checkpointRows(execution);
        Assertions.assertEquals(1, rows.size());
        Assertions.assertEquals("CUMPLIDO", rows.get(0)[0]);
        String evidence = rows.get(0)[1].toString();
        Assertions.assertTrue(evidence.contains("\"origin\":\"TASK_EXECUTION\""), evidence);
        Assertions.assertTrue(evidence.contains("\"latitude\":-2.17") && evidence.contains("\"accuracyM\":6.5"), evidence);
    }

    @Test void doesNotDuplicateCheckpointAlreadyInFinish() {
        UUID execution = UUID.randomUUID();
        Instant start = Instant.now().minus(80, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        send(event("START", execution, start)).statusCode(200);
        recordCheckpointPhoto(execution, ids.get("checkpointId"), start.plusSeconds(30), 1);
        recordCheckpointPhoto(execution, ids.get("checkpointId"), start.plusSeconds(90), 2);
        send(finishWith(execution, start.plus(50, ChronoUnit.MINUTES), "CUMPLIDO")).statusCode(200)
            .body("result", is("COMPLETA")).body("recoveredCheckpointCount", is(0));
        Assertions.assertEquals(1, checkpointRows(execution).size());
    }

    @Test void photoTurnsNotFulfilledCheckpointIntoFulfilled() {
        UUID execution = UUID.randomUUID();
        Instant start = Instant.now().minus(70, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        send(event("START", execution, start)).statusCode(200);
        recordCheckpointPhoto(execution, ids.get("checkpointId"), start.plusSeconds(40), 1);
        recordCheckpointPhoto(execution, ids.get("checkpointId"), start.plusSeconds(80), 2);
        send(finishWith(execution, start.plus(45, ChronoUnit.MINUTES), "NO_CUMPLIDO")).statusCode(200)
            .body("result", is("COMPLETA")).body("recoveredCheckpointCount", is(1));
        List<Object[]> rows = checkpointRows(execution);
        Assertions.assertEquals(1, rows.size());
        Assertions.assertEquals("CUMPLIDO", rows.get(0)[0]);
    }

    @Test void ignoresPhotosOfAnotherExecution() {
        UUID other = UUID.randomUUID(), execution = UUID.randomUUID();
        Instant start = Instant.now().minus(110, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS);
        send(event("START", other, start)).statusCode(200);
        recordCheckpointPhoto(other, ids.get("checkpointId"), start.plusSeconds(20), 1);
        send(event("FINISH", other, start.plus(5, ChronoUnit.MINUTES))).statusCode(200);
        send(event("START", execution, start.plus(10, ChronoUnit.MINUTES))).statusCode(200);
        send(finishWith(execution, start.plus(20, ChronoUnit.MINUTES), null)).statusCode(200)
            .body("result", is("INCOMPLETA")).body("recoveredCheckpointCount", is(0));
        Assertions.assertTrue(checkpointRows(execution).isEmpty());
    }

    @Test void rejectsFutureAndInvertedDates() {
        send(event("START", UUID.randomUUID(), Instant.now().plus(1, ChronoUnit.HOURS))).statusCode(400).body(containsString("futuro"));
        UUID execution = UUID.randomUUID();
        Instant start = Instant.now().minus(20, ChronoUnit.MINUTES);
        send(event("START", execution, start)).statusCode(200);
        send(event("FINISH", execution, start.minus(5, ChronoUnit.MINUTES))).statusCode(400).body(containsString("Fechas de patrulla inválidas"));
        ObjectNode bad = event("FINISH", execution, null).put("executedAt", "ayer");
        send(bad).statusCode(400).body(containsString("inválida"));
    }
}
