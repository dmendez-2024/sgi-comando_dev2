package com.cajamarca.sgi.comando.visint;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** VISINT simulado con FACE: la foto del empleado de DHO es la referencia (sin fotos estándar). */
class MockVisintFaceTest {
    static final UUID EMPLOYEE = UUID.fromString("44444444-4444-4444-4444-444444444444");

    static VisintPort.ReviewRequest face(String photoSha, String referenceSha) {
        return new VisintPort.ReviewRequest(UUID.randomUUID(), 1, UUID.randomUUID(), "POST_CONFIG", EMPLOYEE, UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            new VisintPort.EvidenceRef(UUID.randomUUID(), "b", "k", photoSha, "image/jpeg", Instant.now(), null, null), List.of(), UUID.randomUUID(), 0.8,
            ValidationType.FACE, new VisintPort.InlineRef(EMPLOYEE, "image/jpeg", new byte[]{1}, referenceSha));
    }

    @Test void sameFaceAsDhoPassesAndPointsToTheEmployee() {
        var r = new MockVisintAdapter().review(face("a".repeat(64), "a".repeat(64)));
        assertEquals("PASS", r.result());
        assertEquals(EMPLOYEE, r.matchedStandardImageId());
    }

    @Test void differentFaceIsDeterministic() {
        var mock = new MockVisintAdapter();
        var req = face("b".repeat(64), "c".repeat(64));
        String first = mock.review(req).result();
        assertEquals(first, mock.review(req).result());
        assertTrue(Set.of("PASS", "FAIL", "ERROR").contains(first));
    }

    @Test void forcedFailHasNoMatch() {
        var mock = new MockVisintAdapter();
        mock.forceNextResult("FAIL");
        var r = mock.review(face("a".repeat(64), "a".repeat(64)));
        assertEquals("FAIL", r.result());
        assertNull(r.matchedStandardImageId());
    }
}
