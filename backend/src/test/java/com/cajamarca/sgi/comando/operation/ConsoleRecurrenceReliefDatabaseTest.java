package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Reincidencias · Relevo: el incumplimiento por tardanza y las fotos rechazadas del mismo relevo son un solo caso. */
@QuarkusTest
class ConsoleRecurrenceReliefDatabaseTest {
    @Inject EntityManager em;
    final UUID tenant = UUID.randomUUID(), company = UUID.randomUUID(), point = UUID.randomUUID(), post = UUID.randomUUID(), plan = UUID.randomUUID();
    final UUID agent = UUID.randomUUID(), other = UUID.randomUUID();
    final Instant today = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(Duration.ofHours(6));

    void sql(String sql, Object... args) {
        var q = em.createNativeQuery(sql);
        for (int i = 0; i < args.length; i++) q.setParameter(i + 1, args[i]);
        q.executeUpdate();
    }

    /** Turno de 12 horas del agente; con {@code sentAt}, su relevo enviado a esa hora. */
    UUID shift(Instant startsAt, UUID employee, Instant sentAt) {
        UUID shift = UUID.randomUUID(), assignment = UUID.randomUUID();
        sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at) values (?1,?2,?3,?4,?5)",
            shift, tenant, post, startsAt, startsAt.plus(Duration.ofHours(12)));
        sql("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,assigned_at) values (?1,?2,?3,?4,?5,'PUBLISHED',?6)",
            assignment, tenant, plan, shift, employee, startsAt.minus(Duration.ofDays(5)));
        if (sentAt != null) sql("insert into operator_relief_submission(id,instance_country_id,assignment_id,employee_id,received_at) values (?1,?2,?3,?4,?5)",
            UUID.randomUUID(), tenant, assignment, employee, sentAt);
        return assignment;
    }

    /** Foto del relevo rechazada por VISINT. */
    UUID rejectedPhoto(UUID assignment, UUID employee, String type, Instant at) {
        UUID task = UUID.randomUUID(), review = UUID.randomUUID();
        sql("insert into task_execution(id,instance_country_id,execution_type,assignment_id,point_id,post_id,employee_id,executed_at) values (?1,?2,?3,?4,?5,?6,?7,?8)",
            task, tenant, type, assignment, point, post, employee, at);
        sql("insert into visual_review(id,instance_country_id,task_execution_id,status,reviewed_at,standard_target_type) values (?1,?2,?3,'FAILED',?4,'EMPLOYEE')", review, tenant, task, at);
        return review;
    }

    ConsoleRecurrenceResource.Recurrence recurrence(Object ticket, Instant at, UUID employee, String view) {
        var resource = new ConsoleRecurrenceResource();
        resource.em = em;
        resource.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
        resource.scope = new OperationalScopeService() { @Override public Set<UUID> allowedCompanyIdsForCompanyRoles() { return Set.of(company); } };
        return resource.recurrence("Relevo", "Consigna", "Cliente", point, post, at.toString(), ticket.toString(), employee, 30, view);
    }

    static String code(String prefix, UUID id) { return prefix + id.toString().substring(0, 8).toUpperCase(Locale.ROOT); }
    static List<String> codes(ConsoleRecurrenceResource.Recurrence r) { return r.cases().stream().map(ConsoleRecurrenceResource.Case::code).toList(); }

    @Test
    void cadaRelevoCuentaUnaVezYElDelTicketNoCuenta() {
        QuarkusTransaction.begin();
        try {
            em.unwrap(org.hibernate.Session.class).doWork(c -> c.unwrap(org.postgresql.PGConnection.class).setPrepareThreshold(0));
            // Tablas temporales que tapan a las reales: la prueba no escribe en la base compartida.
            for (String table : List.of("company", "point", "post", "employee_operational_snapshot", "assignment_plan", "shift_occurrence",
                    "operational_assignment", "operator_relief_submission", "relief_event", "task_execution", "visual_review"))
                sql("create temp table " + table + " on commit drop as select * from public." + table + " with no data");
            sql("insert into company(id,instance_country_id,name,code) values (?1,?2,'Compañía','CMP')", company, tenant);
            sql("insert into point(id,instance_country_id,company_id,name,client_name) values (?1,?2,?3,'Punto','Cliente')", point, tenant, company);
            sql("insert into post(id,instance_country_id,point_id,name,code) values (?1,?2,?3,'Puesto','P1')", post, tenant, point);
            sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?3,'Agente'),(?2,?3,'Otro agente')", agent, other, tenant);
            sql("insert into assignment_plan(id,instance_country_id,company_id,status) values (?1,?2,?3,'PUBLISHED')", plan, tenant, company);

            // Hace dos días llegó a tiempo y le rechazaron las dos fotos: un caso, sin incumplimiento.
            Instant early = today.minus(Duration.ofDays(2));
            UUID onTime = shift(early, agent, early.minus(Duration.ofMinutes(20)));
            UUID firstPhoto = rejectedPhoto(onTime, agent, "RELIEF_FACE_CAPTURED", early.minus(Duration.ofMinutes(20)));
            rejectedPhoto(onTime, agent, "RELIEF_STATION_CAPTURED", early.minus(Duration.ofMinutes(19)));
            // Ayer llegó tarde y le rechazaron una foto: un caso, con el código del incumplimiento.
            Instant yesterday = today.minus(Duration.ofDays(1));
            UUID late = shift(yesterday, agent, yesterday.plus(Duration.ofHours(1)));
            rejectedPhoto(late, agent, "RELIEF_FACE_CAPTURED", yesterday.plus(Duration.ofHours(1)));
            List<String> previous = List.of(code("REV-", late), code("VIS-", firstPhoto));

            // Hoy: tarde y con las tres fotos rechazadas (rostro, puesto y porte). Se abra por donde se abra, sus propios registros no son antecedentes.
            Instant sent = today.plus(Duration.ofHours(2));
            UUID open = shift(today, agent, sent);
            UUID face = rejectedPhoto(open, agent, "RELIEF_FACE_CAPTURED", sent);
            UUID station = rejectedPhoto(open, agent, "RELIEF_STATION_CAPTURED", sent.plusSeconds(5));
            UUID uniform = rejectedPhoto(open, agent, "RELIEF_UNIFORM_CAPTURED", sent.plusSeconds(10));
            for (var ticket : List.of(Map.entry((Object) face, sent), Map.entry((Object) station, sent.plusSeconds(5)),
                    Map.entry((Object) uniform, sent.plusSeconds(10)))) {
                var r = recurrence(ticket.getKey(), ticket.getValue(), null, "agent");
                assertEquals(previous, codes(r));
                assertEquals(List.of(2L, 2L, 2L, 2L), List.of(r.client(), r.point(), r.post(), r.agent()));
            }
            // Por su incumplimiento, y con sus fotos ya revisadas: tampoco cuentan.
            assertEquals(previous, codes(recurrence("RELEVO:" + open, sent.plusSeconds(60), agent, "agent")));

            // El turno pasó a otro agente después de enviado: el relevo del primero y la falta del segundo son dos hechos distintos.
            sql("update operational_assignment set actual_employee_id=?1 where id=?2", other, late);
            assertEquals(2L, recurrence(station, sent.plusSeconds(5), null, "agent").post());
            assertEquals(3L, recurrence(station, sent.plusSeconds(5), null, "place").post());
        } finally {
            QuarkusTransaction.rollback();
        }
    }
}
