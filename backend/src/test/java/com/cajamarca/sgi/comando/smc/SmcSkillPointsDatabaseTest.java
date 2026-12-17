package com.cajamarca.sgi.comando.smc;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class SmcSkillPointsDatabaseTest {
    @Inject EntityManager em;
    @Inject SmcSkillPointsService service;
    final ObjectMapper mapper = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    final UUID tenant = UUID.randomUUID(), employee = UUID.randomUUID();

    void fixtures() {
        em.createNativeQuery("create temp table employee_operational_snapshot(instance_country_id uuid,persona_id bigint,employee_id uuid) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table smc_skill_points_event (like public.smc_skill_points_event including all) on commit drop").executeUpdate();
        em.createNativeQuery("create temp table smc_skill_points_current (like public.smc_skill_points_current including all) on commit drop").executeUpdate();
        em.createNativeQuery("insert into employee_operational_snapshot values(:tenant,12345,:employee)")
            .setParameter("tenant",tenant).setParameter("employee",employee).executeUpdate();
    }

    JsonNode event(UUID id, String at) throws Exception {
        return mapper.readTree("""
          {"eventId":"%s","instanceCountryId":"%s","personId":12345,"employeeId":null,
           "jobTitle":"Agente de Seguridad","cutoffDate":"2026-12-17","periodId":"2026-12",
           "impulsesPerPh":1000,"maxPh":5,
           "skills":[{"skill":"Asistencia","impulses":500,"ph":0.500},
           {"skill":"Control de Acceso","impulses":24,"ph":0.024},
           {"skill":"Patrullas Operativas","impulses":0,"ph":0},
           {"skill":"Criterio Operativo","impulses":1234,"ph":1.23},
           {"skill":"Condición Táctica","impulses":7000,"ph":5},
           {"skill":"Porte Cajamarca","impulses":11,"ph":0.011},
           {"skill":"Liderazgo","impulses":0,"ph":0},
           {"skill":"Atención al Cliente","impulses":0,"ph":0}],
           "calculatedAt":"%s"}
          """.formatted(id,tenant,at));
    }

    @Test void preservesPrecisionAndIgnoresRetriesAndOlderEvents() throws Exception {
        var first=event(UUID.randomUUID(),"2026-12-17T10:00:00-05:00");
        var older=event(UUID.randomUUID(),"2026-12-17T09:00:00-05:00");
        var newer=event(UUID.randomUUID(),"2026-12-17T11:00:00-05:00");
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            assertEquals("APPLIED", service.receive(SmcSkillPointsService.parse(first),first).status());
            assertTrue(service.receive(SmcSkillPointsService.parse(first),first).duplicate());
            assertEquals("STALE",service.receive(SmcSkillPointsService.parse(older),older).status());
            assertEquals("APPLIED",service.receive(SmcSkillPointsService.parse(newer),newer).status());
            assertEquals(0,new BigDecimal("0.024").compareTo(new BigDecimal((String)em.createNativeQuery(
                "select skills->1->>'ph' from smc_skill_points_current").getSingleResult())));
            assertEquals(3,((Number)em.createNativeQuery("select count(*) from smc_skill_points_event").getSingleResult()).intValue());
            assertEquals(newer.path("eventId").asText(),em.createNativeQuery("select cast(event_id as text) from smc_skill_points_current").getSingleResult());
        });
    }

    @Test void rejectsSameEventIdWithDifferentData() throws Exception {
        var original=event(UUID.randomUUID(),"2026-12-17T10:00:00-05:00");
        var changed=original.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)changed).put("jobTitle","Otro cargo");
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            var direct=new SmcSkillPointsService();
            direct.em=em;
            direct.receive(SmcSkillPointsService.parse(original),original);
            var error=assertThrows(ClientErrorException.class,()->direct.receive(SmcSkillPointsService.parse(changed),changed));
            assertEquals(409,error.getResponse().getStatus());
            assertEquals(1,((Number)em.createNativeQuery("select count(*) from smc_skill_points_event").getSingleResult()).intValue());
        });
    }

    @Test void rejectsMissingOrRepeatedSkillsAndInvalidPrecision() throws Exception {
        var payload=(com.fasterxml.jackson.databind.node.ObjectNode)event(UUID.randomUUID(),"2026-12-17T10:00:00-05:00");
        var skills=(com.fasterxml.jackson.databind.node.ArrayNode)payload.path("skills");
        ((com.fasterxml.jackson.databind.node.ObjectNode)skills.get(1)).put("skill","Asistencia");
        assertThrows(BadRequestException.class,()->SmcSkillPointsService.parse(payload));
        ((com.fasterxml.jackson.databind.node.ObjectNode)skills.get(1)).put("skill","Control de Acceso").put("ph",new BigDecimal("0.0001"));
        assertThrows(BadRequestException.class,()->SmcSkillPointsService.parse(payload));
    }
}
