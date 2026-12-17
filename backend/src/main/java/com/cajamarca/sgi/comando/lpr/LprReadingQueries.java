package com.cajamarca.sgi.comando.lpr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Consultas de lecturas LPR guardadas ({@code lpr_reading}) de la Instancia PE de este SGI Comando. */
@ApplicationScoped
public class LprReadingQueries {
    /** Filtros ya validados. {@code plate} y {@code cameraId} son opcionales. */
    record Filter(UUID tenant, Instant from, Instant to, String plate, Long cameraId, int page, int size) {}

    /** Una lectura tal como se guardó, sin las claves de MinIO. */
    record Row(UUID id, String readingId, String licensePlate, Instant detectedAt, Instant receivedAt,
               Instant sourceCreatedAt, Instant sourceUpdatedAt, Integer eventType, String objectDetection, String trackerId,
               String podName, long cameraId, String cameraLabel, String cameraExternalId, Long cameraGroupId,
               String cameraGroupExternalId, Long clientId, Long clientExternalId, String vehicleType, String carType,
               String carColor, String carBrand, String carModel, Integer direction, String directionLabel,
               BigDecimal confidence, int frameWidth, int frameHeight, JsonNode bboxCar, JsonNode bboxPlate, JsonNode bboxList,
               Boolean occlusion, Integer occlusionPlate, Integer countOcclusion, String senderEmail) {}

    record Page(List<Row> items, long total) {}

    /** Ubicación de una imagen en MinIO. */
    record Image(String bucket, String key) {}

    private static final String COLUMNS = """
            id, reading_id, license_plate, detected_at, received_at, source_created_at, source_updated_at, event_type,
            object_detection, tracker_id, pod_name, camera_id, camera_label, camera_external_id, camera_group_id,
            camera_group_external_id, client_id, client_external_id, vehicle_type, car_type, car_color, car_brand, car_model,
            direction, direction_label, confidence, frame_width, frame_height, cast(bbox_car as text), cast(bbox_plate as text),
            cast(bbox_list as text), occlusion, occlusion_plate, count_occlusion, sender_email""";

    @Inject EntityManager em;
    private final ObjectMapper mapper = new ObjectMapper();

    @Transactional
    Page list(Filter f) {
        StringBuilder where = new StringBuilder(" where instance_country_id = :tenant and detected_at >= :from and detected_at < :to");
        if (f.plate() != null) where.append(" and license_plate = :plate");
        if (f.cameraId() != null) where.append(" and camera_id = :camera");
        Query count = bind(em.createNativeQuery("select count(*) from lpr_reading" + where), f);
        long total = ((Number) count.getSingleResult()).longValue();
        if (total == 0) return new Page(List.of(), 0);
        Query q = bind(em.createNativeQuery("select " + COLUMNS + " from lpr_reading" + where
                + " order by detected_at desc, id desc limit :limit offset :offset"), f)
                .setParameter("limit", f.size()).setParameter("offset", (long) f.page() * f.size());
        List<Row> rows = new ArrayList<>();
        for (Object r : q.getResultList()) rows.add(row((Object[]) r));
        return new Page(rows, total);
    }

    /** Imagen de una lectura de esta Instancia PE; null si no existe. {@code plate}: recorte de la placa. */
    @Transactional
    Image image(UUID tenant, UUID id, boolean plate) {
        List<?> rows = em.createNativeQuery("select image_bucket, " + (plate ? "plate_image_key" : "image_key")
                        + " from lpr_reading where instance_country_id = :tenant and id = :id")
                .setParameter("tenant", tenant).setParameter("id", id).getResultList();
        if (rows.isEmpty()) return null;
        Object[] r = (Object[]) rows.getFirst();
        return new Image(r[0].toString(), r[1].toString());
    }

    private static Query bind(Query q, Filter f) {
        q.setParameter("tenant", f.tenant()).setParameter("from", Timestamp.from(f.from())).setParameter("to", Timestamp.from(f.to()));
        if (f.plate() != null) q.setParameter("plate", f.plate());
        if (f.cameraId() != null) q.setParameter("camera", f.cameraId());
        return q;
    }

