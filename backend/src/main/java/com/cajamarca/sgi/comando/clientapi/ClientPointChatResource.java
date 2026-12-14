package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.communication.*;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.util.List;
import java.util.UUID;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;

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

    /**
     * IF10: con quién chateó el usuario en el Punto desde {@code since} (ISO-8601). Misma interconexión que el historial:
     * es lectura del chat del mismo usuario.
     */
    @GET @Path("/points/{pointId}/chat/conversations")
    public Response conversations(@PathParam("pointId") UUID point, @QueryParam("since") String since) {
        return guard.run(InterconnectionIds.CCC_POINT_CHAT_HISTORY, headers, point.toString(), "conversations",
                r -> actions.conversations(r, point, instant(since)));
    }

    private static java.time.Instant instant(String v) {
        if (v == null || v.isBlank()) return null;
        try { return java.time.OffsetDateTime.parse(v.trim()).toInstant(); }
        catch (java.time.format.DateTimeParseException e) { throw ClientApiException.invalidParameter("since", "Fecha ISO-8601 inválida."); }
    }

    static final String ATTACHMENTS ="/points/{pointId}/chat/{employeeId}/attachments";

    /** IF17: adjuntos para el chat (multipart "metadata" + "files"; Idempotency-Key = uploadBatchId). */
    @POST @Path(ATTACHMENTS) @Consumes(MediaType.MULTIPART_FORM_DATA)
    public Response upload(@PathParam("pointId") UUID point, @PathParam("employeeId") UUID employee,
                           @HeaderParam("Idempotency-Key") String key, @RestForm("metadata") String metadata,
                           @RestForm("files") List<FileUpload> files) {
        return guard.run(InterconnectionIds.CCC_COMMUNICATION_ATTACHMENTS, headers, point.toString(), employee.toString(),
                r -> actions.upload(r, point, employee, key, metadata, files));
    }

    /** IF17: URL firmada de un adjunto de la conversación. */
    @GET @Path(ATTACHMENTS + "/{attachmentId}/url")
    public Response attachmentUrl(@PathParam("pointId") UUID point, @PathParam("employeeId") UUID employee,
                                  @PathParam("attachmentId") UUID attachment) {
        return guard.run(InterconnectionIds.CCC_COMMUNICATION_ATTACHMENTS, headers, point.toString(), attachment.toString(),
                r -> actions.attachmentUrl(r, point, employee, attachment));
    }

    @POST @Path(MESSAGES) @Consumes(MediaType.APPLICATION_JSON)
    public Response send(@PathParam("pointId") UUID point, @PathParam("employeeId") UUID employee,
                         @HeaderParam("Idempotency-Key") String key, PointThreads.Send body) {
        return guard.run(InterconnectionIds.CCC_POINT_CHAT_SEND, headers, point.toString(), employee.toString(),
                r -> actions.run(r, point, employee, null, key, body, true));
    }
}
