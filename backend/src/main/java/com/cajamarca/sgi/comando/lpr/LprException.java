package com.cajamarca.sgi.comando.lpr;

import java.util.List;

/**
 * Error del contrato LPR_SGI_COM_0001_v001: estado HTTP, código estable, campos rechazados y, si aplica, Retry-After.
 * {@link LprReadingResource} lo convierte en {@code {code, message, correlationId, fields}}.
 */
final class LprException extends RuntimeException {
    record FieldError(String field, String message) {}

    final int status;
    final String code;
    final List<FieldError> fields;
    final Integer retryAfterSeconds;

    LprException(int status, String code, String message) {
        this(status, code, message, List.of(), null);
    }

    LprException(int status, String code, String message, List<FieldError> fields, Integer retryAfterSeconds) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    static LprException invalid(List<FieldError> fields) {
        return new LprException(400, "INVALID_PAYLOAD", "La lectura tiene campos faltantes o no válidos.", fields, null);
    }

    static LprException tooLarge(String field, String message) {
        return new LprException(413, "PAYLOAD_TOO_LARGE", "Una imagen supera el tamaño permitido.", List.of(new FieldError(field, message)), null);
    }

    static LprException unavailable(String message, int retryAfterSeconds) {
        return new LprException(503, "UNAVAILABLE", message, List.of(), retryAfterSeconds);
    }
}
