package com.cajamarca.sgi.comando.communication;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Nomenclatura de chats y remitentes: con cargo, primer apellido + ". " + inicial del primer nombre + " • " + cargo;
 * sin cargo, el nombre completo. Nunca el correo.
 */
class CommunicationNamesTest {
    @Test void dosApellidosYDosNombres() {
        assertEquals("Bailon. J • Agente de Seguridad", CommunicationNames.display("Bailon Leon Jhonny Ramon", "Agente de Seguridad"));
        assertEquals("Torres. J • Supervisor de Seguridad", CommunicationNames.display("Torres Valencia José", "Supervisor de Seguridad"));
    }

    @Test void mayusculasTildesYCodigoDeRol() {
        assertEquals("Espinoza. R • Presidente", CommunicationNames.display("ESPINOZA MORA RUBÉN DARÍO", "PRESIDENTE"));
        assertEquals("Núñez. Á • Director Nacional de Operaciones", CommunicationNames.display("NÚÑEZ PAZ ÁNGEL", "DIRECTOR_NACIONAL"));
    }

    @Test void apellidoCompuestoConCargo() {
        assertEquals("De La Torre. A • Monitor", CommunicationNames.display("De La Torre Pérez Ana", "Monitor"));
    }

    @Test void sinCargoNombreCompleto() {
        assertEquals("Rejas Carlos", CommunicationNames.display("Rejas Carlos", null));
        assertEquals("Bailon Leon Jhonny Ramon", CommunicationNames.display("BAILON LEON JHONNY RAMON", " "));
        assertEquals("Espinoza", CommunicationNames.display("Espinoza", null));
        assertNull(CommunicationNames.display(null, null, null));
        assertEquals("Presidente", CommunicationNames.display(" ", "PRESIDENTE", null), "Sin nombre, al menos el cargo");
    }

    @Test void nuncaMuestraElCorreo() {
        assertEquals("Espinoza. R • Presidente", CommunicationNames.display("ruben.espinoza@cajamarca.ec", "PRESIDENTE"));
        assertEquals("Espinoza. R • Gerente General Ecuador", CommunicationNames.display(null, "GERENCIA_GENERAL", "ruben.espinoza@cajamarca.ec"));
        assertEquals("Ruben Espinoza", CommunicationNames.display(null, null, "ruben.espinoza@cajamarca.ec"), "Sin cargo: nombre completo");
        assertEquals("Rjespinoza • Presidente", CommunicationNames.display("rjespinoza@cajamarca.ec", "PRESIDENTE"));
        assertEquals("Rjespinoza", CommunicationNames.display("rjespinoza@cajamarca.ec", null));
        for (String value : new String[]{CommunicationNames.display("a.b@c.ec", null), CommunicationNames.display(null, "PRESIDENTE", "x.y@c.ec")})
            assertFalse(value.contains("@"), value);
    }
}
