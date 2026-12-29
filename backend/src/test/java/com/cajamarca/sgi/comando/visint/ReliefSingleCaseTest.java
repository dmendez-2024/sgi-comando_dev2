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
            em.createNativeQuery("delete from incident_notification where id=:id or payload_json like :mark").setParameter("id", relief).setParameter("mark", "%" + relief + "%").executeUpdate();
            if (reassigned != null) em.createNativeQuery("update operational_assignment set actual_employee_id=cast(nullif(:e,'') as uuid),status=:s,actual_assigned_at=cast(nullif(:at,'') as timestamptz) where id=:a")
                .setParameter("e", Objects.toString(reassigned[0], "")).setParameter("s", reassigned[1])
                .setParameter("at", Objects.toString(reassigned[2], "")).setParameter("a", assignment).executeUpdate();
            em.createNativeQuery("delete from operator_relief_submission where id=:id").setParameter("id", relief).executeUpdate();
            em.createNativeQuery("delete from relief_event where id=:id").setParameter("id", relief).executeUpdate();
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

    // ---- El mismo relevo, además registrado tarde ----
    UUID assignment;
    java.time.Instant start;

    /** Registra el relevo 52 minutos tarde en un turno publicado que no lo tenía y pone en él la foto rechazada. */
    @SuppressWarnings("unchecked")
    void registeredLate(UUID... reviews) {
        QuarkusTransaction.requiringNew().run(() -> {
            Object[] a = (Object[]) em.createNativeQuery("""
                select a.id, sh.starts_at, coalesce(a.actual_employee_id,a.employee_id), sh.post_id, p.point_id, a.instance_country_id
                  from operational_assignment a
                  join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                  join assignment_plan ap on ap.id=a.assignment_plan_id and ap.status in ('PUBLISHED','CLOSED')
                  join post p on p.id=sh.post_id join point pt on pt.id=p.point_id
                  join user_operational_scope o on o.scope_id=pt.company_id and o.username='coord'
                 where a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null and sh.ends_at<now()
                   and coalesce(a.actual_assigned_at,a.assigned_at,sh.starts_at)<=sh.starts_at
                   and coalesce((select min(b.published_at) from assignment_publication b where b.assignment_plan_id=a.assignment_plan_id),sh.starts_at)<=sh.starts_at
                   and not exists(select 1 from operator_relief_submission s where s.assignment_id=a.id)
                   and not exists(select 1 from incident_notification i where i.payload_json like '%RELEVO:'||a.id||'%')
                 order by sh.starts_at desc, a.id limit 1""").getSingleResult();
            assignment = (UUID) a[0];
            start = a[1] instanceof java.time.OffsetDateTime d ? d.toInstant() : (java.time.Instant) a[1];
            java.time.Instant sent = start.plusSeconds(52 * 60);
            em.createNativeQuery("insert into relief_event(id,instance_country_id,post_id,status,created_at,updated_at) values(:id,:t,:post,'COMPLETED',:at,:at)")
                .setParameter("id", relief).setParameter("t", a[5]).setParameter("post", a[3]).setParameter("at", sent).executeUpdate();
            em.createNativeQuery("""
                insert into operator_relief_submission(id,instance_country_id,assignment_id,employee_id,username,device_id,batch_id,correlation_id,payload_hash,payload_json,context_json,received_at)
                values(:id,:t,:a,:e,'prueba','prueba',:id,:id,repeat('0',64),'{}','{}',:at)""")
                .setParameter("id", relief).setParameter("t", a[5]).setParameter("a", assignment).setParameter("e", a[2]).setParameter("at", sent).executeUpdate();
            em.createNativeQuery("update task_execution set assignment_id=:a, employee_id=:e, post_id=:post, point_id=:point, executed_at=:at where id in (:x)")
                .setParameter("a", assignment).setParameter("e", a[2]).setParameter("post", a[3]).setParameter("point", a[4]).setParameter("at", sent)
                .setParameter("x", executions).executeUpdate();
            em.createNativeQuery("update visual_review set reviewed_at=:at where id in (:r)").setParameter("at", sent.plusSeconds(30)).setParameter("r", List.of(reviews)).executeUpdate();
        });
    }

    String reliefCode() { return "REV-" + assignment.toString().substring(0, 8).toUpperCase(Locale.ROOT); }
    io.restassured.specification.RequestSpecification shift(int hours) {
        return as("coord").queryParam("query", reliefCode()).queryParam("from", start.minusSeconds(3600).toString()).queryParam("to", start.plusSeconds(hours * 3600L).toString());
    }
    io.restassured.path.json.JsonPath get(io.restassured.specification.RequestSpecification r, String path) { return r.get(path).then().statusCode(200).extract().jsonPath(); }
    static final String NC = "/api/console/non-compliance/page", VIS = "/api/visint/exceptions/page";

    void incident(String payload) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into incident_notification(id,instance_country_id,company_id,code,status,created_by,updated_by,payload_json,created_at,updated_at)
            select :id,a.instance_country_id,pt.company_id,:code,'FINALIZED','coord','coord',:payload,now(),now()
              from operational_assignment a join shift_occurrence sh on sh.id=a.shift_occurrence_id join post p on p.id=sh.post_id join point pt on pt.id=p.point_id where a.id=:a""")
            .setParameter("id", relief).setParameter("code", "INC-P-" + relief.toString().substring(0, 8)).setParameter("payload", payload).setParameter("a", assignment).executeUpdate());
    }

    @Test void aLateReliefWithARejectedPhotoIsOneRow() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        var vis = get(shift(6), VIS);
        assertEquals(1, vis.getInt("total"), "se encuentra por el código del relevo");
        assertEquals(reliefCode(), vis.getString("items[0].late.code"));
        assertEquals(1, get(as("coord").queryParam("query", "Registró el relevo a las").queryParam("from", start.minusSeconds(3600).toString()).queryParam("to", start.plusSeconds(6 * 3600).toString()), VIS)
            .getList("items.findAll { it.reviewId == '" + face + "' }").size(), "y por el texto de la tardanza");
        assertEquals(start, java.time.Instant.parse(vis.getString("items[0].late.expectedFrom")));
        assertEquals("PENDING", vis.getString("items[0].consoleStatus"));
        assertEquals(0, get(shift(6).queryParam("withoutVisintCase", "true"), NC).getInt("total"), "no sale otra vez como incumplimiento");
        // La tarjeta de incumplimientos lo sigue contando, y lo muestra como el mismo caso.
        var nc = get(shift(6), NC);
        assertEquals(1, nc.getInt("total"));
        assertEquals(face.toString(), nc.getString("items[0].visint.reviewId"));
        assertEquals(0, get(shift(6).queryParam("unhandled", "true").queryParam("withoutPendingVisint", "true"), NC).getInt("total"), "Atención lo cuenta una vez, como VISINT");
        assertEquals(1, get(as("coord").queryParam("query", code(face)), VIS).getInt("total"), "y por el código de la foto");
        assertEquals(1, get(as("coord").queryParam("query", reliefCode()), "/api/visint/exceptions/pending/summary").getInt("human"), "la tarjeta Pendientes VISINT también lo encuentra");
        assertEquals(1, get(as("coord").queryParam("query", reliefCode()).queryParam("kind", "HUMAN"), "/api/visint/exceptions/pending/page").getInt("total"));
    }

    /** El período termina entre la hora del turno y la revisión de la foto: el relevo no desaparece de ninguno de los dos. */
    @Test void theCaseIsNeverLostBetweenTwoPeriods() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        var before = get(as("coord").queryParam("query", reliefCode()).queryParam("from", start.minusSeconds(3600).toString()).queryParam("to", start.plusSeconds(1800).toString())
            .queryParam("withoutVisintCase", "true"), NC);
        assertEquals(1, before.getInt("total"));
        assertEquals(face.toString(), before.getString("items[0].visint.reviewId"));
    }

    /** En ese período la fila entra por la hora del turno, pero filtra, busca y se muestra con el estado del caso unido. */
    @Test void theRowOfTheOtherPeriodFollowsTheMergedState() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        java.util.function.BiFunction<String, String, Integer> total = (code, state) -> {
            var r = as("coord").queryParam("query", code).queryParam("from", start.minusSeconds(3600).toString()).queryParam("to", start.plusSeconds(1800).toString()).queryParam("withoutVisintCase", "true");
            return get(state == null ? r : r.queryParam("monitoring", state), NC).getInt("total");
        };
        assertEquals(1, total.apply(code(face), null), "también por el código de la foto");
        assertEquals(1, total.apply(reliefCode(), "Pendiente"));
        for (String management : List.of("Efectuado (con obs)", "Efectuado"))
            assertEquals(get(shift(6).queryParam("management", management), VIS).getInt("total"), get(shift(6).queryParam("management", management), NC).getInt("total"), management);
        decide(face, "DISMISSED", "Sí es el agente", List.of(face));
        assertEquals(0, total.apply(reliefCode(), "Pendiente"));
        assertEquals(1, total.apply(reliefCode(), "Aprobado"));
    }

    /** No cumple y falta emitir el incidente: sigue pidiendo atención hasta que se emite. */
    @Test void itNeedsAttentionUntilTheIncidentIsIssued() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        decide(face, "CONFIRMED", "No es el agente", List.of(face));
        java.util.function.IntSupplier attention = () -> get(shift(6).queryParam("unhandled", "true").queryParam("withoutPendingVisint", "true"), NC).getInt("total");
        assertEquals(1, attention.getAsInt());
        incident("{\"visintReviewId\":\"" + face + "\",\"nonComplianceId\":\"RELEVO:" + assignment + "\",\"collaboratorIds\":[],\"sanction\":false}");
        assertEquals(0, attention.getAsInt());
    }

    Object[] reassigned;
    /** El turno pasó a otro agente: el caso unido se encuentra por el incidente del anterior y su Historial cuenta las dos partes. */
    @Test void thePreviousAgentStaysInTheCase() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        UUID before = QuarkusTransaction.requiringNew().call(() -> {
            Object[] a = (Object[]) em.createNativeQuery("select actual_employee_id,status,actual_assigned_at,coalesce(actual_employee_id,employee_id),instance_country_id from operational_assignment where id=:a")
                .setParameter("a", assignment).getSingleResult();
            reassigned = new Object[]{a[0], a[1], a[2] instanceof java.time.OffsetDateTime d ? d.toInstant() : a[2]};
            UUID now = (UUID) em.createNativeQuery("select employee_id from employee_operational_snapshot where instance_country_id=:t and employee_id<>:e and full_name is not null order by employee_id limit 1")
                .setParameter("t", a[4]).setParameter("e", a[3]).getSingleResult();
            java.time.Instant sent = start.plusSeconds(100 * 60);
            em.createNativeQuery("update operational_assignment set actual_employee_id=:e,status='REASSIGNED',actual_assigned_at=:at where id=:a")
                .setParameter("e", now).setParameter("at", start.plusSeconds(300)).setParameter("a", assignment).executeUpdate();
            em.createNativeQuery("update operator_relief_submission set employee_id=:e,received_at=:at where id=:id").setParameter("e", now).setParameter("at", sent).setParameter("id", relief).executeUpdate();
            em.createNativeQuery("update task_execution set employee_id=:e,executed_at=:at where id in (:x)").setParameter("e", now).setParameter("at", sent).setParameter("x", executions).executeUpdate();
            em.createNativeQuery("update visual_review set reviewed_at=:at where id=:r").setParameter("at", sent.plusSeconds(30)).setParameter("r", face).executeUpdate();
            return (UUID) a[3];
        });
        incident("{\"nonComplianceId\":\"RELEVO:" + assignment + ":" + before + "\",\"collaboratorIds\":[\"" + before + "\"],\"sanction\":false}");
        String code = "INC-P-" + relief.toString().substring(0, 8);
        var p = get(as("coord").queryParam("query", code).queryParam("from", start.minusSeconds(3600).toString()).queryParam("to", start.plusSeconds(6 * 3600).toString()), VIS);
        assertEquals(1, p.getInt("total"), "se encuentra por el incidente del agente anterior");
        assertEquals("PENDING", p.getString("items[0].consoleStatus"), "la falta del anterior no decide la del actual");
        assertEquals(code, p.getString("items[0].late.previous[0].code"));
        String history = as("coord").get("/api/console/cases/visint:" + face + "/timeline").then().statusCode(200).extract().asString();
        assertTrue(history.contains("Tardío") && history.contains(code), history);
        assertEquals(1, history.split("Registró la ejecución", -1).length - 1, history);
        // El incidente del agente actual, por los dos motivos, sale una vez, y la decisión es de su falta: nada queda pendiente a su nombre.
        decide(face, "CONFIRMED", "No es el agente", List.of(face));
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into incident_notification(id,instance_country_id,company_id,code,status,created_by,updated_by,payload_json,created_at,updated_at)
            select :id,instance_country_id,company_id,:code,'FINALIZED','coord','coord',:payload,now(),now() from incident_notification where id=:first""")
            .setParameter("id", UUID.randomUUID()).setParameter("code", "INC-Q-" + relief.toString().substring(0, 8)).setParameter("first", relief)
            .setParameter("payload", "{\"visintReviewId\":\"" + face + "\",\"nonComplianceId\":\"" + p.getString("items[0].late.caseId") + "\",\"collaboratorIds\":[],\"sanction\":false,\"prueba\":\"" + relief + "\"}").executeUpdate());
        var closed = as("coord").get("/api/console/cases/visint:" + face + "/timeline").then().statusCode(200).extract();
        assertEquals(1, closed.asString().split("Emitió el incidente INC-Q-", -1).length - 1, closed.asString());
        List<Map<String, Object>> decision = closed.jsonPath().getList("findAll { it.state == 'Comando: Rechazado' }");
        assertTrue(!decision.isEmpty() && decision.stream().allMatch(e -> e.get("fault") != null), closed.asString());
    }

    @Test void oneDecisionClosesTheWholeRelief() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        var r = decide(face, "DISMISSED", "Sí es el agente; avisó de la demora", List.of(face));
        assertEquals("DISCARDED", r.getString("consoleStatus"));
        assertEquals(reliefCode(), r.getString("late.code"));
        assertEquals(1, get(shift(6).queryParam("monitoring", "Aprobado"), VIS).getInt("total"));
        assertEquals(0, get(shift(6).queryParam("unhandled", "true").queryParam("withoutPendingVisint", "true"), NC).getInt("total"));
    }

    /** La tardanza ya se había gestionado: el caso sigue Pendiente hasta decidir la foto y después queda rechazado, sin perder el incidente. */
    @Test void theIncidentOfTheDelayIsKept() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        incident("{\"nonComplianceId\":\"RELEVO:" + assignment + "\",\"collaboratorIds\":[],\"sanction\":false}");
        var pending = get(shift(6), VIS);
        assertEquals("PENDING", pending.getString("items[0].consoleStatus"));
        assertEquals("FINALIZED", pending.getString("items[0].late.incident.status"));
        assertEquals(1, get(shift(6).queryParam("monitoring", "Pendiente"), VIS).getInt("total"));
        assertEquals("CONFIRMED", decide(face, "DISMISSED", "Sí es el agente", List.of(face)).getString("consoleStatus"));
        assertEquals(1, get(shift(6).queryParam("monitoring", "Rechazado sin sanción"), VIS).getInt("total"));
        assertEquals(0, get(shift(6).queryParam("monitoring", "Aprobado"), VIS).getInt("total"));
        String history = as("coord").get("/api/console/cases/visint:" + face + "/timeline").then().statusCode(200).extract().asString();
        assertTrue(history.contains("Incidente emitido") && history.contains("INC-P-"), history);
    }

    @Test void oneIncidentForBothReasonsAppearsOnceInTheHistory() {
        UUID face = rejected("RELIEF_FACE_CAPTURED", "FACE", 1);
        registeredLate(face);
        decide(face, "CONFIRMED", "No es el agente", List.of(face));
        incident("{\"visintReviewId\":\"" + face + "\",\"nonComplianceId\":\"RELEVO:" + assignment + "\",\"collaboratorIds\":[],\"sanction\":false}");
        var p = get(shift(6), VIS);
        assertEquals("CONFIRMED", p.getString("items[0].consoleStatus"));
        assertEquals(p.getString("items[0].incident.id"), p.getString("items[0].late.incident.id"));
        String history = as("coord").get("/api/console/cases/visint:" + face + "/timeline").then().statusCode(200).extract().asString();
        assertEquals(1, history.split("Emitió el incidente", -1).length - 1, history);
    }

    io.restassured.path.json.JsonPath decide(UUID review, String decision, String comment, List<UUID> seen) {
        return as("coord").contentType("application/json").body(Map.of("decision", decision, "comment", comment, "seen", seen))
            .post("/api/visint/exceptions/" + review + "/decision").then().statusCode(200).extract().jsonPath();
    }
}
