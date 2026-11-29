package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Catálogo operacional que SGI Comando entrega a SIC:RRMM. */
@Path("/api/v1/integration/rrmm")
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class RrmmCatalogResource {
    private static final String LEGACY="SIC_RRMM__SGI_COM__00001__V0001";
    @Inject RrmmInboundServiceToken serviceToken;
    @Inject com.cajamarca.sgi.comando.security.IdentTokenVerifier ident;
    /** Scope (referencia estable de CORE) que debe traer el token de servicio de SIC_RRMM. */
    static final String SCOPE="SIC_RRMM_SGI_COM_0001";
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject RrmmPersonOperationalStructure structure;
    @Inject RrmmPersonCombos combos;

    @GET @Path("/persons/{personaId}/companies")
    public Response personCompanies(@PathParam("personaId") Long person,@HeaderParam("Authorization") String authorization,
                                   @HeaderParam("X-Correlation-Id") String correlation,@HeaderParam("X-Interconnection-Id") String interconnection,
                                   @HeaderParam("X-Contract-Version") String version) {
        comboHeaders(authorization,correlation,interconnection,version,InterconnectionIds.RRMM_PERSON_COMPANIES);
        return combo(combos.companies(person),correlation);
    }

    @GET @Path("/persons/{personaId}/companies/{companyId}/clients")
    public Response personClients(@PathParam("personaId") Long person,@PathParam("companyId") UUID company,
                                  @HeaderParam("Authorization") String authorization,@HeaderParam("X-Correlation-Id") String correlation,
                                  @HeaderParam("X-Interconnection-Id") String interconnection,@HeaderParam("X-Contract-Version") String version) {
        comboHeaders(authorization,correlation,interconnection,version,InterconnectionIds.RRMM_COMPANY_CLIENTS);
        return combo(combos.clients(person,company),correlation);
    }

    @GET @Path("/persons/{personaId}/companies/{companyId}/clients/{clientId}/points")
    public Response personPoints(@PathParam("personaId") Long person,@PathParam("companyId") UUID company,@PathParam("clientId") UUID client,
                                 @HeaderParam("Authorization") String authorization,@HeaderParam("X-Correlation-Id") String correlation,
                                 @HeaderParam("X-Interconnection-Id") String interconnection,@HeaderParam("X-Contract-Version") String version) {
        comboHeaders(authorization,correlation,interconnection,version,InterconnectionIds.RRMM_CLIENT_POINTS);
        return combo(combos.points(person,company,client),correlation);
    }

    @GET @Path("/persons/{personaId}/companies/{companyId}/clients/{clientId}/points/{pointId}/posts")
    public Response personPosts(@PathParam("personaId") Long person,@PathParam("companyId") UUID company,@PathParam("clientId") UUID client,
                                @PathParam("pointId") UUID point,@HeaderParam("Authorization") String authorization,
                                @HeaderParam("X-Correlation-Id") String correlation,@HeaderParam("X-Interconnection-Id") String interconnection,
                                @HeaderParam("X-Contract-Version") String version) {
        comboHeaders(authorization,correlation,interconnection,version,InterconnectionIds.RRMM_POINT_POSTS);
        return combo(combos.posts(person,company,client,point),correlation);
    }

    private static Response combo(ObjectNode body,String correlation) {
        return Response.ok(body).header("X-Correlation-Id",correlation.trim()).header("Cache-Control","no-store").build();
    }

    @GET @Path("/persons/{personaId}/operational-structure")
    public Response structure(@PathParam("personaId") Long personaId,@HeaderParam("Authorization") String authorization,
                              @HeaderParam("X-Correlation-Id") String correlationId,@HeaderParam("X-Interconnection-Id") String interconnectionId,
                              @HeaderParam("X-Contract-Version") String contractVersion) {
        headers(authorization,correlationId,interconnectionId,contractVersion);
        return Response.ok(structure.read(personaId)).header("X-Correlation-Id",correlationId.trim())
            .header("Cache-Control","no-store").build();
    }

    @GET @Path("/companies/{companyId}/points")
    public Response points(@PathParam("companyId") UUID companyId,@HeaderParam("Authorization") String authorization,
                           @HeaderParam("X-Correlation-Id") String correlationId,@HeaderParam("X-Interconnection-Id") String interconnectionId,
                           @HeaderParam("X-Contract-Version") String contractVersion) {
        headers(authorization,correlationId,interconnectionId,contractVersion);
        Company company=Company.find("id=?1 and instanceCountryId=?2",companyId,tenant.instanceCountryId()).firstResult();
        if(company==null) throw new NotFoundException("Compañía no encontrada.");
        ArrayNode items=mapper.createArrayNode();
        for(PointEntity point:PointEntity.<PointEntity>list("instanceCountryId=?1 and companyId=?2 and status='ACTIVE' and operationalAssignmentStatus='ASSIGNED' order by code",tenant.instanceCountryId(),companyId))
            items.addObject().put("pointId",point.id.toString()).put("code",point.code).put("name",point.name)
                .put("clientName",point.clientName).put("city",point.city).put("operationalStatus",point.operationalAssignmentStatus)
                .put("snapshotVersion",version(point.updatedAt));
        ObjectNode body=mapper.createObjectNode().put("companyId",companyId.toString()).put("companyCode",company.code)
            .put("generatedAt",Instant.now().toString()); body.set("items",items);
        return Response.ok(body).header("X-Correlation-Id",correlationId.trim()).build();
    }

    @GET @Path("/points/{pointId}/posts")
    public Response posts(@PathParam("pointId") UUID pointId,@HeaderParam("Authorization") String authorization,
                          @HeaderParam("X-Correlation-Id") String correlationId,@HeaderParam("X-Interconnection-Id") String interconnectionId,
                          @HeaderParam("X-Contract-Version") String contractVersion) {
        headers(authorization,correlationId,interconnectionId,contractVersion);
        PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2 and status='ACTIVE' and operationalAssignmentStatus='ASSIGNED'",pointId,tenant.instanceCountryId()).firstResult();
        if(point==null) throw new NotFoundException("Punto operativo no encontrado.");
        ArrayNode items=mapper.createArrayNode();
        for(PostEntity post:PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId=?2 order by code",tenant.instanceCountryId(),pointId)) {
            ObjectNode item=items.addObject().put("postId",post.id.toString()).put("code",post.code).put("name",post.name)
                .put("format",post.format).put("tier",post.tier).put("configStatus",post.configStatus).put("snapshotVersion",version(post.updatedAt));
            if(post.code2!=null)item.put("code2",post.code2);
        }
        ObjectNode body=mapper.createObjectNode().put("pointId",pointId.toString()).put("generatedAt",Instant.now().toString()); body.set("items",items);
        return Response.ok(body).header("X-Correlation-Id",correlationId.trim()).build();
    }

    /** Catálogo SIC_RRMM_SGI_COM_0001 (estructura operativa, puntos y puestos). */
    private void headers(String authorization,String correlationId,String interconnectionId,String contractVersion) {
        // SITC-NOM-001 §11: con IDENT encendido SIC_RRMM se identifica con su token de servicio de IDENT (aud SGI_COM, scope
        // SIC_RRMM_SGI_COM_0001); sin IDENT (UAT antiguo) sigue la clave de la credential_ref.
        if(ident.enabled()) {
            String token=authorization!=null&&authorization.startsWith("Bearer ")?authorization.substring(7).trim():"";
            try { ident.verifyService(token,SCOPE); }
            catch(com.cajamarca.sgi.comando.security.IdentTokenVerifier.InvalidTokenException e) {
                throw new WebApplicationException(Response.status(Response.Status.UNAUTHORIZED).header("WWW-Authenticate","Bearer")
                    .entity(java.util.Map.of("error","Token de servicio de SIC:RRMM inválido: "+e.getMessage())).type(MediaType.APPLICATION_JSON).build());
            }
        } else serviceToken.assertAuthorized(authorization);
        contractHeaders(correlationId,interconnectionId,contractVersion,InterconnectionIds.RRMM_POINT_POST_CATALOG,LEGACY);
    }

    /** Combos SIC_RRMM_SGI_COM_0002..0005: siempre con el token técnico compartido (credential_ref), sin IDENT. */
    private void comboHeaders(String authorization,String correlationId,String interconnectionId,String contractVersion,String expected) {
        serviceToken.assertAuthorized(authorization);
        // CORE may identify the independent connection by its reference or its versioned catalog ID.
        contractHeaders(correlationId,interconnectionId,contractVersion,expected,expected.replaceFirst("_v[0-9]+$",""));
    }

    /** Cabeceras del contrato (sin autenticación, que ya hizo quien llama). */
    private void contractHeaders(String correlationId,String interconnectionId,String contractVersion,String expected,String... aliases) {
        if(correlationId==null||correlationId.isBlank()) throw bad("X-Correlation-Id es obligatorio.");
        if(!InterconnectionIds.matches(interconnectionId,expected,aliases)) throw bad("X-Interconnection-Id no corresponde a esta consulta de SIC:RRMM → SGI:Comando.");
        if(!"v1".equalsIgnoreCase(contractVersion==null?"":contractVersion.trim())) throw bad("X-Contract-Version debe ser v1.");
    }
    private static String version(Instant updatedAt){return updatedAt==null?"0":updatedAt.toString();}
    private static WebApplicationException bad(String message){return new WebApplicationException(Response.status(Response.Status.BAD_REQUEST).entity(Map.of("error",message)).build());}
}
