package com.cajamarca.sgi.comando.smc;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import com.cajamarca.sgi.comando.security.IdentTokenVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.util.UUID;

@Path("/api/v1/integrations/smc/performance-index")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed("SMC_SGI_COM_0001")
public class SmcPerformanceIndexResource {
    @Inject SecurityIdentity identity;
    @Inject TenantContext tenant;
    @Inject SmcPerformanceIndexService service;
    @ConfigProperty(name="sgi.smc.performance-index.interconnection-id") String interconnectionId;

    @POST
    public Response receive(JsonNode body, @HeaderParam("Idempotency-Key") String key,
                            @HeaderParam("X-Correlation-Id") String correlation,
                            @HeaderParam("X-Interconnection-Id") String interconnection,
                            @HeaderParam("X-Contract-Version") String version) {
        if (!IdentIdentity.isIdent(identity) || !IdentTokenVerifier.PROGRAM_WEB.equals(identity.getAttribute(IdentIdentity.PROGRAM)))
            throw new ForbiddenException("Se requiere un token IDENT de servicio para SGI_COM.");
        if (!interconnectionId.equals(interconnection) || !"v1".equals(version))
            throw new BadRequestException("Interconexión o versión de contrato inválida.");
        var event=SmcPerformanceIndexService.parse(body);
        if (!event.eventId().toString().equals(key) || !event.eventId().toString().equals(correlation))
            throw new BadRequestException("Idempotency-Key y X-Correlation-Id deben coincidir con eventId.");
        UUID local=tenant.instanceCountryId(), tokenPe=IdentIdentity.instanceCountryId(identity);
        if (!local.equals(event.instanceCountryId()) || tokenPe != null && !tokenPe.equals(local))
            throw new ForbiddenException("La instancia no corresponde al alcance autorizado.");
        var outcome=service.receive(event,body);
        return Response.status(outcome.duplicate()?200:201).entity(outcome).build();
    }
}
