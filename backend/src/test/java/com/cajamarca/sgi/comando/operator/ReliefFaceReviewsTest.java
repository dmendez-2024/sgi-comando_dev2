package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.settings.VisintFaceSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ReliefFaceReviewsTest {
    static ReliefFaceReviews faces(boolean enabled) {
        ReliefFaceReviews faces = new ReliefFaceReviews();
        faces.settings = new VisintFaceSettings() {
            @Override public boolean enabled(UUID instance) { return enabled; }
            @Override public double threshold(UUID instance) { return 0.8; }
        };
        return faces;
    }

    /** Con la validación de rostro apagada en la instancia (parámetro de base), el relevo no crea la revisión ni toca la base. */
    @Test void disabledInTheInstanceDoesNotRequestAnything() {
        ReliefFaceReviews faces = faces(false);
        assertFalse(faces.enabled(UUID.randomUUID()));
        assertEquals("NOT_REQUESTED", faces.enqueue(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), "agente", Instant.now(), new ObjectMapper().createObjectNode()));
    }

    /** El aviso posterior al relevo nunca lanza, aunque no pueda abrir la transacción (aquí: fuera de Quarkus). */
    @Test void observerNeverThrows() {
        ReliefFaceReviews faces = faces(true);
        assertDoesNotThrow(() -> faces.onReliefReceived(new ReliefFaceReviews.ReliefReceived(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "agente", Instant.now(), new ObjectMapper().createObjectNode())));
    }
}
