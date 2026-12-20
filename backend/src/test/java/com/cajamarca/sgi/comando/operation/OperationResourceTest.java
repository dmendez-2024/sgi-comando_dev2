package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.operator.VisintFixtures;
import com.cajamarca.sgi.comando.operator.OperatorFixtures;
import com.cajamarca.sgi.comando.visint.VisualReviewWorker;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class OperationResourceTest {
    @Inject EntityManager em;
    @Inject VisualReviewWorker worker;
    static final String POINT = "40000000-0000-0000-0000-000000000001";
    static final Path SAME = Path.of("src/test/resources/fixtures/sample.jpg"), OTHER = Path.of("src/test/resources/fixtures/sample2.jpg");

    @Test void listAndDetailShowVerdict() throws Exception {
        UUID event = VisintFixtures.executeWithPhoto(em, VisintFixtures.publishVisintPatrol(List.of(OTHER, SAME)), SAME);
        as("coord").queryParam("pointId", POINT).get("/api/operation/executions").then().statusCode(200)
            .body("find{it.id=='" + event + "'}.review.status", is("QUEUED_FOR_VISINT"))
            .body("find{it.id=='" + event + "'}.evidenceIds.size()", is(1))
            .body("find{it.id=='" + event + "'}.taskName", is("Portón prueba")).body("find{it.id=='" + event + "'}.module", is("PATRULLA"));
        worker.processDue();
        var detail = as("coord").get("/api/operation/executions/" + event).then().statusCode(200)
            .body("review.status", is("PASSED")).body("review.result", is("PASS")).body("review.simulated", is(true))
            .body("review.findings", containsString("simulado")).body("evidences.size()", is(1))
            .body("standards.size()", is(2)).body("standards[1].position", is(2))
            .body("review.reasonCode", is("OK")).body("review.modelVersion", containsString("simulado")).extract();
        assertEquals((String) detail.path("standards[1].id"), detail.path("review.matchedStandardImageId"), "coincide la foto estándar idéntica a la del agente");
    }

    @Test void servesAgentPhotoAndStandards() throws Exception {
        UUID event = VisintFixtures.executeWithPhoto(em, VisintFixtures.publishVisintPatrol(List.of(SAME, OTHER)), OTHER);
        var detail = as("coord").get("/api/operation/executions/" + event).then().statusCode(200).extract();
        assertArrayEquals(Files.readAllBytes(OTHER), as("coord").get("/api/operation/evidences/" + detail.path("evidences[0].id") + "/content").then().statusCode(200).extract().asByteArray());
        assertArrayEquals(Files.readAllBytes(SAME), as("coord").get("/api/operation/executions/" + event + "/standards/" + detail.path("standards[0].id")).then().statusCode(200).extract().asByteArray());
        assertArrayEquals(Files.readAllBytes(OTHER), as("coord").get("/api/operation/executions/" + event + "/standards/" + detail.path("standards[1].id")).then().statusCode(200).extract().asByteArray());
    }

    /** Si después se cambian las fotos estándar del Hito, Operación sigue mostrando las que se enviaron a VISINT. */
    @Test void standardsAreTheSnapshotSent() throws Exception {
        Map<String,Object> ids = VisintFixtures.publishVisintPatrol();
        UUID event = VisintFixtures.executeWithPhoto(em, ids, SAME);
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("update standard_reference_image set object_key='standard/patrol/otra.jpg' where target_type='PATROL_CHECKPOINT' and target_id=:id")
            .setParameter("id", UUID.fromString(ids.get("checkpointId").toString())).executeUpdate());
        String std = as("coord").get("/api/operation/executions/" + event).then().statusCode(200).extract().path("standards[0].id");
        assertArrayEquals(Files.readAllBytes(SAME), as("coord").get("/api/operation/executions/" + event + "/standards/" + std).then().statusCode(200).extract().asByteArray());
    }

    @Test void retryOnlyFromErrorAndNotForAgents() throws Exception {
        UUID event = VisintFixtures.executeWithPhoto(em, VisintFixtures.publishVisintPatrol(), SAME);
        String review = as("coord").get("/api/operation/executions/" + event).then().statusCode(200).extract().path("review.id");
        as("coord").post("/api/operation/visual-reviews/" + review + "/retry").then().statusCode(409);
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("update visual_review set status='ERROR_FINAL', attempts=5 where id=:id")
            .setParameter("id", UUID.fromString(review)).executeUpdate());
        as("agente").post("/api/operation/visual-reviews/" + review + "/retry").then().statusCode(403);
        as("coord").post("/api/operation/visual-reviews/" + review + "/retry").then().statusCode(200)
            .body("status", is("QUEUED_FOR_VISINT")).body("attempts", is(0));
    }

    @Test void agentsCannotListOperation() {
        as("agente").queryParam("pointId", POINT).get("/api/operation/executions").then().statusCode(403);
    }

    @Test void effectiveAbsenceListsThePublishedEffectiveAssigneeOfTheCurrentShift() {
        UUID assignment = OperatorFixtures.ensureAgentAssignment(em);
        String employeeId = QuarkusTransaction.requiringNew().call(() -> String.valueOf(em.createNativeQuery("""
            select coalesce(actual_employee_id,employee_id) from operational_assignment where id=:assignment
            """).setParameter("assignment", assignment).getSingleResult()));

        as("coord").queryParam("postId", OperatorFixtures.POST_GGTT01)
            .get("/api/operation/points/" + POINT + "/effective-absence-options").then().statusCode(200)
            .body("find { it.assignmentId == '" + assignment + "' }.employeeId", is(employeeId))
            .body("find { it.assignmentId == '" + assignment + "' }.shiftId", notNullValue())
            .body("find { it.assignmentId == '" + assignment + "' }.postId", is(OperatorFixtures.POST_GGTT01.toString()));
    }

    /**
     * Un Puesto con dos turnos en curso a la misma hora (uno por guardia): la cobertura de la inasistencia efectiva
     * debe usar el turno de la persona ausente, no el primero que empezó (que puede ser el vacío).
     */
    @Test void coverageUsesTheAbsentPersonsShiftWhenShiftsOverlap() {
        UUID assignment = OperatorFixtures.ensureAgentAssignment(em);
        UUID staffed = QuarkusTransaction.requiringNew().call(() -> (UUID) em.createNativeQuery(
            "select shift_occurrence_id from operational_assignment where id=:a").setParameter("a", assignment).getSingleResult());
        // Id menor que cualquier UUID aleatorio: en un empate por hora de inicio quedaría primero.
        UUID empty = UUID.fromString("00000000-0000-0000-0000-0000000000e1");
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at)
            select :id,instance_country_id,post_id,starts_at,ends_at,required,now(),now() from shift_occurrence where id=:s
            """).setParameter("id", empty).setParameter("s", staffed).executeUpdate());
        try {
            // "presidente" puede cubrir el turno en curso; el coordinador no (recibiría currentShift=null).
            String post = OperatorFixtures.POST_GGTT01.toString();
            as("presidente").queryParam("postId", post).get("/api/operation/points/" + POINT + "/coverage-options")
                .then().statusCode(200).body("currentShift.id", is(staffed.toString()));
            as("presidente").queryParam("postId", post).queryParam("shiftId", staffed.toString())
                .get("/api/operation/points/" + POINT + "/coverage-options")
                .then().statusCode(200).body("currentShift.id", is(staffed.toString()));
            as("presidente").queryParam("postId", post).queryParam("shiftId", empty.toString())
                .get("/api/operation/points/" + POINT + "/coverage-options")
                .then().statusCode(200).body("currentShift.id", is(empty.toString()));
        } finally {
            QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("delete from shift_occurrence where id=:id")
                .setParameter("id", empty).executeUpdate());
        }
    }

    /**
     * Candidatos de cobertura (CoverageRestRule): no sale quien no descansó desde su último turno al menos la duración de
     * ese turno; sí sale quien sí, aunque haya trabajado el turno previo del mismo Puesto. ADELANTO con el único turno suyo
     * que empieza antes de descansar la duración de la jornada cubierta, aunque no empiece justo al terminar (cualquier
     * horario); un turno posterior a ese descanso se respeta.
     */
    @Test void coverageCandidatesSkipOnlyWhoComesFromTheImmediatelyPreviousShift() {
        UUID assignment = OperatorFixtures.ensureAgentAssignment(em);
        Object[] current = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select a.shift_occurrence_id, coalesce(a.actual_employee_id,a.employee_id)
            from operational_assignment a where a.id=:a""").setParameter("a", assignment).getSingleResult());
        UUID staffedShift = current[0] instanceof UUID u ? u : UUID.fromString(current[0].toString());
        String agent = current[1].toString();
        String absent = QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery("""
            select e.employee_id::text from employee_operational_snapshot e
            where e.company_id='20000000-0000-0000-0000-000000000001' and e.employee_id<>cast(:agent as uuid)
            order by e.full_name limit 1""").setParameter("agent", agent).getSingleResult().toString());
        UUID adjacent = UUID.fromString("00000000-0000-0000-0000-0000000000e4"), later = UUID.fromString("00000000-0000-0000-0000-0000000000e5");
        UUID nextDay = UUID.fromString("00000000-0000-0000-0000-0000000000e6"), glued = UUID.fromString("00000000-0000-0000-0000-0000000000e7");
        List<UUID> absentAssignments = List.of(UUID.randomUUID(), UUID.randomUUID());
        UUID nextDayAssignment = UUID.randomUUID(), gluedAssignment = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            // adjacent empieza justo cuando termina el turno del agente (doblaría); later, 12 h después (no es turno seguido).
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at)
                select :id,instance_country_id,post_id,ends_at,ends_at+interval '12 hours',required,now(),now() from shift_occurrence where id=:s
                """).setParameter("id", adjacent).setParameter("s", staffedShift).executeUpdate();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at)
                select :id,instance_country_id,post_id,ends_at+interval '12 hours',ends_at+interval '24 hours',required,now(),now() from shift_occurrence where id=:s
                """).setParameter("id", later).setParameter("s", staffedShift).executeUpdate();
            List<UUID> shifts = List.of(adjacent, later);
            for (int i = 0; i < shifts.size(); i++)
                em.createNativeQuery("""
                    insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                    select :id,instance_country_id,assignment_plan_id,:shift,cast(:employee as uuid),'PUBLISHED',now(),now()
                    from operational_assignment where id=:a""")
                    .setParameter("id", absentAssignments.get(i)).setParameter("shift", shifts.get(i))
                    .setParameter("employee", absent).setParameter("a", assignment).executeUpdate();
        });
        try {
            as("presidente").queryParam("postId", OperatorFixtures.POST_GGTT01.toString()).queryParam("employeeId", absent)
                .get("/api/operation/points/" + POINT + "/coverage-options").then().statusCode(200)
                .body("nextShifts.id", contains(adjacent.toString(), later.toString()))
                .body("nextShifts[0].candidates.employeeId", not(hasItem(agent)))
                .body("nextShifts[1].candidates.employeeId", hasItem(agent));

            // Un turno del agente un día después de "later" (fuera del descanso de 12 h) se respeta: sale libre, sin ADELANTO.
            String upcomingOfAgent = "nextShifts[1].candidates.find { it.employeeId == '" + agent + "' }.upcoming.shiftId";
            agentShift(nextDay, later, "interval '1 day'", nextDayAssignment, agent, assignment);
            as("presidente").queryParam("postId", OperatorFixtures.POST_GGTT01.toString()).queryParam("employeeId", absent)
                .get("/api/operation/points/" + POINT + "/coverage-options").then().statusCode(200)
                .body(upcomingOfAgent, empty());
            // Un turno que empieza 1 h después de "later" (antes salía libre por no empezar justo al terminar): no descansaría
            // las 12 h cubiertas, así que es el que se ofrece liberar.
            agentShift(glued, later, "interval '1 hour'", gluedAssignment, agent, assignment);
            as("presidente").queryParam("postId", OperatorFixtures.POST_GGTT01.toString()).queryParam("employeeId", absent)
                .get("/api/operation/points/" + POINT + "/coverage-options").then().statusCode(200)
                .body(upcomingOfAgent, contains(glued.toString()));
        } finally {
            QuarkusTransaction.requiringNew().run(() -> {
                em.createNativeQuery("delete from operational_assignment where id in (:ids)")
                    .setParameter("ids", List.of(absentAssignments.get(0), absentAssignments.get(1), nextDayAssignment, gluedAssignment)).executeUpdate();
                em.createNativeQuery("delete from shift_occurrence where id in (:ids)")
                    .setParameter("ids", List.of(adjacent, later, nextDay, glued)).executeUpdate();
            });
        }
    }

    /** Turno de 12 h del Puesto que empieza al terminar `after` más `gap`, publicado para `employee` en el plan de `template`. */
    private void agentShift(UUID id, UUID after, String gap, UUID assignmentId, String employee, UUID template) {
        QuarkusTransaction.requiringNew().run(() -> {
            em.createNativeQuery("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) "
                + "select :id,instance_country_id,post_id,ends_at+" + gap + ",ends_at+" + gap + "+interval '12 hours',required,now(),now() "
                + "from shift_occurrence where id=:s").setParameter("id", id).setParameter("s", after).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                select :id,instance_country_id,assignment_plan_id,:shift,cast(:employee as uuid),'PUBLISHED',now(),now()
                from operational_assignment where id=:a""")
                .setParameter("id", assignmentId).setParameter("shift", id).setParameter("employee", employee)
                .setParameter("a", template).executeUpdate();
        });
    }

    /**
     * Inasistencia programada con dos turnos futuros simultáneos en el Puesto (uno vacío): con employeeId, los
     * "próximos turnos" son solo los publicados de la persona ausente; sin él se mantiene la lista del Puesto.
     */
    @Test void programmedCoverageListsOnlyTheAbsentPersonsUpcomingShifts() {
        UUID assignment = OperatorFixtures.ensureAgentAssignment(em);
        Object[] current = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select a.shift_occurrence_id, a.assignment_plan_id, coalesce(a.actual_employee_id,a.employee_id)
            from operational_assignment a where a.id=:a""").setParameter("a", assignment).getSingleResult());
        UUID staffedShift = current[0] instanceof UUID u ? u : UUID.fromString(current[0].toString());
        String employeeId = current[2].toString();
        UUID emptyShift = UUID.fromString("00000000-0000-0000-0000-0000000000e2");
        UUID own = UUID.fromString("00000000-0000-0000-0000-0000000000e3");
        UUID ownAssignment = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            for (UUID id : List.of(emptyShift, own))
                em.createNativeQuery("""
                    insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at)
                    select :id,instance_country_id,post_id,now()+interval '30 hours',now()+interval '42 hours',required,now(),now()
                    from shift_occurrence where id=:s""").setParameter("id", id).setParameter("s", staffedShift).executeUpdate();
            em.createNativeQuery("""
                insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
                select :id,instance_country_id,assignment_plan_id,:shift,coalesce(actual_employee_id,employee_id),'PUBLISHED',now(),now()
                from operational_assignment where id=:a""")
                .setParameter("id", ownAssignment).setParameter("shift", own).setParameter("a", assignment).executeUpdate();
        });
        try {
            String post = OperatorFixtures.POST_GGTT01.toString();
            as("presidente").queryParam("postId", post).queryParam("employeeId", employeeId)
                .get("/api/operation/points/" + POINT + "/coverage-options").then().statusCode(200)
                .body("nextShifts.id", hasItem(own.toString()))
                .body("nextShifts.id", not(hasItem(emptyShift.toString())));
            as("presidente").queryParam("postId", post).queryParam("employeeId", UUID.randomUUID().toString())
                .get("/api/operation/points/" + POINT + "/coverage-options").then().statusCode(200)
                .body("nextShifts", empty());
        } finally {
            QuarkusTransaction.requiringNew().run(() -> {
                em.createNativeQuery("delete from operational_assignment where id=:id").setParameter("id", ownAssignment).executeUpdate();
                em.createNativeQuery("delete from shift_occurrence where id in (:a,:b)")
                    .setParameter("a", emptyShift).setParameter("b", own).executeUpdate();
            });
        }
    }
}
