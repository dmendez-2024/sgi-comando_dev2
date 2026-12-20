package com.cajamarca.sgi.comando.operator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        assertEquals(3, LogbookRecordViews.personNameKind("Persona en lista autorizada"));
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
}
