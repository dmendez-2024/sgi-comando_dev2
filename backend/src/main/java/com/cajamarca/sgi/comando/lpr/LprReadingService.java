package com.cajamarca.sgi.comando.lpr;

import com.cajamarca.sgi.comando.storage.Digests;
import com.cajamarca.sgi.comando.storage.StorageService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Guarda una lectura LPR sin duplicarla. Una lectura se identifica por instancia, remitente (sub de IDENT) y su
 * {@code id}:
 * <ul>
 *   <li>Nueva: sube el cuadro y el recorte de la placa a MinIO y después inserta la fila ({@code STORED}, 201).</li>
 *   <li>Mismo id y mismo contenido: devuelve la ya guardada ({@code DUPLICATE}, 200) sin volver a subir nada.</li>
 *   <li>Mismo id con otro contenido: {@code 409 READING_ID_CONFLICT}; la guardada no cambia.</li>
 * </ul>
 * Las claves de MinIO llevan el inicio de la huella del contenido: un reintento idéntico escribe en las mismas claves
 * y un id reutilizado con otros datos nunca pisa las imágenes guardadas.
 */
@ApplicationScoped
public class LprReadingService {
    public record Sender(String subject, String email) {}
    public record Outcome(UUID id, String readingId, String status, Instant receivedAt) {
        boolean duplicate() { return "DUPLICATE".equals(status); }
    }

    @Inject EntityManager em;
    @Inject StorageService storage;
    @ConfigProperty(name = "sgi.lpr.bucket", defaultValue = "sgi-lpr") String bucket;

    Outcome receive(UUID tenant, Sender sender, LprReading r, String correlationId) {
        Outcome existing = existing(tenant, sender, r);
        if (existing != null) return existing;

        String prefix = "lpr/" + tenant + "/" + Digests.sha256Hex(sender.subject().getBytes(StandardCharsets.UTF_8)).substring(0, 16)
                + "/" + r.readingId() + "/" + r.contentSha256().substring(0, 16);
        String imageKey = prefix + "-frame.jpg", plateKey = prefix + "-plate.jpg";
        storage.put(bucket, imageKey, r.image(), "image/jpeg");
        storage.put(bucket, plateKey, r.plateImage(), "image/jpeg");

        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        int inserted = QuarkusTransaction.requiringNew().call(() -> insert(id, tenant, sender, r, correlationId, now, imageKey, plateKey));
        if (inserted == 1) return new Outcome(id, r.readingId(), "STORED", now);
        // Otra petición con el mismo id ganó la carrera: se responde según lo que ella guardó.
        existing = existing(tenant, sender, r);
        if (existing == null) throw new IllegalStateException("La lectura " + r.readingId() + " no se insertó ni existe");
        return existing;
    }

    private Outcome existing(UUID tenant, Sender sender, LprReading r) {
        List<?> rows = QuarkusTransaction.requiringNew().call(() -> em.createNativeQuery("""
                select id, content_sha256, received_at from lpr_reading
                where instance_country_id = :tenant and sender_subject = :sender and reading_id = :reading
                """).setParameter("tenant", tenant).setParameter("sender", sender.subject())
                .setParameter("reading", r.readingId()).getResultList());
        if (rows.isEmpty()) return null;
        Object[] row = (Object[]) rows.getFirst();
        if (!r.contentSha256().equals(String.valueOf(row[1]).trim()))
            throw new LprException(409, "READING_ID_CONFLICT",
                    "Ya existe una lectura con el id " + r.readingId() + " y otros datos. Una lectura no se modifica: envíe otro id.");
        return new Outcome(UUID.fromString(row[0].toString()), r.readingId(), "DUPLICATE", instant(row[2]));
    }

