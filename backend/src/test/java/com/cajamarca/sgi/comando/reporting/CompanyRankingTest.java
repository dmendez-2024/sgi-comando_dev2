package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/**
 * §7/§6.4: ranking nacional por NDO descendente, ND al final (nunca puntuación 0), y desempates
 * en el orden exacto menor tasa M01 -> menor número de incidentes críticos abiertos M07 -> nombre.
 * Pruebas puras sobre ReportingSource.rank(...), sin base de datos: la ordenación no depende de ella.
 */
class CompanyRankingTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ObjectNode company(String name, Double ndoValue, String classification, double m01Rate, double m07Count) {
        ObjectNode c = MAPPER.createObjectNode();
        c.put("id", name + "-id").put("name", name).put("code", name);
        ObjectNode ndo = c.putObject("ndo");
        if (ndoValue == null) ndo.putNull("value"); else ndo.put("value", ndoValue);
        ndo.put("classification", classification);
        ArrayNode dims = ndo.putArray("dimensions");
        for (int i = 0; i < 10; i++) {
            ObjectNode d = dims.addObject();
            if (i == 0) d.put("rate", m01Rate);
            if (i == 6) d.put("x", m07Count);
        }
        return c;
    }

    private ArrayNode rank(List<ObjectNode> companies) {
        ArrayNode source = MAPPER.createArrayNode();
        companies.forEach(source::add);
        ArrayNode ranking = MAPPER.createArrayNode();
        ReportingSource.rank(ranking, source);
        return ranking;
    }

    @Test void ordersByNdoDescending() {
        ArrayNode ranking = rank(List.of(
            company("Baja", 70.0, "Aceptable", 0.01, 0),
            company("Alta", 90.5, "Excepcional", 0.01, 0),
            company("Media", 85.0, "Sólido", 0.01, 0)));
        assertEquals("Alta", ranking.get(0).path("name").asText());
        assertEquals(1, ranking.get(0).path("position").asInt());
        assertEquals("Media", ranking.get(1).path("name").asText());
        assertEquals(2, ranking.get(1).path("position").asInt());
        assertEquals("Baja", ranking.get(2).path("name").asText());
        assertEquals(3, ranking.get(2).path("position").asInt());
    }

    @Test void tiesBreakByLowerM01RateFirst() {
        ArrayNode ranking = rank(List.of(
            company("PeorM01", 80.0, "Sólido", 0.05, 2),
            company("MejorM01", 80.0, "Sólido", 0.01, 2)));
        assertEquals("MejorM01", ranking.get(0).path("name").asText());
        assertEquals("PeorM01", ranking.get(1).path("name").asText());
    }

    @Test void whenM01TiesBreaksByLowerM07CountNext() {
        ArrayNode ranking = rank(List.of(
            company("MasIncidentes", 80.0, "Sólido", 0.02, 5),
            company("MenosIncidentes", 80.0, "Sólido", 0.02, 1)));
        assertEquals("MenosIncidentes", ranking.get(0).path("name").asText());
        assertEquals("MasIncidentes", ranking.get(1).path("name").asText());
    }

    @Test void whenEverythingTiesBreaksByNameAscending() {
        ArrayNode ranking = rank(List.of(
            company("Zeta", 80.0, "Sólido", 0.02, 2),
            company("Alfa", 80.0, "Sólido", 0.02, 2)));
        assertEquals("Alfa", ranking.get(0).path("name").asText());
        assertEquals("Zeta", ranking.get(1).path("name").asText());
    }

    @Test void ndCompaniesAlwaysRankLastRegardlessOfName() {
        ArrayNode ranking = rank(List.of(
            company("Aaa-SinDatos", null, "NO EVALUABLE", 0, 0),
            company("Zzz-ConDatos", 60.0, "Crítico", 0.1, 10)));
        assertEquals("Zzz-ConDatos", ranking.get(0).path("name").asText());
        assertEquals("Aaa-SinDatos", ranking.get(1).path("name").asText());
        assertTrue(ranking.get(1).path("ndo").isNull());
    }

    @Test void twoNdCompaniesBreakByNameAmongThemselves() {
        ArrayNode ranking = rank(List.of(
            company("Zzz", null, "NO EVALUABLE", 0, 0),
            company("Aaa", null, "NO EVALUABLE", 0, 0)));
        assertEquals("Aaa", ranking.get(0).path("name").asText());
        assertEquals("Zzz", ranking.get(1).path("name").asText());
    }

    @Test void rankingRowExposesPositionNdoAndClassification() {
        ArrayNode ranking = rank(List.of(company("Unica", 92.3, "Excepcional", 0.01, 0)));
        var row = ranking.get(0);
        assertEquals(1, row.path("position").asInt());
        assertEquals("Unica-id", row.path("companyId").asText());
        assertEquals("Unica", row.path("code").asText());
        assertEquals(92.3, row.path("ndo").asDouble());
        assertEquals("Excepcional", row.path("classification").asText());
    }
}
