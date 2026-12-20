package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.operation.CoverageRestRule.Result;
import com.cajamarca.sgi.comando.operation.CoverageRestRule.Shift;
import com.cajamarca.sgi.comando.operation.CoverageRestRule.Status;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Regla de descanso de la reasignación desde Consola, con turnos de distintos horarios y duraciones. */
class CoverageRestRuleTest {

    /** Hora local de Ecuador (-05:00): día 18 o 19 de diciembre de 2026. */
    private static Instant at(int day, int hour) {
        return OffsetDateTime.parse("2026-12-%02dT%02d:00:00-05:00".formatted(day, hour)).toInstant();
    }

    private static Shift shift(int fromDay, int fromHour, int toDay, int toHour) {
        return new Shift(UUID.randomUUID(), at(fromDay, fromHour), at(toDay, toHour), true);
    }

    /** Programada: la incorporación es el inicio previsto del turno. */
    private static Result programmed(int fromHour, int toDay, int toHour, Shift... own) {
        return CoverageRestRule.evaluate(at(18, fromHour), at(toDay, toHour), List.of(own));
    }

    @Test
    void sinTurnosEstaLibre() {
        assertEquals(Status.FREE, programmed(6, 18, 18).status());
    }

    @Test
    void turnoQueSeCruzaParcialmenteDejaOcupado() {
        assertEquals(Status.BUSY, programmed(6, 18, 18, shift(18, 10, 18, 22)).status());
        assertEquals(Status.BUSY, programmed(6, 18, 18, shift(17, 22, 18, 7)).status());
    }

    @Test
    void descansoPrevioMenorQueLaDuracionDelTurnoAnteriorNoPuede() {
        // Salió a las 06:00 de un turno de 12 h: 0 h de descanso.
        assertEquals(Status.NO_REST_BEFORE, programmed(6, 18, 18, shift(17, 18, 18, 6)).status());
        // Salió a las 07:00 de un turno de 12 h y el turno a cubrir empieza 08:00 (antes era "Libre").
        assertEquals(Status.NO_REST_BEFORE, programmed(8, 18, 20, shift(17, 19, 18, 7)).status());
    }

    @Test
    void descansoPrevioIgualALaDuracionDelTurnoAnteriorEstaLibre() {
        // Turno anterior de 8 h (22:00–06:00) y el turno a cubrir empieza a las 14:00: 8 h de descanso.
        assertEquals(Status.FREE, programmed(14, 18, 22, shift(17, 22, 18, 6)).status());
        // Turno anterior de 8 h que terminó hace 15 h.
        assertEquals(Status.FREE, programmed(6, 18, 18, shift(17, 7, 17, 15)).status());
    }

    @Test
    void unSoloTurnoDentroDelDescansoPosteriorEsAdelanto() {
        // Cubre 06:00–18:00 (12 h) y entra hoy a las 19:00 (antes salía como "Libre" y doblaba).
        Shift next = shift(18, 19, 19, 7);
        Result result = programmed(6, 18, 18, next);
        assertEquals(Status.ADVANCE, result.status());
        assertEquals(next, result.released());
        // Entra mañana 05:00: 11 h de descanso, necesita 12.
        assertEquals(Status.ADVANCE, programmed(6, 18, 18, shift(19, 5, 19, 17)).status());
    }

    @Test
    void elTurnoQueEmpiezaJustoAlTerminarSigueSiendoAdelanto() {
        assertEquals(Status.ADVANCE, programmed(7, 18, 19, shift(18, 19, 19, 7)).status());
    }

    @Test
    void turnoSiguienteDespuesDelDescansoPosteriorEstaLibre() {
        assertEquals(Status.FREE, programmed(6, 18, 18, shift(19, 6, 19, 18)).status());
    }

    @Test
    void dosTurnosDentroDelDescansoPosteriorNoPuede() {
        assertEquals(Status.NO_REST_AFTER, programmed(6, 18, 18, shift(18, 19, 18, 23), shift(19, 2, 19, 6)).status());
    }

    @Test
    void turnoQueNoSePuedeLiberarDentroDelDescansoPosteriorNoPuede() {
        Shift closed = new Shift(UUID.randomUUID(), at(18, 19), at(19, 7), false);
        assertEquals(Status.NO_REST_AFTER, programmed(6, 18, 18, closed).status());
    }

    @Test
    void efectivaMideElDescansoPrevioHastaLaIncorporacion() {
        Instant incorporation = CoverageRestRule.incorporation(at(18, 6), at(18, 10));
        assertEquals(at(18, 10), incorporation);
        // Salió ayer 23:00 de un turno de 12 h: 11 h hasta las 10:00, necesita 12.
        assertEquals(Status.NO_REST_BEFORE, CoverageRestRule.evaluate(incorporation, at(18, 18),
                List.of(shift(17, 11, 17, 23))).status());
        // Salió ayer 22:00 de un turno de 12 h: 12 h justas.
        assertEquals(Status.FREE, CoverageRestRule.evaluate(incorporation, at(18, 18),
                List.of(shift(17, 10, 17, 22))).status());
    }

    @Test
    void efectivaUsaLaJornadaCubiertaParaElDescansoPosterior() {
        Instant incorporation = at(18, 10); // cubre 10:00–18:00: 8 h
        assertEquals(Status.FREE, CoverageRestRule.evaluate(incorporation, at(18, 18),
                List.of(shift(19, 2, 19, 14))).status());
        assertEquals(Status.ADVANCE, CoverageRestRule.evaluate(incorporation, at(18, 18),
                List.of(shift(19, 1, 19, 13))).status());
    }

    @Test
    void efectivaSoloConsideraElCruceConLaParteQueSeCubre() {
        // Trabajó 22:00–07:00 (9 h) y entra a las 17:00 a un turno de 06:00–18:00: no está ocupado y descansó 10 h.
        assertEquals(Status.FREE, CoverageRestRule.evaluate(at(18, 17), at(18, 18),
                List.of(shift(17, 22, 18, 7))).status());
        // Entrando a las 15:00 solo descansó 8 h de las 9 requeridas.
        assertEquals(Status.NO_REST_BEFORE, CoverageRestRule.evaluate(at(18, 15), at(18, 18),
                List.of(shift(17, 22, 18, 7))).status());
    }

    @Test
    void programadaUsaElInicioPrevistoAunqueSeConsulteAntes() {
        assertEquals(at(18, 6), CoverageRestRule.incorporation(at(18, 6), at(17, 20)));
    }
}
