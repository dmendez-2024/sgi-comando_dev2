package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/** Registra el navegador del monitor para avisos del sistema sin datos sensibles. */
@Path("/api/v1/operator/panics/push")
@RolesAllowed("MONITOR")
@Produces(MediaType.APPLICATION_JSON)
public class MonitorAlarmPushResource {
    @Inject MonitorAlarmPush push;
    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject EntityManager em;

    public record Config(boolean enabled, String publicKey) {}
    public record Subscription(String endpoint) {}

    @GET @Path("/config")
    public Config config() { return new Config(push.enabled(), push.enabled() ? push.publicKey() : null); }

    @POST @Path("/subscriptions") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public Response subscribe(Subscription request) {
        if (!push.enabled()) throw new WebApplicationException("Avisos push no configurados", 503);
        Long persona = IdentIdentity.personaId(identity);
        if (persona == null) throw new ForbiddenException("IDENT no entregó la identidad del Monitor");
        String endpoint = request == null ? null : request.endpoint();
        if (!allowedEndpoint(endpoint)) throw new BadRequestException("Suscripción push inválida");
        em.createNativeQuery("""
            insert into monitor_alarm_push_subscription(id,instance_country_id,persona_id,endpoint,expires_at)
            values(:id,:tenant,:persona,:endpoint,:expires)
            on conflict(instance_country_id,endpoint) do update
              set persona_id=excluded.persona_id,expires_at=excluded.expires_at,updated_at=current_timestamp
            """).setParameter("id", UUID.randomUUID()).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("persona", persona).setParameter("endpoint", endpoint)
            .setParameter("expires", Instant.now().plusSeconds(30L * 86400)).executeUpdate();
        return Response.noContent().build();
    }

    /** No permite que un endpoint arbitrario convierta el servidor en un proxy HTTP. */
    static boolean allowedEndpoint(String value) {
        if (value == null || value.length() > 2048) return false;
        try {
            URI uri = URI.create(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getUserInfo() != null || uri.getFragment() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
            String host = uri.getHost();
            return host != null && (host.equals("fcm.googleapis.com")
                || host.equals("updates.push.services.mozilla.com")
                || host.equals("push.services.mozilla.com")
                || host.endsWith(".notify.windows.com"));
        } catch (IllegalArgumentException e) { return false; }
    }
}
