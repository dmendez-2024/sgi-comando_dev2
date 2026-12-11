package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.UUID;

/**
 * IF02 · Foto de una persona del Punto para el CCC: responsables (coordinador, supervisor o monitor) en "Equipo del turno"
 * y Agentes con turno en el Punto en "Agentes en el punto" (ver {@link ResponsiblePhotoActions}).
 * Va por la misma interconexión que {@code /points} ({@code SGI_CCC_SGI_COM_0002_v001}): solo entrega la foto de las
 * personas que ese servicio ya muestra como responsables de un Punto del alcance. La imagen se consulta en DHO bajo
 * demanda y no se guarda en SGI Comando.
 */
// Prefijo igual al de ClientApiResource: Quarkus REST elige la clase por el prefijo más largo y no retrocede.
@Path("/api/v1/client")
@PermitAll
public class ClientResponsiblePhotoResource {
    @Inject ClientApiGuard guard;
    @Inject ResponsiblePhotoActions actions;

    @GET @Path("/points/{pointId}/responsibles/{employeeId}/photo")
    @Produces({"image/jpeg", "image/png", "image/webp", MediaType.APPLICATION_JSON})
    public Response photo(@Context HttpHeaders headers, @PathParam("pointId") String pointId,
                          @PathParam("employeeId") String employeeId) {
        return guard.run(InterconnectionIds.CCC_POINTS, headers, pointId, employeeId, r -> actions.photo(r,
            ClientParams.requiredUuid("pointId", pointId), ClientParams.requiredUuid("employeeId", employeeId)));
    }
}
