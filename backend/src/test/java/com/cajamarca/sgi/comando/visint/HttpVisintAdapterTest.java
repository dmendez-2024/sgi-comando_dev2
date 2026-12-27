package com.cajamarca.sgi.comando.visint;

import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class HttpVisintAdapterTest {
    final ObjectMapper m = new ObjectMapper();
    static final UUID EVIDENCE = UUID.fromString("99999999-9999-9999-9999-999999999999");
    static final UUID STD1 = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID STD2 = UUID.fromString("22222222-2222-2222-2222-222222222222");

    static final String PASS = """
        {"requestId":"prueba-007","status":"PASS","quality":{"valid":true,"score":0.8838},"match":{"compatible":true,"score":0.7635},
         "matchedReferenceId":"22222222-2222-2222-2222-222222222222","reasonCode":"OK","processedAt":"2026-09-30T14:49:47.724+00:00",
         "modelVersion":"visint-faces-1/buffalo_l-w600k_r50-v1"}""";
    static final String TIMEOUT = """
        {"requestId":"prueba-006","status":"TIMEOUT","quality":{"valid":false,"score":0.0},"match":{"compatible":false,"score":null},
         "matchedReferenceId":null,"reasonCode":"QUEUE_TIMEOUT","processedAt":"2026-09-29T21:36:48.843+00:00","modelVersion":"visint-faces-1/buffalo_l-w600k_r50-v1"}""";

    static String status(String status) { return "{\"requestId\":\"x\",\"status\":\"" + status + "\",\"matchedReferenceId\":null,\"reasonCode\":null}"; }

    @Test void passPointsToTheMatchedStandardImage() {
        var r = HttpVisintAdapter.parseResult(PASS, m);
        assertEquals("PASS", r.result());
        assertEquals("prueba-007", r.externalId());
        assertEquals(STD2, r.matchedStandardImageId());
        assertEquals("OK", r.reasonCode());
        assertEquals("visint-faces-1/buffalo_l-w600k_r50-v1", r.modelVersion());
        assertEquals(Boolean.TRUE, r.qualityValid());
        assertEquals(0.8838, r.qualityScore());
        assertEquals(Boolean.TRUE, r.matchCompatible());
        assertEquals(0.7635, r.matchScore());
    }

    @Test void scoresAreInformativeAndOptional() {
        // match.score null (p. ej. FAIL_QUALITY) y respuestas sin quality/match: los puntajes quedan en null y el veredicto no cambia.
        var q = HttpVisintAdapter.parseResult("""
            {"requestId":"x","status":"FAIL_QUALITY","quality":{"valid":false,"score":0.4357},"match":{"compatible":false,"score":null},"reasonCode":"BLURRY"}""", m);
        assertEquals("FAIL", q.result());
        assertEquals(Boolean.FALSE, q.qualityValid());
        assertEquals(0.4357, q.qualityScore());
        assertEquals(Boolean.FALSE, q.matchCompatible());
        assertNull(q.matchScore());
        var none = HttpVisintAdapter.parseResult(status("PASS"), m);
        assertEquals("PASS", none.result());
        assertNull(none.qualityValid()); assertNull(none.qualityScore()); assertNull(none.matchCompatible()); assertNull(none.matchScore());
    }

    @Test void timeoutAndProcessingAreRetried() {
        var e = assertThrows(VisintUnavailableException.class, () -> HttpVisintAdapter.parseResult(TIMEOUT, m));
        assertTrue(e.getMessage().contains("QUEUE_TIMEOUT"));
        assertThrows(VisintUnavailableException.class, () -> HttpVisintAdapter.parseResult(status("PROCESSING"), m));
    }

    /** Estados del plan de integración VISINT (lámina 9): FAIL_* es "no cumple"; ERROR_VISINT es un error técnico. */
    @Test void failStatusesAreFailWithTheirReason() {
        for (String s : List.of("FAIL_QUALITY", "FAIL_NO_MATCH", "FAIL_INVALID_IMAGE")) {
            var r = HttpVisintAdapter.parseResult(status(s), m);
            assertEquals("FAIL", r.result(), s);
            assertEquals(s, r.reasonCode(), "sin reasonCode se usa el status");
            assertNull(r.matchedStandardImageId());
        }
        var q = HttpVisintAdapter.parseResult("{\"requestId\":\"x\",\"status\":\"FAIL\",\"match\":{\"compatible\":false},\"reasonCode\":\"NO_MATCH\"}", m);
        assertEquals("FAIL", q.result());
        assertEquals("NO_MATCH", q.reasonCode());
    }

    /** ERROR_VISINT es un error interno de VISINT: se reintenta. Otro ERROR_* sigue siendo falla técnica final. */
    @Test void visintInternalErrorIsRetried() {
        var e = assertThrows(VisintUnavailableException.class, () -> HttpVisintAdapter.parseResult(status("ERROR_VISINT"), m));
        assertTrue(e.getMessage().contains("ERROR_VISINT"), e.getMessage());
        var r = HttpVisintAdapter.parseResult(status("ERROR_MODEL"), m);
        assertEquals("ERROR", r.result());
        assertEquals("ERROR_MODEL", r.reasonCode());
    }

    @Test void invalidResponseIsRetried() {
        assertThrows(VisintUnavailableException.class, () -> HttpVisintAdapter.parseResult("{\"requestId\":\"x\"}", m));
        assertThrows(VisintUnavailableException.class, () -> HttpVisintAdapter.parseResult("no json", m));
    }

    @Test void notConfiguredIsUnavailable() {
        HttpVisintAdapter a = adapter("", new byte[0]);
        a.endpoint = VisintEndpoint.fixed(Optional.empty());
        var e = assertThrows(VisintUnavailableException.class, () -> a.review(request()));
        assertTrue(e.getMessage().contains("no configurado"));
    }

    @Test void storageFailureIsRetriedLikeAnOutage() {
        HttpVisintAdapter a = adapter("http://127.0.0.1:1/v1/evidence/validate", new byte[0]);
        a.storage = new StorageService() { @Override public byte[] read(String bucket, String key) { throw new jakarta.ws.rs.NotFoundException("Archivo no encontrado"); } };
        var e = assertThrows(VisintUnavailableException.class, () -> a.review(request()));
        assertTrue(e.getMessage().contains("foto"));
    }

    /** Llamada real por HTTP contra un VISINT falso local: en image la foto del agente; en referenceImages las fotos estándar. */
    @Test void sendsAgentPhotoAsImageAndStandardsAsReferences() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>(), type = new AtomicReference<>(), body = new AtomicReference<>(), upgrade = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/evidence/validate", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("X-API-Key"));
            upgrade.set(ex.getRequestHeaders().getFirst("Upgrade"));
            type.set(ex.getRequestHeaders().getFirst("Content-Type"));
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            byte[] out = PASS.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.start();
        try {
            HttpVisintAdapter a = adapter("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/evidence/validate", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2});
            var r = a.review(request());
            assertEquals("PASS", r.result());
            assertEquals(STD2, r.matchedStandardImageId());
        } finally { server.stop(0); }
        assertEquals("secreto", auth.get(), "token en X-API-Key, sin esquema");
        assertNull(upgrade.get(), "HTTP/1.1 sin Upgrade: h2c (VISINT real pierde el cuerpo multipart con esa cabecera)");
        assertTrue(type.get().startsWith("multipart/form-data; boundary="));
        String b = body.get();
        for (String f : List.of("requestId", "source", "companyId", "pointId", "postId", "serviceType", "serviceId", "activityId", "evidenceId", "capturedAt", "latitude", "longitude"))
            assertTrue(b.contains("name=\"" + f + "\""), "falta el campo " + f);
        assertTrue(b.contains("\r\n\r\nSGI_COM\r\n"));
        assertTrue(b.contains("\r\n\r\nPATRULLA\r\n"));
        assertTrue(b.contains("name=\"matchThreshold\"\r\n\r\n0.80\r\n"), "matchThreshold con dos decimales");
        assertTrue(b.contains("name=\"evidenceId\"\r\n\r\n" + EVIDENCE + "\r\n"), "evidenceId = foto del agente");
        assertEquals(1, count(b, "name=\"image\""));
        assertTrue(b.contains("name=\"image\"; filename=\"" + EVIDENCE + ".jpg\""), "image = foto del agente");
        assertEquals(2, count(b, "name=\"referenceImages\""));
        assertEquals(2, count(b, "name=\"referenceIds\""));
        assertTrue(b.indexOf("\r\n\r\n" + STD1 + "\r\n") < b.indexOf("\r\n\r\n" + STD2 + "\r\n"), "referenceIds = fotos estándar en orden");
    }

    /** Captura el cuerpo multipart de una llamada real contra un VISINT falso local que responde PASS. */
    String sentBody(HttpVisintAdapter a, VisintPort.ReviewRequest request) throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/evidence/validate", ex -> {
            body.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
            byte[] out = PASS.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.start();
        try {
            a.endpoint = VisintEndpoint.fixed(Optional.of("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/evidence/validate"));
            a.review(request);
        } finally { server.stop(0); }
        return body.get();
    }

    /** Las tareas existentes (fotos estándar) envían domain=site (obligatorio en VISINT POST /v1/validate). */
    @Test void siteValidationIsSentByDefault() throws Exception {
        String b = sentBody(adapter("http://x", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2}), request());
        assertTrue(b.contains("name=\"domain\"\r\n\r\nsite\r\n"), "domain=site");
    }

    /** FACE: la foto del empleado de DHO va como única referencia (referenceId = employeeId), sin leer MinIO para referencias. */
    @Test void faceSendsTheDhoPhotoAsTheOnlyReference() throws Exception {
        UUID employee = UUID.fromString("55555555-5555-5555-5555-555555555555");
        byte[] dhoPhoto = {(byte) 0x89, 'P', 'N', 'G', 9, 9, 9};
        var face = new VisintPort.ReviewRequest(UUID.randomUUID(), 1, UUID.randomUUID(), "POST_CONFIG", employee, UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            new VisintPort.EvidenceRef(EVIDENCE, "b", "k", "a".repeat(64), "image/jpeg", Instant.parse("2026-09-30T15:00:00Z"), -2.19, -79.88),
            List.of(), UUID.randomUUID(), 0.75, ValidationType.FACE, new VisintPort.InlineRef(employee, "image/png", dhoPhoto, "d".repeat(64)));
        String b = sentBody(adapter("http://x", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2}), face);
        assertTrue(b.contains("name=\"domain\"\r\n\r\nface\r\n"), "domain=face");
        assertFalse(b.contains("name=\"validationType\""), "el campo se llama domain, no validationType");
        assertTrue(b.contains("\r\n\r\nRELEVO\r\n"), "serviceType del relevo");
        assertTrue(b.contains("name=\"matchThreshold\"\r\n\r\n0.75\r\n"));
        assertEquals(1, count(b, "name=\"image\""));
        assertEquals(1, count(b, "name=\"referenceImages\""));
        assertTrue(b.contains("name=\"referenceImages\"; filename=\"" + employee + ".png\""), "referencia = foto de DHO en su formato");
        assertTrue(b.contains(new String(dhoPhoto, StandardCharsets.ISO_8859_1)), "bytes de la foto de DHO");
        assertTrue(b.contains("name=\"referenceIds\"\r\n\r\n" + employee + "\r\n"), "referenceIds = employeeId");
    }

    /** El motivo que da VISINT al rechazar la llamada (p. ej. 422) queda en el error para poder diagnosticarlo. */
    @Test void rejectionKeepsVisintReason() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/evidence/validate", ex -> {
            ex.getRequestBody().readAllBytes();
            byte[] out = "{\"detail\":[{\"loc\":[\"body\",\"image\"],\"msg\":\"Field required\"}]}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(422, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.start();
        try {
            HttpVisintAdapter a = adapter("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/evidence/validate", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2});
            var e = assertThrows(VisintUnavailableException.class, () -> a.review(request()));
            assertTrue(e.getMessage().contains("HTTP 422"), e.getMessage());
            assertTrue(e.getMessage().contains("Field required"), e.getMessage());
        } finally { server.stop(0); }
    }

    /** VISINT real: HTTP 500 con {"status":"ERROR_VISINT","reasonCode":"INTERNAL_ERROR"} es un error interno de VISINT: se reintenta en segundo plano. */
    @Test void structuredErrorWithHttp500IsRetried() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/evidence/validate", ex -> {
            ex.getRequestBody().readAllBytes();
            byte[] out = ("{\"requestId\":\"x\",\"status\":\"ERROR_VISINT\",\"quality\":{\"valid\":false,\"score\":0.0},\"match\":{\"compatible\":false,\"score\":null},"
                + "\"matchedReferenceId\":null,\"reasonCode\":\"INTERNAL_ERROR\",\"modelVersion\":\"visint-evidence-1/dinov2-large-v1/quality-1\"}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(500, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.start();
        try {
            HttpVisintAdapter a = adapter("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/evidence/validate", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2});
            var e = assertThrows(VisintUnavailableException.class, () -> a.review(request()));
            assertTrue(e.getMessage().contains("INTERNAL_ERROR"), e.getMessage());
        } finally { server.stop(0); }
    }

    /** VISINT recién reconstruido carga sus modelos y responde 503 con cuerpo (aun con status): se reintenta, no es un veredicto. */
    @Test void warmingUp503WithBodyIsRetried() throws Exception {
        for (String body : List.of(
                "{\"status\":\"ERROR_VISINT\",\"reasonCode\":\"MODEL_LOADING\"}",
                "{\"status\":\"UNAVAILABLE\",\"message\":\"warming up\"}",
                "{\"status\":\"FAIL_NO_MATCH\",\"match\":{\"compatible\":false}}",
                "{\"error\":{\"code\":\"SERVICE_UNAVAILABLE\",\"message\":\"Cargando modelos\"}}")) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/validate", ex -> {
                ex.getRequestBody().readAllBytes();
                byte[] out = body.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Retry-After", "30");
                ex.sendResponseHeaders(503, out.length); ex.getResponseBody().write(out); ex.close();
            });
            server.start();
            try {
                HttpVisintAdapter a = adapter("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/validate", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2});
                var e = assertThrows(VisintUnavailableException.class, () -> a.review(request()), body);
                assertTrue(e.getMessage().contains("HTTP 503"), e.getMessage());
            } finally { server.stop(0); }
        }
    }

    @Test void transientHttpCodesAreRetryable() {
        for (int c : new int[]{500, 502, 503, 504, 429, 408}) assertTrue(HttpVisintAdapter.retryable(c), "HTTP " + c);
        for (int c : new int[]{400, 401, 409, 413, 415, 422}) assertFalse(HttpVisintAdapter.retryable(c), "HTTP " + c);
    }

    /** Si CORE entrega token en la misma respuesta que la URL, va a VISINT ese token (no SGI_VISINT_TOKEN). */
    @Test void usesTokenFromCoreWhenPresent() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/evidence/validate", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("X-API-Key"));
            ex.getRequestBody().readAllBytes();
            byte[] out = PASS.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length); ex.getResponseBody().write(out); ex.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/evidence/validate";
            HttpVisintAdapter a = adapter(url, new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2});
            a.endpoint = new VisintEndpoint() {
                @Override public Resolution resolve(boolean fresh) {
                    return new Resolution("SGI_COM_VISINT_0001_v002", url, "CORE", null, null, "DEVELOPMENT", "398233d2-293a-4709-ac30-b74c4269e22d", "SERVICE_TOKEN", "token-de-core");
                }
            };
            assertEquals("PASS", a.review(request()).result());
        } finally { server.stop(0); }
        assertEquals("token-de-core", auth.get(), "el token de CORE reemplaza a SGI_VISINT_TOKEN");
    }

    @Test void tokenFromCoreFirstThenConfiguredThenNone() {
        assertEquals("de-core", HttpVisintAdapter.credential(" de-core ", Optional.of("configurado")));
        assertEquals("configurado", HttpVisintAdapter.credential(null, Optional.of("configurado")));
        assertEquals("configurado", HttpVisintAdapter.credential("  ", Optional.of("configurado")));
        assertNull(HttpVisintAdapter.credential(null, Optional.empty()));
        assertNull(HttpVisintAdapter.credential(null, Optional.of(" ")));
    }

    @Test void serviceTypePerModule() {
        assertEquals("PATRULLA", HttpVisintAdapter.serviceType("PATROL_CHECKPOINT"));
        assertEquals("CONSIGNA", HttpVisintAdapter.serviceType("CONSIGNMENT_EVIDENCE"));
        assertEquals("BITACORA", HttpVisintAdapter.serviceType("LOGBOOK_FIELD"));
    }

    /** Porte: domain=uniform, frente y perfil, sin referencias ni umbral, y el mismo requestId en cada reintento. */
    @Test void uniformSendsBothPhotosWithoutReferencesOrThreshold() throws Exception {
        UUID review = UUID.randomUUID(), side = UUID.fromString("66666666-6666-6666-6666-666666666666");
        var uniform = new VisintPort.ReviewRequest(review, 3, UUID.randomUUID(), "POST_CONFIG", UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            new VisintPort.EvidenceRef(EVIDENCE, "b", "k", "a".repeat(64), "image/jpeg", Instant.parse("2026-09-30T15:00:00Z"), -2.19, -79.88),
            List.of(), UUID.randomUUID(), 0, ValidationType.UNIFORM, null,
            new VisintPort.EvidenceRef(side, "b", "k2", "b".repeat(64), "image/jpeg", Instant.parse("2026-09-30T15:00:00Z"), -2.19, -79.88));
        String b = sentBody(adapter("http://x", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2}), uniform);
        assertTrue(b.contains("name=\"domain\"\r\n\r\nuniform\r\n"), "domain=uniform");
        assertTrue(b.contains("name=\"requestId\"\r\n\r\n" + review + "\r\n"), "requestId sin número de intento");
        assertEquals(1, count(b, "name=\"image\""));
        assertTrue(b.contains("name=\"sideImage\"; filename=\"" + side + ".jpg\""), "foto de perfil");
        assertFalse(b.contains("name=\"referenceImages\""));
        assertFalse(b.contains("name=\"matchThreshold\""));
    }

    @Test void uniformStatusesAreInterpretedApart() {
        var fail = HttpVisintAdapter.parseUniform("{\"status\":\"FAIL_NON_COMPLIANT\",\"reasonCode\":\"UNIFORM_NON_COMPLIANT\",\"match\":{\"compatible\":false},\"uniform\":{\"indicators\":[{\"label\":\"Calzado\",\"status\":\"FAIL\"}]}}", m);
        assertEquals("FAIL", fail.result());
        assertTrue(fail.detail().contains("Calzado"));
        var review = HttpVisintAdapter.parseUniform("{\"status\":\"REVIEW_REQUIRED\",\"reasonCode\":\"HUMAN_REVIEW_REQUIRED\",\"match\":{\"compatible\":false},\"uniform\":{}}", m);
        assertEquals("FAIL", review.result(), "va a la bandeja del monitorista");
        assertEquals("HUMAN_REVIEW_REQUIRED", review.reasonCode());
        var blurry = HttpVisintAdapter.parseUniform("{\"status\":\"FAIL_QUALITY\",\"reasonCode\":\"SIDE_BLURRY\",\"uniform\":null}", m);
        assertEquals("ERROR", blurry.result(), "foto inservible no es falta del agente");
        assertNull(blurry.detail());
        assertThrows(VisintUnavailableException.class, () -> HttpVisintAdapter.parseUniform("{\"status\":\"PROCESSING\"}", m));
    }

    static int count(String s, String part) { int n = 0, i = 0; while ((i = s.indexOf(part, i)) >= 0) { n++; i += part.length(); } return n; }

    HttpVisintAdapter adapter(String url, byte[] photo) {
        HttpVisintAdapter a = new HttpVisintAdapter();
        a.mapper = m; a.endpoint = VisintEndpoint.fixed(Optional.of(url)); a.token = Optional.of("secreto"); a.authHeader = "X-API-Key"; a.authScheme = Optional.empty(); a.timeoutSeconds = 5; a.uniformTimeoutSeconds = 5;
        a.storage = new StorageService() { @Override public byte[] read(String bucket, String key) { return photo; } };
        return a;
    }

    static VisintPort.ReviewRequest request() {
        return new VisintPort.ReviewRequest(UUID.randomUUID(), 1, UUID.randomUUID(), "PATROL_CHECKPOINT", UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            new VisintPort.EvidenceRef(EVIDENCE, "b", "k", "a".repeat(64), "image/jpeg", Instant.parse("2026-09-30T15:00:00Z"), -2.19, -79.88),
            List.of(new VisintPort.StandardRef(STD1, 1, "s", "std1", "b".repeat(64), "image/jpeg"), new VisintPort.StandardRef(STD2, 2, "s", "std2", "c".repeat(64), "image/png")),
            UUID.randomUUID(), 0.8);
    }
}
