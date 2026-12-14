package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.inventory.InventoryEvidenceUrls;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * URL firmadas de evidencias (IF08) y planos (IF09). Comando entrega el archivo por su propia ruta
 * {@code /api/v1/client/media/...}: el bucket y la clave de MinIO nunca salen (contrato, regla 5).
 *
 * <p>La firma es HMAC-SHA256 de {@code tipo|id|vence|usuario}. {@code usuario} es una huella del X-User-Subject (no el
 * sub en claro). La URL es portadora: sirve a quien la tenga hasta que vence (5 minutos para evidencias). La huella
 * deja registrado en {@code client_api_access} de qué usuario era la URL usada.</p>
 *
 * <p>Llave: {@code sgi.client-api.media-key} (variable {@code SGI_CLIENT_API_MEDIA_KEY}, desde OpenBao). Si falta, se
 * genera una al arrancar: sirve con un solo backend y, al reiniciar, las URL ya emitidas dejan de servir. No se deriva
 * de otra llave: {@code sgi.video.token-key} trae un valor por defecto en {@code application.properties} y con él
 * cualquiera que tenga el código podría firmar URL.</p>
 */
@ApplicationScoped
public class ClientMediaSigner {
    private static final Logger LOG = Logger.getLogger(ClientMediaSigner.class);
    static final String EVIDENCE = "evidence", SITE_PLAN = "site-plan", COMMUNICATION_ATTACHMENT = "communication-attachment";
    static final String MEDIA_PATH = "/api/v1/client/media/";
    /** Largo mínimo recomendado de la llave (bytes): el de la salida de HMAC-SHA256. */
    static final int MIN_KEY_BYTES = 32;

    @ConfigProperty(name = "sgi.client-api.media-key") Optional<String> mediaKey;
    @ConfigProperty(name = "sgi.client-api.media-base-url") Optional<String> mediaBaseUrl;
    @Inject InventoryEvidenceUrls evidenceUrls;

    private byte[] key;

    @PostConstruct
    void init() {
        Optional<String> own = mediaKey.filter(v -> !v.isBlank());
        if (own.isPresent()) {
            key = own.get().getBytes(StandardCharsets.UTF_8);
            if (key.length < MIN_KEY_BYTES)
                LOG.warnf("[SGI-CLT-API] sgi.client-api.media-key tiene menos de %d bytes: use una llave aleatoria más larga", MIN_KEY_BYTES);
            return;
        }
        key = new byte[MIN_KEY_BYTES];
        new SecureRandom().nextBytes(key);
        LOG.warn("[SGI-CLT-API] sin sgi.client-api.media-key: la llave de las URL firmadas se generó al arrancar (sirve con un solo backend)");
    }

    /** Base pública de Comando para las URL firmadas; vacía si no está configurada. */
    Optional<String> base() {
        Optional<String> explicit = mediaBaseUrl.map(String::trim).filter(v -> !v.isEmpty());
        Optional<String> base = explicit.isPresent() ? explicit : evidenceUrls.publicBase();
        return base.map(ClientMediaSigner::normalize);
    }

    /** Huella del usuario (24 hex): liga la URL al X-User-Subject sin exponerlo. */
    String userTag(String subject) {
        return HexFormat.of().formatHex(hmac(key, "user|" + (subject == null ? "" : subject)), 0, 12);
    }

    /** URL firmada para el archivo indicado. */
    String url(String kind, UUID id, String subject, Instant expires) {
        String base = base().orElseThrow(() -> ClientApiException.unavailable(
            "Falta la dirección pública de Comando (SGI_CLIENT_API_MEDIA_BASE_URL o SGI_EVIDENCE_PUBLIC_BASE_URL).", 300));
        long exp = expires.getEpochSecond();
        String u = userTag(subject);
        return base + MEDIA_PATH + kind + "/" + id + "?exp=" + exp + "&u=" + u + "&sig=" + signature(kind, id, exp, u);
    }

    /** true si la firma es de Comando para ese archivo y no venció. {@code maxTtl} acota un vencimiento demasiado lejano. */
    boolean valid(String kind, UUID id, String exp, String u, String sig, Duration maxTtl) {
        if (id == null || exp == null || u == null || sig == null || !u.matches("[0-9a-f]{24}")) return false;
        long e;
        try { e = Long.parseLong(exp); } catch (NumberFormatException ex) { return false; }
        long now = Instant.now().getEpochSecond();
        if (now > e || e > now + maxTtl.toSeconds() + 60) return false;
        byte[] expected = signature(kind, id, e, u).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, sig.getBytes(StandardCharsets.US_ASCII));
    }

    private String signature(String kind, UUID id, long exp, String u) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(key, kind + "|" + id + "|" + exp + "|" + u));
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo firmar la URL", e);
        }
    }

    /** https obligatorio, salvo direcciones locales de prueba (localhost / 127.0.0.1). Sin barra final. */
    static String normalize(String base) {
        String b = base.trim().replaceAll("/+$", "");
        URI uri = URI.create(b);
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean local = host.equals("localhost") || host.equals("127.0.0.1");
        if (!"https".equalsIgnoreCase(uri.getScheme()) && !(local && "http".equalsIgnoreCase(uri.getScheme())))
            throw new IllegalStateException("La base pública de las URL firmadas debe ser https");
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null)
            throw new IllegalStateException("Base pública de las URL firmadas inválida");
        return b;
    }
}
