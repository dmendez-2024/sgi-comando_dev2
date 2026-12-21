package com.cajamarca.sgi.comando.cjmcon;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import com.cajamarca.sgi.comando.security.IdentTokenVerifier;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Control de acceso de los servicios que SGI Comando da a Cajamarca PATRIÆ (CJM_CON, CR-CJM_CON-0003). Cada servicio es una
 * interconexión de CORE ({@code CJM_CON_SGI_COM_0001_v001} a {@code _0004_v001}). En cada consulta, en este orden:
 * <ol>
 *   <li>Token M2M de IDENT: {@code IdentTokenVerifier.verifyService(token, <referencia del servicio>)} (aud SGI_COM, sin
 *       identity_id, la referencia en groups) y {@code program_code = CJM_CON}. Si falla, {@code 401 INVALID_SERVICE_TOKEN}
 *       con {@code WWW-Authenticate: Bearer}; si IDENT no responde, {@code 503}. No hay token estático alternativo.</li>
 *   <li>Encabezados del ecosistema: {@code X-Correlation-Id}, {@code X-Interconnection-Id} (la interconexión del servicio,
 *       versionada o su referencia) y {@code X-Contract-Version: v1}. Si no, {@code 400} con los encabezados en {@code fields}.</li>
 * </ol>
 * La persona viaja en la ruta (persona_id de RRHH); CJM_CON la toma del token de IDENT de quien usa la app.
 * Toda respuesta lleva {@code X-Correlation-Id}, {@code X-Contract-Version: v1} y {@code Cache-Control: no-store}, y queda
 * en el log ({@code [SGI-CJM-CON]}).
 */
@ApplicationScoped
public class CjmConGuard {
    private static final Logger LOG = Logger.getLogger(CjmConGuard.class);

    static final String CONTRACT_VERSION = "v1";
    private static final Pattern CORRELATION = Pattern.compile("^[A-Za-z0-9._:-]{8,80}$");

    @Inject IdentTokenVerifier ident;
    @ConfigProperty(name = "sgi.cjm-con.enabled", defaultValue = "true") boolean enabled;
    @ConfigProperty(name = "sgi.cjm-con.program-code", defaultValue = "CJM_CON") String programCode;

    /**
     * Ejecuta un servicio con los controles. {@code interconnectionId} es su interconexión versionada; {@code resourceForLog}
     * solo va al log (p. ej. el personaId tal como llegó).
     */
    Response run(String interconnectionId, HttpHeaders headers, String resourceForLog, Supplier<Object> handler) {
        long started = System.nanoTime();
        String received = headers.getHeaderString("X-Correlation-Id");
        String correlation = received != null && CORRELATION.matcher(received.trim()).matches() ? received.trim() : "com-" + UUID.randomUUID();
        String client = null, code = null;
        int status;
        Response response;
        try {
            if (!enabled) throw CjmConException.unavailable("Los servicios para CJM_CON están desactivados en este despliegue de SGI Comando.", 300);
            client = authenticate(headers, scopeRef(interconnectionId)).clientId();
            validateHeaders(headers, interconnectionId);
            Object body = handler.get();
            status = 200;
            response = common(Response.ok(body, MediaType.APPLICATION_JSON_TYPE), correlation).build();
        } catch (CjmConException e) {
            status = e.status;
            code = e.code;
            response = error(e, correlation);
        } catch (RuntimeException e) {
            if (unavailable(e)) {
                status = 503;
                code = "UNAVAILABLE";
                LOG.warnf("[SGI-CJM-CON] %s corr=%s dependencia no disponible: %s", interconnectionId, correlation, rootMessage(e));
                response = error(CjmConException.unavailable("SGI Comando no está disponible en este momento.", 30), correlation);
            } else {
                status = 500;
                code = "INTERNAL_ERROR";
                LOG.errorf(e, "[SGI-CJM-CON] %s corr=%s error inesperado", interconnectionId, correlation);
                response = error(new CjmConException(500, "INTERNAL_ERROR", "Error inesperado de SGI Comando."), correlation);
            }
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        LOG.infof("[SGI-CJM-CON] %s status=%d%s corr=%s client=%s resource=%s ms=%d", interconnectionId, status,
            code == null ? "" : " code=" + code, correlation, client, clean(resourceForLog, 80), ms);
        return response;
    }

    // ---------- 1. token M2M ----------
    /** Referencia estable de CORE (sin la versión): CJM_CON_SGI_COM_0001_v001 → CJM_CON_SGI_COM_0001. */
    static String scopeRef(String interconnectionId) {
        int v = interconnectionId.lastIndexOf("_v");
        return v > 0 ? interconnectionId.substring(0, v) : interconnectionId;
    }

    IdentTokenVerifier.ServiceCaller authenticate(HttpHeaders headers, String scopeRef) {
        String auth = headers.getHeaderString(HttpHeaders.AUTHORIZATION);
        String token = auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7) ? auth.substring(7).trim() : "";
        if (token.isEmpty()) throw unauthorized("Falta el token de servicio de IDENT (Authorization: Bearer).");
        IdentTokenVerifier.ServiceCaller caller;
        try {
            caller = ident.verifyService(token, scopeRef);
        } catch (IdentTokenVerifier.IdentUnavailableException e) {
            throw CjmConException.unavailable("IDENT no está disponible para validar el token de servicio.", 30);
        } catch (IdentTokenVerifier.InvalidTokenException e) {
            throw unauthorized("Token de servicio no válido: " + e.getMessage() + ".");
        }
        if (!programCode.equals(caller.programCode()))
            throw unauthorized("El token de servicio no es del programa " + programCode + " (program_code).");
        return caller;
    }

