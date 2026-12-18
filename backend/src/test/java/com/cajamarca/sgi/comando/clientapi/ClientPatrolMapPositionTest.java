package com.cajamarca.sgi.comando.clientapi;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Prioridad de posición de un Hito: Hitos marcados de la última patrulla ({@code position}) frente al calor y la ruta
 * planificada ({@code planFirst}).
 */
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
        var heat = ClientPatrolMapQueries.planFirst(c, CURRENT);
        assertEquals("PLAN", heat.source());
        assertEquals(0.25, heat.x());
        assertEquals(0.75, heat.y());
        // Los Hitos marcados de la última patrulla conservan el GPS real de la marcación.
        assertEquals("GPS", ClientPatrolMapQueries.position(c, CURRENT).source());
    }

    @Test
    void plannedRouteUsesCurrentPlanBeforeConfiguredGps() {
        // Ruta planificada: sin GPS de marcación, con posición configurada y ubicación en el plano vigente.
        Object[] c = reading(null, null, -0.95, -80.70, 0.4, 0.6, CURRENT);
        var planned = ClientPatrolMapQueries.planFirst(c, CURRENT);
        assertEquals("PLAN", planned.source());
        assertEquals(0.4, planned.x());
        assertNull(planned.latitude());
        assertEquals("CONFIGURED", ClientPatrolMapQueries.position(c, CURRENT).source());
    }

    @Test
    void planFirstAcceptsPlanWithoutPackage() {
        assertEquals("PLAN", ClientPatrolMapQueries.planFirst(reading(-0.95, -80.70, null, null, 0.5, 0.5, null), CURRENT).source());
    }

    @Test
    void planFirstFallsBackWhenPlanIsFromAnotherPackage() {
        assertEquals("GPS", ClientPatrolMapQueries.planFirst(reading(-0.95, -80.70, null, null, 0.5, 0.5, OLD), CURRENT).source());
        assertEquals("CONFIGURED", ClientPatrolMapQueries.planFirst(reading(null, null, -0.95, -80.70, 0.5, 0.5, OLD), CURRENT).source());
    }

    @Test
    void planFirstFallsBackWhenPointHasNoCurrentPlan() {
        assertEquals("CONFIGURED", ClientPatrolMapQueries.planFirst(reading(null, null, -0.95, -80.70, 0.5, 0.5, null), null).source());
    }

    @Test
    void planFirstFallsBackWhenPlanPositionIsMissingOrOutOfRange() {
        assertEquals("GPS", ClientPatrolMapQueries.planFirst(reading(-0.95, -80.70, null, null, null, null, null), CURRENT).source());
        assertEquals("GPS", ClientPatrolMapQueries.planFirst(reading(-0.95, -80.70, null, null, 1.4, 0.5, CURRENT), CURRENT).source());
        assertEquals("NONE", ClientPatrolMapQueries.planFirst(reading(null, null, null, null, null, null, null), CURRENT).source());
    }
}
