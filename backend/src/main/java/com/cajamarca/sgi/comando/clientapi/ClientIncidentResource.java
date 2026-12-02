package com.cajamarca.sgi.comando.clientapi;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;
import java.util.List;

import static com.cajamarca.sgi.comando.interconnections.InterconnectionIds.*;

@Path("/api/v1/client")
@PermitAll
@Produces(MediaType.APPLICATION_JSON)
public class ClientIncidentResource {
    @Inject ClientApiGuard guard;
    @Inject ClientIncidentActions actions;
    @Inject ClientIncidentPhotos photos;
    @Context HttpHeaders headers;

    @GET @Path("/incidents/catalog")
    public Response catalog() {
        return guard.run(CCC_INCIDENT_CATALOG, headers, null, null, actions::catalog);
    }

    @POST @Path("/incidents") @Consumes(MediaType.APPLICATION_JSON)
    public Response create(@HeaderParam("Idempotency-Key") String key, JsonNode body) {
        return guard.run(CCC_INCIDENT_CREATE, headers, body == null ? null : body.path("pointId").asText(null),
            key, r -> actions.create(r, key, body));
    }

    @POST @Path("/incidents/{reportId}/photo") @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Response photo(@PathParam("reportId") String id, @RestForm("metadata") String metadata,
                          @RestForm("file") List<FileUpload> files) {
        return guard.run(CCC_INCIDENT_PHOTO, headers, null, id, r -> photos.upload(r, id, metadata, files));
    }

    @GET @Path("/incidents/requests")
    public Response mine(@QueryParam("page") String page, @QueryParam("size") String size) {
        return guard.run(CCC_INCIDENT_REQUESTS, headers, null, null, r -> actions.mine(r, page, size));
    }

    @GET @Path("/incidents/requests/{clientRequestId}")
    public Response one(@PathParam("clientRequestId") String id) {
        return guard.run(CCC_INCIDENT_REQUESTS, headers, null, id, r -> actions.one(r, id));
    }
}
