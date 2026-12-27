package com.cajamarca.sgi.comando.operator;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Persona que quedó «dentro» porque nadie registró su salida y vuelve días después: el 409 trae el ingreso abierto
 * (aunque ya no salga en Registros del Punto, que lista 48 h), su salida se cierra como tardía con motivo, y después
 * el nuevo ingreso se acepta.
 */
@QuarkusTest
class LogbookLateExitTest {
    @Inject EntityManager em;

    @Test void forgottenExitCanBeClosedAsLateAndTheNewEntryIsAccepted() {
        UUID assignmentId = OperatorFixtures.ensureAgentAssignment(em);
        Map<String,Object> ids = TaskFixtures.activeLogbook(List.of(TaskFixtures.SAMPLE));
        UUID protocolId = UUID.fromString(ids.get("protocolId").toString());
        Object[] ctx = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery("""
            select a.id,p.version_no,po.point_id,po.id,oa.employee_id
            from logbook_protocol p join logbook_accreditation a on a.protocol_id=p.id and a.instance_country_id=p.instance_country_id
            cross join operational_assignment oa join shift_occurrence s on s.id=oa.shift_occurrence_id join post po on po.id=s.post_id
            where p.id=:protocol and oa.id=:assignment limit 1""")
            .setParameter("protocol", protocolId).setParameter("assignment", assignmentId).getSingleResult());
        UUID accreditationId = (UUID) ctx[0], pointId = (UUID) ctx[2], postId = (UUID) ctx[3], employeeId = (UUID) ctx[4];
        int version = ((Number) ctx[1]).intValue();
        String cedulaField = ids.get("Cédula").toString();
        // Identificación de prueba única por corrida (no es una persona real).
        String identity = "LATE" + (100000 + new Random().nextInt(899999));

