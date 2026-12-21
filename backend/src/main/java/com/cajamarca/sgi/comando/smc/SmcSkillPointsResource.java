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
import org.jboss.logging.Logger;
import java.util.Optional;
import java.util.UUID;

@Path("/api/v1/integrations/smc/skill-points")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed("SMC_SGI_COM_0002")
public class SmcSkillPointsResource {
    private static final Logger LOG = Logger.getLogger(SmcSkillPointsResource.class);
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
        String corr = safeId(correlation);
        String stage = "IDENTIDAD";
        Long person = null;
        long started = System.nanoTime();
        LOG.infof("smc_skill_points_received correlation=%s", corr);
        try {
            if(!IdentIdentity.isIdent(identity) || !IdentTokenVerifier.PROGRAM_WEB.equals(identity.getAttribute(IdentIdentity.PROGRAM)))
                throw new ForbiddenException("Se requiere un token IDENT de servicio para SGI_COM.");
            stage = "CONFIGURACION_INTERCONEXION";
            String expected=interconnectionId.map(String::trim).filter(s->!s.isEmpty())
                .orElseThrow(()->new ServiceUnavailableException("Configure SGI_SMC_SKILL_POINTS_INTERCONNECTION_ID."));
            if(!expected.equals(interconnection) || !"v1".equals(version))
                throw new BadRequestException("Interconexión o versión de contrato inválida.");
            if(authorization==null || !authorization.regionMatches(true,0,"Bearer ",0,7))
                throw new NotAuthorizedException("Bearer");
            stage = "TOKEN_SERVICIO";
            try {
                verifier.verifyService(authorization.substring(7).trim(),"SMC_SGI_COM_0002");
            } catch(IdentTokenVerifier.InvalidTokenException invalid) { throw new NotAuthorizedException("Bearer"); }
            stage = "CUERPO";
            JsonNode body;
            try { body=mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(rawBody); }
            catch (Exception invalid) { throw new BadRequestException("JSON inválido."); }
            var event=SmcSkillPointsService.parse(body);
            person=event.personId();
            stage = "CABECERAS_EVENTO";
            if(!event.eventId().toString().equals(key) || !event.eventId().toString().equals(correlation))
                throw new BadRequestException("Idempotency-Key y X-Correlation-Id deben coincidir con eventId.");
            stage = "INSTANCIA";
            UUID local=tenant.instanceCountryId(), tokenPe=IdentIdentity.instanceCountryId(identity);
            if(!local.equals(event.tenant()) || tokenPe!=null && !tokenPe.equals(local))
                throw new ForbiddenException("La instancia no corresponde al alcance autorizado.");
            stage = "PERSISTENCIA";
            var outcome=service.receive(event,body);
            LOG.infof("smc_skill_points_result correlation=%s event=%s person=%s outcome=%s http=%d elapsed_ms=%d",
                corr,event.eventId(),person,outcome.status(),outcome.duplicate()?200:201,(System.nanoTime()-started)/1_000_000);
            return Response.status(outcome.duplicate()?200:201).entity(outcome).build();
        } catch (WebApplicationException e) {
            LOG.warnf("smc_skill_points_rejected correlation=%s person=%s stage=%s http=%d error=%s",
                corr,person,stage,e.getResponse().getStatus(),e.getClass().getSimpleName());
            throw e;
        } catch (RuntimeException e) {
            LOG.errorf("smc_skill_points_error correlation=%s person=%s stage=%s error=%s",
                corr,person,stage,e.getClass().getSimpleName());
            throw e;
        }
    }

    static String safeId(String value) {
        try { return UUID.fromString(value).toString(); }
        catch (RuntimeException invalid) { return "invalid_or_missing"; }
    }
}
