package com.cajamarca.sgi.comando.operation;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Reasignaciones activas: separar los reemplazos de turnos en curso de los ya gestionados para turnos futuros (QA06). */
class ConsoleReassignmentWhenTest {
    @Test
    void sinMomentoNoAgregaCondicion() {
        assertEquals("", ConsoleReassignmentResource.when(null));
        assertEquals("", ConsoleReassignmentResource.when(" "));
    }

    @Test
    void enCursoYFuturasSeSeparanPorElInicioDelTurno() {
        assertEquals(" and sh.starts_at<=:now", ConsoleReassignmentResource.when("current"));
        assertEquals(" and sh.starts_at>:now", ConsoleReassignmentResource.when("future"));
    }

    @Test
    void unValorDesconocidoSeRechaza() {
        assertThrows(BadRequestException.class, () -> ConsoleReassignmentResource.when("x' or 1=1"));
    }
}
