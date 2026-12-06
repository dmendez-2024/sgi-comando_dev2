package com.cajamarca.sgi.comando.clientapi;

import java.util.List;

/**
 * Error del contrato SGI_CCC_SGI_COM_0001…0009_v001: estado HTTP, código estable y, si aplica, los campos rechazados y el
 * Retry-After. {@link ClientApiGuard} lo convierte en el cuerpo {@code {code, message, correlationId, fields}}.
 */
final class ClientApiException extends RuntimeException {
    final int status;
    final String code;
    final List<ClientApiDto.FieldError> fields;
    final Integer retryAfterSeconds;

    ClientApiException(int status, String code, String message) {
        this(status, code, message, List.of(), null);
    }

    ClientApiException(int status, String code, String message, List<ClientApiDto.FieldError> fields, Integer retryAfterSeconds) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    static ClientApiException invalidParameter(String field, String message) {
        return new ClientApiException(400, "INVALID_PARAMETER", "Parámetro no válido: " + field + ".",
            List.of(new ClientApiDto.FieldError(field, message)), null);
    }

    static ClientApiException rangeTooLarge(String message) {
        return new ClientApiException(400, "RANGE_TOO_LARGE", message, List.of(new ClientApiDto.FieldError("to", message)), null);
    }

    static ClientApiException notFound() {
        return new ClientApiException(404, "NOT_FOUND", "El recurso no existe o no está en el alcance del usuario.");
    }

    static ClientApiException scopeMismatch(String message) {
        return new ClientApiException(403, "SCOPE_MISMATCH", message);
    }

    static ClientApiException unavailable(String message, int retryAfterSeconds) {
        return new ClientApiException(503, "UNAVAILABLE", message, List.of(), retryAfterSeconds);
    }
}
