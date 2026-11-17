package com.cajamarca.sgi.comando.communication;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConversationCursorTest {
    @Test void preservesTimestampPrecisionForBulkSendBoundaries() {
        Instant sentAt = Instant.parse("2026-11-17T20:13:29.066789Z");
        UUID id = UUID.fromString("82577b9b-e781-4aff-b40a-43736805abf5");
        ConversationCursor cursor = new ConversationCursor(sentAt, id);
        assertEquals(cursor, ConversationCursor.decode(cursor.encode()));
        assertNotEquals(sentAt, Instant.ofEpochMilli(sentAt.toEpochMilli()), "Millisecond truncation excludes other recipients of the same send");
    }

    @Test void acceptsPreviousMillisecondCursors() {
        UUID id = UUID.randomUUID();
        assertEquals(new ConversationCursor(Instant.ofEpochMilli(1794946409066L), id),
            ConversationCursor.decode("1794946409066_" + id));
    }

    @Test void rejectsMalformedCursors() {
        assertThrows(RuntimeException.class, () -> ConversationCursor.decode("invalid"));
        assertThrows(RuntimeException.class, () -> ConversationCursor.decode("2026-11-17T20:13:29.066789Z_not-a-uuid"));
    }
}
