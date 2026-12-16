package com.cajamarca.sgi.comando.lpr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LprReadingParserTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-05T14:35:00Z");
    private static final LprReadingParser.Limits LIMITS =
            new LprReadingParser.Limits(Duration.ofHours(168), Duration.ofMinutes(5), 4096, 1024);
    private static final String JPEG = Base64.getEncoder().encodeToString(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, 4});
    private static final String PNG = Base64.getEncoder().encodeToString(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});

    /** El ejemplo del diccionario de datos LPR, con imágenes JPEG mínimas. */
    static ObjectNode example() throws Exception {
        return (ObjectNode) MAPPER.readTree("""
            {"id":"Qm4xT9IBrumSF-63aZ01","license_plate":"PCX4821","detected":"2026-12-05T14:32:18.412+00:00",
             "created":"2026-12-05T14:32:18.538+00:00","updated":"2026-12-05T14:32:18.601+00:00","event_type":2,
             "object_detection":"vehicle","tracker_id":"51207","pod_name":"safecity-lpr-3-50-3",
             "camera_id":212,"camera_label":"Ingreso Norte 01","camera_external_id":"lpr-ingreso-norte-01","camera_group_id":41,
             "camera_group_external_id":"lpr_norte","client_id":58,"client_external_id":9420,
             "vehicle_type":"car","car_type":"suv","car_color":"grey","car_brand":"hyundai","car_model":"tucson",
             "direction":3,"direction_label":"Ingreso_dir","confidences":0.934,"frame_resolution":{"width":1920,"height":1080},
             "bbox_car":{"points":[[640,402],[512,388]]},"bbox_plate":{"points":[[842,688],[96,44]]},
             "bbox_list":{"car_metadata":{"points":[[598,360],[505,380]],"time_detection":"2026-12-05T14:32:17.980+00:00"},
                          "license_plate":{"points":[[842,688],[96,44]],"time_detection":"2026-12-05T14:32:18.412+00:00"}},
             "occlusion":false,"occlusion_plate":0,"count_oclusion":0,"image_base64":"%s","plate_base64":"%s"}
            """.formatted(JPEG, JPEG));
    }

    private static List<String> rejected(ObjectNode body) {
        LprException e = assertThrows(LprException.class, () -> LprReadingParser.parse(body, NOW, LIMITS));
        assertEquals(400, e.status);
        assertEquals("INVALID_PAYLOAD", e.code);
        return e.fields.stream().map(LprException.FieldError::field).toList();
    }

    @Test
    void readsTheDictionaryExample() throws Exception {
        LprReading r = LprReadingParser.parse(example(), NOW, LIMITS);
        assertEquals("Qm4xT9IBrumSF-63aZ01", r.readingId());
        assertEquals("PCX4821", r.licensePlate());
        assertEquals(Instant.parse("2026-12-05T14:32:18.412Z"), r.detectedAt());
        assertEquals(212L, r.cameraId());
        assertEquals(9420L, r.clientExternalId());
        assertEquals(3, r.direction());
        assertEquals(0, r.confidence().compareTo(new java.math.BigDecimal("0.934")));
        assertEquals(1920, r.frameWidth());
        assertEquals(1080, r.frameHeight());
        assertTrue(r.bboxPlate().contains("842"));
        assertEquals(Boolean.FALSE, r.occlusion());
        assertEquals(8, r.image().length);
        assertEquals(64, r.contentSha256().length());
    }

    @Test
    void contentHashIgnoresKeyOrderButNotValues() throws Exception {
        ObjectNode a = example(), reordered = MAPPER.createObjectNode();
        List<String> names = new java.util.ArrayList<>();
        a.fieldNames().forEachRemaining(names::add);
        java.util.Collections.reverse(names);
        names.forEach(n -> reordered.set(n, a.get(n)));
        String hash = LprReadingParser.parse(a, NOW, LIMITS).contentSha256();
        assertEquals(hash, LprReadingParser.parse(reordered, NOW, LIMITS).contentSha256());
        a.put("car_color", "white");
        assertNotEquals(hash, LprReadingParser.parse(a, NOW, LIMITS).contentSha256());
    }

    @Test
    void emptyDirectionAndOptionalFieldsAreAccepted() throws Exception {
        ObjectNode b = example();
        b.put("direction", "");
        for (String f : List.of("created", "updated", "event_type", "camera_label", "client_id", "car_brand", "bbox_list", "occlusion"))
            b.remove(f);
        LprReading r = LprReadingParser.parse(b, NOW, LIMITS);
        assertNull(r.direction());
        assertNull(r.bboxList());
    }

    @Test
    void lowercasePlateIsNormalized() throws Exception {
        ObjectNode b = example();
        b.put("license_plate", "pcx4821");
        assertEquals("PCX4821", LprReadingParser.parse(b, NOW, LIMITS).licensePlate());
    }

    @Test
    void reportsEveryMissingRequiredField() throws Exception {
        ObjectNode b = example();
        for (String f : List.of("id", "license_plate", "detected", "camera_id", "confidences", "frame_resolution", "bbox_car", "bbox_plate"))
            b.remove(f);
        assertEquals(List.of("id", "license_plate", "detected", "camera_id", "confidences", "frame_resolution", "bbox_car", "bbox_plate"),
                rejected(b));
    }

    @Test
    void rejectsInvalidValues() throws Exception {
        ObjectNode b = example();
        b.put("id", "short");
        b.put("license_plate", "PCX-4821");
        b.put("confidences", 1.2);
        b.put("camera_id", "212");
        b.put("occlusion_plate", 2);
        b.set("bbox_plate", MAPPER.readTree("{\"points\":[[842,688],[0,44]]}"));
        b.set("frame_resolution", MAPPER.readTree("{\"width\":1920}"));
        assertEquals(List.of("id", "license_plate", "camera_id", "confidences", "frame_resolution", "bbox_plate", "occlusion_plate"),
                rejected(b));
    }

    @Test
    void rejectsDatesOutOfWindow() throws Exception {
        ObjectNode future = example();
        future.put("detected", "2026-12-05T14:41:00Z");
        assertEquals(List.of("detected"), rejected(future));
        ObjectNode old = example();
        old.put("detected", "2026-11-27T14:34:00Z");
        assertEquals(List.of("detected"), rejected(old));
        ObjectNode noZone = example();
        noZone.put("detected", "2026-12-05T14:32:18");
        assertEquals(List.of("detected"), rejected(noZone));
    }

    @Test
    void rejectsImagesThatAreNotPlainJpegBase64() throws Exception {
        ObjectNode b = example();
        b.put("image_base64", "data:image/jpeg;base64," + JPEG);
        b.put("plate_base64", PNG);
        assertEquals(List.of("image_base64", "plate_base64"), rejected(b));
        ObjectNode broken = example();
        broken.put("image_base64", "@@no-es-base64@@");
        broken.remove("plate_base64");
        assertEquals(List.of("image_base64", "plate_base64"), rejected(broken));
    }

    @Test
    void oversizedImageIs413() throws Exception {
        ObjectNode b = example();
        b.put("plate_base64", Base64.getEncoder().encodeToString(new byte[2048]));
        LprException e = assertThrows(LprException.class, () -> LprReadingParser.parse(b, NOW, LIMITS));
        assertEquals(413, e.status);
        assertEquals("plate_base64", e.fields.getFirst().field());
    }

    @Test
    void bodyMustBeAnObject() {
        assertThrows(LprException.class, () -> LprReadingParser.parse(MAPPER.createArrayNode(), NOW, LIMITS));
        assertThrows(LprException.class, () -> LprReadingParser.parse(null, NOW, LIMITS));
    }
}
