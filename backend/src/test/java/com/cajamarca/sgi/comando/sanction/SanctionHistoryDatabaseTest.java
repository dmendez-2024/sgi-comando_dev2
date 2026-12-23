package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** El historial de la sanción dice el nombre de la persona en cada paso, no su usuario. */
@QuarkusTest
class SanctionHistoryDatabaseTest {
    @Inject EntityManager em;

    private void sql(String sql, Object... args) {
        var q = em.createNativeQuery(sql);
        for (int i = 0; i < args.length; i++) q.setParameter(i + 1, args[i]);
        q.executeUpdate();
    }

    @Test
    void cadaPasoLlevaElNombreDeLaPersona() {
        UUID tenant = UUID.randomUUID(), company = UUID.randomUUID(), point = UUID.randomUUID(), sanction = UUID.randomUUID(), agent = UUID.randomUUID(), supervisor = UUID.randomUUID();
        String identUser = UUID.randomUUID().toString();
        Instant at = Instant.parse("2026-12-20T15:00:00Z");
        QuarkusTransaction.begin();
        try {
            em.unwrap(org.hibernate.Session.class).doWork(c -> c.unwrap(org.postgresql.PGConnection.class).setPrepareThreshold(0));
            // Tablas temporales que tapan a las reales: la prueba no escribe en la base compartida.
            for (String table : List.of("sanction", "sanction_history", "point", "company", "employee_operational_snapshot"))
                sql("create temp table " + table + " on commit drop as select * from public." + table + " with no data");
            sql("insert into company(id,instance_country_id,name) values (?1,?2,'Compañía')", company, tenant);
            sql("insert into point(id,instance_country_id,company_id,name) values (?1,?2,?3,'Punto')", point, tenant, company);
            sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name,corporate_email) values (?1,?4,'Agente Uno',null),(?2,?4,'Supervisora Rosa',null),(?3,?4,'Ana Coordinadora','ana@cajamarca.ec')",
                agent, supervisor, UUID.randomUUID(), tenant);
            sql("insert into sanction(id,instance_country_id,origin_type,origin_id,employee_id,emitter_employee_id,emitter_username,point_id,severity,description,occurred_at,status,impugnable,delivery_status,delivery_attempts,created_at)"
                + " values (?1,?2,'SUPERVISION',?3,?4,?5,?6,?7,'HIGH','Falta',?8,'APPROVED',true,'PENDING',0,?8)", sanction, tenant, UUID.randomUUID(), agent, supervisor, identUser, point, at);
            String[][] steps = {{"REGISTER", identUser}, {"APPROVE", "ana@cajamarca.ec"}, {"DHO_STATUS", "SIC:DHO"}, {"AUTO_FIRM", "SGI:COMANDO"}, {"DHO_STATUS", "sin.ficha@cajamarca.ec"}};
            for (int i = 0; i < steps.length; i++)
                sql("insert into sanction_history(id,instance_country_id,sanction_id,action,resulting_status,actor,actor_role,created_at) values (?1,?2,?3,?4,'APPROVED',?5,'ROL',?6)",
                    UUID.randomUUID(), tenant, sanction, steps[i][0], steps[i][1], at.plusSeconds(i));

            var resource = new SanctionReviewResource();
            resource.em = em;
            resource.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
            resource.scope = new OperationalScopeService() { @Override public boolean canAccessCompanyForCompanyRoles(UUID id) { return company.equals(id); } };
            var history = resource.detail(sanction).history();
            assertEquals(List.of("REGISTER Supervisora Rosa", "APPROVE Ana Coordinadora", "DHO_STATUS SIC:DHO", "AUTO_FIRM SGI:COMANDO", "DHO_STATUS sin.ficha@cajamarca.ec"),
                history.stream().map(h -> h.action() + " " + h.actor()).toList());
            assertEquals(at, history.getFirst().createdAt());
            assertEquals("ROL", history.getFirst().actorRole());

            // Quien la registró no tiene su ficha enlazada, solo su número de persona.
            sql("update employee_operational_snapshot set persona_id=9823 where employee_id=?1", supervisor);
            sql("update sanction set emitter_employee_id=null,emitter_persona_id=9823");
            assertEquals("Supervisora Rosa", resource.detail(sanction).history().getFirst().actor());
            sql("update sanction set emitter_persona_id=null");
            assertEquals(identUser, resource.detail(sanction).history().getFirst().actor(), "sin ficha queda su usuario");
            assertEquals(steps.length, resource.detail(sanction).history().size());
        } finally {
            QuarkusTransaction.rollback();
        }
    }
}
