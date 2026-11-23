package com.cajamarca.sgi.comando.smc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class SmcPerformanceIndexDatabaseTest {
    @Inject EntityManager em;
    @Inject SmcPerformanceIndexService service;
    @Inject ObjectMapper mapper;
    final UUID tenant=UUID.randomUUID(), employee=UUID.randomUUID();

    void fixtures() {
        em.createNativeQuery("create temp table employee_operational_snapshot(instance_country_id uuid,persona_id bigint,employee_id uuid,id_score numeric(5,2),updated_at timestamptz) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table smc_performance_index_event (like public.smc_performance_index_event including all) on commit drop").executeUpdate();
        em.createNativeQuery("insert into employee_operational_snapshot values(:tenant,12345,:employee,null,current_timestamp)")
            .setParameter("tenant",tenant).setParameter("employee",employee).executeUpdate();
    }
    JsonNode event(UUID id,String score,String at) throws Exception {
        return mapper.readTree("""
            {"eventId":"%s","instanceCountryId":"%s","personId":12345,"employeeId":null,
             "periodId":"2026-11","periodStatus":"ABIERTO","idScore":%s,"scale":100,"reason":"HECHO","calculatedAt":"%s"}
            """.formatted(id,tenant,score,at));
    }
    @Test void appliesNewerOnlyConvertsExactlyAndDeduplicates() throws Exception {
        var first=event(UUID.randomUUID(),"99.9","2026-11-19T10:00:00-05:00");
        var old=event(UUID.randomUUID(),"30.0","2026-11-19T09:00:00-05:00");
        var newer=event(UUID.randomUUID(),"55.0","2026-11-19T11:00:00-05:00");
        var resend=event(UUID.randomUUID(),"55.0","2026-11-19T11:00:00-05:00");
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            assertEquals("APPLIED",service.receive(SmcPerformanceIndexService.parse(first),first).status());
            assertEquals(9.99,((Number)em.createNativeQuery("select id_score from employee_operational_snapshot").getSingleResult()).doubleValue(),0.00001);
            assertTrue(service.receive(SmcPerformanceIndexService.parse(first),first).duplicate());
            assertEquals("STALE",service.receive(SmcPerformanceIndexService.parse(old),old).status());
            assertEquals("APPLIED",service.receive(SmcPerformanceIndexService.parse(newer),newer).status());
            assertEquals("STALE",service.receive(SmcPerformanceIndexService.parse(resend),resend).status());
            assertEquals(5.5,((Number)em.createNativeQuery("select id_score from employee_operational_snapshot").getSingleResult()).doubleValue(),0.00001);
            assertEquals(4,((Number)em.createNativeQuery("select count(*) from smc_performance_index_event").getSingleResult()).intValue());
        });
    }
    @Test void rejectsInvalidScaleAndScore() throws Exception {
        var invalid=(com.fasterxml.jackson.databind.node.ObjectNode)event(UUID.randomUUID(),"55","2026-11-19T10:00:00-05:00");
        invalid.put("scale",10);assertThrows(jakarta.ws.rs.BadRequestException.class,()->SmcPerformanceIndexService.parse(invalid));
        invalid.put("scale",100).put("idScore",100.1);assertThrows(jakarta.ws.rs.BadRequestException.class,()->SmcPerformanceIndexService.parse(invalid));
    }
}
