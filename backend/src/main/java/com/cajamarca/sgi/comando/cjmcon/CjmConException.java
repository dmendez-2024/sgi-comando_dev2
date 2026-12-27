package com.cajamarca.sgi.comando.cjmcon;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto;

import java.util.List;

/**
 * Error del contrato CJM_CON_SGI_COM_0001…0005_v001: estado HTTP, código estable y, si aplica, los campos rechazados.
 * {@link CjmConGuard} lo convierte en el cuerpo {@code {code, message, correlationId, fields}}.
 */
final class CjmConException extends RuntimeException {
    final int status;
    final String code;
    final List<ClientApiDto.FieldError> fields;
    final Integer retryAfterSeconds;

    CjmConException(int status, String code, String message) {
        this(status, code, message, List.of(), null);
    }

    CjmConException(int status, String code, String message, List<ClientApiDto.FieldError> fields, Integer retryAfterSeconds) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    static CjmConException invalidParameter(String field, String message) {
        return new CjmConException(400, "INVALID_PARAMETER", "Parámetro no válido: " + field + ".",
            List.of(new ClientApiDto.FieldError(field, message)), null);
    }

    static CjmConException personNotFound() {
        return new CjmConException(404, "PERSON_NOT_FOUND", "La persona no existe en esta Instancia País de SGI Comando.");
    }

    static CjmConException unavailable(String message, int retryAfterSeconds) {
        return new CjmConException(503, "UNAVAILABLE", message, List.of(), retryAfterSeconds);
    }
}
