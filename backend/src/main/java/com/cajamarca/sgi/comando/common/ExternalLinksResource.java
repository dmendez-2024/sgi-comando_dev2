package com.cajamarca.sgi.comando.common;

import io.quarkus.security.Authenticated;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Optional;

/**
 * Direcciones de otros sistemas que la web abre en otra pestaña. Hoy: SGI Cliente (SGI_CCC), para el botón
 * "Abrir en SGI Cliente" de Servicios → Operación. Sin secretos: la sesión del CCC sale del SSO de IDENT.
 */
@Path("/api/v1/config/external-links") @Authenticated @Produces(MediaType.APPLICATION_JSON)
public class ExternalLinksResource {
    /** {@code cccUrl}: URL pública del CCC terminada en "/", o null si no está configurada (el botón no se muestra). */
    public record ExternalLinks(String cccUrl) {}

    @ConfigProperty(name = "sgi.ccc.web-url") Optional<String> cccUrl;

    @GET
    public ExternalLinks get() {
        return new ExternalLinks(normalize(cccUrl.orElse(null)));
    }

    static String normalize(String url) {
        if (url == null || url.isBlank()) return null;
        String u = url.trim();
        if (!u.startsWith("https://") && !u.startsWith("http://")) return null;
        return u.endsWith("/") ? u : u + "/";
    }
}
