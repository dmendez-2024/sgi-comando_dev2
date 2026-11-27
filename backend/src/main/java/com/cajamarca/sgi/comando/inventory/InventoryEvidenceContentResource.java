package com.cajamarca.sgi.comando.inventory;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;

/** Direct object-key URLs are limited to material photos; other evidence types are never served here. */
@Path("/evidence") @PermitAll
public class InventoryEvidenceContentResource {
    @Inject InventoryEvidenceUrls urls;
    @GET @Path("/{key:.+}") @Produces("image/*")
    public Response content(@PathParam("key") String key) {
        var photo=urls.read("evidence/"+key);
        return Response.ok(photo.bytes()).type(photo.contentType()).header("Cache-Control","no-store")
            .header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer").build();
    }
}
