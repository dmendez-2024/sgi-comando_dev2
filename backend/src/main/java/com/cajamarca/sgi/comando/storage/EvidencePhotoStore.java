package com.cajamarca.sgi.comando.storage;

import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.cajamarca.sgi.comando.inventory.InventoryEvidenceUrls;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import org.jboss.logging.Logger;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;

/** Persiste una foto con la misma clave y ciclo de vida para Operador y CCC. */
@ApplicationScoped
public class EvidencePhotoStore {
    @Inject StorageService storage;
    @Inject InventoryEvidenceUrls urls;
    @Inject TransactionSynchronizationRegistry transactions;

    public void store(EvidenceObject e, Path file) throws IOException {
        var date = e.receivedAt.atZone(ZoneOffset.UTC);
        e.bucket = storage.evidenceBucket();
        e.objectKey = "evidence/%04d/%02d/%s/%s.%s".formatted(date.getYear(), date.getMonthValue(),
            e.eventId, e.id, ImageSniffer.extension(e.contentType));
        urls.assign(e);
        e.persistAndFlush();
        String bucket = e.bucket, key = e.objectKey;
        transactions.registerInterposedSynchronization(new Synchronization() {
            public void beforeCompletion() {}
            public void afterCompletion(int status) {
                if (status == Status.STATUS_ROLLEDBACK) {
                    try { storage.delete(bucket, key); }
                    catch (RuntimeException ex) { Logger.getLogger(EvidencePhotoStore.class).warnf(ex, "No se pudo retirar la foto %s tras rollback", key); }
                }
            }
        });
        try (var stream = Files.newInputStream(file)) { storage.put(bucket, key, stream, e.sizeBytes, e.contentType); }
        catch (IOException eio) { throw new StorageUnavailableException("No se pudo leer la foto recibida.", eio); }
    }
}
