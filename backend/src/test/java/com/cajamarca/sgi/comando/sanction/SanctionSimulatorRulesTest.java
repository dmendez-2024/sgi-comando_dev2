package com.cajamarca.sgi.comando.sanction;

import com.cajamarca.sgi.comando.settings.SanctionSettings;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SanctionSimulatorRulesTest {

    @Test
    void personaIdIsRequiredAndCedulaIsOptional() {
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.requirePersona(null));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.requirePersona(0L));
        SanctionSimulatorRules.requirePersona(3499L);
    }

    @Test
    void severityAcceptsSpanishAndInternalNames() {
        assertEquals("LOW", SanctionSimulatorRules.severity("leve"));
        assertEquals("MEDIUM", SanctionSimulatorRules.severity("MEDIA"));
        assertEquals("HIGH", SanctionSimulatorRules.severity("HIGH"));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.severity(null));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.severity("CRITICA"));
    }

    @Test
    void originDefaultsToSystemWhichNeedsNoEmitter() {
        assertEquals(SanctionRules.ORIGIN_SYSTEM, SanctionSimulatorRules.origin(null));
        assertEquals(SanctionRules.ORIGIN_INCIDENT, SanctionSimulatorRules.origin("incidente"));
        assertEquals(SanctionRules.DETAIL_PATROL_OMISSION, SanctionSimulatorRules.systemDetail(SanctionRules.ORIGIN_SYSTEM, null));
        assertEquals(SanctionRules.DETAIL_CONSIGNMENT_NOT_DONE, SanctionSimulatorRules.systemDetail(SanctionRules.ORIGIN_SYSTEM, "consigna"));
        assertNull(SanctionSimulatorRules.systemDetail(SanctionRules.ORIGIN_SUPERVISION, "consigna"));
        assertNull(SanctionSimulatorRules.emitter(SanctionRules.ORIGIN_SYSTEM, 123L));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class,
            () -> SanctionSimulatorRules.emitter(SanctionRules.ORIGIN_SUPERVISION, null));
        assertEquals(2626L, SanctionSimulatorRules.emitter(SanctionRules.ORIGIN_SUPERVISION, 2626L));
    }

    @Test
    void graveDecisionOnlyAppliesToGrave() {
        assertNull(SanctionSimulatorRules.graveDecision("LOW", "RECHAZAR"));
        assertEquals(SanctionSimulatorRules.DECISION_APPROVE, SanctionSimulatorRules.graveDecision("HIGH", null));
        assertEquals(SanctionSimulatorRules.DECISION_PENDING, SanctionSimulatorRules.graveDecision("HIGH", "pendiente"));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.graveDecision("HIGH", "QUIZAS"));
    }

    @Test
    void descriptionIsAlwaysMarkedAsTest() {
        assertEquals(SanctionSimulatorRules.DEFAULT_DESCRIPTION, SanctionSimulatorRules.description(" "));
        assertEquals("[PRUEBA] Abandono del puesto", SanctionSimulatorRules.description("Abandono del puesto"));
        assertEquals("[PRUEBA] ya marcada", SanctionSimulatorRules.description("[PRUEBA] ya marcada"));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.description("x".repeat(501)));
    }

    @Test
    void occurredAtDefaultsToNowAndRejectsFuture() {
        Instant now = Instant.parse("2026-11-23T15:00:00Z");
        assertEquals(now, SanctionSimulatorRules.occurredAt(null, now));
        assertEquals(Instant.parse("2026-11-22T10:00:00Z"), SanctionSimulatorRules.occurredAt("2026-11-22T10:00:00Z", now));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.occurredAt("2026-11-24T10:00:00Z", now));
        assertThrows(SanctionSimulatorRules.InvalidRequest.class, () -> SanctionSimulatorRules.occurredAt("ayer", now));
    }

    @Test
    void simulatorIsOffUnlessTheDatabaseSaysTrue() {
        assertFalse(SanctionSettings.simulatorEnabled(Map.of()));
        assertFalse(SanctionSettings.simulatorEnabled(Map.of(SanctionSettings.SIMULATOR_ENABLED, "si")));
        assertTrue(SanctionSettings.simulatorEnabled(Map.of(SanctionSettings.SIMULATOR_ENABLED, "TRUE")));
    }

    @Test
    void dhoV2DeliveryIsOffUnlessTheDatabaseSaysTrue() {
        assertFalse(SanctionSettings.dhoV2Enabled(Map.of()));
        assertFalse(SanctionSettings.dhoV2Enabled(Map.of(SanctionSettings.DHO_V2_ENABLED, "1")));
        assertTrue(SanctionSettings.dhoV2Enabled(Map.of(SanctionSettings.DHO_V2_ENABLED, "true")));
    }
}
