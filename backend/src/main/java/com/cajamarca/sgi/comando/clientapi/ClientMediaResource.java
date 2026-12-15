package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.storage.StorageService;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.util.UUID;

/**
 * Archivos de las URL firmadas de la API del CCC: fotos (IF08) y la imagen del plano ATS (IF09). La firma
 * ({@link ClientMediaSigner}) es la autorización: la emitió Comando después de validar el token M2M y el alcance del
 * usuario, y vence en minutos. Una firma inválida o vencida responde 404, sin decir por qué.
 *
 * <p>La respuesta no se guarda en caché, no se interpreta como otro tipo ({@code nosniff}) y no puede ejecutar código
 * ({@code Content-Security-Policy: sandbox}), aunque el archivo fuera un SVG. Cada descarga queda en
 * {@code client_api_access} con la huella del usuario de la URL.</p>
 */
@Path("/api/v1/client/media")
@PermitAll
public class ClientMediaResource {
    private static final Logger LOG = Logger.getLogger(ClientMediaResource.class);
    static final String EVIDENCE_MEDIA = "SGI_CCC_SGI_COM_0008_MEDIA", PLAN_MEDIA = "SGI_CCC_SGI_COM_0009_MEDIA",
        ATTACHMENT_MEDIA = "SGI_CCC_SGI_COM_0017_MEDIA";

    @Inject ClientMediaSigner signer;
    @Inject ClientEvidenceQueries files;
    @Inject StorageService storage;
    @Inject TenantContext tenant;
    @Inject ClientApiAccessLog accessLog;
    @Inject ClientPointQueries points;
    @ConfigProperty(name = "sgi.client-api.enabled", defaultValue = "true") boolean enabled;

    @GET @Path("/evidence/{id}")
    public Response evidence(@PathParam("id") String id, @QueryParam("exp") String exp, @QueryParam("u") String u,
                             @QueryParam("sig") String sig) {
        return serve(EVIDENCE_MEDIA, ClientMediaSigner.EVIDENCE, id, exp, u, sig, ClientEvidenceQueries.MAX_TTL, (t, fileId) -> {
            ClientEvidenceQueries.EvidenceFile f = files.evidenceFile(t, fileId);
            if (f == null) return null;
            try {
                return new Media(storage.read(f.bucket(), f.objectKey()), f.contentType());
            } catch (NotFoundException e) {
                return null;
            }
        });
    }

    @GET @Path("/site-plan/{id}")
    public Response sitePlan(@PathParam("id") String id, @QueryParam("exp") String exp, @QueryParam("u") String u,
                             @QueryParam("sig") String sig) {
        return serve(PLAN_MEDIA, ClientMediaSigner.SITE_PLAN, id, exp, u, sig, points.maxPlanTtl(), (t, fileId) -> {
            ClientEvidenceQueries.PlanFile f = files.planFile(t, fileId);
            return f == null ? null : new Media(f.bytes(), f.contentType());
        });
    }

    /** Adjunto del chat del Punto (IF17). Las imágenes se muestran; el resto se descarga con su nombre original. */
    @GET @Path("/communication-attachment/{id}")
    public Response communicationAttachment(@PathParam("id") String id, @QueryParam("exp") String exp, @QueryParam("u") String u,
                                            @QueryParam("sig") String sig) {
        return serve(ATTACHMENT_MEDIA, ClientMediaSigner.COMMUNICATION_ATTACHMENT, id, exp, u, sig, PointChatActions.ATTACHMENT_URL_TTL, (t, fileId) -> {
            var a = com.cajamarca.sgi.comando.communication.CommunicationAttachment
                .<com.cajamarca.sgi.comando.communication.CommunicationAttachment>find("id=?1 and instanceCountryId=?2", fileId, t).firstResult();
            if (a == null) return null;
            try {
                boolean image = com.cajamarca.sgi.comando.communication.CommunicationAttachment.IMAGE.equals(a.kind);
                return new Media(storage.read(a.bucket, a.objectKey), a.contentType, image ? null : a.originalName);
            } catch (NotFoundException e) {
                return null;
            }
        });
    }

    private record Media(byte[] bytes, String contentType, String downloadName) {
        Media(byte[] bytes, String contentType) { this(bytes, contentType, null); }
    }

    @FunctionalInterface
    private interface Loader {
        Media load(UUID tenant, UUID id);
    }

    private Response serve(String interfaceId, String kind, String rawId, String exp, String u, String sig, Duration maxTtl,
                           Loader loader) {
        long started = System.nanoTime();
        UUID t = null, id = null;
        int status;
        String code = null;
        Response response;
        try {
            t = tenant.instanceCountryId();
            try { id = UUID.fromString(rawId); } catch (RuntimeException e) { id = null; }
            if (!enabled) {
                status = 503;
                code = "UNAVAILABLE";
                response = plain(503).header("Retry-After", "300").build();
            } else if (id == null || !signer.valid(kind, id, exp, u, sig, maxTtl)) {
                status = 404;
                code = "NOT_FOUND";
                response = plain(404).build();
            } else {
                Media m = loader.load(t, id);
                if (m == null || m.bytes() == null) {
                    status = 404;
                    code = "NOT_FOUND";
                    response = plain(404).build();
                } else {
                    status = 200;
                    var ok = secure(Response.ok(m.bytes()).type(m.contentType() == null ? "application/octet-stream" : m.contentType()))
                        .header("Content-Length", m.bytes().length);
                    if (m.downloadName() != null) ok.header("Content-Disposition", "attachment; filename=\"" + ascii(m.downloadName())
                        + "\"; filename*=UTF-8''" + java.net.URLEncoder.encode(m.downloadName(), java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"));
                    response = ok.build();
                }
            }
        } catch (RuntimeException e) {
            if (ClientApiGuard.unavailable(e)) {
                status = 503;
                code = "UNAVAILABLE";
                response = plain(503).header("Retry-After", "30").build();
            } else {
                status = 500;
                code = "INTERNAL_ERROR";
                LOG.errorf(e, "[SGI-CLT-API] %s id=%s error inesperado", interfaceId, rawId);
                response = plain(500).build();
            }
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        String tag = u != null && u.matches("[0-9a-f]{24}") ? "tag:" + u : null;
        LOG.infof("[SGI-CLT-API] %s status=%d%s id=%s user=%s ms=%d", interfaceId, status, code == null ? "" : " code=" + code,
            id, tag, ms);
        accessLog.record(new ClientApiAccessLog.Entry(t, interfaceId, status, code, null, null, tag, null, null, null, null,
            id == null ? ClientApiGuard.clean(rawId, 80) : id.toString(), status == 200 ? 1 : null, ms));
        return response;
    }

    /** Nombre para filename= (ASCII sin comillas); el nombre completo va en filename*. */
    static String ascii(String name) {
        String a = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replaceAll("[^\\x20-\\x7E]", "").replace("\"", "").replace("\\", "");
        return a.isBlank() ? "adjunto" : a;
    }

    private static Response.ResponseBuilder plain(int status) {
        return secure(Response.status(status));
    }

    private static Response.ResponseBuilder secure(Response.ResponseBuilder b) {
        return b.header("Cache-Control", "no-store")
            .header("X-Content-Type-Options", "nosniff")
            .header("Referrer-Policy", "no-referrer")
            .header("Content-Security-Policy", "default-src 'none'; img-src 'self' data:; style-src 'unsafe-inline'; sandbox")
            .header("X-Contract-Version", ClientApiGuard.CONTRACT_VERSION);
    }
}
