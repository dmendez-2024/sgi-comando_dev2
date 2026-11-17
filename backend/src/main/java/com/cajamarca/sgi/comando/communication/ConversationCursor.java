package com.cajamarca.sgi.comando.communication;

import java.time.Instant;
import java.util.UUID;

/** Opaque W07 boundary. Preserve PostgreSQL timestamp precision for conversations created by the same send. */
record ConversationCursor(Instant at, UUID id) {
    String encode() {
        return at.toString() + "_" + id;
    }

    static ConversationCursor decode(String value) {
        String[] parts = value.split("_", 2);
        // Accept cursors issued before timestamps were encoded without losing microseconds.
        Instant at = parts[0].matches("-?\\d+") ? Instant.ofEpochMilli(Long.parseLong(parts[0])) : Instant.parse(parts[0]);
        return new ConversationCursor(at, UUID.fromString(parts[1]));
    }
}
