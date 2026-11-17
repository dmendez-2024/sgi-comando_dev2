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
        assertEquals(List.of("GOOD", "OBSERVATION", "DAMAGED", "NOT_FOUND", "OBSERVATION", "OBSERVATION"),
            bodies.stream().map(b -> b.get("reportedCondition")).toList());
        assertEquals("Texto del agente", bodies.get(2).get("observation"));
        assertEquals("Estado SGI: REPLACED. Texto del agente", bodies.get(4).get("observation"));
        assertEquals("Estado SGI: NOT_VERIFIED. Texto del agente", bodies.get(5).get("observation"));
        assertEquals("PUE-001", bodies.getFirst().get("positionReference"));
        assertEquals("agente-001", bodies.getFirst().get("reporterReference"));
        assertEquals("2026-11-12T10:30:00-05:00", bodies.getFirst().get("reportedAt"));
        assertEquals(Set.of("eventUid", "assetCode", "positionReference", "reportedCondition", "observation", "reportedAt", "reporterReference"), bodies.getFirst().keySet());
    }

    @Test void stableUniqueEventUidsSurviveReorderedItemsAndChangeForAnotherRelief() {
        var first = adapter.handovers(EVENT, report("GOOD", "DAMAGED"));
        var replay = adapter.handovers(EVENT, report("GOOD", "DAMAGED"));
        assertEquals(first, replay);
        assertNotEquals(first.get(0).get("eventUid"), first.get(1).get("eventUid"));
        assertNotEquals(first.get(0).get("eventUid"), adapter.handovers(UUID.randomUUID(), report("GOOD")).getFirst().get("eventUid"));
        var reordered = new HashMap<>(report("GOOD", "DAMAGED"));
        var items = new ArrayList<>((List<?>) reordered.get("items"));
        Collections.reverse(items);
        reordered.put("items", items);
        assertEquals(first.get(0), adapter.handovers(EVENT, reordered).get(1));
    }

    @Test void optionalObservationIsOmittedButSpecialStateStillExplained() {
        var input = new HashMap<>(report("GOOD"));
        input.remove("employeeId");
        input.put("items", List.of(Map.of("code", "ACT-1", "condition", "GOOD"),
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
        var input = report("GOOD", "DAMAGED");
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
}
