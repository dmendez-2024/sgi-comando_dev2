package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.operator.ReliefFaceReviews;
import com.cajamarca.sgi.comando.operator.ReliefUniformReviews;
import com.cajamarca.sgi.comando.settings.VisintUniformSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** VISINT Porte en el relevo: entrant_full y entrant_side quedan como una ejecución con revisión UNIFORM, que envía su propio proceso. */
@QuarkusTest
class ReliefPorteVisintFlowTest {
    static final Path JPG = Path.of("src/test/resources/fixtures/sample.jpg"), OTHER = Path.of("src/test/resources/fixtures/sample2.jpg");
    static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Inject EntityManager em;
    @Inject ReliefUniformReviews uniform;
    @Inject VisualReviewWorker worker;
    @Inject MockVisintAdapter mock;

    UUID assignment, employee;

    @BeforeEach void setUp() {
        worker.processDue();
        worker.processUniformDue();
        assignment = ensureAgentAssignment(em);
        employee = QuarkusTransaction.requiringNew().call(() -> (UUID) em.createNativeQuery("select employee_id from operational_assignment where id=:a")
            .setParameter("a", assignment).getSingleResult());
        setting("true");
    }

    @AfterEach void clean() {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("delete from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", TENANT).setParameter("k", VisintUniformSettings.ENABLED_KEY).executeUpdate());
    }

    void setting(String value) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into operational_setting(instance_country_id,setting_key,setting_value,updated_by_username,updated_at) values(:t,:k,:v,'test',now())
            on conflict (instance_country_id,setting_key) do update set setting_value=excluded.setting_value""")
            .setParameter("t", TENANT).setParameter("k", VisintUniformSettings.ENABLED_KEY).setParameter("v", value).executeUpdate());
    }

    void upload(UUID relief, String purpose, Path file) throws Exception {
        as("agente").contentType("image/jpeg").body(Files.readAllBytes(file))
            .put("/api/v1/operator/relief-evidence/" + relief + "/" + purpose + "?assignmentId=" + assignment).then().statusCode(200);
    }

    /** Sube las fotos y registra la revisión como lo hace el relevo; devuelve el estado. */
    String relief(UUID relief, boolean withSide) throws Exception {
        upload(relief, "entrant_full", JPG);
        if (withSide) upload(relief, "entrant_side", OTHER);
        Object[] ctx = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select s.id, p.point_id, s.post_id, r.username from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id join post p on p.id=s.post_id
            join operator_relief_evidence r on r.event_id=:e and r.purpose='entrant_full' where a.id=:a""")
            .setParameter("a", assignment).setParameter("e", relief).getSingleResult());
        ObjectNode batch = new ObjectMapper().createObjectNode().put("batchId", UUID.randomUUID().toString())
            .put("correlationId", UUID.randomUUID().toString()).put("deviceId", "relief-porte-test");
        batch.putArray("events").addObject();
        return uniform.enqueueSafely(new ReliefFaceReviews.ReliefReceived(TENANT, relief, assignment, (UUID) ctx[0], (UUID) ctx[1], (UUID) ctx[2],
            employee, ctx[3].toString(), Instant.now(), batch));
    }

    /** status, validation_type, photos, match_threshold, attempts */
    Object[] review(UUID relief) {
        return QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select v.status, v.validation_type, (select count(*) from task_execution_evidence e where e.task_execution_id=t.id), v.match_threshold, v.attempts
            from visual_review v join task_execution t on t.id=v.task_execution_id where t.group_id=:g and t.execution_type=:x""")
            .setParameter("g", relief).setParameter("x", ReliefUniformReviews.TYPE).getSingleResult());
    }

    @Test void withoutTheSidePhotoNothingIsRequested() throws Exception {
        assertEquals("NOT_REQUESTED", relief(UUID.randomUUID(), false));
    }

    @Test void disabledRequestsNothing() throws Exception {
        setting("false");
        assertEquals("NOT_REQUESTED", relief(UUID.randomUUID(), true));
    }

    @Test void bothPhotosAreReviewedOnlyByTheUniformJob() throws Exception {
        UUID id = UUID.randomUUID();
        assertEquals("QUEUED_FOR_VISINT", relief(id, true));
        Object[] v = review(id);
        assertEquals("UNIFORM", v[1]);
        assertEquals(2L, ((Number) v[2]).longValue());
        assertNull(v[3], "el umbral lo controla VISINT");
        worker.processDue();
        assertEquals("QUEUED_FOR_VISINT", review(id)[0], "el proceso general no toca Porte");
        mock.forceNextResult("PASS");
        worker.processUniformDue();
        assertEquals("PASSED", review(id)[0]);
    }

    @Test void outageIsRetried() throws Exception {
        UUID id = UUID.randomUUID();
        relief(id, true);
        mock.failNextCalls(1);
        worker.processUniformDue();
        Object[] v = review(id);
        assertEquals("ERROR_RETRYABLE", v[0]);
        assertEquals(1, ((Number) v[4]).intValue());
    }
}
