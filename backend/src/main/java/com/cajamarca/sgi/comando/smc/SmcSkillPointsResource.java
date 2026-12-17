package com.cajamarca.sgi.comando.smc;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import com.cajamarca.sgi.comando.security.IdentTokenVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.util.Optional;
import java.util.UUID;

@Path("/api/v1/integrations/smc/skill-points")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed("SMC_SGI_COM_0002")
public class SmcSkillPointsResource {
    @Inject SecurityIdentity identity;
    @Inject IdentTokenVerifier verifier;
    @Inject TenantContext tenant;
    @Inject SmcSkillPointsService service;
    @Inject ObjectMapper mapper;
    @ConfigProperty(name="sgi.smc.skill-points.interconnection-id") Optional<String> interconnectionId;

    @POST
    public Response receive(String rawBody, @HeaderParam("Idempotency-Key") String key,
                            @HeaderParam("X-Correlation-Id") String correlation,
                            @HeaderParam("X-Interconnection-Id") String interconnection,
                            @HeaderParam("X-Contract-Version") String version,
                            @HeaderParam("Authorization") String authorization) {
        if(!IdentIdentity.isIdent(identity) || !IdentTokenVerifier.PROGRAM_WEB.equals(identity.getAttribute(IdentIdentity.PROGRAM)))
            throw new ForbiddenException("Se requiere un token IDENT de servicio para SGI_COM.");
        String expected=interconnectionId.map(String::trim).filter(s->!s.isEmpty())
            .orElseThrow(()->new ServiceUnavailableException("Configure SGI_SMC_SKILL_POINTS_INTERCONNECTION_ID."));
        if(!expected.equals(interconnection) || !"v1".equals(version))
            throw new BadRequestException("Interconexión o versión de contrato inválida.");
        if(authorization==null || !authorization.regionMatches(true,0,"Bearer ",0,7))
            throw new NotAuthorizedException("Bearer");
        try {
            verifier.verifyService(authorization.substring(7).trim(),"SMC_SGI_COM_0002");
        } catch(IdentTokenVerifier.InvalidTokenException invalid) { throw new NotAuthorizedException("Bearer"); }
        JsonNode body;
        try { body=mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(rawBody); }
        catch (Exception invalid) { throw new BadRequestException("JSON inválido."); }
        var event=SmcSkillPointsService.parse(body);
        if(!event.eventId().toString().equals(key) || !event.eventId().toString().equals(correlation))
            throw new BadRequestException("Idempotency-Key y X-Correlation-Id deben coincidir con eventId.");
        UUID local=tenant.instanceCountryId(), tokenPe=IdentIdentity.instanceCountryId(identity);
        if(!local.equals(event.tenant()) || tokenPe!=null && !tokenPe.equals(local))
            throw new ForbiddenException("La instancia no corresponde al alcance autorizado.");
        var outcome=service.receive(event,body);
        return Response.status(outcome.duplicate()?200:201).entity(outcome).build();
    }
}
