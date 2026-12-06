package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.communication.*;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.util.UUID;

// Prefijo igual al de ClientApiResource: Quarkus REST elige la clase por el prefijo más largo y no retrocede, así que
// un @Path de clase más específico taparía /api/v1/client/points y /points/{id}/site-plan.
@Path("/api/v1/client")
@PermitAll
@Produces(MediaType.APPLICATION_JSON)
public class ClientPointChatResource {
    @Inject ClientApiGuard guard;
    @Inject PointChatActions actions;
    @Context HttpHeaders headers;

    static final String MESSAGES = "/points/{pointId}/chat/{employeeId}/messages";

    @GET @Path(MESSAGES)
    public Response history(@PathParam("pointId") UUID point, @PathParam("employeeId") UUID employee,
                            @QueryParam("before") UUID before) {
        return guard.run(InterconnectionIds.CCC_POINT_CHAT_HISTORY, headers, point.toString(), employee.toString(),
                r -> actions.run(r, point, employee, before, null, null, false));
    }

    @POST @Path(MESSAGES) @Consumes(MediaType.APPLICATION_JSON)
    public Response send(@PathParam("pointId") UUID point, @PathParam("employeeId") UUID employee,
                         @HeaderParam("Idempotency-Key") String key, PointThreads.Send body) {
        return guard.run(InterconnectionIds.CCC_POINT_CHAT_SEND, headers, point.toString(), employee.toString(),
                r -> actions.run(r, point, employee, null, key, body, true));
    }
}
