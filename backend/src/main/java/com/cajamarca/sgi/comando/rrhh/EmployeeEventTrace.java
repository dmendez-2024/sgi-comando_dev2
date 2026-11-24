package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import io.vertx.core.json.JsonObject;
import jakarta.transaction.Status;
import jakarta.ws.rs.WebApplicationException;
import org.jboss.logging.Logger;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Allowlisted diagnostic data only. Never accepts headers, credentials or entire request bodies. */
final class EmployeeEventTrace {
    static final String PROPERTY = EmployeeEventTrace.class.getName();
    static final Logger LOG = Logger.getLogger(EmployeeEventTrace.class);
    private final Map<String, Object> fields = new LinkedHashMap<>();
    private boolean payloadRecorded;

    EmployeeEventTrace(String correlationId, String key) {
        fields.put("correlationId", correlationId == null || correlationId.isBlank()
            ? UUID.randomUUID().toString() : safe(correlationId.trim()));
        fields.put("correlationIdGenerated", correlationId == null || correlationId.isBlank());
        fields.put("idempotencyKey", safe(key));
        fields.put("transaction", "NOT_STARTED");
    }

    synchronized void payload(RrhhEmployeeEventResource.EmployeeEventRequest request) {
        if (payloadRecorded) return;
        payloadRecorded = true;
        fields.put("employeeId", request == null ? null : request.employeeId());
        fields.put("personaId", request == null ? null : request.personaId());
        fields.put("receivedFullName", request == null ? null : safe(request.fullName()));
        fields.put("sourceUpdatedAt", request == null ? null : value(request.updatedFromSourceAt()));
        log("RECEIVED_PAYLOAD");
    }

    synchronized void tenant(UUID tenantId) { fields.put("tenantId", value(tenantId)); }

    synchronized void located(EmployeeOperationalSnapshot employee) {
        fields.put("locatedEmployeeId", employee == null ? null : value(employee.employeeId));
        fields.put("previousFullName", employee == null ? null : safe(employee.fullName));
        fields.put("resultingFullName", employee == null ? null : safe(employee.fullName));
        fields.put("storedSourceUpdatedAt", employee == null ? null : value(employee.updatedFromSourceAt));
        log("EMPLOYEE_LOOKUP");
    }

    synchronized void result(String result, String reason, EmployeeOperationalSnapshot employee) {
        fields.put("result", result);
        fields.put("reason", safe(reason));
        if (employee != null) {
            fields.put("locatedEmployeeId", value(employee.employeeId));
            fields.put("resultingFullName", safe(employee.fullName));
        }
        log("PROCESSING_RESULT");
    }

    synchronized void rejected(RuntimeException failure) {
        fields.put("result", "REJECTED");
        // Unexpected exception messages can contain SQL/parameters; record their type only.
        fields.put("reason", safe(failure instanceof WebApplicationException
            ? failure.getMessage() : failure.getClass().getSimpleName()));
        log("REJECTED");
    }

    synchronized void transactionStarted() { fields.put("transaction", "PENDING"); }

    synchronized void completed(int status) {
        fields.put("transaction", status == Status.STATUS_COMMITTED ? "COMMITTED"
            : status == Status.STATUS_ROLLEDBACK ? "ROLLED_BACK" : "UNKNOWN_" + status);
        if (status == Status.STATUS_ROLLEDBACK) {
            if (!"REJECTED".equals(fields.get("result"))) {
                fields.put("result", "REJECTED");
                fields.put("reason", "TRANSACTION_ROLLBACK");
            }
            fields.put("attemptedFullName", fields.get("resultingFullName"));
            fields.put("resultingFullName", fields.get("previousFullName"));
        }
        log("TRANSACTION_COMPLETED");
    }

    synchronized void response(int status, Object entity) {
        fields.put("httpStatus", status);
        fields.put("accepted", null);
        fields.put("message", null);
        fields.put("responseCorrelationId", null);
        if (entity instanceof RrhhEmployeeEventResource.EmployeeEventResponse response) {
            fields.put("accepted", response.accepted());
            fields.put("responseCorrelationId", safe(response.correlationId()));
        } else if (entity instanceof Map<?, ?> response) {
            fields.put("accepted", response.get("accepted") instanceof Boolean b ? b : null);
            fields.put("message", safe(value(response.get("message"))));
            fields.put("responseCorrelationId", safe(value(response.get("correlationId"))));
        } else if (status == 401 && entity instanceof String message) {
            fields.put("message", safe(message));
        }
        if (status >= 400 && !"REJECTED".equals(fields.get("result"))) {
            fields.put("result", "REJECTED");
            fields.put("reason", "HTTP_" + status);
        }
        log("HTTP_RESPONSE");
    }

    synchronized void log(String stage) {
        Map<String, Object> event = new LinkedHashMap<>(fields);
        event.put("stage", stage);
        LOG.infof("employee_event %s", new JsonObject(event).encode());
    }

    private static String value(Object value) { return value == null ? null : value.toString(); }
    private static String safe(String value) {
        return value == null ? null : value.substring(0, Math.min(value.length(), 512));
    }
}
