package com.cajamarca.sgi.comando.context;

import com.cajamarca.sgi.comando.common.TenantContext;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import io.quarkus.security.identity.SecurityIdentity;
import java.util.LinkedHashMap;
import java.util.Map;

@Path("/api/context")
@Produces(MediaType.APPLICATION_JSON)
public class ContextResource {
    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject CoreCatalogSyncService coreCatalog;
    @Inject CoreCatalogRefresher coreRefresher;

    @GET
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","AGENTE_SEGURIDAD","CLIENTE","MONITOR"})
    public Map<String,Object> get() {
        // Responde con el último catálogo guardado: la página no espera a CORE. CoreCatalogRefresher lo
        // sincroniza aparte cada pocos minutos. Solo si todavía no hay catálogo se va a CORE en vivo.
        CoreInstanceCountrySnapshot snapshot = coreCatalog.current();
        if (snapshot == null) {
            try {
                snapshot = coreRefresher.refresh();
            } catch (RuntimeException error) {
                throw new ServiceUnavailableException("CORE no está disponible y todavía no existe un catálogo sincronizado para este país. " + error.getMessage());
            }
        }
        String syncMessage = coreRefresher.lastError();
        String syncStatus = syncMessage == null ? "CURRENT" : "STALE";

        Map<String,Object> context = new LinkedHashMap<>();
        context.put("instanceCountryId", tenant.instanceCountryId());
        context.put("coreInstanceCountryId", snapshot.coreInstanceCountryId);
        TenantContext.InstanceLabel instance = tenant.instanceLabel();
        context.put("instanceCode", instance.code());
        context.put("instanceName", instance.name());
        context.put("country", snapshot.countryName);
        context.put("countryCode", snapshot.countryCode);
        context.put("locale", snapshot.locale);
        context.put("timezone", snapshot.timezone);
        context.put("currency", snapshot.currency);
        context.put("subdivisionType", snapshot.subdivisionType);
        context.put("subdivisionSingular", snapshot.subdivisionSingular);
        context.put("subdivisionPlural", snapshot.subdivisionPlural);
        context.put("territoryCatalogSource", "CORE");
        context.put("territorialDatasetVersion", snapshot.territorialDatasetVersion);
        context.put("coreCatalogSyncedAt", snapshot.syncedAt);
        context.put("coreSyncStatus", syncStatus);
        context.put("coreSyncMessage", syncMessage);
        context.put("username", identity.getPrincipal().getName());
        context.put("roles", identity.getRoles());
        return context;
    }
}
