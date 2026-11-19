package com.cajamarca.sgi.comando.visint;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ValidationTypeTest {

    @Test void blankIsSiteForReviewsBeforeTheField() {
        assertEquals("SITE", ValidationType.of(null));
        assertEquals("SITE", ValidationType.of("  "));
    }

    @Test void knownValuesAreNormalized() {
        assertEquals("FACE", ValidationType.of(" face "));
        assertEquals("CREDENTIAL", ValidationType.of("Credential"));
        assertEquals("face", ValidationType.domain("FACE"), "VISINT recibe domain en minúscula");
        assertEquals("site", ValidationType.domain(null));
        assertEquals("SITE", ValidationType.of("SITE"));
    }

    @Test void unknownValueIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> ValidationType.of("HUELLA"));
    }

    /** Las tareas existentes usan el constructor sin validationType: siguen siendo SITE y sin referencia en línea. */
    @Test void legacyRequestConstructorIsSite() {
        var r = new VisintPort.ReviewRequest(UUID.randomUUID(), 1, UUID.randomUUID(), "PATROL_CHECKPOINT", UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            new VisintPort.EvidenceRef(UUID.randomUUID(), "b", "k", "a".repeat(64), "image/jpeg", Instant.now(), null, null), List.of(), UUID.randomUUID(), 0.8);
        assertEquals(ValidationType.SITE, r.validationType());
        assertNull(r.inlineReference());
    }
}
