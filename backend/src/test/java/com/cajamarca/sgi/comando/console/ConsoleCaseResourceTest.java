package com.cajamarca.sgi.comando.console;

import com.cajamarca.sgi.comando.assignments.AssignmentHistory;
import static org.junit.jupiter.api.Assertions.*;

import jakarta.ws.rs.BadRequestException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ConsoleCaseResourceTest {

    @Test
    void soloSeAceptanCasosDeConsignas() {
        assertEquals("visint:6f1c2a3b-0000-0000-0000-000000000001", ConsoleCaseResource.caseId(" visint:6f1c2a3b-0000-0000-0000-000000000001 "));
        assertEquals("noncompliance:PATRULLA:dd000000-0000-0000-0000-000000000031",
            ConsoleCaseResource.caseId("noncompliance:PATRULLA:dd000000-0000-0000-0000-000000000031"));
        assertEquals("execution:BIT:dd000000-0000-0000-0000-000000000031", ConsoleCaseResource.caseId("execution:BIT:dd000000-0000-0000-0000-000000000031"));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId("incident:123"));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId("panic:123"));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId(null));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId("visint:" + "x".repeat(200)));
    }

    @Test
    void losMensajesAlAgenteSonCuatroPorTipo() {
        assertEquals(4, ConsoleQuickPhraseResource.AGENT_KINDS.size());
        for (String kind : ConsoleQuickPhraseResource.AGENT_KINDS) {
            assertTrue(ConsoleQuickPhraseResource.KINDS.contains(kind), kind);
            assertEquals(4, ConsoleQuickPhraseResource.limit(kind), kind);
        }
        assertEquals(5, ConsoleQuickPhraseResource.limit("CONFIRM"));
        assertTrue(ConsoleQuickPhraseResource.KINDS.containsAll(ConsoleQuickPhraseResource.REVIEW_KINDS));
    }

    // ---- Relevo: turno de 07:00 a 19:00 del 16/12/2026 (hora de Ecuador) ----
    static final ZoneId EC = ZoneId.of("America/Guayaquil");
    static Instant h(String hhmm) { return LocalDateTime.parse("2026-12-16T" + hhmm).atZone(EC).toInstant(); }
    static final Instant T = h("07:00"), END = h("19:00"), ASSIGNED = h("05:00").minus(Duration.ofDays(2));

    static List<ConsoleCaseResource.Event> stages(Instant assigned, Instant started, Instant sent, Instant now) {
        return ConsoleCaseResource.reliefStages(T, END, assigned, null, started, sent, "Torres Jose", now, 60, EC);
    }
    static List<String> summary(List<ConsoleCaseResource.Event> events) {
        return events.stream().map(e -> LocalTime.ofInstant(e.at(), EC) + " " + e.state()).toList();
    }

    @Test
    void sinRelevoElHistorialAvanzaConLaHora() {
        assertEquals(List.of(), stages(ASSIGNED, null, null, h("06:00")));
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío"), summary(stages(ASSIGNED, null, null, h("06:55"))));
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío", "07:00 Tardío"), summary(stages(ASSIGNED, null, null, h("08:59"))));
        List<ConsoleCaseResource.Event> closed = stages(ASSIGNED, null, null, h("19:30"));
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío", "07:00 Tardío", "09:00 No efectuado", "19:00 No efectuado"), summary(closed));
        assertEquals("Pasó a Incumplimientos: Relevo no registrado · Sigue sin registro.", closed.get(2).detail());
        assertEquals("Relevo no realizado · Puesto sin cobertura.", closed.get(3).detail());
        assertEquals("Relevo no realizado · Cerró sin relevo.", closed.get(4).detail());
        assertTrue(closed.stream().allMatch(e -> ConsoleCaseResource.AUTOMATIC.equals(e.origin()) && "SGI".equals(e.actor())));
    }

    @Test
    void elTurnoCortoCierraSinPasarPorPuestoSinCobertura() {
        List<ConsoleCaseResource.Event> events = ConsoleCaseResource.reliefStages(T, h("08:30"), ASSIGNED, null, null, null, null, h("10:00"), 60, EC);
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío", "07:00 Tardío", "08:30 No efectuado"), summary(events));
    }

    @Test
    void elRelevoEnviadoDetieneLosTramosYDiceSiFueTarde() {
        List<ConsoleCaseResource.Event> onTime = stages(ASSIGNED, h("06:40"), h("06:50"), h("19:30"));
        assertEquals(List.of("06:01 Pendiente", "06:40 En curso", "06:50 Efectuado"), summary(onTime));
        assertNull(onTime.get(2).detail());
        assertEquals(ConsoleCaseResource.AGENT, onTime.get(2).origin());
        assertEquals("Torres Jose", onTime.get(2).actor());

        List<ConsoleCaseResource.Event> late = stages(ASSIGNED, null, h("07:44"), h("19:30"));
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío", "07:00 Tardío", "07:44 Efectuado (con obs)"), summary(late));
        assertEquals("Relevo Ejecutado Tardío (+54m)", late.get(3).detail());

        assertEquals("Relevo Ejecutado Tardío (+5m)", stages(ASSIGNED, null, h("06:55"), h("19:30")).getLast().detail());
        assertEquals("Relevo Ejecutado Tardío (+160m)", stages(ASSIGNED, null, h("09:30"), h("19:30")).getLast().detail());
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío", "07:00 Tardío", "09:00 No efectuado", "09:30 Efectuado (con obs)"),
            summary(stages(ASSIGNED, null, h("09:30"), h("19:30"))));
    }

    @Test
    void elActivoDanadoONoEncontradoDejaElEnvioConObservacion() {
        String item = "Dañado: Radio (ACT-1) — No enciende";
        List<ConsoleCaseResource.Event> onTime = ConsoleCaseResource.withInventory(stages(ASSIGNED, h("06:40"), h("06:50"), h("19:30")), h("06:50"), item);
        assertEquals(List.of("06:01 Pendiente", "06:40 En curso", "06:50 Efectuado (con obs)"), summary(onTime));
        assertEquals(item, onTime.getLast().detail());
        List<ConsoleCaseResource.Event> late = ConsoleCaseResource.withInventory(stages(ASSIGNED, null, h("06:55"), h("19:30")), h("06:55"), item);
        assertEquals("Relevo Ejecutado Tardío (+5m) · " + item, late.getLast().detail());
        List<ConsoleCaseResource.Event> clean = stages(ASSIGNED, h("06:40"), h("06:50"), h("19:30"));
        assertEquals(clean, ConsoleCaseResource.withInventory(clean, h("06:50"), null));
    }

    @Test
    void asignadoDespuesDeAbrirElRelevoEmpiezaPendienteDesdeSuAsignacion() {
        List<ConsoleCaseResource.Event> events = stages(h("06:30"), null, null, h("07:10"));
        assertEquals(List.of("06:30 Pendiente", "06:50 Tardío", "07:00 Tardío"), summary(events));
        assertEquals("Quedó asignado al turno", events.getFirst().action());
        List<ConsoleCaseResource.Event> afterLimit = stages(h("06:55"), null, null, h("07:10"));
        assertEquals(List.of("06:55 Tardío", "07:00 Tardío"), summary(afterLimit));
        assertEquals("Quedó asignado después de la hora límite del relevo", afterLimit.getFirst().action());
        // Sin publicación registrada del plan, la hora de asignación que se conoce es la de inicio: los tramos van completos.
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío", "07:00 Tardío"), summary(stages(T, null, null, h("07:10"))));
        assertEquals("Pasó la hora límite sin relevo registrado", stages(T, null, null, h("07:10")).get(1).action());
    }

    static ConsoleCaseResource.Event assignedAt(String hhmm, ConsoleCaseResource.AssignedBy by) {
        return ConsoleCaseResource.reliefStages(T, END, h(hhmm), by, null, null, "Torres Jose", h("19:30"), 60, EC).getFirst();
    }

    @Test
    void laAsignacionEsDeLaPersonaQueLaHizo() {
        var ana = new ConsoleCaseResource.AssignedBy("Ana Coordinadora", false, null);
        for (var c : List.of(List.of("06:30", "Asignó a Torres Jose al turno"),
                List.of("06:55", "Asignó a Torres Jose después de la hora límite del relevo"),
                List.of("08:00", "Asignó a Torres Jose a las 08:00\u00a0a.\u00a0m. con el turno en curso"))) {
            var e = assignedAt(c.get(0), ana);
            assertEquals(c.get(1), e.action());
            assertEquals("Ana Coordinadora", e.actor());
            assertEquals(ConsoleCaseResource.MANUAL, e.origin());
            var system = assignedAt(c.get(0), null);
            assertEquals("SGI", system.actor());
            assertEquals(ConsoleCaseResource.AUTOMATIC, system.origin());
            assertTrue(system.action().startsWith("Quedó asignado "), system.action());
            assertEquals(List.of(system.at(), system.state(), system.detail()), List.of(e.at(), e.state(), e.detail()), "solo cambia quién lo hizo");
        }
        assertEquals("Publicó la programación que asigna a Torres Jose a las 08:00\u00a0a.\u00a0m. con el turno en curso",
            assignedAt("08:00", new ConsoleCaseResource.AssignedBy("Ana Coordinadora", true, null)).action());
        assertEquals("Tiene 60 minutos de tolerancia para registrar el relevo · Antes el turno estaba asignado a Mora Luis.",
            assignedAt("08:00", new ConsoleCaseResource.AssignedBy("Ana Coordinadora", false,
                new AssignmentHistory.Move(h("08:00"), UUID.randomUUID(), "Mora Luis", UUID.randomUUID(), "Torres Jose", "Ana Coordinadora", null, null, false, null))).detail());
        // Asignado con anticipación: los tramos son del sistema aunque se sepa quién asignó.
        assertEquals("SGI", ConsoleCaseResource.reliefStages(T, END, ASSIGNED, ana, null, null, "Torres Jose", h("06:55"), 60, EC).getFirst().actor());
    }

    @Test
    void elCambioDeAgenteDiceQuienEstabaQuienQuedoYQuienLoHizo() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        var moves = AssignmentHistory.moves(List.<Object[]>of(
            new Object[] {h("05:00"), null, null, a, "Agente A", "Ana", null, null},      // primera asignación: no es un cambio
            new Object[] {h("05:10"), a, "Agente A", a, "Agente A", "Ana", null, null},   // el mismo agente: tampoco
            new Object[] {h("05:20"), a, "Agente A", b, "Agente B", "Ana", null, "Permiso"},
            new Object[] {h("05:30"), b, "Agente B", null, null, "Luis", null, null},     // liberado para adelantar otro turno…
            new Object[] {h("05:40"), null, null, c, "Agente C", "Eva", "Rosa", null}));  // …y cubierto por otro
        assertEquals(List.of("Agente A>Agente B Ana", "Agente B>Agente C Eva"), moves.stream().filter(AssignmentHistory.Move::replaced).map(x -> x.fromName() + ">" + x.toName() + " " + x.by()).toList());
        assertEquals(List.of(true, false, false, true), moves.stream().map(AssignmentHistory.Move::vacant).toList(), "el liberado dejó el turno vacío");
        assertEquals("Permiso", moves.get(2).reason());
        var all = ConsoleCaseResource.changeEvents(moves, c, null);
        assertEquals(List.of("05:20 Cambio de agente", "05:40 Cambio de agente"), summary(all));
        assertEquals("Ana|Asignó a Agente B|Antes el turno estaba asignado a Agente A.", all.getFirst().actor() + "|" + all.getFirst().action() + "|" + all.getFirst().detail());
        assertEquals("Antes el turno estaba asignado a Agente B · Lo retiró del turno Luis · Cambio publicado por Rosa.", all.getLast().detail());
        assertEquals(1, ConsoleCaseResource.changeEvents(moves, a, null).size(), "el caso del primero llega hasta que dejó el turno");
        assertEquals(List.of("05:20 Cambio de agente"), summary(ConsoleCaseResource.changeEvents(moves, c, moves.getLast())), "el que ya se contó no se repite");
        assertEquals(List.of(), ConsoleCaseResource.changeEvents(moves, UUID.randomUUID(), null));
    }

    @Test
    void elCambioAnteriorNoSeAtribuyeAQuienVolvioAAsignarAlMismoAgente() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Object[] change = {h("05:20"), a, "Agente A", b, "Agente B", "Ana", null, null};
        var once = AssignmentHistory.moves(List.<Object[]>of(change));
        assertEquals("Ana", ConsoleCaseResource.arrivalOf(once, b).by());
        assertNull(ConsoleCaseResource.arrivalOf(once, a), "el agente vigente es otro");
        for (List<Object[]> again : List.of(
                List.<Object[]>of(change, new Object[] {h("07:30"), b, "Agente B", b, "Agente B", "Luis", null, null}),
                List.<Object[]>of(change, new Object[] {h("06:00"), b, "Agente B", null, null, "Luis", null, null}, new Object[] {h("07:30"), null, null, b, "Agente B", "Luis", null, null}))) {
            var moves = AssignmentHistory.moves(again);
            assertEquals(1, moves.stream().filter(AssignmentHistory.Move::replaced).count());
            assertNull(ConsoleCaseResource.arrivalOf(moves, b));
        }
        assertNull(ConsoleCaseResource.arrivalOf(List.of(), b));
    }

    @Test
    void conCoberturaTardiaSoloCuentaTrasLaToleranciaYQuedaTardio() {
        assertEquals(List.of("08:00 Tardío", "09:00 Tardío", "19:00 Tardío"), summary(stages(h("08:00"), null, null, h("19:30"))));
        assertEquals(List.of("08:00 Tardío"), summary(stages(h("08:00"), null, null, h("08:59"))));
        List<ConsoleCaseResource.Event> withinGrace = stages(h("08:00"), null, h("08:30"), h("19:30"));
        assertEquals(List.of("08:00 Tardío", "08:30 Efectuado"), summary(withinGrace));
        assertNull(withinGrace.getLast().detail());
        List<ConsoleCaseResource.Event> afterGrace = stages(h("08:00"), null, h("09:15"), h("19:30"));
        assertEquals(List.of("08:00 Tardío", "09:00 Tardío", "09:15 Efectuado (con obs)"), summary(afterGrace));
        // Asignado 08:00 con 60 min de tolerancia: el retraso se cuenta desde 09:00, no desde T−10 (06:50).
        assertEquals("Relevo Ejecutado Tardío (+15m)", afterGrace.getLast().detail());
        // Exactamente en T+120 el relevo todavía es tardío ejecutado: no aparece antes el tramo «No efectuado».
        assertEquals(List.of("06:01 Pendiente", "06:50 Tardío", "07:00 Tardío", "09:00 Efectuado (con obs)"),
            summary(stages(ASSIGNED, null, h("09:00"), h("19:30"))));
        assertEquals(List.of(), stages(h("19:30"), null, null, h("20:00")));
    }

    @Test
    void elRelevoEsUnSoloCasoEnTodasSusFuentes() {
        UUID a = UUID.fromString("47c792b8-e980-4137-a70b-0405019e9b4b");
        for (String id : ConsoleCaseResource.reliefCaseIds(a)) assertEquals(a, ConsoleCaseResource.reliefAssignment(id), id);
        assertNull(ConsoleCaseResource.reliefAssignment("noncompliance:PATRULLA:" + a));
        assertNull(ConsoleCaseResource.reliefAssignment("execution:BIT:" + a));
        assertNull(ConsoleCaseResource.reliefAssignment("visint:" + a));
    }

    @Test
    void cadaPasoDeLaSancionTieneSuAccion() {
        for (String action : new String[] {"SYSTEM_DETECT", "REGISTER", "APPROVE", "REJECT", "AUTO_FIRM", "DHO_STATUS"})
            assertTrue(ConsoleCaseResource.SANCTION_ACTION.containsKey(action), action);
        for (String status : new String[] {"PENDING_APPROVAL", "APPROVED", "REJECTED", "REGISTERED", "IMPUGNED", "FIRM", "ANNULLED"})
            assertTrue(ConsoleCaseResource.SANCTION_STATUS.containsKey(status), status);
    }

    // ---- Alarma ----
    static List<ConsoleCaseResource.Event> alarm(Instant ack, Instant resolved, Instant now) {
        return ConsoleCaseResource.panicStages(h("10:00"), false, null, "Torres Jose", ack, "Ana Monitor", resolved, "Ana Monitor", "Se contactó al agente", now);
    }

    @Test
    void laAlarmaSinAtenderDejaConstanciaDelTiempoQuePasa() {
        assertEquals(List.of("10:00 Botón de pánico activado"), summary(alarm(null, null, h("10:04"))));
        assertEquals(List.of("10:00 Botón de pánico activado", "10:05 Sin atender", "10:15 Sin atender"), summary(alarm(null, null, h("10:20"))));
        assertEquals(List.of("10:00 Botón de pánico activado", "10:05 Sin atender", "10:15 Sin atender", "10:30 Sin atender"),
            summary(alarm(null, null, h("12:00"))), "después de 30 minutos no sigue sumando avisos");
    }

    @Test
    void reconocerYResolverDicenCuantoTardo() {
        var events = alarm(h("10:07"), h("10:40"), h("11:00"));
        assertEquals(List.of("10:00 Botón de pánico activado", "10:05 Sin atender", "10:07 En atención", "10:40 Resuelta"), summary(events));
        assertEquals("A los 7 min de activada.", events.get(2).detail());
        assertEquals("Se contactó al agente · Atendida en 40 min.", events.get(3).detail());
        assertEquals("Ana Monitor", events.get(3).actor());
        assertEquals(List.of("Botón de pánico activado", "En atención"), alarm(h("10:00").plusSeconds(20), null, h("10:30")).stream().map(ConsoleCaseResource.Event::state).toList(),
            "reconocida al instante: sin avisos de espera");
        assertEquals("A los menos de 1 minuto de activada.", alarm(h("10:00").plusSeconds(20), null, h("10:30")).get(1).detail());
    }

    @Test
    void laCoaccionExplicaElDesafio() {
        var e = ConsoleCaseResource.panicStages(h("10:00"), true, "TIMEOUT", "Torres Jose", null, null, null, null, null, h("10:01")).getFirst();
        assertEquals("Código de coacción activado", e.state());
        assertEquals("No respondió el desafío dentro de 60 segundos.", e.detail());
        assertEquals("1 h 5 min", ConsoleCaseResource.elapsed(h("10:00"), h("11:05")));
        assertEquals("2 h", ConsoleCaseResource.elapsed(h("10:00"), h("12:00")));
    }

    // ---- Patrulla incompleta ----
    @Test
    void laPatrullaIncompletaMuestraCadaHitoYLosQueFaltaron() {
        var marks = List.of(new ConsoleCaseResource.Checkpoint(h("20:05"), "hito 1 · Portón", true),
            new ConsoleCaseResource.Checkpoint(h("20:12"), "hito 2 · Bodega", false),
            new ConsoleCaseResource.Checkpoint(null, "hito 3 · Parqueadero", false));
        var events = ConsoleCaseResource.patrolStages(h("20:00"), h("20:30"), h("23:00"), "Torres Jose", marks, 4,
            List.of("Hito 2 · Bodega", "Hito 3 · Parqueadero", "Hito 4 · Cerco"));
        assertEquals(List.of("20:00 En curso", "20:05 En curso", "20:12 En curso", "20:30 Efectuado parcialmente"), summary(events));
        assertEquals("Marcó el hito 1 · Portón", events.get(1).action());
        assertEquals("Reportó como no cumplido el hito 2 · Bodega", events.get(2).action());
        assertEquals("Marcó 1 de 4 hitos · Faltaron: Hito 2 · Bodega, Hito 3 · Parqueadero, Hito 4 · Cerco.", events.get(3).detail());
        assertEquals("La ronda se cerró sin todos los hitos", events.get(3).action());
    }

    @Test
    void sinCerrarLaRondaTerminaConElTurnoYResumeLosFaltantesLargos() {
        List<String> missing = java.util.stream.IntStream.rangeClosed(1, 9).mapToObj(i -> "Hito " + i).toList();
        var end = ConsoleCaseResource.patrolStages(h("20:00"), null, h("23:00"), "Torres Jose", List.of(), 9, missing).getLast();
        assertEquals("Terminó el turno sin cerrar la ronda", end.action());
        assertEquals("Marcó 0 de 9 hitos · Faltaron: Hito 1, Hito 2, Hito 3, Hito 4, Hito 5, Hito 6 y 3 más.", end.detail());
        assertNull(ConsoleCaseResource.patrolStages(h("20:00"), null, h("23:00"), "A", List.of(), 0, List.of()).getLast().detail(),
            "sin hitos definidos no inventa un conteo");
    }

    @Test
    void laAlarmaTieneHistorialPeroNoMensajes() {
        assertEquals("panic:9b0c3f5e-0000-4000-8000-000000000001", ConsoleCaseResource.timelineCaseId("panic:9b0c3f5e-0000-4000-8000-000000000001"));
        assertThrows(BadRequestException.class, () -> ConsoleCaseResource.caseId("panic:9b0c3f5e-0000-4000-8000-000000000001"), "no se escribe al agente desde la alarma");
    }

    @Test
    void lasHorasDelTextoUsanElMismoFormatoQueLasFechasDelHistorial() {
        assertEquals("07:50\u00a0p.\u00a0m.", ConsoleCaseResource.clock(h("19:50"), EC), "sin espacios que corten la hora");
        assertEquals("12:05 a. m.", ConsoleCaseResource.clock(h("00:05"), EC).replace('\u00a0', ' '));
        assertEquals("12:00 p. m.", ConsoleCaseResource.clock(h("12:00"), EC).replace('\u00a0', ' '));
        assertTrue(stages(ASSIGNED, null, null, h("06:55")).getFirst().detail().replace('\u00a0', ' ').contains("hasta las 06:50 a. m."));
    }
}
