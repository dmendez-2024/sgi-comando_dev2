package com.cajamarca.sgi.comando.inventory;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;

/** These representations contain identity-scoped observations and must not be cached. */
@Provider
public class MaterialResourcesCacheFilter implements ContainerResponseFilter {
    @Override public void filter(ContainerRequestContext request,ContainerResponseContext response) {
        String path=request.getUriInfo().getPath().replaceFirst("^/+", "");
        if(path.equals("api/material-resources")||path.startsWith("api/material-resources/"))
            response.getHeaders().putSingle("Cache-Control","no-store");
    }
}
