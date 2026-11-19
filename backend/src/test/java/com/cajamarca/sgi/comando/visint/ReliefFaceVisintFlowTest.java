package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.operator.ReliefFaceReviews;
import com.cajamarca.sgi.comando.rrhh.DhoEmployeePhotoAdapter;
import com.cajamarca.sgi.comando.storage.Digests;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.function.LongFunction;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * VISINT FACE en el relevo: la foto entrant_face queda como ejecución RELIEF_FACE_CAPTURED con una revisión FACE, y el worker
 * envía a VISINT (simulado) la foto del empleado consultada en DHO (doble de prueba) como referencia.
 */
@QuarkusTest
class ReliefFaceVisintFlowTest {
    static final Path JPG = Path.of("src/test/resources/fixtures/sample.jpg"), OTHER = Path.of("src/test/resources/fixtures/sample2.jpg");
    static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Inject EntityManager em;
    @Inject ReliefFaceReviews faces;
    @Inject VisualReviewWorker worker;
    @Inject MockVisintAdapter mock;

    /** Lo que responde el DHO de prueba por personaId. */
    static volatile LongFunction<DhoEmployeePhotoAdapter.EmployeePhoto> dhoAnswer = id -> null;

    UUID assignment, employee;
    Long originalPersona;
    byte[] photo;

    @BeforeEach void setUp() throws Exception {
        QuarkusMock.installMockForType(new DhoEmployeePhotoAdapter() {
            @Override public EmployeePhoto fetch(long personaId) { return dhoAnswer.apply(personaId); }
        }, DhoEmployeePhotoAdapter.class);
        worker.processDue(); // revisiones de otras pruebas: que no consuman las respuestas forzadas de esta
        assignment = ensureAgentAssignment(em);
        photo = Files.readAllBytes(JPG);
        employee = QuarkusTransaction.requiringNew().call(() -> (UUID) em.createNativeQuery("select employee_id from operational_assignment where id=:a")
            .setParameter("a", assignment).getSingleResult());
        originalPersona = QuarkusTransaction.requiringNew().call(() -> {
            List<?> rows = em.createNativeQuery("select persona_id from employee_operational_snapshot where instance_country_id=:t and employee_id=:e")
                .setParameter("t", TENANT).setParameter("e", employee).getResultList();
            return rows.isEmpty() || rows.get(0) == null ? null : ((Number) rows.get(0)).longValue();
        });
        // La validación de rostro se activa solo por base (operational_setting de la instancia).
        setting(com.cajamarca.sgi.comando.settings.VisintFaceSettings.ENABLED_KEY, "true");
        setting(com.cajamarca.sgi.comando.settings.VisintFaceSettings.THRESHOLD_KEY, "0.70");
    }

