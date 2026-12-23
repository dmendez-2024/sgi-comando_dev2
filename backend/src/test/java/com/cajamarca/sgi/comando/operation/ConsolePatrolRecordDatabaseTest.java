package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Consola · Patrulla: cada caso lleva su ejecución, con la que el detalle muestra el «Registro de ejecución». */
@QuarkusTest
class ConsolePatrolRecordDatabaseTest {
    @Inject EntityManager em;
    final UUID tenant = UUID.randomUUID(), otherTenant = UUID.randomUUID();

    void sql(String sql, Object... args) {
        var q = em.createNativeQuery(sql);
        for (int i = 0; i < args.length; i++) q.setParameter(i + 1, args[i]);
        q.executeUpdate();
    }

    UUID review(UUID tenant, UUID patrolExecution) {
        UUID task = UUID.randomUUID(), review = UUID.randomUUID();
        sql("insert into task_execution(id,instance_country_id,patrol_execution_id) values (?1,?2,cast(?3 as uuid))", task, tenant, patrolExecution == null ? null : patrolExecution.toString());
        sql("insert into visual_review(id,instance_country_id,task_execution_id,status) values (?1,?2,?3,'PASSED')", review, tenant, task);
        return review;
    }

    static ConsoleExecutionResource.Row row(String id, String type) {
        return new ConsoleExecutionResource.Row(id, type, "Efectuado", null, null, "t", "d", null, null, null, null, null, null, null, null, null, null,
            Instant.now(), null, "COD", null, null, null);
    }

    @Test
    void cadaPatrullaLlevaSuEjecucionYLosDemasCasosNo() {
        QuarkusTransaction.begin();
        try {
            em.unwrap(org.hibernate.Session.class).doWork(c -> c.unwrap(org.postgresql.PGConnection.class).setPrepareThreshold(0));
            // Tablas temporales que tapan a las reales: la prueba no escribe en la base compartida.
            for (String table : List.of("task_execution", "visual_review"))
                sql("create temp table " + table + " on commit drop as select * from public." + table + " with no data");
            UUID approved = UUID.randomUUID(), running = UUID.randomUUID(), foreign = UUID.randomUUID();
            var resource = new ConsoleExecutionResource();
            resource.em = em;
            resource.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
            var rows = resource.withPatrolExecutions(List.of(
                row("VOK:" + review(tenant, approved), "Patrulla"), row("RON:" + running, "Patrulla"),
                row("VOK:" + review(tenant, null), "Relevo"), row("REL:" + UUID.randomUUID(), "Relevo"),
                row("VOK:" + review(otherTenant, foreign), "Patrulla")));
            assertEquals(5, rows.size());
            assertEquals(approved, rows.get(0).patrolExecutionId(), "aprobada por VISINT: por la revisión de una de sus fotos");
            assertEquals(running, rows.get(1).patrolExecutionId(), "en curso: la ejecución está en el id");
            assertNull(rows.get(2).patrolExecutionId());
            assertNull(rows.get(3).patrolExecutionId());
            assertNull(rows.get(4).patrolExecutionId(), "nunca la de otro país");
        } finally {
            QuarkusTransaction.rollback();
        }
    }
}
