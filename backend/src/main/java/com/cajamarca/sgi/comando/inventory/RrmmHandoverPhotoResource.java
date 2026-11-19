package com.cajamarca.sgi.comando.inventory;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import java.util.UUID;

/** The URL token grants read access only to the linked inventory photo, independently of the agent session. */
@Path("/api/v1/integration/rrmm/handovers/photos")
@PermitAll
public class RrmmHandoverPhotoResource {
    @Inject RrmmHandoverPhotos photos;

    @GET @Path("/{reportItemId}") @Produces("image/*")
    public Response content(@PathParam("reportItemId") UUID reportItemId, @QueryParam("token") String token) {
        var photo = photos.read(reportItemId,token);
        return Response.ok(photo.bytes()).type(photo.contentType())
            .header("Cache-Control","no-store").header("X-Content-Type-Options","nosniff")
            .header("Referrer-Policy","no-referrer").build();
    }
}