        // Ingreso de hace 3 días que nadie cerró: fuera de la lista de 48 h de Registros del Punto.
        UUID forgotten = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into operator_logbook_record(id,instance_country_id,assignment_id,point_id,post_id,employee_id,username,protocol_id,protocol_version,
              accreditation_id,captured_at,received_at,payload_hash,correlation_id,status,field_values_json,record_version)
            values(:id,'11111111-1111-1111-1111-111111111111',:assignment,:point,:post,:employee,'agente',:protocol,:version,:accreditation,
              now()-interval '3 days',now()-interval '3 days',:hash,:correlation,'INSIDE',cast(:values as jsonb),1)""")
            .setParameter("id", forgotten).setParameter("assignment", assignmentId).setParameter("point", pointId).setParameter("post", postId)
            .setParameter("employee", employeeId).setParameter("protocol", protocolId).setParameter("version", version)
            .setParameter("accreditation", accreditationId).setParameter("hash", UUID.randomUUID().toString())
            .setParameter("correlation", UUID.randomUUID()).setParameter("values", "{\"" + cedulaField + "\":\"" + identity + "\"}").executeUpdate());

        // La persona vuelve: el ingreso se rechaza y el 409 trae el ingreso abierto para cerrarlo.
        var rejected = entry(assignmentId, protocolId, version, accreditationId, pointId, postId, ids, identity);
        assertEquals(409, rejected.statusCode(), rejected.asString());
        JsonPath conflict = rejected.jsonPath();
        assertEquals("LOGBOOK_ALREADY_INSIDE", conflict.getString("code"));
        assertTrue(conflict.getString("message").contains("dentro del Punto"), "las versiones anteriores de la app buscan este texto");
        assertTrue(rejected.asString().indexOf("dentro del Punto") < 240, "las versiones anteriores de la app leen solo 240 caracteres");
        assertEquals(forgotten.toString(), conflict.getString("openEntry.recordId"));
        assertTrue(conflict.getBoolean("openEntry.outsideActiveList"));
        assertTrue(conflict.getLong("openEntry.hoursOpen") >= 71);
        assertFalse(rejected.asString().contains(identity), "el 409 no devuelve la identificación de la persona");
        // No aparece en Registros del Punto (48 h): por eso la app necesita el ingreso en el 409.
        as("agente").queryParam("assignmentId", assignmentId).get("/api/v1/operator/logbook-records/active").then().statusCode(200)
            .extract().jsonPath().getList("records.recordId").forEach(id -> assertNotEquals(forgotten.toString(), id));

        // La búsqueda manual lo encuentra aunque tenga más de 48 h, y solo en su Punto.
        var found = as("agente").contentType(ContentType.JSON).body(Map.of("assignmentId", assignmentId, "pointId", pointId, "qrValue", identity, "purpose", "EXIT_SEARCH"))
            .post("/api/v1/operator/access-control/qr/resolve").then().statusCode(200).extract().jsonPath();
        assertEquals(List.of(forgotten.toString()), found.getList("records.recordId"));
        assertEquals(identity, found.getString("records[0].identification"));

        // Con más de 48 h no se acepta como salida normal: el 409 trae el ingreso para cerrarlo como tardía.
        var normal = exit(assignmentId, forgotten, false, "");
        assertEquals(409, normal.statusCode(), normal.asString());
        assertEquals(forgotten.toString(), normal.jsonPath().getString("openEntry.recordId"));

        // Salida tardía sin motivo: rechazada.
        assertEquals(400, exit(assignmentId, forgotten, true, "").statusCode());
        // Con motivo: se cierra con la hora real y queda marcada.
        var closed = exit(assignmentId, forgotten, true, "Salida no registrada a tiempo; la persona regresó al punto.");
        assertEquals(200, closed.statusCode(), closed.asString());
        assertTrue(closed.jsonPath().getBoolean("lateExit"));
        Instant exitedAt = Instant.parse(closed.jsonPath().getString("exitedAt"));
        assertTrue(Duration.between(exitedAt, Instant.now()).abs().toMinutes() < 2, "la salida tardía usa la hora real del cierre");
        Object[] stored = QuarkusTransaction.requiringNew().call(() -> (Object[]) em.createNativeQuery(
            "select status,late_exit,late_exit_reason from operator_logbook_record where id=:id").setParameter("id", forgotten).getSingleResult());
        assertEquals("EXITED", stored[0]);
        assertEquals(Boolean.TRUE, stored[1]);
        assertEquals("Salida no registrada a tiempo; la persona regresó al punto.", stored[2]);

        // Ya cerrado, el nuevo ingreso se acepta.
        var accepted = entry(assignmentId, protocolId, version, accreditationId, pointId, postId, ids, identity);
        assertEquals(200, accepted.statusCode(), accepted.asString());
    }

    private io.restassured.response.Response entry(UUID assignmentId, UUID protocolId, int version, UUID accreditationId, UUID pointId, UUID postId,
                                                  Map<String,Object> ids, String identity) {
        UUID recordId = UUID.randomUUID();
        Map<String,Object> values = new LinkedHashMap<>();
        values.put(ids.get("Cédula").toString(), identity);
        values.put(ids.get("Credencial").toString(), "C-" + identity);
        for (String text : List.of("Persona en lista autorizada", "Empresa", "Motivo de visita", "Persona anfitriona")) values.put(ids.get(text).toString(), "Prueba");
        Map<String,Object> body = new LinkedHashMap<>();
        body.put("recordId", recordId); body.put("assignmentId", assignmentId); body.put("protocolId", protocolId); body.put("protocolVersion", version);
        body.put("accreditationId", accreditationId); body.put("correlationId", UUID.randomUUID()); body.put("capturedAt", Instant.now().toString());
        body.put("pointId", pointId); body.put("postId", postId); body.put("fieldValues", values);
        body.put("evidenceFieldIds", List.of(ids.get("Cédula").toString(), ids.get("Credencial").toString(), ids.get("Rostro").toString()));
        body.put("comments", "");
        return as("agente").contentType(ContentType.JSON).header("Idempotency-Key", recordId.toString()).body(body)
            .post("/api/v1/operator/logbook-records").then().extract().response();
    }

    private io.restassured.response.Response exit(UUID assignmentId, UUID recordId, boolean late, String reason) {
        UUID operation = UUID.randomUUID();
        Map<String,Object> body = new LinkedHashMap<>();
        body.put("assignmentId", assignmentId); body.put("exitOperationId", operation); body.put("expectedVersion", 1);
        body.put("exitedAt", Instant.now().toString()); body.put("lateExit", late); body.put("lateExitReason", reason);
        return as("agente").contentType(ContentType.JSON).header("Idempotency-Key", operation.toString()).body(body)
            .post("/api/v1/operator/logbook-records/" + recordId + "/exit").then().extract().response();
    }
}