    private Row row(Object[] r) {
        int i = 0;
        return new Row(UUID.fromString(r[i++].toString()), str(r[i++]), str(r[i++]), instant(r[i++]), instant(r[i++]),
                instant(r[i++]), instant(r[i++]), integer(r[i++]), str(r[i++]), str(r[i++]),
                str(r[i++]), ((Number) r[i++]).longValue(), str(r[i++]), str(r[i++]), longValue(r[i++]),
                str(r[i++]), longValue(r[i++]), longValue(r[i++]), str(r[i++]), str(r[i++]),
                str(r[i++]), str(r[i++]), str(r[i++]), integer(r[i++]), str(r[i++]),
                decimal(r[i++]), ((Number) r[i++]).intValue(), ((Number) r[i++]).intValue(), json(r[i++]), json(r[i++]), json(r[i++]),
                (Boolean) r[i++], integer(r[i++]), integer(r[i++]), str(r[i]));
    }

    private JsonNode json(Object v) {
        if (v == null) return null;
        try { return mapper.readTree(v.toString()); } catch (Exception e) { return null; }
    }

    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static Integer integer(Object v) { return v == null ? null : ((Number) v).intValue(); }
    private static Long longValue(Object v) { return v == null ? null : ((Number) v).longValue(); }
    private static BigDecimal decimal(Object v) { return v == null ? null : v instanceof BigDecimal b ? b : new BigDecimal(v.toString()); }

    private static Instant instant(Object v) {
        if (v == null) return null;
        if (v instanceof Instant i) return i;
        if (v instanceof OffsetDateTime o) return o.toInstant();
        if (v instanceof Timestamp t) return t.toInstant();
        return Instant.parse(v.toString());
    }

    /** Vista JSON de una lectura para la API: agrupada como el diccionario y con las URL de sus imágenes. */
    static Map<String, Object> view(Row r, String imageUrl, String plateImageUrl) {
        Map<String, Object> camera = new LinkedHashMap<>();
        camera.put("id", r.cameraId());
        camera.put("label", r.cameraLabel());
        camera.put("externalId", r.cameraExternalId());
        camera.put("groupId", r.cameraGroupId());
        camera.put("groupExternalId", r.cameraGroupExternalId());
        Map<String, Object> vehicle = new LinkedHashMap<>();
        vehicle.put("vehicleType", r.vehicleType());
        vehicle.put("carType", r.carType());
        vehicle.put("color", r.carColor());
        vehicle.put("brand", r.carBrand());
        vehicle.put("model", r.carModel());
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("width", r.frameWidth());
        frame.put("height", r.frameHeight());
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("id", r.id());
        v.put("readingId", r.readingId());
        v.put("licensePlate", r.licensePlate());
        v.put("detectedAt", r.detectedAt());
        v.put("receivedAt", r.receivedAt());
        v.put("sourceCreatedAt", r.sourceCreatedAt());
        v.put("sourceUpdatedAt", r.sourceUpdatedAt());
        v.put("eventType", r.eventType());
        v.put("objectDetection", r.objectDetection());
        v.put("trackerId", r.trackerId());
        v.put("podName", r.podName());
        v.put("camera", camera);
        v.put("clientId", r.clientId());
        v.put("clientExternalId", r.clientExternalId());
        v.put("vehicle", vehicle);
        v.put("direction", r.direction());
        v.put("directionLabel", r.directionLabel());
        v.put("confidence", r.confidence());
        v.put("frameResolution", frame);
        v.put("bboxCar", r.bboxCar());
        v.put("bboxPlate", r.bboxPlate());
        v.put("bboxList", r.bboxList());
        v.put("occlusion", r.occlusion());
        v.put("occlusionPlate", r.occlusionPlate());
        v.put("countOcclusion", r.countOcclusion());
        v.put("sentBy", r.senderEmail());
        v.put("imageUrl", imageUrl);
        v.put("plateImageUrl", plateImageUrl);
        return v;
    }
}
