package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.security.Principal;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoveltyStcApprovalServiceTest {

    @Test
    void ownerUsesValidUsernameBeforeSnapshotEmail() {
        assertEquals("usuario@cajamarca.ec",
            createTaskPayload(" usuario@cajamarca.ec ", "snapshot@cajamarca.ec").path("owner").asText());
        assertEquals("usuario@cajamarca.ec",
            createTaskPayload("usuario@cajamarca.ec", null).path("owner").asText());
    }

    @Test
    void ownerFallsBackToCorporateEmailWhenUsernameIsMissingOrInvalid() {
        for (String username : new String[]{null, "", "   ", "operador", "operador@", "operador@@cajamarca.ec",
                "operador con espacio@cajamarca.ec", "operador@cajamarca"}) {
            assertEquals("snapshot@cajamarca.ec",
                createTaskPayload(username, "snapshot@cajamarca.ec").path("owner").asText(),
                "username: " + username);
        }
    }

    @Test
    void ownerIsJsonNullWhenBothEmailsAreEmpty() {
        assertTrue(createTaskPayload(null, null).path("owner").isNull());
        assertTrue(createTaskPayload("   ", "").path("owner").isNull());
        assertTrue(createTaskPayload("operador", null).path("owner").isNull());
    }

    private ObjectNode createTaskPayload(String username, String corporateEmail) {
        NoveltyStcApprovalService service = new NoveltyStcApprovalService();
        service.mapper = new ObjectMapper();
        UUID reportId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        service.tenant = new TenantContext() {
            @Override public UUID instanceCountryId() { return tenantId; }
        };
        Object[] row = {reportId, "NOVELTY", "", null, "Novedad", "Descripción", "MEDIUM",
            Instant.parse("2026-11-05T19:00:00Z"), "Empresa", "Cliente", "PTO-2386",
            corporateEmail, "asistente@cajamarca.ec", username};
        Query query = (Query) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Query.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "setParameter" -> {
                    assertEquals(args[0].equals("report") ? reportId : tenantId, args[1]);
                    yield proxy;
                }
                case "getResultList" -> Collections.singletonList(row);
                default -> throw new UnsupportedOperationException(method.getName());
            });
        service.em = (EntityManager) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{EntityManager.class},
            (proxy, method, args) -> {
                if (method.getName().equals("createNativeQuery")) {
                    String sql = (String) args[0];
                    assertTrue(sql.contains("report.username"));
                    assertTrue(sql.contains("reporter.corporate_email"));
                    assertTrue(sql.contains("reporter.employee_id=report.employee_id"));
                    assertTrue(sql.contains("reporter.instance_country_id=report.instance_country_id"));
                    return query;
                }
                throw new UnsupportedOperationException(method.getName());
            });
        service.identity = (SecurityIdentity) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class[]{SecurityIdentity.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getPrincipal" -> (Principal) () -> "coordinador@cajamarca.ec";
                case "hasRole" -> false;
                default -> throw new UnsupportedOperationException(method.getName());
            });
        ObjectNode[] sent = new ObjectNode[1];
        service.gateway = (payload, id, approvingEmail) -> {
            assertEquals(reportId, id);
            assertEquals("coordinador@cajamarca.ec", approvingEmail);
            sent[0] = payload;
            return new NoveltyIntegrationGateway.CreatedTask("STC-1", 1);
        };
        service.createTask(reportId, Instant.parse("2026-11-06T19:00:00Z"));
        return sent[0];
    }

    @Test
    void sundayEndOfIsoWeekIsStoredAsGuayaquilEndOfDayConvertedToUtc() {
        assertEquals(Instant.parse("2026-11-09T04:59:59.999Z"),
            NoveltyStcApprovalService.endOfIsoWeek(Instant.parse("2026-11-06T19:00:00Z")));
    }

    @Test
    void payloadContainsEveryLegacyStcFieldAndMappedValues() {
        NoveltyStcApprovalService service = new NoveltyStcApprovalService();
        service.mapper = new ObjectMapper();
        Instant start = Instant.parse("2026-11-06T19:00:00Z");
        Instant end = Instant.parse("2026-11-09T04:59:59.999Z");
        var report = new NoveltyStcApprovalService.ReportData(
            UUID.randomUUID(), "INCIDENT", "Seguridad", "Presentación personal", "Prueba SGIComando",
            "Descripción ingresada", "HIGH", Instant.parse("2026-11-05T19:00:00Z"), "Kaibil",
            "Cajamarca Protective Services Monitoreo", "PTO-CM-EC-2386",
            "agente@cajamarca.ec", "asistente@cajamarca.ec");

        ObjectNode body = service.payload(report, new NoveltyStcApprovalService.Codes(224, 229, 254, 10),
            start, end, "agente@cajamarca.ec", "coordinador@cajamarca.ec", "asistente@cajamarca.ec");

        Set<String> expected = new HashSet<>(Set.of("assignedTask", "category", "code", "createDate", "description",
            "documentDescriptionList", "endDate", "name", "owner", "photoUrl", "recurrence",
            "stakeholderTask", "startDate", "taskReference", "categoriaId", "subcategoriaId",
            "indicenteId", "categoryK", "subCategoryK", "incidenteK", "severityLevel", "statusId",
            "enterprise", "requestTaskDate", "idCompany", "nameCompany", "nameClient", "point", "platform"));
        body.fieldNames().forEachRemaining(expected::remove);
        assertTrue(expected.isEmpty(), "Faltan campos en el payload: " + expected);
        assertEquals("agente@cajamarca.ec", body.path("owner").asText());
        assertEquals("coordinador@cajamarca.ec", body.path("assignedTask").path(0).asText());
        assertEquals("asistente@cajamarca.ec", body.path("stakeholderTask").path(0).asText());
        assertEquals("Kaibil", body.path("nameCompany").asText());
        assertEquals("Cajamarca Protective Services Monitoreo", body.path("nameClient").asText());
        assertEquals("2026-11-05T19:00:00Z", body.path("requestTaskDate").asText());
        assertEquals(2386, body.path("point").asInt());
        assertEquals(4, body.path("platform").asInt());
        assertEquals("2026-11-09T04:59:59.999Z", body.path("recurrence").path("finishValue").asText());
        assertEquals(224, body.path("categoryK").path("id").asInt());
        assertEquals(229, body.path("subCategoryK").path("id").asInt());
        assertEquals(254, body.path("incidenteK").path("id").asInt());
        assertEquals(10, body.path("severityLevel").path("id").asInt());
        assertEquals(1, body.path("statusId").path("id").asInt());
        assertEquals(0, body.path("categoriaId").asInt());
        assertEquals(0, body.path("indicenteId").asInt());
        assertFalse(body.has("automaticStakeholderEmail"));
    }

    @Test
    void payloadSendsEmptyPointAndStakeholdersWhenSourceDataIsUnavailable() {
        NoveltyStcApprovalService service = new NoveltyStcApprovalService();
        service.mapper = new ObjectMapper();
        var report = new NoveltyStcApprovalService.ReportData(
            UUID.randomUUID(), "INCIDENT", "Seguridad", null, "Incidente", "Descripción", "MEDIUM",
            Instant.parse("2026-11-05T19:00:00Z"), "Kaibil", "Cliente", "PTO-SIN-NUMERO",
            "agente@cajamarca.ec", null);

        ObjectNode body = service.payload(report, new NoveltyStcApprovalService.Codes(224, 0, 0, 9),
            Instant.parse("2026-11-06T19:00:00Z"), Instant.parse("2026-11-09T04:59:59.999Z"),
            null, "asistente@cajamarca.ec", null);

        assertEquals("", body.path("point").asText());
        assertTrue(body.path("owner").isNull());
        assertTrue(body.path("stakeholderTask").isEmpty());
    }
}
