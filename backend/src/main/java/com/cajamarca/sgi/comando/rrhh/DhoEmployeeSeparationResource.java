package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.interconnections.CredentialRefResolver;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Optional;

import static com.cajamarca.sgi.comando.rrhh.EmployeeSeparationService.error;

/** Confirmed, already effective departures from SIC:DHO. */
@Path("/api/v1/inbound/sic-dho/employee-separations")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class DhoEmployeeSeparationResource {
    @Inject EmployeeSeparationService service;
    @Inject CredentialRefResolver credentials;

    @ConfigProperty(name = "sgi.rrhh.inbound.credential-ref")
    Optional<String> credentialRef;

    public record SeparationRequest(Long personaId, String separationId, String separationReason,
                                    Boolean dueToPointClosure, Instant separationEffectiveAt,
                                    Instant updatedFromSourceAt) {}
    public record SeparationResponse(boolean accepted, String separationId,
                                     String processingStatus, String correlationId) {}

    @POST
    public SeparationResponse receive(
        @HeaderParam("Authorization") String authorization,
        @HeaderParam("X-Correlation-Id") String correlationId,
        @HeaderParam("X-Interconnection-Id") String interconnectionId,
        @HeaderParam("X-Contract-Version") String contractVersion,
        @HeaderParam("Idempotency-Key") String idempotencyKey,
        SeparationRequest request
    ) {
        requireCredential(authorization);
        if (correlationId == null || correlationId.isBlank()) throw error(400, "MISSING_CORRELATION_ID");
        if (!InterconnectionIds.DHO_EMPLOYEE_SEPARATIONS.equals(interconnectionId))
            throw error(400, "INVALID_INTERCONNECTION_ID");
        if (contractVersion == null || !"v1".equalsIgnoreCase(contractVersion.trim()))
            throw error(400, "INVALID_CONTRACT_VERSION");
        EmployeeSeparationService.Result result = service.receive(request, idempotencyKey);
        return new SeparationResponse(true, result.separationId(), result.status(), correlationId.trim());
    }

    private void requireCredential(String authorization) {
        String ref = credentialRef.orElse("").trim();
        if (ref.isEmpty()) throw error(503, "SERVICE_TOKEN_NOT_CONFIGURED");
        String expected;
        try { expected = credentials.resolve(ref); }
        catch (InterconnectionException failure) { throw error(503, "SERVICE_TOKEN_NOT_AVAILABLE"); }
        if (expected == null || expected.isBlank()) throw error(503, "SERVICE_TOKEN_NOT_AVAILABLE");
        String provided = authorization != null && authorization.startsWith("Bearer ")
            ? authorization.substring(7).trim() : "";
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
            provided.getBytes(StandardCharsets.UTF_8))) throw error(401, "UNAUTHORIZED");
    }
}
