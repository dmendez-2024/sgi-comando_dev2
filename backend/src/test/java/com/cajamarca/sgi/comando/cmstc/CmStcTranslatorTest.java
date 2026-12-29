package com.cajamarca.sgi.comando.cmstc;

import com.cajamarca.sgi.comando.cmstc.CmStcTranslator.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CmStcTranslatorTest {
    static final Instant NOW = Instant.parse("2026-12-27T15:00:00Z"), START = NOW.minusSeconds(3600), END = NOW.minusSeconds(1800);

    static Source consignment(String category, String execution, String visint, String command) {
        return new Source("RELEVO:1", "CONSIGNA", category, "Relevo de puesto", "Punto: Matriz", "Cliente", "Garita", "Agente", false, null, START,
            null, null, execution, END, visint, visint == null ? null : END.plusSeconds(60), command, command == null ? null : END.plusSeconds(120), null, null);
    }
    static Source report(String type, String category, String subcategory, String incidentType, String status) {
        return new Source("INFORME:1", type, category, "Título", "Detalle", "Cliente", "—", "Agente", false, null, START, subcategory, incidentType,
            null, null, null, null, null, null, status, END);
    }
    static Map<String, String> changes(Translation t) {
        Map<String, String> out = new LinkedHashMap<>();
        t.registro().cambios().forEach(c -> out.put(c.dimension(), c.valor()));
        return out;
    }
    static Translation first(Source s) { return CmStcTranslator.translate(s, Map.of(), NOW); }

    @Test void translatesEveryExecutionState() {
        var expected = Map.of("Pendiente", "Pendiente", "Tardío", "Tardío", "En curso", "En Curso", "Efectuado", "Efectuado", "Efectuado (con obs)", "Efectuado (con obs)",
            "Efectuado parcialmente", "Efectuado Parcialmente", "Efectuado parcialmente (con obs)", "Efectuado Parcialmente (con obs)", "No efectuado", "No Efectuado");
        expected.forEach((sgi, stc) -> assertEquals(stc, changes(first(consignment("RELIEF", sgi, null, null))).get("EJECUCION")));
    }

    @Test void translatesEachConsignmentCategory() {
        assertEquals("Relevo Operativo", first(consignment("RELIEF", "Efectuado", null, null)).registro().categoria());
        assertEquals("Patrulla Operativa", first(consignment("PATROL", "Efectuado", null, null)).registro().categoria());
        assertEquals("Consigna Ad-Hoc", first(consignment("ADHOC", "Efectuado", null, null)).registro().categoria());
        assertEquals("Control de Accesos", first(consignment("LOGBOOK", "Efectuado", null, null)).registro().categoria());
    }

    @Test void sendsVisintOnlyWhenThereIsAReviewAndCommandOnlyWhenRejected() {
        assertEquals(Map.of("EJECUCION", "Efectuado"), changes(first(consignment("RELIEF", "Efectuado", null, null))));
        assertEquals(Map.of("EJECUCION", "Efectuado", "VISINT", "Aprobado"), changes(first(consignment("RELIEF", "Efectuado", "Aprobado", null))));
        assertEquals(Map.of("EJECUCION", "Efectuado (con obs)", "VISINT", "Rechazado", "COMANDO", "Pendiente"),
            changes(first(consignment("RELIEF", "Efectuado (con obs)", "Rechazado", null))));
        assertEquals("Rechazado con Sanción", changes(first(consignment("RELIEF", "Efectuado (con obs)", "Rechazado", "Rechazado con sanción"))).get("COMANDO"));
        // Una ronda en curso puede tener fotos ya revisadas: todavía no se informan.
        assertEquals(Map.of("EJECUCION", "En Curso"), changes(first(consignment("PATROL", "En curso", "Aprobado", null))));
    }

    /** Sin COMANDO el STC daría por hecho «Rechazado con Sanción». */
    @Test void notDoneAlwaysCarriesCommandDecision() {
        var pending = first(consignment("ADHOC", "No efectuado", null, null));
        assertEquals("Pendiente", changes(pending).get("COMANDO"));
        assertTrue(pending.open());
        var resolved = first(consignment("ADHOC", "No efectuado", null, "Rechazado sin sanción"));
        assertEquals("Rechazado sin Sanción", changes(resolved).get("COMANDO"));
        assertFalse(resolved.open());
    }

    @Test void logbookReportsVisintOnlyWhenRejectedOrAlreadyReported() {
        assertEquals(Map.of("EJECUCION", "Efectuado"), changes(first(consignment("LOGBOOK", "Efectuado", "Aprobado", null))));
        assertEquals("Rechazado", changes(first(consignment("LOGBOOK", "Efectuado (con obs)", "Rechazado", null))).get("VISINT"));
        var fixed = CmStcTranslator.translate(consignment("LOGBOOK", "Efectuado", "Aprobado", null),
            Map.of("EJECUCION", "Efectuado (con obs)", "VISINT", "Rechazado", "COMANDO", "Pendiente"), NOW);
        assertEquals(Map.of("EJECUCION", "Efectuado", "VISINT", "Aprobado"), changes(fixed));
    }

    @Test void translatesReportsAndTheirStates() {
        assertEquals("Reportado", changes(first(report("FINDING", "Orden", null, null, "PENDING"))).get("ESTADO"));
        assertEquals("En atención", changes(first(report("VULNERABILITY", "Perímetro", null, null, "APPROVED"))).get("ESTADO"));
        assertEquals("Componente de Seguridad", first(report("FINDING", "Componente de seguridad", null, null, "PENDING")).registro().categoria());
        assertEquals("En gestión", changes(first(report("INCIDENT", "Servicio", null, null, "CONFIRMED"))).get("ESTADO"));
        for (var end : Map.of("FINALIZED", "Cerrado", "DISCARDED", "Anulado").entrySet()) {
            var t = first(report("INCIDENT", "Servicio", null, null, end.getKey()));
            assertEquals(end.getValue(), changes(t).get("ESTADO"));
            assertFalse(t.open());
        }
    }

    @Test void writesCatalogNamesLikeTheStcAndOnlyForIncidents() {
        var r = first(report("INCIDENT", "Administrativo", "Documentacion", "Tipo", "PENDING")).registro();
        assertEquals("Documentación", r.subcategoria());
        assertEquals("Tipo", r.tipoIncidente());
        assertNull(first(report("INCIDENT", "Administrativo", null, "Tipo", "PENDING")).registro().tipoIncidente());
        assertNull(first(report("FINDING", "Orden", "Documentacion", null, "PENDING")).registro().subcategoria());
    }

    @Test void sendsOnlyWhatChanged() {
        var before = first(consignment("RELIEF", "Efectuado", "Pendiente", null));
        var same = CmStcTranslator.translate(consignment("RELIEF", "Efectuado", "Pendiente", null), before.state(), NOW);
        assertFalse(same.hasNews(before.dataHash()));
        var approved = CmStcTranslator.translate(consignment("RELIEF", "Efectuado", "Aprobado", null), before.state(), NOW);
        assertEquals(Map.of("VISINT", "Aprobado"), changes(approved));
        assertTrue(approved.hasNews(before.dataHash()));
        // Cambió un dato y ningún estado: se envía sin cambios de estado.
        assertTrue(same.registro().cambios().isEmpty() && same.hasNews("otra huella"));
    }

    @Test void changesAreOrderedAndNeverInTheFuture() {
        var s = new Source("RELEVO:1", "CONSIGNA", "RELIEF", null, null, null, null, null, false, null, NOW.plusSeconds(900), null, null, "Efectuado (con obs)",
            NOW.plusSeconds(600), "Rechazado", START, "Aprobado", null, null, null);
        var t = first(s);
        assertEquals(NOW.toString(), t.registro().creadoEn());
        assertEquals(List.of("EJECUCION", "VISINT", "COMANDO"), t.registro().cambios().stream().map(Change::dimension).toList());
        t.registro().cambios().forEach(c -> assertEquals(NOW.toString(), c.ocurridoEn()));
        assertEquals("Relevo Operativo", t.registro().titulo());
    }

    @Test void respectsContractLengthsAndEmptyMarks() {
        var s = new Source("INFORME:1", "FINDING", "Orden", "t".repeat(400), "d".repeat(9000), "c".repeat(300), "—", "a".repeat(300), false, null, START,
            null, null, null, null, null, null, null, null, "PENDING", END);
        var r = first(s).registro();
        assertEquals(200, r.titulo().length());
        assertEquals(5000, r.descripcion().length());
        assertEquals(160, r.cliente().length());
        assertEquals(120, r.agente().length());
        assertNull(r.puesto());
    }

    @Test void stopsValuesTheStcDoesNotKnow() {
        assertThrows(UnknownValue.class, () -> first(consignment("RELIEF", "Otro", null, null)));
        assertThrows(UnknownValue.class, () -> first(consignment("OTRA", "Efectuado", null, null)));
        assertThrows(UnknownValue.class, () -> first(report("INCIDENT", "Servicio", null, null, "NUEVO")));
        assertThrows(UnknownValue.class, () -> first(report("FINDING", "Servicio", null, null, "PENDING")));
    }

    @Test void incidentKeepsTheIdOfItsConsignment() {
        assertEquals("RELEVO:a", CmStcReportReader.origin("RELEVO:a:agente", null));
        assertEquals("CONSIGNA:c", CmStcReportReader.origin("CONSIGNA:c", null));
        assertEquals("PATRULLA_OMITIDA:o", CmStcReportReader.origin("PATRULLA:o", null));
        assertEquals("PATRULLA:p", CmStcReportReader.origin("PATRULLA_INCOMPLETA:p", null));
        assertEquals("BITACORA:b", CmStcReportReader.origin(null, "BITACORA:b"));
        assertNull(CmStcReportReader.origin(null, null));
    }
}
