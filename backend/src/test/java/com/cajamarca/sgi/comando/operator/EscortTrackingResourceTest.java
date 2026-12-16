package com.cajamarca.sgi.comando.operator;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class EscortTrackingResourceTest {
    @Test void reconoceCargosDeEscoltaConOSinTildes() {
        assertEquals("ESCOLTA_LIDER", EscortTrackingResource.escortRole("Escolta Líder")[0]);
        assertEquals("ESCOLTA_LIDER", EscortTrackingResource.escortRole("ESCOLTA_LIDER")[0]);
        assertEquals("ESCOLTA_LIDER_JT", EscortTrackingResource.escortRole(" escolta lider  JT ")[0]);
        assertNull(EscortTrackingResource.escortRole("Agente de Seguridad"));
        assertNull(EscortTrackingResource.escortRole(null));
    }

    @Test void consultaIncrementalValidaLaFecha() {
        assertEquals(Instant.EPOCH, EscortTrackingResource.parseAfter(null));
        assertEquals(Instant.parse("2026-12-16T10:00:00Z"), EscortTrackingResource.parseAfter("2026-12-16T10:00:00Z"));
        assertThrows(BadRequestException.class, () -> EscortTrackingResource.parseAfter("ayer"));
    }
}
