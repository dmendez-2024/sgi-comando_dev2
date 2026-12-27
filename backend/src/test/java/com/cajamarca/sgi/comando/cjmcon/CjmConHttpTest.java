package com.cajamarca.sgi.comando.cjmcon;

import com.cajamarca.sgi.comando.security.TestIdentTokenVerifier;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

/**
 * Servicios de SGI Comando para Cajamarca PATRIÆ (CJM_CON, CR-CJM_CON-0003) de punta a punta por HTTP: token M2M de IDENT,
 * encabezados y los cinco servicios. Los datos se siembran sobre un puesto activo cualquiera de la base de pruebas y un
 * empleado al que se le da el persona_id {@link #PERSONA}.
 */
@QuarkusTest
class CjmConHttpTest {
    static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final long PERSONA = 990101L;
    static final String BASE = "/api/v1/integration/cjm-con";
    static final ZoneId ZONE = ZoneId.of("America/Guayaquil");

    @Inject EntityManager em;

    static Map<String, Object> claims() {
        Map<String, Object> c = new HashMap<>();
        c.put("aud", "SGI_COM");
        c.put("exp", Instant.now().plus(Duration.ofMinutes(10)).getEpochSecond());
        c.put("client_id", "cjm-con-to-sgi-com");
        c.put("program_code", "CJM_CON");
        c.put("groups", List.of("CJM_CON_SGI_COM_0001", "CJM_CON_SGI_COM_0002", "CJM_CON_SGI_COM_0003", "CJM_CON_SGI_COM_0004",
            "CJM_CON_SGI_COM_0005"));
        return c;
    }

    static RequestSpecification as(Map<String, Object> claims, String interconnection) {
        return given().header("Authorization", "Bearer " + TestIdentTokenVerifier.token(claims))
            .header("X-Correlation-Id", "cjm-con-test-" + UUID.randomUUID())
            .header("X-Interconnection-Id", interconnection)
            .header("X-Contract-Version", "v1");
    }

    static ValidatableResponse get(String interconnection, String path) {
        return as(claims(), interconnection).get(BASE + path).then();
    }

    // ---------- acceso ----------
    @Test void withoutTokenOrWithAnotherProgramOrScopeIsUnauthorized() {
        given().header("X-Correlation-Id", "cjm-con-test-1").header("X-Interconnection-Id", "CJM_CON_SGI_COM_0004_v001")
            .header("X-Contract-Version", "v1").get(BASE + "/companies").then().statusCode(401)
            .header("WWW-Authenticate", containsString("Bearer")).body("code", is("INVALID_SERVICE_TOKEN"))
            .body("correlationId", is("cjm-con-test-1"));

        Map<String, Object> ccc = claims();
        ccc.put("program_code", "SGI_CCC");
        as(ccc, "CJM_CON_SGI_COM_0004_v001").get(BASE + "/companies").then().statusCode(401).body("code", is("INVALID_SERVICE_TOKEN"));

        Map<String, Object> onlyCompanies = claims();
        onlyCompanies.put("groups", List.of("CJM_CON_SGI_COM_0004"));
        as(onlyCompanies, "CJM_CON_SGI_COM_0001_v001").get(BASE + "/persons/" + PERSONA + "/current-assignment")
            .then().statusCode(401).body("code", is("INVALID_SERVICE_TOKEN"));

        Map<String, Object> person = claims();
        person.put("identity_id", "persona-ident");
        as(person, "CJM_CON_SGI_COM_0004_v001").get(BASE + "/companies").then().statusCode(401);
    }

    @Test void ecosystemHeadersAreRequired() {
        given().header("Authorization", "Bearer " + TestIdentTokenVerifier.token(claims())).get(BASE + "/companies").then()
            .statusCode(400).body("code", is("INVALID_HEADER"))
            .body("fields.field", hasItems("X-Correlation-Id", "X-Interconnection-Id", "X-Contract-Version"))
            .header("X-Correlation-Id", startsWith("com-")).header("X-Contract-Version", "v1");
        as(claims(), "CJM_CON_SGI_COM_0001_v001").get(BASE + "/companies").then().statusCode(400).body("code", is("UNKNOWN_INTERCONNECTION"));
        as(claims(), "CJM_CON_SGI_COM_0004_v001").header("X-Contract-Version", "v2").get(BASE + "/companies").then().statusCode(400);
        // CORE puede enviar la referencia estable en lugar del ID versionado.
        as(claims(), "CJM_CON_SGI_COM_0004").get(BASE + "/companies").then().statusCode(200);
    }

