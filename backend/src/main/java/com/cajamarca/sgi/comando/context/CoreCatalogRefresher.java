package com.cajamarca.sgi.comando.context;

import com.cajamarca.sgi.comando.integration.CoreCatalogAdapter;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

/**
 * Sincroniza el catálogo de CORE (instancia, territorio y Compañías) fuera de la petición del usuario.
 * Antes /api/context lo hacía en cada carga de página y la pantalla esperaba a CORE; ahora la página
 * responde con lo último guardado y esta tarea lo mantiene al día.
 */
@ApplicationScoped
public class CoreCatalogRefresher {
    private static final Logger LOG = Logger.getLogger(CoreCatalogRefresher.class);

    @Inject CoreCatalogAdapter coreAdapter;
    @Inject CoreCatalogSyncService coreCatalog;

    /** Mensaje del último intento fallido; null si el último intento funcionó o aún no hubo intento. */
    private volatile String lastError;

    @Scheduled(every = "${sgi.core.catalog-refresh-every:5m}", delayed = "20s",
        concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void scheduledRefresh() {
        try {
            refresh();
        } catch (RuntimeException error) {
            LOG.warnf("No se pudo sincronizar el catálogo de CORE; se sigue usando el último guardado: %s", error.getMessage());
        }
    }

    /** Sincroniza en vivo con CORE. Lanza la excepción si CORE falla (y la deja registrada). */
    public CoreInstanceCountrySnapshot refresh() {
        try {
            CoreInstanceCountrySnapshot snapshot = coreCatalog.synchronize(coreAdapter.fetchCatalog());
            lastError = null;
            return snapshot;
        } catch (RuntimeException error) {
            lastError = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
            throw error;
        }
    }

    public String lastError() {
        return lastError;
    }
}
