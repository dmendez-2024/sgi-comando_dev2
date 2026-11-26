package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.rrhh.DhoEmployeePhotoAdapter;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.nio.file.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.LongFunction;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.*;
import static org.hamcrest.Matchers.*;

/**
 * Foto estándar del rostro para la selfie del relevo (GET /api/v1/operator/face-reference): la foto del agente en DHO
 * (doble de prueba), del entrante (la asignación) o del saliente esperado (turno anterior inmediato del mismo Puesto).
 */
@QuarkusTest
class OperatorFaceReferenceTest {
    static final Path JPG = Path.of("src/test/resources/fixtures/sample.jpg"), OTHER = Path.of("src/test/resources/fixtures/sample2.jpg");
    static final String TENANT = "11111111-1111-1111-1111-111111111111";
    static final String COMPANY = "20000000-0000-0000-0000-000000000001";

    @Inject EntityManager em;

    /** Lo que responde el DHO de prueba por personaId. */
    static volatile LongFunction<DhoEmployeePhotoAdapter.EmployeePhoto> dhoAnswer = id -> null;

    UUID agent, otherAgent;
    long otherPersona;
    byte[] agentPhoto, otherPhoto;
    final List<UUID> created = new ArrayList<>();

    @BeforeEach void setUp() throws Exception {
        QuarkusMock.installMockForType(new DhoEmployeePhotoAdapter() {
            @Override public EmployeePhoto fetch(long personaId) { return dhoAnswer.apply(personaId); }
        }, DhoEmployeePhotoAdapter.class);
        ensureAgentAssignment(em);
        agentPhoto = Files.readAllBytes(JPG);
        otherPhoto = Files.readAllBytes(OTHER);
        QuarkusTransaction.requiringNew().run(() -> {
            agent = (UUID) em.createNativeQuery("select employee_id from employee_operational_snapshot where instance_country_id=cast(:t as uuid) and persona_id=:p")
                .setParameter("t", TENANT).setParameter("p", AGENT_PERSONA_ID).getSingleResult();
            Object[] other = (Object[]) em.createNativeQuery("""
                select employee_id,persona_id from employee_operational_snapshot where instance_country_id=cast(:t as uuid) and company_id=cast(:c as uuid)
                  and employee_id<>:a and persona_id is not null and persona_id<>:p order by full_name limit 1""")
                .setParameter("t", TENANT).setParameter("c", COMPANY).setParameter("a", agent).setParameter("p", AGENT_PERSONA_ID).getSingleResult();
            otherAgent = (UUID) other[0];
            otherPersona = ((Number) other[1]).longValue();
        });
        dhoAnswer = id -> id == AGENT_PERSONA_ID ? new DhoEmployeePhotoAdapter.EmployeePhoto(agentPhoto, "image/jpeg")
            : id == otherPersona ? new DhoEmployeePhotoAdapter.EmployeePhoto(otherPhoto, "image/jpeg") : null;
    }

    /** Las asignaciones de la prueba no quedan vigentes para otras pruebas. */
    @AfterEach void cleanUp() {
        dhoAnswer = id -> null;
        if (created.isEmpty()) return;
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("update operational_assignment set status='REMOVED' where id in (:ids)")
            .setParameter("ids", created).executeUpdate());
    }

    /** Turno en GGTT01 con milisegundos aleatorios: ningún turno de otra prueba termina justo cuando empieza. */
    UUID shift(Instant start, Instant end) {
        UUID id = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at)
            values(:id,cast(:t as uuid),:post,:s,:e,true,now(),now())""")
            .setParameter("id", id).setParameter("t", TENANT).setParameter("post", POST_GGTT01).setParameter("s", start).setParameter("e", end).executeUpdate());
        return id;
    }

    UUID assign(UUID shift, UUID employee) {
        UUID id = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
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
                .setParameter("id", id).setParameter("e", employee).setParameter("c", COMPANY).setParameter("s", shift).executeUpdate();
        });
        created.add(id);
        return id;
    }

    Instant currentStart() { return Instant.now().plus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS).plusMillis(1 + new Random().nextInt(998)); }

    io.restassured.response.ValidatableResponse faceReference(UUID assignment, String agentParam) {
        String query = "/api/v1/operator/face-reference?assignmentId=" + assignment + (agentParam == null ? "" : "&agent=" + agentParam);
        return as("agente").accept("image/jpeg").get(query).then();
    }

    /** Sin agent: la foto de DHO del agente de la asignación, sin caché. */
    @Test void entrantGetsTheirOwnDhoPhoto() {
        Instant start = currentStart();
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), agent);
        byte[] body = faceReference(assignment, null).statusCode(200).contentType("image/jpeg")
            .header("Cache-Control", containsString("no-store")).extract().asByteArray();
        Assertions.assertArrayEquals(agentPhoto, body);
    }

    /** OUTGOING: la foto del agente del turno anterior inmediato del mismo Puesto. */
    @Test void outgoingGetsTheExpectedOutgoingAgentPhoto() {
        Instant start = currentStart();
        assign(shift(start.minus(12, ChronoUnit.HOURS), start), otherAgent);
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), agent);
        byte[] body = faceReference(assignment, "OUTGOING").statusCode(200).contentType("image/jpeg").extract().asByteArray();
        Assertions.assertArrayEquals(otherPhoto, body);
    }

    /** Sin turno anterior inmediato no hay saliente: 404. */
    @Test void outgoingWithoutPreviousShiftIsNotFound() {
        Instant start = currentStart();
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), agent);
        faceReference(assignment, "OUTGOING").statusCode(404);
    }

    /** DHO sin foto del agente: 404, y la app muestra "Imagen no disponible". */
    @Test void missingDhoPhotoIsNotFound() {
        dhoAnswer = id -> null;
        Instant start = currentStart();
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), agent);
        faceReference(assignment, null).statusCode(404);
    }

    /** DHO caído: 503 (temporal). */
    @Test void dhoOutageIsServiceUnavailable() {
        dhoAnswer = id -> { throw new InterconnectionException("DHO_DOWN", "DHO no responde"); };
        Instant start = currentStart();
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), agent);
        faceReference(assignment, null).statusCode(503);
    }

    /** La asignación de otro agente no da acceso a ninguna foto. */
    @Test void assignmentOfAnotherAgentIsForbidden() {
        Instant start = currentStart();
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), otherAgent);
        faceReference(assignment, null).statusCode(403);
        faceReference(assignment, "OUTGOING").statusCode(403);
    }

    /** Parámetros inválidos. */
    @Test void invalidParametersAreRejected() {
        Instant start = currentStart();
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), agent);
        faceReference(assignment, "SUPERVISOR").statusCode(400);
        as("agente").accept("image/jpeg").get("/api/v1/operator/face-reference").then().statusCode(400);
    }

    /** Sin sesión no hay foto. */
    @Test void anonymousIsUnauthorized() {
        Instant start = currentStart();
        UUID assignment = assign(shift(start, start.plus(12, ChronoUnit.HOURS)), agent);
        io.restassured.RestAssured.given().accept("image/jpeg").get("/api/v1/operator/face-reference?assignmentId=" + assignment).then().statusCode(401);
    }
}
