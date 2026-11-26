package com.cajamarca.sgi.comando.integration;

import com.cajamarca.sgi.comando.interconnections.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SicRrmmHandoversTest {
    private static final UUID EVENT = UUID.fromString("386e3a76-fad0-4dfd-a135-950531f696b5");
    private final SicRrmmAdapter adapter = new SicRrmmAdapter();

    SicRrmmHandoversTest() { adapter.mapper = new ObjectMapper(); }

    private Map<String,Object> report(String... conditions) {
        List<Map<String,Object>> items = new ArrayList<>();
        for (int i = 0; i < conditions.length; i++) items.add(Map.of(
            "code", "ACT-0000000" + (i + 1), "condition", conditions[i], "observation", "Texto del agente"));
        return Map.of("positionReference", "PUE-001", "reportedAt", "2026-11-12T10:30:00-05:00",
            "employeeId", "agente-001", "correlationId", "correlacion-001", "items", items);
    }

    @Test void mapsEveryConditionAndPreservesOriginalStatesInObservation() {
        var bodies = adapter.handovers(EVENT, report("GOOD", "WITH_ISSUE", "DAMAGED", "MISSING", "REPLACED", "NOT_VERIFIED"));
        assertEquals(List.of("OBSERVATION", "DAMAGED", "NOT_FOUND", "OBSERVATION", "OBSERVATION"),
            bodies.stream().map(b -> b.get("reportedCondition")).toList());
        assertEquals("Texto del agente", bodies.get(1).get("observation"));
        assertEquals("Estado SGI: REPLACED. Texto del agente", bodies.get(3).get("observation"));
        assertEquals("Estado SGI: NOT_VERIFIED. Texto del agente", bodies.get(4).get("observation"));
        assertEquals("PUE-001", bodies.getFirst().get("positionReference"));
        assertEquals("agente-001", bodies.getFirst().get("reporterReference"));
        assertEquals("2026-11-12T10:30:00-05:00", bodies.getFirst().get("reportedAt"));
        assertEquals(Set.of("eventUid", "assetCode", "positionReference", "reportedCondition", "observation", "reportedAt", "reporterReference"), bodies.getFirst().keySet());
    }

    @Test void stableUniqueEventUidsSurviveReorderedItemsAndChangeForAnotherRelief() {
        var first = adapter.handovers(EVENT, report("WITH_ISSUE", "DAMAGED"));
        var replay = adapter.handovers(EVENT, report("WITH_ISSUE", "DAMAGED"));
        assertEquals(first, replay);
        assertNotEquals(first.get(0).get("eventUid"), first.get(1).get("eventUid"));
        assertNotEquals(first.get(0).get("eventUid"), adapter.handovers(UUID.randomUUID(), report("WITH_ISSUE")).getFirst().get("eventUid"));
        var reordered = new HashMap<>(report("WITH_ISSUE", "DAMAGED"));
        var items = new ArrayList<>((List<?>) reordered.get("items"));
        Collections.reverse(items);
        reordered.put("items", items);
        assertEquals(first.get(0), adapter.handovers(EVENT, reordered).get(1));
    }

    @Test void optionalObservationIsOmittedButSpecialStateStillExplained() {
        var input = new HashMap<>(report("GOOD"));
        input.remove("employeeId");
        input.put("items", List.of(Map.of("code", "ACT-1", "condition", "MISSING"),
            Map.of("code", "ACT-2", "condition", "NOT_VERIFIED")));
        var bodies = adapter.handovers(EVENT, input);
        assertFalse(bodies.get(0).containsKey("observation"));
        assertFalse(bodies.get(0).containsKey("reporterReference"));
        assertEquals("Estado SGI: NOT_VERIFIED", bodies.get(1).get("observation"));
    }

    @Test void retriesAfterPartialDeliveryReuseEachAssetsIdempotencyKey() {
        class RecordingExecutor extends GenericInterconnectionExecutor {
            final List<IntegrationRequest> calls = new ArrayList<>();
            @Override public IntegrationResult execute(String id, String iface, IntegrationRequest request) {
                assertEquals(InterconnectionIds.RRMM_STATE_REPORTS, id);
                assertEquals("SGI_COM_SIC_RRMM_0002_IF01", iface);
                calls.add(request);
                IntegrationResult result = new IntegrationResult();
                result.statusCode = calls.size() == 2 ? 503 : 201;
                result.body = ""; // No response schema was supplied by RRMM.
                return result;
            }
        }
        var executor = new RecordingExecutor();
        adapter.executor = executor;
        var input = report("WITH_ISSUE", "DAMAGED");
        assertThrows(InterconnectionException.class, () -> adapter.reportObservedState(UUID.randomUUID(), EVENT, input));
        assertEquals(true, adapter.reportObservedState(UUID.randomUUID(), EVENT, input).get("accepted"));
        assertEquals(4, executor.calls.size());
        for (int i = 0; i < 2; i++) {
            assertEquals(executor.calls.get(i).body, executor.calls.get(i + 2).body);
            assertEquals(executor.calls.get(i).idempotencyKey, executor.calls.get(i + 2).idempotencyKey);
            assertEquals(((Map<?,?>) executor.calls.get(i).body).get("eventUid"), executor.calls.get(i).idempotencyKey);
        }
    }

    @Test void invalidReportNeverSendsAnyAsset() {
        adapter.executor = new GenericInterconnectionExecutor() {
            @Override public IntegrationResult execute(String id, String iface, IntegrationRequest request) {
                fail("Invalid report must be validated before delivery");
                return null;
            }
        };
        assertThrows(IllegalArgumentException.class, () -> adapter.reportObservedState(UUID.randomUUID(), EVENT, report("GOOD", "INVALID")));
        var missingPosition = new HashMap<>(report("GOOD"));
        missingPosition.remove("positionReference");
        assertThrows(IllegalArgumentException.class, () -> adapter.handovers(EVENT, missingPosition));
        var duplicate = new HashMap<>(report("GOOD"));
        var item = ((List<?>) duplicate.get("items")).getFirst();
        duplicate.put("items", List.of(item, item));
        assertThrows(IllegalArgumentException.class, () -> adapter.handovers(EVENT, duplicate));
    }

    @Test void includesPhotoAndVerifiedReporterAndAllowsMissingTimestamp() {
        var input = new HashMap<>(report("DAMAGED"));
        input.remove("reportedAt");
        input.put("reporterReference", "0912345678");
        input.put("reporterName", "Nombre del agente");
        String photo = "evidence/2026/11/5a2922ea-8243-481f-af2c-191b657c3d6e/b0bc3816-2eb2-492e-bc9f-19e36d14ece9.jpg";
        input.put("items", List.of(Map.of("code", "ACT-15", "condition", "DAMAGED", "photoObjectKey", photo,
            "photoUrl","https://sgi.example/api/v1/integration/rrmm/materials/b0bc3816-2eb2-492e-bc9f-19e36d14ece9/photo")));
        var body = adapter.handovers(EVENT,input).getFirst();
        assertEquals(photo,body.get("photoUrl"));
        assertFalse(body.containsKey("photoObjectKey"));
        assertEquals("0912345678",body.get("reporterReference"));
        assertEquals("Nombre del agente",body.get("reporterName"));
        assertFalse(body.containsKey("reportedAt"));
    }

    @Test void enforcesLatestLengthsAndKeepsFullLocalObservationForMappedStates() {
        var input = new HashMap<>(report("GOOD"));
        input.put("reporterReference", "r".repeat(120));
        input.put("reporterName", "n".repeat(180));
        String original = "x".repeat(2000);
        input.put("items",List.of(Map.of("code","ACT-15","condition","WITH_ISSUE","observation",original)));
        assertEquals(original,adapter.handovers(EVENT,input).getFirst().get("observation"));
        input.put("items",List.of(Map.of("code","ACT-15","condition","NOT_VERIFIED","observation",original)));
        var body = adapter.handovers(EVENT,input).getFirst();
        assertEquals(2000,body.get("observation").toString().length());
        assertTrue(body.get("observation").toString().startsWith("Estado SGI: NOT_VERIFIED. "));
        assertEquals(original,((Map<?,?>)((List<?>)input.get("items")).getFirst()).get("observation"));
        input.put("items",List.of(Map.of("code","ACT-15","condition","WITH_ISSUE","observation","x".repeat(2001))));
        assertThrows(IllegalArgumentException.class,()->adapter.handovers(EVENT,input));
        input.put("items",((List<?>)report("WITH_ISSUE").get("items")));
        input.put("reporterName","n".repeat(181));
        assertThrows(IllegalArgumentException.class,()->adapter.handovers(EVENT,input));
        input.remove("reporterName");
        input.put("reporterReference","r".repeat(121));
        assertThrows(IllegalArgumentException.class,()->adapter.handovers(EVENT,input));
    }

    @Test void invalidPhotoObjectKeyAndUnresolvedLegacyUrlFailBeforeSending() {
        var input = new HashMap<>(report("GOOD"));
        for (String photo : List.of("/operator/photo", "http://sgi.example/photo", "https://user:password@sgi.example/photo")) {
            input.put("items",List.of(Map.of("code","ACT-15","condition","WITH_ISSUE","photoUrl",photo)));
            assertThrows(IllegalArgumentException.class,()->adapter.handovers(EVENT,input));
        }
        for (String key:List.of("../private.jpg","evidence/../../file.jpg","https://sgi.example/photo","evidence/2026/11/not-an-id/photo.jpg")) {
            input.put("items",List.of(Map.of("code","ACT-15","condition","WITH_ISSUE","photoObjectKey",key)));
            assertThrows(IllegalArgumentException.class,()->adapter.handovers(EVENT,input));
        }
    }

    @Test void sendsOnlyNoveltiesAndKeepsGoodItemsInTheOriginalReport() {
        var input=report("GOOD","WITH_ISSUE","GOOD","DAMAGED");
        var bodies=adapter.handovers(EVENT,input);
        assertEquals(List.of("ACT-00000002","ACT-00000004"),bodies.stream().map(b->b.get("assetCode")).toList());
        assertEquals(4,((List<?>)input.get("items")).size());
    }

    @Test void onlyGoodItemsMakeNoHttpRequestsEvenWithAnObservation() {
        adapter.executor=new GenericInterconnectionExecutor() {
            @Override public IntegrationResult execute(String id,String iface,IntegrationRequest request) {
                fail("A good asset must not be sent to Materials"); return null;
            }
        };
        var result=adapter.reportObservedState(UUID.randomUUID(),EVENT,report("GOOD","GOOD"));
        assertEquals(0,result.get("itemCount"));
    }
}
