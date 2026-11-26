package com.cajamarca.sgi.comando.inventory;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import java.util.UUID;

/** Returns the specific material photo for this evidence UUID, never an asset's latest photo. */
@Path("/api/v1/integration/rrmm/materials") @PermitAll
public class InventoryMaterialPhotoResource {
    @Inject InventoryEvidenceUrls urls;

    @GET @Path("/{photoId}/photo") @Produces("image/*")
    public Response content(@PathParam("photoId") UUID photoId) {
        var photo=urls.read(photoId);
        return Response.ok(photo.bytes()).type(photo.contentType()).header("Cache-Control","no-store")
            .header("X-Content-Type-Options","nosniff").header("Referrer-Policy","no-referrer").build();
    }
}
