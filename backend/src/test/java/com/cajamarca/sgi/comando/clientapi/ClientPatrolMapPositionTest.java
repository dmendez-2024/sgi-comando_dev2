package com.cajamarca.sgi.comando.clientapi;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Prioridad de posición de una marcación de Hito: última patrulla ({@code position}) frente al calor ({@code heatPosition}). */
class ClientPatrolMapPositionTest {
    private static final UUID CURRENT = UUID.randomUUID(), OLD = UUID.randomUUID();

    /** Fila de READINGS: 5–7 GPS de la marcación, 8–9 posición configurada, 10–12 plano (x, y, paquete). */
    private static Object[] reading(Double lat, Double lon, Double clat, Double clon, Double x, Double y, UUID pkg) {
        return new Object[] {UUID.randomUUID(), UUID.randomUUID(), "Hito", null, "CUMPLIDO", lat, lon, 5.0, clat, clon, x, y,
            pkg == null ? null : pkg.toString()};
    }

    @Test
    void heatUsesCurrentPlanBeforeMarkingGps() {
        Object[] c = reading(-0.95, -80.70, -0.95, -80.70, 0.25, 0.75, CURRENT);
        var heat = ClientPatrolMapQueries.heatPosition(c, CURRENT);
        assertEquals("PLAN", heat.source());
        assertEquals(0.25, heat.x());
        assertEquals(0.75, heat.y());
        // La última patrulla conserva el GPS real de la marcación.
        assertEquals("GPS", ClientPatrolMapQueries.position(c, CURRENT).source());
    }

    @Test
    void heatAcceptsPlanWithoutPackage() {
        assertEquals("PLAN", ClientPatrolMapQueries.heatPosition(reading(-0.95, -80.70, null, null, 0.5, 0.5, null), CURRENT).source());
    }

    @Test
    void heatFallsBackToGpsWhenPlanIsFromAnotherPackage() {
        assertEquals("GPS", ClientPatrolMapQueries.heatPosition(reading(-0.95, -80.70, null, null, 0.5, 0.5, OLD), CURRENT).source());
    }

    @Test
    void heatFallsBackWhenPointHasNoCurrentPlan() {
        assertEquals("CONFIGURED", ClientPatrolMapQueries.heatPosition(reading(null, null, -0.95, -80.70, 0.5, 0.5, null), null).source());
    }

    @Test
    void heatFallsBackWhenPlanPositionIsMissingOrOutOfRange() {
        assertEquals("GPS", ClientPatrolMapQueries.heatPosition(reading(-0.95, -80.70, null, null, null, null, null), CURRENT).source());
        assertEquals("GPS", ClientPatrolMapQueries.heatPosition(reading(-0.95, -80.70, null, null, 1.4, 0.5, CURRENT), CURRENT).source());
        assertEquals("NONE", ClientPatrolMapQueries.heatPosition(reading(null, null, null, null, null, null, null), CURRENT).source());
    }
}