    // ---------- 0001 y 0005 · asignación vigente ----------
    @Test void currentAssignmentOfAPersonWithAShiftNow() {
        Seed s = seed();
        get("CJM_CON_SGI_COM_0001_v001", "/persons/" + PERSONA + "/current-assignment").statusCode(200)
            .header("X-Contract-Version", "v1").header("Cache-Control", "no-store")
            .body("personaId", is((int) PERSONA)).body("instanceCountryId", is(TENANT.toString()))
            .body("status", is("ASSIGNED")).body("company.companyId", is(s.employeeCompanyId().toString()))
            .body("post.postId", is(s.postId().toString())).body("post.targetType", is("OPERATIONAL_POST"))
            .body("point.pointId", is(s.pointId().toString())).body("point.city", notNullValue())
            .body("client.name", notNullValue())
            .body("shift.assignmentId", is(s.currentAssignmentId().toString())).body("shift.startsAt", notNullValue());
    }

    @Test void currentAssignmentsOfSeveralPersonsSkipsUnknownOnes() {
        Seed s = seed();
        get("CJM_CON_SGI_COM_0005_v001", "/current-assignments?personaIds=" + PERSONA + ",123456789").statusCode(200)
            .body("instanceCountryId", is(TENANT.toString())).body("items", hasSize(1))
            .body("items[0].personaId", is((int) PERSONA)).body("items[0].status", is("ASSIGNED"))
            .body("items[0].point.pointId", is(s.pointId().toString()))
            .body("items[0].company.companyId", is(s.employeeCompanyId().toString()));
        get("CJM_CON_SGI_COM_0005_v001", "/current-assignments").statusCode(400).body("code", is("INVALID_PARAMETER"));
        // Cada URL tiene su propia interconexión: la 0001 (y su scope) no sirve para la lista.
        get("CJM_CON_SGI_COM_0001_v001", "/current-assignments?personaIds=" + PERSONA).statusCode(400).body("code", is("UNKNOWN_INTERCONNECTION"));
        Map<String, Object> onlyOne = claims();
        onlyOne.put("groups", List.of("CJM_CON_SGI_COM_0001"));
        as(onlyOne, "CJM_CON_SGI_COM_0005_v001").get(BASE + "/current-assignments?personaIds=" + PERSONA)
            .then().statusCode(401).body("code", is("INVALID_SERVICE_TOKEN"));
    }

    @Test void unknownPersonIsNotFoundAndInvalidIdIsBadRequest() {
        get("CJM_CON_SGI_COM_0001_v001", "/persons/123456789/current-assignment").statusCode(404).body("code", is("PERSON_NOT_FOUND"));
        get("CJM_CON_SGI_COM_0001_v001", "/persons/abc/current-assignment").statusCode(400)
            .body("code", is("INVALID_PARAMETER")).body("fields[0].field", is("personaId"));
    }

    // ---------- 0003 · turnos y horas ----------
    @Test void shiftsSummaryCountsEndedShiftsWhoseReliefWasStarted() {
        Seed s = seed();
        LocalDate day = LocalDate.now(ZONE).minusDays(3);
        workedPastShift(s, day);
        get("CJM_CON_SGI_COM_0003_v001", "/persons/" + PERSONA + "/shifts-summary?from=" + day + "&to=" + day).statusCode(200)
            .body("personaId", is((int) PERSONA)).body("from", is(day.toString())).body("to", is(day.toString()))
            .body("shiftsPlanned", greaterThanOrEqualTo(1)).body("shiftsWorked", greaterThanOrEqualTo(1))
            .body("hoursWorked", greaterThanOrEqualTo(12.0f));
        // El turno en curso está planificado, pero aún no cuenta como trabajado.
        LocalDate today = LocalDate.now(ZONE);
        get("CJM_CON_SGI_COM_0003_v001", "/persons/" + PERSONA + "/shifts-summary?from=" + today.minusDays(1) + "&to=" + today.plusDays(1))
            .statusCode(200).body("shiftsPlanned", greaterThanOrEqualTo(1)).body("shiftsWorked", is(0));
    }

    @Test void shiftsSummaryValidatesThePeriod() {
        String path = "/persons/" + PERSONA + "/shifts-summary";
        get("CJM_CON_SGI_COM_0003_v001", path + "?from=2026-01-01&to=2026-06-30").statusCode(400).body("code", is("RANGE_TOO_LARGE"));
        get("CJM_CON_SGI_COM_0003_v001", path + "?from=2026-02-01&to=2026-01-01").statusCode(400).body("code", is("INVALID_PARAMETER"));
        get("CJM_CON_SGI_COM_0003_v001", path + "?to=2026-01-01").statusCode(400).body("fields[0].field", is("from"));
    }