    private int insert(UUID id, UUID tenant, Sender sender, LprReading r, String correlationId, Instant now,
                       String imageKey, String plateKey) {
        return em.createNativeQuery("""
                insert into lpr_reading (
                    id, instance_country_id, sender_subject, sender_email, reading_id, content_sha256, correlation_id, received_at,
                    license_plate, detected_at, source_created_at, source_updated_at, event_type, object_detection, tracker_id, pod_name,
                    camera_id, camera_label, camera_external_id, camera_group_id, camera_group_external_id, client_id, client_external_id,
                    vehicle_type, car_type, car_color, car_brand, car_model, direction, direction_label,
                    confidence, frame_width, frame_height, bbox_car, bbox_plate, bbox_list, occlusion, occlusion_plate, count_occlusion,
                    image_bucket, image_key, image_sha256, image_bytes, plate_image_key, plate_image_sha256, plate_image_bytes)
                values (
                    :id, :tenant, :sender, :email, :reading, :content, :correlation, :received,
                    :plate, :detected, :created, :updated, :eventType, :objectDetection, :tracker, :pod,
                    :camera, :cameraLabel, :cameraExternal, :cameraGroup, :cameraGroupExternal, :client, :clientExternal,
                    :vehicleType, :carType, :carColor, :carBrand, :carModel, :direction, :directionLabel,
                    :confidence, :frameWidth, :frameHeight, cast(:bboxCar as jsonb), cast(:bboxPlate as jsonb), cast(:bboxList as jsonb),
                    :occlusion, cast(:occlusionPlate as smallint), :countOcclusion,
                    :bucket, :imageKey, :imageSha, :imageBytes, :plateKey, :plateSha, :plateBytes)
                on conflict (instance_country_id, sender_subject, reading_id) do nothing
                """)
                .setParameter("id", id).setParameter("tenant", tenant)
                .setParameter("sender", sender.subject()).setParameter("email", sender.email())
                .setParameter("reading", r.readingId()).setParameter("content", r.contentSha256())
                .setParameter("correlation", correlationId).setParameter("received", ts(now))
                .setParameter("plate", r.licensePlate()).setParameter("detected", ts(r.detectedAt()))
                .setParameter("created", ts(r.sourceCreatedAt())).setParameter("updated", ts(r.sourceUpdatedAt()))
                .setParameter("eventType", r.eventType()).setParameter("objectDetection", r.objectDetection())
                .setParameter("tracker", r.trackerId()).setParameter("pod", r.podName())
                .setParameter("camera", r.cameraId()).setParameter("cameraLabel", r.cameraLabel())
                .setParameter("cameraExternal", r.cameraExternalId()).setParameter("cameraGroup", r.cameraGroupId())
                .setParameter("cameraGroupExternal", r.cameraGroupExternalId())
                .setParameter("client", r.clientId()).setParameter("clientExternal", r.clientExternalId())
                .setParameter("vehicleType", r.vehicleType()).setParameter("carType", r.carType())
                .setParameter("carColor", r.carColor()).setParameter("carBrand", r.carBrand()).setParameter("carModel", r.carModel())
                .setParameter("direction", r.direction()).setParameter("directionLabel", r.directionLabel())
                .setParameter("confidence", r.confidence())
                .setParameter("frameWidth", r.frameWidth()).setParameter("frameHeight", r.frameHeight())
                .setParameter("bboxCar", r.bboxCar()).setParameter("bboxPlate", r.bboxPlate()).setParameter("bboxList", r.bboxList())
                .setParameter("occlusion", r.occlusion()).setParameter("occlusionPlate", r.occlusionPlate())
                .setParameter("countOcclusion", r.countOcclusion())
                .setParameter("bucket", bucket)
                .setParameter("imageKey", imageKey).setParameter("imageSha", r.imageSha256()).setParameter("imageBytes", r.image().length)
                .setParameter("plateKey", plateKey).setParameter("plateSha", r.plateImageSha256()).setParameter("plateBytes", r.plateImage().length)
                .executeUpdate();
    }

    private static Timestamp ts(Instant i) { return i == null ? null : Timestamp.from(i); }

    private static Instant instant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof Timestamp t) return t.toInstant();
        return null;
    }
}
