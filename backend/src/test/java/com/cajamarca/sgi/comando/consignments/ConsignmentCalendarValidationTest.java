package com.cajamarca.sgi.comando.consignments;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** El calendario de una consigna se guarda siempre como arreglo MON..SUN válido (sin base de datos). */
class ConsignmentCalendarValidationTest {
    private final ObjectMapper mapper=new ObjectMapper();

    @Test void normalizaMayusculasRepetidosYOrden() {
        assertEquals("[\"MON\",\"WED\",\"SUN\"]",ConsignmentResource.calendarDays("[\"sun\",\" mon \",\"WED\",\"mon\"]",mapper));
        assertEquals("[]",ConsignmentResource.calendarDays(null,mapper));
        assertEquals("[]",ConsignmentResource.calendarDays("[]",mapper));
    }

    @Test void rechazaLoQueRomperiaLasConsultasJsonb() {
        // Guardado tal cual, "LUN,MAR" hacía fallar el Dashboard, los reportes y las sanciones (::jsonb) y la sincronización del agente.
        assertThrows(BadRequestException.class,()->ConsignmentResource.calendarDays("LUN,MAR",mapper));
        assertThrows(BadRequestException.class,()->ConsignmentResource.calendarDays("{\"MON\":true}",mapper));
        assertThrows(BadRequestException.class,()->ConsignmentResource.calendarDays("\"MON\"",mapper));
        assertThrows(BadRequestException.class,()->ConsignmentResource.calendarDays("[\"LUN\"]",mapper));
        assertThrows(BadRequestException.class,()->ConsignmentResource.calendarDays("[1]",mapper));
    }

    @Test void diasDelTelefonoEnProduccion() {
        assertEquals(List.of("MON","TUE","WED","THU","FRI","SAT","SUN"),ConsignmentReviewResource.proposalDays("Sáb,Lun,Mar,Jue,Mié,Vie,Dom"));
        assertEquals(List.of("WED"),ConsignmentReviewResource.proposalDays("Mié"));
        assertEquals(List.of(),ConsignmentReviewResource.proposalDays(""));
        assertEquals(List.of(),ConsignmentReviewResource.proposalDays(null));
    }

    @Test void diasNoReconocidosSeRechazanEnVezDeDescartarse() {
        // Antes: "Lunes a viernes" quedaba [] (nunca aplicaba) y "Lun-Vie" solo lunes y viernes.
        var error=assertThrows(BadRequestException.class,()->ConsignmentReviewResource.proposalDays("Lunes a viernes"));
        assertTrue(error.getMessage().contains("Lunes a viernes"));
        assertThrows(BadRequestException.class,()->ConsignmentReviewResource.proposalDays("Lun-Vie"));
        assertEquals(List.of("MON","FRI"),ConsignmentReviewResource.proposalDays("Lun, Vie"));
    }
}
