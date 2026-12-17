package com.cajamarca.sgi.comando.rrhh;

import com.fasterxml.jackson.annotation.JsonAlias;

import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import com.cajamarca.sgi.comando.interconnections.CredentialRefResolver;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.container.ContainerRequestContext;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@Path("/api/v1")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class RrhhEmployeeEventResource {
    private static final String CONTRACT_VERSION = "v1";

    @Inject RrhhEmployeeSyncService syncService;
    @Inject CredentialRefResolver credentials;
    @Context ContainerRequestContext requestContext;

    @ConfigProperty(name = "sgi.rrhh.inbound.credential-ref", defaultValue = "")
    Optional<String> rrhhCredentialRef;

    public record EmployeeEventRequest(
        Long employeeId,
        Long personaId,
        UUID canonicalEmployeeId,
        String fullName,
        String roleCode,
        String employmentStatus,
        Instant updatedFromSourceAt,
        UUID companyCoreCatalogId,
        String companyCode,
        String separationReason,
        Instant separationEffectiveAt,
        String identificationNumber,
        String corporateEmail,
        String mobilePhone,
        String separationId,
        Boolean dueToPointClosure,
        @JsonAlias("birth_date") LocalDate birthDate,
        @JsonAlias("employment_start_date") LocalDate employmentStartDate,
        String genero
    ) {
        /** Source compatibility for callers created before the optional dates. */
        public EmployeeEventRequest(Long employeeId, Long personaId, UUID canonicalEmployeeId, String fullName,
            String roleCode, String employmentStatus, Instant updatedFromSourceAt, UUID companyCoreCatalogId,
            String companyCode, String separationReason, Instant separationEffectiveAt, String identificationNumber,
            String corporateEmail, String mobilePhone, String separationId, Boolean dueToPointClosure) {
            this(employeeId,personaId,canonicalEmployeeId,fullName,roleCode,employmentStatus,updatedFromSourceAt,
                companyCoreCatalogId,companyCode,separationReason,separationEffectiveAt,identificationNumber,
                corporateEmail,mobilePhone,separationId,dueToPointClosure,null,null,null);
        }

        /** Source compatibility for callers that already supplied the optional dates. */
        public EmployeeEventRequest(Long employeeId, Long personaId, UUID canonicalEmployeeId, String fullName,
            String roleCode, String employmentStatus, Instant updatedFromSourceAt, UUID companyCoreCatalogId,
            String companyCode, String separationReason, Instant separationEffectiveAt, String identificationNumber,
            String corporateEmail, String mobilePhone, String separationId, Boolean dueToPointClosure,
            LocalDate birthDate, LocalDate employmentStartDate) {
            this(employeeId,personaId,canonicalEmployeeId,fullName,roleCode,employmentStatus,updatedFromSourceAt,
                companyCoreCatalogId,companyCode,separationReason,separationEffectiveAt,identificationNumber,
                corporateEmail,mobilePhone,separationId,dueToPointClosure,birthDate,employmentStartDate,null);
        }
    }

    public record EmployeeEventResponse(boolean accepted, String correlationId) {}

    @POST
    @Path("/inbound/sic-rrhh/employee-events")
    public EmployeeEventResponse receive(
        @HeaderParam("Authorization") String authorization,
        @HeaderParam("X-Correlation-Id") String correlationId,
        @HeaderParam("X-Interconnection-Id") String interconnectionId,
        @HeaderParam("X-Contract-Version") String contractVersion,
        @HeaderParam("Idempotency-Key") String idempotencyKey,
        EmployeeEventRequest request
    ) {
        EmployeeEventTrace trace = (EmployeeEventTrace) requestContext.getProperty(EmployeeEventTrace.PROPERTY);
        if (trace == null) {
            trace = new EmployeeEventTrace(correlationId, idempotencyKey);
            requestContext.setProperty(EmployeeEventTrace.PROPERTY, trace);
        }
        trace.payload(request);
        try {
            requireServiceCredential(authorization, rrhhCredentialRef, "SIC:RRHH");
            validateRrhhContractHeaders(correlationId, interconnectionId, contractVersion);
            if (trim(idempotencyKey).isEmpty()) {
                throw new BadRequestException("Idempotency-Key es obligatorio.");
            }
            syncService.synchronize(request, idempotencyKey, trace);
            return new EmployeeEventResponse(true, trim(correlationId));
        } catch (RuntimeException failure) {
            trace.rejected(failure);
            throw failure;
        }
    }

    private void validateRrhhContractHeaders(
        String correlationId,
        String interconnectionId,
        String contractVersion
    ) {
        if (!InterconnectionIds.matches(
            interconnectionId,
            InterconnectionIds.DHO_MASTER_EVENTS,
            InterconnectionIds.TRANSITIONAL_RRHH_MASTER_EVENTS,
            InterconnectionIds.LEGACY_RRHH_MASTER_EVENTS
        )) {
            throw new BadRequestException("X-Interconnection-Id no corresponde al contrato SIC:DHO → SGI:Comando.");
        }
        validateCommonContractHeaders(correlationId, contractVersion);
    }

    private void validateCommonContractHeaders(String correlationId, String contractVersion) {
        if (!CONTRACT_VERSION.equalsIgnoreCase(trim(contractVersion))) {
            throw new BadRequestException("X-Contract-Version debe ser v1.");
        }
        String effectiveCorrelationId = trim(correlationId);
        if (effectiveCorrelationId.isEmpty()) {
            throw new BadRequestException("X-Correlation-Id es obligatorio.");
        }
    }

    private void requireServiceCredential(
        String authorization,
        Optional<String> configuredCredentialRef,
        String integrationName
    ) {
        String ref = trim(configuredCredentialRef.orElse(""));
        if (ref.isEmpty()) {
            throw new ServiceUnavailableException(
                "La credential_ref de integración " + integrationName + " no está configurada."
            );
        }

        final String configured;
        try {
            configured = credentials.resolve(ref);
        } catch (InterconnectionException e) {
            throw new ServiceUnavailableException(
                "La credencial de integración " + integrationName + " no está disponible."
            );
        }

        String prefix = "Bearer ";
        String provided = authorization != null && authorization.startsWith(prefix)
            ? authorization.substring(prefix.length()).trim()
            : "";
        if (!MessageDigest.isEqual(
            configured.getBytes(StandardCharsets.UTF_8),
            provided.getBytes(StandardCharsets.UTF_8)
        )) {
            throw new WebApplicationException(
                Response.status(Response.Status.UNAUTHORIZED)
                    .entity("Credencial de integración " + integrationName + " inválida.")
                    .type(MediaType.TEXT_PLAIN)
                    .build()
            );
        }
    }

    private static String trim(String value) { return value == null ? "" : value.trim(); }
}
