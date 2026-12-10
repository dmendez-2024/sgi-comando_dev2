package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/**
 * IF19 · Monitorista que atiende al usuario del CCC en un cliente ({@code SGI_CCC_SGI_COM_0019_v001}). La primera llamada
 * del turno asigna uno (reparto equitativo entre los de turno, ver {@link ClientMonitorDispatcher}); las siguientes
 * devuelven el mismo hasta que termina su turno.
 */
// Prefijo igual al de ClientApiResource: Quarkus REST elige la clase por el prefijo más largo y no retrocede.
@Path("/api/v1/client")
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class ClientMonitorResource {
    @Inject ClientApiGuard guard;
    @Inject ClientMonitorDispatcher dispatcher;

    @GET @Path("/monitor")
    public Response monitor(@Context HttpHeaders headers, @QueryParam("clientId") String clientId) {
        return guard.run(InterconnectionIds.CCC_MONITOR_ASSIGNMENT, headers, null, clientId,
            r -> dispatcher.assign(r, ClientParams.requiredUuid("clientId", clientId)));
    }
}
