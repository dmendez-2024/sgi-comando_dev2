package com.cajamarca.sgi.comando.visint;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Revisión del monitorista sobre las ejecuciones que VISINT marcó como "no cumple". */
class VisintExceptionRulesTest {
    @Test
    void acceptsOnlyConfirmOrDismiss() {
        assertEquals("CONFIRMED", VisintExceptionRules.decision(" confirmed "));
        assertEquals("DISMISSED", VisintExceptionRules.decision("DISMISSED"));
        for (String bad : new String[] {null, "", "APPROVED", "PASS"})
            assertThrows(BadRequestException.class, () -> VisintExceptionRules.decision(bad));
    }

    @Test
    void commentIsMandatoryAndExplainsWhatIsMissing() {
        BadRequestException confirm = assertThrows(BadRequestException.class, () -> VisintExceptionRules.comment("CONFIRMED", "  "));
        assertTrue(confirm.getMessage().contains("acción correctiva"));
        BadRequestException dismiss = assertThrows(BadRequestException.class, () -> VisintExceptionRules.comment("DISMISSED", null));
        assertTrue(dismiss.getMessage().contains("sí cumple"));
        assertEquals("Se reforzó la consigna con el agente", VisintExceptionRules.comment("CONFIRMED", "  Se reforzó la consigna con el agente "));
        assertEquals(VisintExceptionRules.MAX_COMMENT, VisintExceptionRules.comment("DISMISSED", "x".repeat(1500)).length());
    }
}