    private static CjmConException unauthorized(String message) {
        return new CjmConException(401, "INVALID_SERVICE_TOKEN", message);
    }

    // ---------- 2. encabezados ----------
    static void validateHeaders(HttpHeaders headers, String expectedInterconnection) {
        List<ClientApiDto.FieldError> fields = new ArrayList<>();
        List<String> codes = new ArrayList<>();

        String correlation = trim(headers.getHeaderString("X-Correlation-Id"));
        if (correlation == null) reject(fields, codes, "INVALID_HEADER", "X-Correlation-Id", "Es obligatorio.");
        else if (!CORRELATION.matcher(correlation).matches())
            reject(fields, codes, "INVALID_HEADER", "X-Correlation-Id", "Debe tener de 8 a 80 caracteres [A-Za-z0-9._:-].");

        // CORE puede identificar la interconexión por su ID versionado o por su referencia estable.
        String interconnection = trim(headers.getHeaderString("X-Interconnection-Id"));
        if (interconnection == null) reject(fields, codes, "INVALID_HEADER", "X-Interconnection-Id", "Es obligatorio.");
        else if (!InterconnectionIds.matches(interconnection, expectedInterconnection, scopeRef(expectedInterconnection)))
            reject(fields, codes, "UNKNOWN_INTERCONNECTION", "X-Interconnection-Id",
                "Debe ser " + expectedInterconnection + ", la interconexión de este servicio.");

        String version = trim(headers.getHeaderString("X-Contract-Version"));
        if (version == null) reject(fields, codes, "INVALID_HEADER", "X-Contract-Version", "Es obligatorio.");
        else if (!CONTRACT_VERSION.equalsIgnoreCase(version))
            reject(fields, codes, "UNSUPPORTED_CONTRACT_VERSION", "X-Contract-Version", "Solo se admite v1.");

        if (!fields.isEmpty())
            throw new CjmConException(400, codes.getFirst(), "Encabezado no válido: " + fields.getFirst().field() + ".", fields, null);
    }

    private static void reject(List<ClientApiDto.FieldError> fields, List<String> codes, String code, String header, String message) {
        fields.add(new ClientApiDto.FieldError(header, message));
        codes.add(code);
    }

    // ---------- respuestas ----------
    static Response.ResponseBuilder common(Response.ResponseBuilder b, String correlation) {
        return b.header("X-Correlation-Id", correlation).header("X-Contract-Version", CONTRACT_VERSION).header("Cache-Control", "no-store");
    }

    static Response error(CjmConException e, String correlation) {
        Response.ResponseBuilder b = common(Response.status(e.status), correlation).type(MediaType.APPLICATION_JSON_TYPE)
            .entity(new ClientApiDto.ErrorBody(e.code, e.getMessage(), correlation, e.fields.isEmpty() ? null : e.fields));
        if (e.status == 401) b.header("WWW-Authenticate", "Bearer");
        if (e.retryAfterSeconds != null) b.header("Retry-After", String.valueOf(e.retryAfterSeconds));
        return b.build();
    }

    /** Base de datos caída o lenta: 503 con Retry-After en lugar de 500. */
    static boolean unavailable(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause()) {
            if (c instanceof jakarta.persistence.QueryTimeoutException || c instanceof jakarta.persistence.LockTimeoutException) return true;
            if (c instanceof org.hibernate.exception.JDBCConnectionException) return true;
            if (c instanceof SQLException s) {
                String state = s.getSQLState();
                if (state != null && (state.startsWith("08") || state.startsWith("53") || state.startsWith("57"))) return true;
                if (s.getMessage() != null && s.getMessage().toLowerCase(Locale.ROOT).contains("acquisition timeout")) return true;
            }
            if (c.getCause() == c) break;
        }
        return false;
    }

    private static String rootMessage(Throwable e) {
        Throwable c = e;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getClass().getSimpleName() + (c.getMessage() == null ? "" : ": " + c.getMessage());
    }

    private static String trim(String v) {
        if (v == null) return null;
        String s = v.trim();
        return s.isEmpty() ? null : s;
    }

    /** Texto apto para el log: sin saltos de línea y recortado. */
    static String clean(String v, int max) {
        if (v == null) return null;
        String s = v.trim().replaceAll("[\\p{Cntrl}]", "_");
        if (s.isEmpty()) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
