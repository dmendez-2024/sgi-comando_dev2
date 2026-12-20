package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tarjetas D01…D10 del ámbito del informe (AutomaticReportingService.consolidate): los índices se recalculan desde
 * Σnumerador/Σdenominador (nunca suma ni promedio de porcentajes) y un consolidado nacional no hereda el
 * numerador/denominador ni los recuentos auxiliares de la primera compañía. Pruebas puras, sin base de datos.
 */
class ConsolidatedMetricTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ObjectNode card(String aggregation) {
        return MAPPER.createObjectNode().put("aggregation", aggregation);
    }

    /** Compañía con una única tarjeta relevante en la posición index del tipo DAY. */
    private ObjectNode company(String status, int index, ObjectNode metric) {
        ObjectNode c = MAPPER.createObjectNode().put("operationStatus", status);
        ArrayNode metrics = c.putObject("byType").putObject("DAY").putArray("metrics");
        for (int i = 0; i < 10; i++) {
            if (i == index) metrics.add(metric); else metrics.addObject();
        }
        return c;
    }

    private ArrayNode companies(ObjectNode... rows) {
        ArrayNode companies = MAPPER.createArrayNode();
        for (ObjectNode row : rows) companies.add(row);
        return companies;
    }

    @Test
    void percentageCardIsRecomputedFromAddedNumeratorsAndDenominators() {
        ObjectNode a = card("RATIO").put("value", 50d).put("numerator", 1).put("denominator", 2).put("openAtCutoff", 1);
        ObjectNode b = card("RATIO").put("value", 12.5).put("numerator", 1).put("denominator", 8).put("openAtCutoff", 1);
        ObjectNode national = AutomaticReportingService.consolidate(MAPPER,
            companies(company("CERRADO", 6, a), company("CERRADO", 6, b)), "DAY", 6, false);
        assertEquals(20d, national.path("value").asDouble());          // 2/10; ni 62,5 (suma) ni 31,25 (promedio)
        assertEquals(2d, national.path("numerator").asDouble());
        assertEquals(10d, national.path("denominator").asDouble());
        assertEquals(2d, national.path("openAtCutoff").asDouble());
    }

    @Test
    void countCardAddsItsOwnBaseInsteadOfKeepingTheFirstCompanys() {
        ObjectNode a = card("FLOW").put("value", 0).put("numerator", 0).put("denominator", 0).put("ausenciaDefinitiva", 0);
        ObjectNode b = card("FLOW").put("value", 3).put("numerator", 3).put("denominator", 12).put("ausenciaDefinitiva", 2);
        ArrayNode both = companies(company("CERRADO", 4, a), company("CERRADO", 4, b));
        ObjectNode national = AutomaticReportingService.consolidate(MAPPER, both, "DAY", 4, false);
        assertEquals(3d, national.path("value").asDouble());
        assertEquals(3d, national.path("numerator").asDouble());
        assertEquals(12d, national.path("denominator").asDouble());   // con el 0 de la primera compañía el PDF imprimía N/A
        assertEquals(2d, national.path("ausenciaDefinitiva").asDouble());
        assertEquals(3d, national.path("meanPerShift").asDouble());
        assertEquals(3d / 7d, AutomaticReportingService.consolidate(MAPPER, both, "DAY", 4, true).path("meanPerShift").asDouble());
    }

    @Test
    void unknownCompanyLeavesTheConsolidatedCardUnknownWithoutABorrowedBase() {
        ObjectNode a = card("FLOW").put("value", 0).put("numerator", 0).put("denominator", 0).put("ausenciaDefinitiva", 0);
        ObjectNode b = card("FLOW");
        b.putNull("value").putNull("numerator").putNull("denominator");
        ObjectNode national = AutomaticReportingService.consolidate(MAPPER,
            companies(company("CERRADO", 4, a), company("CERRADO", 4, b)), "DAY", 4, false);
        assertTrue(national.path("value").isNull());
        assertTrue(national.path("numerator").isNull());
        assertTrue(national.path("denominator").isNull());
        assertTrue(national.path("ausenciaDefinitiva").isNull());
    }

    @Test
    void supervisionPointShareIsRecomputedFromAddedPoints() {
        ObjectNode a = card("RATIO").put("value", 100d).put("numerator", 1).put("denominator", 1)
            .put("pointsEvaluated", 10).put("pointsUnfulfilled", 1).put("pointsUnfulfilledPct", 10d);
        ObjectNode b = card("RATIO").put("value", 50d).put("numerator", 1).put("denominator", 2)
            .put("pointsEvaluated", 30).put("pointsUnfulfilled", 9).put("pointsUnfulfilledPct", 30d);
        ObjectNode national = AutomaticReportingService.consolidate(MAPPER,
            companies(company("CERRADO", 7, a), company("CERRADO", 7, b)), "DAY", 7, false);
        assertEquals(100d * 2 / 3, national.path("value").asDouble(), 1e-9);
        assertEquals(40d, national.path("pointsEvaluated").asDouble());
        assertEquals(10d, national.path("pointsUnfulfilled").asDouble());
        assertEquals(25d, national.path("pointsUnfulfilledPct").asDouble());
    }

    @Test
    void companyWithoutOperationDoesNotContribute() {
        ObjectNode idle = card("FLOW");
        idle.putNull("value").putNull("numerator").putNull("denominator");
        ObjectNode b = card("FLOW").put("value", 4).put("numerator", 4).put("denominator", 20);
        ObjectNode national = AutomaticReportingService.consolidate(MAPPER,
            companies(company("SIN OPERACIÓN", 3, idle), company("CERRADO", 3, b)), "DAY", 3, false);
        assertEquals(4d, national.path("value").asDouble());
        assertEquals(20d, national.path("denominator").asDouble());
    }

    @Test
    void singleCompanyReportKeepsItsOwnCardUntouched() {
        ObjectNode a = card("FLOW").put("value", 3).put("numerator", 3).put("denominator", 12).put("ausenciaDefinitiva", 2);
        a.putArray("evidence").add("fila");
        ObjectNode own = AutomaticReportingService.consolidate(MAPPER, companies(company("CERRADO", 4, a)), "DAY", 4, false);
        assertEquals(3d, own.path("value").asDouble());
        assertTrue(own.path("numerator").isInt());
        assertEquals(12, own.path("denominator").asInt());
        assertEquals(2, own.path("ausenciaDefinitiva").asInt());
        assertFalse(own.has("evidence"));
    }
}
