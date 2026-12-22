package com.cajamarca.sgi.comando.operator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Qué campos de una acreditación guardan el nombre de la persona que Bitácora muestra en lugar de la acreditación. */
class LogbookRecordViewsTest {

    @Test
    void losCamposDeNombresYApellidosSeReconocen() {
        assertEquals(1, LogbookRecordViews.personNameKind("Nombres"));
        assertEquals(1, LogbookRecordViews.personNameKind("NOMBRE"));
        assertEquals(1, LogbookRecordViews.personNameKind("Primer nombre"));
        assertEquals(1, LogbookRecordViews.personNameKind("Nombres y apellidos"));
        assertEquals(1, LogbookRecordViews.personNameKind("Nombre completo del visitante"));
        assertEquals(2, LogbookRecordViews.personNameKind("Apellidos"));
        assertEquals(2, LogbookRecordViews.personNameKind("Segundo apellido"));
        assertEquals(2, LogbookRecordViews.personNameKind("  apellidos:  "));
    }

    @Test
    void otrosCamposConLaPalabraNombreNoSonElNombreDeLaPersona() {
        assertEquals(0, LogbookRecordViews.personNameKind("Nombre de la empresa"));
        assertEquals(0, LogbookRecordViews.personNameKind("Persona anfitriona"));
        assertEquals(0, LogbookRecordViews.personNameKind("Persona en lista autorizada"));
        assertEquals(0, LogbookRecordViews.personNameKind("Cédula"));
        assertEquals(0, LogbookRecordViews.personNameKind(null));
    }

    @Test
    void elNombreSeEscribeIgualSinImportarComoLoTipeoElGuardia() {
        assertEquals("Rubén Espinoza", LogbookRecordViews.properName("Rubén ESPINOZA"));
        assertEquals("Pablo César del Valle Carlos", LogbookRecordViews.properName("PABLO CÉSAR DEL VALLE CARLOS"));
        assertEquals("De la Torre Ñusta", LogbookRecordViews.properName("  de   LA torre ñusta "));
        assertEquals("María-José O'Brien", LogbookRecordViews.properName("maría-josé o'brien"));
        assertEquals("", LogbookRecordViews.properName(null));
    }

    @Test
    void laAcreditacionEnMayusculasSeEscribeNormalYLaDemasSeRespeta() {
        assertEquals("Visitante residencial", LogbookRecordViews.accreditationName("VISITANTE RESIDENCIAL"));
        assertEquals("Contratista", LogbookRecordViews.accreditationName("CONTRATISTA"));
        assertEquals("Visitante Autorizado", LogbookRecordViews.accreditationName("Visitante Autorizado.-"));
        assertEquals("Personal técnico de Megadatos", LogbookRecordViews.accreditationName("Personal técnico de Megadatos."));
        assertEquals("Área técnica", LogbookRecordViews.accreditationName(" ÁREA  TÉCNICA "));
        assertEquals("", LogbookRecordViews.accreditationName(null));
    }

    @Test
    void laMismaAcreditacionSeReconocePorNombreEntreProtocolos() {
        assertTrue(LogbookRecordViews.sameAccreditation("Personal técnico de Telconet.", "PERSONAL TÉCNICO DE  TELCONET"));
        assertFalse(LogbookRecordViews.sameAccreditation("Personal técnico de Telconet.", "Proveedores"));
        assertFalse(LogbookRecordViews.sameAccreditation("", ""));
    }

    /** Con un protocolo Ambos o solo Ingreso, la salida lleva una observación; con formulario de Egreso, sus campos. */
    @Test
    void laObservacionDeSalidaSeMuestraSoloSinFormularioDeEgreso() {
        assertEquals("Sale sin novedad", salida("{}", "Sale sin novedad").path("exitComments").asText());
        assertFalse(salida("{}", null).has("exitComments"));
        assertFalse(salida("{}", " ").has("exitComments"));
        JsonNode conFormulario = salida("{\"campo\":\"Sale con equipos\"}", "Sale con equipos");
        assertFalse(conFormulario.has("exitComments"), "no se repite lo que ya va en los campos de la salida");
        assertEquals(1, conFormulario.path("exitFields").size());
    }

    private static JsonNode salida(String exitValues, String exitComments) {
        Object[] row = new Object[LogbookRecordViews.EXTRA];
        Arrays.fill(row, "x");
        row[0] = UUID.randomUUID(); row[1] = "PAX"; row[3] = "{}"; row[4] = row[20] = "2026-12-22T15:00:00Z"; row[5] = "EXITED";
        row[18] = 1; row[24] = "[]"; row[25] = null; row[26] = exitValues; row[28] = false; row[29] = null; row[30] = exitComments;
        return LogbookRecordViews.toItems(new ObjectMapper(), List.<Object[]>of(row),
            new LogbookRecordViews.FieldLabels(Map.of(), Map.of(), Map.of())).get(0);
    }
}