    // ---------- 0002 · historial operativo ----------
    @Test void historyIncludesEffectiveCompanyTransfers() {
        Seed s = seed();
        effectiveTransfer(s);
        get("CJM_CON_SGI_COM_0002_v001", "/persons/" + PERSONA + "/operational-history?page=1&limit=50").statusCode(200)
            .body("personaId", is((int) PERSONA)).body("page", is(1)).body("limit", is(50))
            .body("total", greaterThanOrEqualTo(1)).body("items.type", hasItem("COMPANY_CHANGE"))
            .body("items.find { it.type == 'COMPANY_CHANGE' }.detail", is("Prueba CJM_CON"));
        get("CJM_CON_SGI_COM_0002_v001", "/persons/" + PERSONA + "/operational-history?since=2999-01-01T00:00:00Z")
            .statusCode(200).body("items", hasSize(0)).body("total", is(0));
        get("CJM_CON_SGI_COM_0002_v001", "/persons/" + PERSONA + "/operational-history?limit=500").statusCode(400);
    }

    // ---------- 0004 · compañías y puntos ----------
    @Test void companiesWithTheirActivePoints() {
        Seed s = seed();
        String company = s.pointCompanyId().toString();
        get("CJM_CON_SGI_COM_0004_v001", "/companies").statusCode(200)
            .body("instanceCountryId", is(TENANT.toString())).body("items.companyId", hasItem(company))
            .body("items.status", everyItem(is("ACTIVE")))
            .body("items.find { it.companyId == '" + company + "' }.points.pointId", hasItem(s.pointId().toString()))
            .body("items.find { it.companyId == '" + company + "' }.points.operationalStatus", everyItem(is("ASSIGNED")));
        get("CJM_CON_SGI_COM_0004_v001", "/companies?since=2999-01-01T00:00:00Z").statusCode(200).body("items", hasSize(0));
        get("CJM_CON_SGI_COM_0004_v001", "/companies?since=ayer").statusCode(400).body("fields[0].field", is("since"));
    }

    // ---------- datos de prueba ----------
    record Seed(UUID employeeId, UUID employeeCompanyId, UUID postId, UUID pointId, UUID pointCompanyId, UUID currentAssignmentId) {}

    /**
     * La persona {@link #PERSONA} con un turno publicado en curso (de hace 2 h a dentro de 10 h) en el primer puesto activo de
     * un punto activo y asignado de una compañía activa. Si otra prueba dejó otro turno en curso para la persona, se quita.
     */
    Seed seed() {
        return QuarkusTransaction.requiringNew().call(() -> {
            em.createNativeQuery("""
                update employee_operational_snapshot set persona_id=:persona
                where employee_id=(select e.employee_id from employee_operational_snapshot e
                  where e.instance_country_id=:t and e.persona_id is null order by e.employee_id limit 1)
                and not exists (select 1 from employee_operational_snapshot x where x.instance_country_id=:t and x.persona_id=:persona)""")
                .setParameter("t", TENANT).setParameter("persona", PERSONA).executeUpdate();
            Object[] employee = (Object[]) em.createNativeQuery(
                    "select employee_id, company_id from employee_operational_snapshot where instance_country_id=:t and persona_id=:persona")
                .setParameter("t", TENANT).setParameter("persona", PERSONA).getSingleResult();
            Object[] post = (Object[]) em.createNativeQuery("""
                select op.id, pt.id, pt.company_id
                from post op
                join point pt on pt.id=op.point_id and pt.instance_country_id=op.instance_country_id
                join service sv on sv.id=pt.service_id and sv.instance_country_id=pt.instance_country_id
                join client cl on cl.id=sv.client_id and cl.instance_country_id=pt.instance_country_id
                join company c on c.id=pt.company_id and c.instance_country_id=pt.instance_country_id
                where op.instance_country_id=:t and upper(op.commercial_status)='ACTIVE' and upper(pt.status)='ACTIVE'
                  and pt.operational_assignment_status='ASSIGNED' and c.status='ACTIVE'
                order by op.id limit 1""").setParameter("t", TENANT).getSingleResult();
            UUID employeeId = CjmConQueries.uuid(employee[0]), postId = CjmConQueries.uuid(post[0]);
            UUID pointCompany = CjmConQueries.uuid(post[2]);
            // Ningún otro turno de la persona en curso: el de esta prueba es el de «ahora».
            em.createNativeQuery("""
                update operational_assignment a set status='REMOVED' from shift_occurrence s
                where s.id=a.shift_occurrence_id and a.instance_country_id=:t and a.status<>'REMOVED'
                  and coalesce(a.actual_employee_id,a.employee_id)=:e and s.ends_at>now() and s.starts_at<now()+interval '1 day'""")
                .setParameter("t", TENANT).setParameter("e", employeeId).executeUpdate();
            Instant start = Instant.now().minus(Duration.ofHours(2)), end = start.plus(Duration.ofHours(12));
            UUID assignment = publishedAssignment(postId, pointCompany, employeeId, start, end);
            return new Seed(employeeId, CjmConQueries.uuid(employee[1]), postId, CjmConQueries.uuid(post[1]), pointCompany, assignment);
        });
    }

