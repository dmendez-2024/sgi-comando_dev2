package com.cajamarca.sgi.comando.communication;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Nomenclatura de chats y remitentes: primer apellido + ". " + inicial del primer nombre + " • " + cargo. */
class CommunicationNamesTest {
    @Test void dosApellidosYDosNombres() {
        assertEquals("Bailon. J • Agente de Seguridad", CommunicationNames.display("Bailon Leon Jhonny Ramon", "Agente de Seguridad"));
        assertEquals("Torres. J • Supervisor de Seguridad", CommunicationNames.display("Torres Valencia José", "Supervisor de Seguridad"));
    }

    @Test void mayusculasTildesYCodigoDeRol() {
        assertEquals("Espinoza. R • Presidente", CommunicationNames.display("ESPINOZA MORA RUBÉN DARÍO", "PRESIDENTE"));
        assertEquals("Núñez. Á • Director Nacional de Operaciones", CommunicationNames.display("NÚÑEZ PAZ ÁNGEL", "DIRECTOR_NACIONAL"));
    }

    @Test void apellidoCompuestoYNombreCorto() {
        assertEquals("De La Torre. A • Monitor", CommunicationNames.display("De La Torre Pérez Ana", "Monitor"));
        assertEquals("Rejas. C", CommunicationNames.display("Rejas Carlos", null));
        assertEquals("Espinoza", CommunicationNames.display("Espinoza", " "));
    }

    @Test void sinNombreUsaElRespaldo() {
        assertEquals("ruben@cajamarca.ec • Presidente", CommunicationNames.display(null, "PRESIDENTE", "ruben@cajamarca.ec"));
        assertEquals("Presidente", CommunicationNames.display(" ", "PRESIDENTE", null));
        assertNull(CommunicationNames.display(null, null, null));
    }
}
