package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * §6.4: el NDO nacional (por turno y semanal) se calcula desde hechos y exposiciones agregados, nunca como promedio
 * de las notas de compañía; un insumo faltante no se sustituye por cero; M07 es el saldo al corte.
 * Pruebas puras sobre ReportingSource.national(...), sin base de datos.
 */
class NationalNdoAggregationTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Compañía cerrada con las diez dimensiones limpias (x=0, d=1000). */
    private ObjectNode company(String name) {
        ObjectNode c = MAPPER.createObjectNode().put("name", name).put("operationStatus", "CERRADO")
            .put("criticalGapAtLeast15Minutes", false);
        ObjectNode inputs = c.putObject("ndoInputs");
        for (int i = 1; i <= 10; i++)
            inputs.putObject("M%02d".formatted(i)).put("x", 0d).put("d", 1000d).put("formallyNotApplicable", false);
        return c;
    }

    private ObjectNode input(ObjectNode company, String id) {
        return (ObjectNode) company.path("ndoInputs").path(id);
    }

    private ArrayNode companies(ObjectNode... rows) {
        ArrayNode companies = MAPPER.createArrayNode();
        for (ObjectNode row : rows) companies.add(row);
        return companies;
    }

    @Test
    void nationalScoreUsesAggregatedFactsAndExposureNotTheMeanOfCompanyScores() {
        ObjectNode small = company("A"), large = company("B");
        input(small, "M01").put("x", 20d).put("d", 10_000d);   // tasa 0,2 % = umbral -> penalización completa de 20
        input(large, "M01").put("x", 0d).put("d", 90_000d);
        assertEquals(80d, ReportingCalculations.score(small).value());
        assertEquals(100d, ReportingCalculations.score(large).value());

        ObjectNode national = ReportingSource.national(MAPPER, companies(small, large));
        assertEquals(20d, national.path("ndoInputs").path("M01").path("x").asDouble());
        assertEquals(100_000d, national.path("ndoInputs").path("M01").path("d").asDouble());
        // 100 - 20*sqrt((20/100000)/0,002) = 93,675... -> 93,7; el promedio simple de notas habría dado 90.
        assertEquals(93.7, ReportingCalculations.score(national).value());
    }

    @Test
    void openCriticalIncidentsAddUpToTheNationalBalanceAndTriggerTheIncidentCap() {
        ObjectNode a = company("A"), b = company("B");
        input(a, "M07").put("x", 1d).put("d", 50d);
        input(b, "M07").put("x", 2d).put("d", 150d);
        ObjectNode national = ReportingSource.national(MAPPER, companies(a, b));
        assertEquals(3d, national.path("ndoInputs").path("M07").path("x").asDouble());
        assertEquals(200d, national.path("ndoInputs").path("M07").path("d").asDouble());
        ReportingMath.Score score = ReportingCalculations.score(national);
        assertEquals(79, score.incidentCap());
        assertEquals(79d, score.value());
    }

    @Test
    void missingInputInOneCompanyLeavesTheNationalScoreNotEvaluableInsteadOfZero() {
        ObjectNode a = company("A"), b = company("B");
        input(b, "M04").putNull("x");
        ObjectNode national = ReportingSource.national(MAPPER, companies(a, b));
        assertTrue(national.path("ndoInputs").path("M04").path("x").isNull());
        assertTrue(national.path("ndoInputs").path("M04").path("d").isNull());
        ReportingMath.Score score = ReportingCalculations.score(national);
        assertNull(score.value());
        assertEquals("NO EVALUABLE", score.classification());
    }

    @Test
    void criticalGapIsTrueIfAnyCompanyHasItAndUnknownIfAnyCompanyDoesNotReportIt() {
        ObjectNode a = company("A"), b = company("B");
        b.put("criticalGapAtLeast15Minutes", true);
        ObjectNode national = ReportingSource.national(MAPPER, companies(a, b));
        assertTrue(national.path("criticalGapAtLeast15Minutes").asBoolean());
        assertEquals(69d, ReportingCalculations.score(national).value());

        b.putNull("criticalGapAtLeast15Minutes");
        national = ReportingSource.national(MAPPER, companies(a, b));
        assertTrue(national.path("criticalGapAtLeast15Minutes").isNull());
        assertNull(ReportingCalculations.score(national).value());
    }

    @Test
    void dimensionIsNotApplicableNationallyOnlyWhenEveryCompanyDeclaresIt() {
        ObjectNode a = company("A"), b = company("B");
        input(a, "M05").put("x", 0d).put("d", 0d).put("formallyNotApplicable", true);
        input(b, "M05").put("x", 1d).put("d", 20d);
        ObjectNode national = ReportingSource.national(MAPPER, companies(a, b));
        assertFalse(national.path("ndoInputs").path("M05").path("formallyNotApplicable").asBoolean());
        assertEquals("VALID", ReportingCalculations.score(national).dimensions().get(4).status());

        input(b, "M05").put("x", 0d).put("d", 0d).put("formallyNotApplicable", true);
        national = ReportingSource.national(MAPPER, companies(a, b));
        ReportingMath.Score score = ReportingCalculations.score(national);
        assertEquals("NO APLICA", score.dimensions().get(4).status());
        assertEquals(100d, score.value());
    }

    @Test
    void noCompaniesMeansNoOperationAndNoScore() {
        ObjectNode national = ReportingSource.national(MAPPER, MAPPER.createArrayNode());
        assertEquals("SIN OPERACIÓN", national.path("operationStatus").asText());
        assertNull(ReportingCalculations.score(national).value());
    }
}
