package com.cajamarca.sgi.comando.security;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;

import java.util.Map;

/** Quien tiene el rol de consulta solo puede leer: todo POST, PUT, PATCH o DELETE se rechaza con 403, sea cual sea el servicio. */
@Provider
@Priority(Priorities.AUTHORIZATION)
public class ReadOnlyAccessFilter implements ContainerRequestFilter {
    @Inject SecurityIdentity identity;

    @Override
    public void filter(ContainerRequestContext request) {
        if (ReadOnlyRole.isReadOnly(identity) && !ReadOnlyRole.isSafeMethod(request.getMethod()))
            request.abortWith(Response.status(403).type(MediaType.APPLICATION_JSON)
                .entity(Map.of("message", "Solo lectura: este rol puede consultar pero no modificar esto.")).build());
    }
}