    /** Turno nuevo del puesto, publicado para el empleado en el plan de su semana. Debe correr dentro de una transacción. */
    UUID publishedAssignment(UUID postId, UUID company, UUID employeeId, Instant start, Instant end) {
        UUID shift = UUID.randomUUID(), assignment = UUID.randomUUID();
        em.createNativeQuery("""
            insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at)
            values(:id,:t,:post,:start,:end,false,now(),now())""")
            .setParameter("id", shift).setParameter("t", TENANT).setParameter("post", postId)
            .setParameter("start", start).setParameter("end", end).executeUpdate();
        LocalDate week = LocalDate.ofInstant(start, ZONE).with(java.time.DayOfWeek.MONDAY);
        em.createNativeQuery("""
            insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at)
            values(gen_random_uuid(),:t,:company,:week,'PUBLISHED',now(),now())
            on conflict (instance_country_id,company_id,week_start) do update set status='PUBLISHED' where assignment_plan.status='DRAFT'""")
            .setParameter("t", TENANT).setParameter("company", company).setParameter("week", week).executeUpdate();
        em.createNativeQuery("""
            insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at)
            select :id,:t,ap.id,:shift,:e,'PUBLISHED',now(),now() from assignment_plan ap
            where ap.instance_country_id=:t and ap.company_id=:company and ap.week_start=:week""")
            .setParameter("id", assignment).setParameter("t", TENANT).setParameter("shift", shift).setParameter("e", employeeId)
            .setParameter("company", company).setParameter("week", week).executeUpdate();
        return assignment;
    }

    /** Turno de 07:00 a 19:00 (hora de la Instancia) del día dado, publicado para la persona y con su relevo iniciado. */
    void workedPastShift(Seed s, LocalDate day) {
        Instant start = day.atTime(7, 0).atZone(ZONE).toInstant(), end = day.atTime(19, 0).atZone(ZONE).toInstant();
        QuarkusTransaction.requiringNew().run(() -> {
            UUID assignment = publishedAssignment(s.postId(), s.pointCompanyId(), s.employeeId(), start, end);
            em.createNativeQuery("""
                insert into operator_relief_start(id,instance_country_id,assignment_id,post_id,shift_occurrence_id,employee_id,username,
                  device_id,batch_id,correlation_id,started_at,payload_json)
                select gen_random_uuid(),a.instance_country_id,a.id,:post,a.shift_occurrence_id,a.employee_id,'agente','test-device',
                  gen_random_uuid(),gen_random_uuid(),:start,'{}'
                from operational_assignment a where a.id=:a""")
                .setParameter("post", s.postId()).setParameter("start", start).setParameter("a", assignment).executeUpdate();
        });
    }

    /** Transferencia ya efectiva de la persona (origen y destino su compañía: solo importa el evento). */
    void effectiveTransfer(Seed s) {
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into employee_company_transfer(id,instance_country_id,employee_id,origin_company_id,destination_company_id,reason_code,
              reason_label_snapshot,observations,status,initiated_by_username,initiated_at,decision_by_username,decision_at,effective_at,
              completed_at,released_future_assignments,rrhh_sync_status,created_at,updated_at)
            select gen_random_uuid(),:t,:e,:company,:company,'TEST_CJM_CON','Prueba CJM_CON','Prueba',
              'EFFECTIVE','tester',now()-interval '10 days','tester',now()-interval '9 days',now()-interval '9 days',now()-interval '9 days',
              0,'NOT_REQUIRED',now(),now()
            where not exists (select 1 from employee_company_transfer x where x.employee_id=:e and x.reason_code='TEST_CJM_CON')""")
            .setParameter("t", TENANT).setParameter("e", s.employeeId()).setParameter("company", s.employeeCompanyId()).executeUpdate());
    }
}
