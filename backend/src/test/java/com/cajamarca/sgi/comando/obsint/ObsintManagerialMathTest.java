package com.cajamarca.sgi.comando.obsint;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ObsintManagerialMathTest {
    private static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    private static final LocalDate WEEK = LocalDate.of(2026, 11, 30);

    @Test void mondayMidnightBelongsToTheNewWeekAndMonth() {
        Instant monday = Instant.parse("2026-12-07T05:00:00Z");
        Instant stillSunday = Instant.parse("2026-12-07T04:59:00Z");
        assertTrue(ObsintManagerialMath.inPeriod(monday, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14), ZONE));
        assertFalse(ObsintManagerialMath.inPeriod(monday, WEEK, LocalDate.of(2026, 12, 7), ZONE));
        assertTrue(ObsintManagerialMath.inPeriod(stillSunday, WEEK, LocalDate.of(2026, 12, 7), ZONE));
        Instant newMonth = Instant.parse("2026-12-01T05:00:00Z");
        Instant stillNovember = Instant.parse("2026-12-01T04:59:00Z");
        assertTrue(ObsintManagerialMath.inPeriod(newMonth, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1), ZONE));
        assertFalse(ObsintManagerialMath.inPeriod(newMonth, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), ZONE));
        assertTrue(ObsintManagerialMath.inPeriod(stillNovember, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), ZONE));
    }

    @Test void closedWeeksStopAtTheOpenOne() {
        Instant now = Instant.parse("2026-12-10T15:00:00Z");
        List<ObsintManagerialMath.Period> weeks = ObsintManagerialMath.closedPeriods("WEEK", LocalDate.of(2026, 11, 10), LocalDate.of(2026, 12, 10), ZONE, now);
        assertEquals(List.of(LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 23), WEEK),
            weeks.stream().map(ObsintManagerialMath.Period::start).toList());
        List<ObsintManagerialMath.Period> months = ObsintManagerialMath.closedPeriods("MONTH", LocalDate.of(2026, 11, 10), LocalDate.of(2026, 12, 10), ZONE, now);
        assertEquals(List.of(LocalDate.of(2026, 11, 1)), months.stream().map(ObsintManagerialMath.Period::start).toList());
    }

    @Test void referenceWeekMatchesTheApprovedTotals() throws Exception {
        // Los mismos hechos (sus ids son aleatorios) para comprobar que agregar dos veces da el mismo resultado.
        List<ObsintManagerialMath.Fact> sample = facts();
        ObsintManagerialMath.Report report = aggregate(new ArrayList<>(sample));
        assertEquals(120, report.totals().executed());
        assertEquals(96, report.totals().yes());
        assertEquals(16, report.totals().no());
        assertEquals(8, report.totals().uncertain());
        assertEquals("85,7 %", ObsintManagerialMath.percentLabel(report.totals().compliance()));
        assertEquals("93,3 %", ObsintManagerialMath.percentLabel(report.totals().verifiability()));
        assertTrue(report.focus().contains("Punto B") && report.focus().contains("8 de los 16"));
        assertEquals("AVAILABLE", report.status());
        ObsintManagerialMath.Report again = aggregate(new ArrayList<>(sample));
        assertEquals(report.canonical(), again.canonical());

        byte[] pdf = ObsintManagerialPdf.render(report, Instant.parse("2026-12-07T12:50:00Z"), 1);
        Files.createDirectories(Path.of("target"));
        Files.write(Path.of("target", "obsint-managerial-sample.pdf"), pdf);
        String text = new PDFTextStripper().getText(Loader.loadPDF(pdf));
        assertTrue(text.contains("Reportería OBSINT"), text);
        assertTrue(text.contains("Consolidado semanal"), text);
        assertTrue(text.contains("Resumen ejecutivo"), text);
        assertTrue(text.contains("Contenido"), text);
        assertTrue(text.contains("85,7 %"), text);
        assertTrue(text.contains("93,3 %"), text);
        assertTrue(text.contains("Punto B"), text);
        assertTrue(text.contains("Integridad y método"), text);
        assertFalse(text.contains("DATOS SIMULADOS"), text);
    }

    @Test void aTaskCountsOnceAndOnlyUncertainLeavesComplianceBlank() {
        UUID id = UUID.randomUUID();
        Instant at = Instant.parse("2026-12-02T15:00:00Z");
        List<ObsintManagerialMath.Fact> duplicated = List.of(
            fact(id, point("A"), "OBS-1", "Casco", at, ObsintManagerialMath.Decision.YES, "Foto A"),
            fact(id, point("A"), "OBS-1", "Casco", at.plusSeconds(5), ObsintManagerialMath.Decision.NO, "Foto B"));
        ObsintManagerialMath.Report once = aggregate(duplicated);
        assertEquals(1, once.totals().executed());
        assertEquals(1, once.totals().no());
        assertEquals(1, once.failures().size());

        List<ObsintManagerialMath.Fact> uncertain = new ArrayList<>();
        for (int i = 0; i < 4; i++) uncertain.add(fact(UUID.randomUUID(), point("A"), "OBS-1", "Casco", at, ObsintManagerialMath.Decision.UNCERTAIN, ""));
        ObsintManagerialMath.Report blank = aggregate(uncertain);
        assertNull(blank.totals().compliance());
        assertEquals(0.0, blank.totals().verifiability());
        assertEquals("0,0 %", ObsintManagerialMath.percentLabel(blank.totals().verifiability()));
        assertEquals("N/A", ObsintManagerialMath.percentLabel(blank.totals().compliance()));
    }

    @Test void aKnownPointWithoutAnswersStaysVisible() {
        ObsintManagerialMath.Report report = ObsintManagerialMath.aggregate(List.of(),
            List.of(new ObsintManagerialMath.KnownPoint(UUID.randomUUID(), "Cliente", "Punto quieto")),
            new ObsintManagerialMath.Period("WEEK", WEEK, WEEK.plusWeeks(1)), ObsintManagerialMath.Scope.instance(), ZONE);
        assertEquals("SIN_VERIFICACIONES", report.status());
        assertEquals(0, report.totals().executed());
        assertEquals("N/A", ObsintManagerialMath.percentLabel(report.totals().compliance()));
        assertEquals("Punto quieto", report.points().get(0).point());
    }

    private static ObsintManagerialMath.Report aggregate(List<ObsintManagerialMath.Fact> facts) {
        return ObsintManagerialMath.aggregate(facts, List.of(point("A"), point("B"), point("C")),
            new ObsintManagerialMath.Period("WEEK", WEEK, WEEK.plusWeeks(1)), ObsintManagerialMath.Scope.instance(), ZONE);
    }

    private static List<ObsintManagerialMath.Fact> facts() {
        List<ObsintManagerialMath.Fact> facts = new ArrayList<>();
        add(facts, "A", 42, 5, 3);
        add(facts, "B", 29, 8, 3);
        add(facts, "C", 25, 3, 2);
        return facts;
    }

    private static void add(List<ObsintManagerialMath.Fact> facts, String name, int yes, int no, int uncertain) {
        Instant at = Instant.parse("2026-12-02T15:00:00Z");
        for (int i = 0; i < yes; i++) facts.add(fact(UUID.randomUUID(), point(name), "OBS-" + name, "Consigna " + name, at, ObsintManagerialMath.Decision.YES, ""));
        for (int i = 0; i < no; i++) facts.add(fact(UUID.randomUUID(), point(name), "OBS-" + name, "Consigna " + name, at.plusSeconds(i), ObsintManagerialMath.Decision.NO, "Evidencia " + name));
        for (int i = 0; i < uncertain; i++) facts.add(fact(UUID.randomUUID(), point(name), "OBS-" + name, "Consigna " + name, at, ObsintManagerialMath.Decision.UNCERTAIN, ""));
    }

    private static ObsintManagerialMath.KnownPoint point(String name) {
        return new ObsintManagerialMath.KnownPoint(UUID.nameUUIDFromBytes(name.getBytes()), "Cliente", "Punto " + name);
    }

    private static ObsintManagerialMath.Fact fact(UUID id, ObsintManagerialMath.KnownPoint point, String code, String title, Instant at,
                                                   ObsintManagerialMath.Decision decision, String evidence) {
        return new ObsintManagerialMath.Fact(id, point.id(), point.client(), point.point(), code, title, at, decision, 90, "Observación de prueba", evidence, true);
    }
}