    @AfterEach void restorePersona() {
        setPersona(originalPersona); dhoAnswer = id -> null;
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("delete from operational_setting where instance_country_id=:t and setting_key in (:a,:b)")
            .setParameter("t", TENANT).setParameter("a", com.cajamarca.sgi.comando.settings.VisintFaceSettings.ENABLED_KEY)
            .setParameter("b", com.cajamarca.sgi.comando.settings.VisintFaceSettings.THRESHOLD_KEY).executeUpdate());
    }

    /** Parámetro de la instancia en operational_setting. */
    void setting(String key, String value) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into operational_setting(instance_country_id,setting_key,setting_value,updated_by_username,updated_at) values(:t,:k,:v,'test',now())
            on conflict (instance_country_id,setting_key) do update set setting_value=excluded.setting_value""")
            .setParameter("t", TENANT).setParameter("k", key).setParameter("v", value).executeUpdate());
    }

    /** Apagada en la base: el relevo no registra la foto de rostro ni crea revisión. */
    @Test void disabledInTheDatabaseRequestsNothing() {
        setting(com.cajamarca.sgi.comando.settings.VisintFaceSettings.ENABLED_KEY, "false");
        UUID eventId = UUID.randomUUID();
        as("agente").contentType("image/jpeg").body(photo)
            .put("/api/v1/operator/relief-evidence/" + eventId + "/entrant_face?assignmentId=" + assignment).then().statusCode(200);
        ObjectNode batch = new ObjectMapper().createObjectNode().put("batchId", UUID.randomUUID().toString())
            .put("correlationId", UUID.randomUUID().toString()).put("deviceId", "relief-face-test");
        batch.putArray("events").addObject();
        String status = QuarkusTransaction.requiringNew().call(() -> faces.enqueue(TENANT, eventId, assignment, UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), employee, "agente", Instant.now(), batch));
        assertEquals("NOT_REQUESTED", status);
        assertEquals(0L, ((Number) QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
            "select count(*) from task_execution where group_id=:g").setParameter("g", eventId).getSingleResult())).longValue());
    }

    void setPersona(Long personaId) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery(
            "update employee_operational_snapshot set persona_id=cast(:p as bigint) where instance_country_id=:t and employee_id=:e")
            .setParameter("p", personaId).setParameter("t", TENANT).setParameter("e", employee).executeUpdate());
    }

    /** Sube entrant_face del relevo y lo registra como lo hace OperatorResource.submit; devuelve [estado, id de la ejecución]. */
    Object[] relief() {
        UUID eventId = UUID.randomUUID();
        String evidenceId = as("agente").contentType("image/jpeg").body(photo)
            .put("/api/v1/operator/relief-evidence/" + eventId + "/entrant_face?assignmentId=" + assignment).then().statusCode(200).extract().path("evidenceId");
        Object[] ctx = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select s.id, p.point_id, s.post_id, r.username from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id join post p on p.id=s.post_id
            join operator_relief_evidence r on r.id=cast(:ev as uuid) where a.id=:a""")
            .setParameter("a", assignment).setParameter("ev", evidenceId).getSingleResult());
        ObjectNode batch = new ObjectMapper().createObjectNode().put("batchId", UUID.randomUUID().toString())
            .put("correlationId", UUID.randomUUID().toString()).put("deviceId", "relief-face-test");
        batch.putArray("events").addObject().put("latitude", -2.9).put("longitude", -79.0);
        String status = QuarkusTransaction.requiringNew().call(() -> faces.enqueue(TENANT, eventId, assignment, (UUID) ctx[0], (UUID) ctx[1], (UUID) ctx[2],
            employee, ctx[3].toString(), Instant.now(), batch));
        UUID execution = QuarkusTransaction.requiringNew().call(() -> (UUID) em.createNativeQuery(
            "select id from task_execution where group_id=:g and execution_type=:x").setParameter("g", eventId).setParameter("x", ReliefFaceReviews.TYPE).getSingleResult());
        return new Object[]{status, execution, evidenceId};
    }

    /** status, result, validation_type, reference_employee_id, reference_sha256, standard_target_type, match_threshold, last_error, attempts, matched_standard_image_id */
    Object[] review(UUID execution) {
        return QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select status, result, validation_type, reference_employee_id, reference_sha256, standard_target_type, match_threshold, last_error, attempts, matched_standard_image_id
            from visual_review where task_execution_id=:x""").setParameter("x", execution).getSingleResult());
    }

    @Test void entrantFaceIsQueuedAsFaceReviewReusingTheStoredPhoto() {
        Object[] r = relief();
        assertEquals("QUEUED_FOR_VISINT", r[0]);
        Object[] v = review((UUID) r[1]);
        assertEquals("QUEUED_FOR_VISINT", v[0]);
        assertEquals("FACE", v[2]);
        assertEquals(employee, v[3], "la referencia es el propio agente entrante");
        assertEquals(VisualReviewService.EMPLOYEE_REFERENCE, v[5]);
        assertEquals(0.70, ((Number) v[6]).doubleValue(), 0.0001, "umbral de operational_setting (visint.relief_face.match_threshold)");
        assertEquals(0L, ((Number) QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
            "select count(*) from visual_review_standard s join visual_review r on r.id=s.review_id where r.task_execution_id=:x")
            .setParameter("x", r[1]).getSingleResult())).longValue(), "FACE no usa fotos estándar");
        Object[] same = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select e.object_key, r.object_key from task_execution_evidence te join evidence_object e on e.id=te.evidence_id
            join operator_relief_evidence r on r.id=cast(:ev as uuid) where te.task_execution_id=:x""")
            .setParameter("ev", r[2]).setParameter("x", r[1]).getSingleResult());
        assertEquals(same[1], same[0], "VISINT usa el mismo objeto de MinIO, sin copiarlo");
    }

    @Test void sameFaceAsDhoPasses() {
        dhoAnswer = id -> id == AGENT_PERSONA_ID ? new DhoEmployeePhotoAdapter.EmployeePhoto(photo, "image/jpeg") : null;
        UUID execution = (UUID) relief()[1];
        worker.processDue();
        Object[] v = review(execution);
        assertEquals("PASSED", v[0]);
        assertEquals("PASS", v[1]);
        assertEquals(Digests.sha256Hex(photo), v[4].toString().trim(), "queda la huella de la foto de DHO enviada");
        assertNull(v[9], "la referencia de DHO no es una foto estándar");
    }

    @Test void differentFaceForcedFailIsStored() throws Exception {
        byte[] other = Files.readAllBytes(OTHER);
        dhoAnswer = id -> new DhoEmployeePhotoAdapter.EmployeePhoto(other, "image/jpeg");
        UUID execution = (UUID) relief()[1];
        mock.forceNextResult("FAIL");
        worker.processDue();
        Object[] v = review(execution);
        assertEquals("FAILED", v[0]);
        assertEquals(Digests.sha256Hex(other), v[4].toString().trim());
    }

    @Test void employeeWithoutPersonaEndsWithoutRetry() {
        // El relevo necesita la persona (IDENT identifica al agente por ella): se quita después, antes de enviar a VISINT.
        UUID execution = (UUID) relief()[1];
        setPersona(null);
        worker.processDue();
        Object[] v = review(execution);
        assertEquals("ERROR_FINAL", v[0]);
        assertTrue(v[7].toString().contains("persona"), v[7].toString());
    }

    @Test void dhoWithoutPhotoEndsWithoutRetry() {
        dhoAnswer = id -> null;
        UUID execution = (UUID) relief()[1];
        worker.processDue();
        Object[] v = review(execution);
        assertEquals("ERROR_FINAL", v[0]);
        assertTrue(v[7].toString().contains("DHO"), v[7].toString());
    }

    /**
     * Si registrar la revisión de rostro falla (aquí: asignación inexistente → violación de FK), enqueueSafely no lanza, no deja
     * nada a medias y la transacción del relevo sigue sana y se confirma.
     */
    @Test void faceRegistrationFailureDoesNotBreakTheRelief() {
        UUID eventId = UUID.randomUUID();
        as("agente").contentType("image/jpeg").body(photo)
            .put("/api/v1/operator/relief-evidence/" + eventId + "/entrant_face?assignmentId=" + assignment).then().statusCode(200);
        ObjectNode batch = new ObjectMapper().createObjectNode().put("batchId", UUID.randomUUID().toString())
            .put("correlationId", UUID.randomUUID().toString()).put("deviceId", "relief-face-test");
        batch.putArray("events").addObject();
        UUID missingAssignment = UUID.randomUUID();
        String status = QuarkusTransaction.requiringNew().call(() -> {
            String s = faces.enqueueSafely(new ReliefFaceReviews.ReliefReceived(TENANT, eventId, missingAssignment, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), employee, "agente", Instant.now(), batch));
            // La transacción "del relevo" sigue usable después de la falla.
            assertEquals(1, ((Number) em.createNativeQuery("select 1").getSingleResult()).intValue());
            return s;
        });
        assertEquals("ERROR", status);
        assertEquals(0L, ((Number) QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery(
            "select count(*) from task_execution where group_id=:g").setParameter("g", eventId).getSingleResult())).longValue(), "no queda nada a medias");
    }

    /** Un error no previsto en una revisión no frena el lote: esa queda para reintento con espera y las demás se procesan. */
    @Test void unexpectedErrorInOneReviewDoesNotStopTheOthers() {
        dhoAnswer = id -> new DhoEmployeePhotoAdapter.EmployeePhoto(photo, "image/jpeg");
        UUID broken = (UUID) relief()[1], healthy = (UUID) relief()[1];
        MockVisintAdapter simulated = new MockVisintAdapter();
        QuarkusMock.installMockForType(new VisintClient() {
            @Override public boolean simulated() { return true; }
            @Override public String mode() { return "MOCK"; }
            @Override public ReviewResult review(ReviewRequest request) {
                if (request.taskExecutionId().equals(broken)) throw new IllegalStateException("fallo inesperado");
                return simulated.review(request);
            }
        }, VisintClient.class);
        worker.processDue();
        Object[] b = review(broken), h = review(healthy);
        assertEquals("ERROR_RETRYABLE", b[0]);
        assertEquals(1, ((Number) b[8]).intValue(), "cuenta como intento");
        assertTrue(b[7].toString().contains("fallo inesperado"), b[7].toString());
        assertEquals("PASSED", h[0], "la otra revisión del lote se procesó");
    }

    @Test void dhoOutageIsRetried() {
        dhoAnswer = id -> { throw new InterconnectionException("DHO_EMPLOYEE_PHOTO_HTTP_503", "DHO caído"); };
        UUID execution = (UUID) relief()[1];
        worker.processDue();
        Object[] v = review(execution);
        assertEquals("ERROR_RETRYABLE", v[0]);
        assertEquals(1, ((Number) v[8]).intValue());
        assertTrue(v[7].toString().contains("DHO"), v[7].toString());
    }
}
