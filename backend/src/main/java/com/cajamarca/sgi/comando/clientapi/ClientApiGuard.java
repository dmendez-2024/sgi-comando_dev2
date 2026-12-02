package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import com.cajamarca.sgi.comando.security.IdentTokenVerifier;
import com.cajamarca.sgi.comando.storage.StorageUnavailableException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Control de acceso de la API del CCC (CR-SGI_COM-0001 §4). Cada servicio es una interconexión de CORE
 * ({@code SGI_CCC_SGI_COM_0001_v001} a {@code _0009_v001}). En cada consulta, en este orden:
 * <ol>
 *   <li>Token M2M de IDENT: {@code IdentTokenVerifier.verifyService(token, <referencia del servicio>)}, por ejemplo
 *       {@code SGI_CCC_SGI_COM_0002} para los puntos, y
 *       {@code program_code = SGI_CCC}. Si falla, {@code 401 INVALID_SERVICE_TOKEN} con {@code WWW-Authenticate: Bearer};
 *       si IDENT no responde, {@code 503}. No hay token estático alternativo (CR §4.1.3).</li>
 *   <li>Encabezados del ecosistema y del usuario ({@code X-Interconnection-Id} = la interconexión del servicio):
 *       {@code 400} con los encabezados rechazados en {@code fields}.</li>
 *   <li>Límite por {@code X-User-Subject}: {@code 429 RATE_LIMITED} con {@code Retry-After}.</li>
 *   <li>Contexto del usuario: {@code 403 INSTANCE_COUNTRY_MISMATCH}, {@code ROLE_NOT_ENABLED} o {@code SCOPE_MISMATCH}.</li>
 * </ol>
 * Toda respuesta lleva {@code X-Correlation-Id}, {@code X-Contract-Version: v1} y {@code Cache-Control: no-store}, y
 * queda en el log ({@code [SGI-CLT-API]}) y en {@code client_api_access}.
 */
@ApplicationScoped
public class ClientApiGuard {
    private static final Logger LOG = Logger.getLogger(ClientApiGuard.class);

    static final String CONTRACT_VERSION = "v1";
    private static final Pattern CORRELATION = Pattern.compile("^[A-Za-z0-9._:-]{8,80}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,189}$");
    private static final Pattern PERSONA = Pattern.compile("^\\d{1,18}$");
    static final Set<String> ROLES = Set.of("PRESIDENCIA", "DIRECTOR_NACIONAL", "DIRECTOR_ZONA", "COORDINADOR_COMPANIA",
        "ASISTENTE_OPERACIONES", "CLIENTE");
    static final Set<String> NATIONAL_ROLES = Set.of("PRESIDENCIA", "DIRECTOR_NACIONAL");
    static final Set<String> SCOPE_TYPES = Set.of("PE", "ZONE", "REGION", "COMPANY", "CLIENT");

    @Inject IdentTokenVerifier ident;
    @Inject TenantContext tenant;
    @Inject ClientRateLimiter limiter;
    @Inject ClientApiAccessLog accessLog;
    @Inject ClientScopeResolver scopes;
    @ConfigProperty(name = "sgi.client-api.enabled", defaultValue = "true") boolean enabled;
    @ConfigProperty(name = "sgi.client-api.program-code", defaultValue = "SGI_CCC") String programCode;

    /** Cuerpo de una interfaz: un DTO del contrato (200) o una Response ya armada. */
    @FunctionalInterface
    interface Handler {
        Object handle(ClientRequest request);
    }

    /** Encabezados ya validados. */
    record UserHeaders(String correlationId, UUID instanceCountryId, String subject, String role, String scopeType, UUID scopeId,
                       String personaId, String email) {}

    /**
     * Ejecuta un servicio con todos los controles. {@code interfaceId} es su interconexión versionada
     * ({@code SGI_CCC_SGI_COM_00nn_v001}): el token debe traer su referencia y {@code X-Interconnection-Id} debe ser ella. {@code pointForLog} y {@code resourceForLog} solo van al registro
     * de consultas (texto tal como llegó; un valor inválido se registra vacío).
     */
    Response run(String interfaceId, HttpHeaders headers, String pointForLog, String resourceForLog, Handler handler) {
        long started = System.nanoTime();
        String received = headers.getHeaderString("X-Correlation-Id");
        String correlation = received != null && CORRELATION.matcher(received.trim()).matches() ? received.trim() : "com-" + UUID.randomUUID();
        UUID t = null;
        String serviceClient = null, code = null;
        UserHeaders user = null;
        Integer count = null;
        int status;
        Response response;
        try {
            t = tenant.instanceCountryId();
            if (!enabled) throw ClientApiException.unavailable("La API para el CCC está desactivada en este despliegue de SGI Comando.", 300);
            IdentTokenVerifier.ServiceCaller caller = authenticate(headers, scopeRef(interfaceId));
            serviceClient = caller.clientId();
            user = userHeaders(headers, interfaceId);
            Integer wait = limiter.acquire(user.subject(), System.currentTimeMillis());
            if (wait != null)
                throw new ClientApiException(429, "RATE_LIMITED", "Límite de consultas por usuario superado.", List.of(), wait);
            ClientScope scope = scope(user, t);
            ClientRequest request = new ClientRequest(interfaceId, correlation, t, caller.clientId(), user.subject(), user.email(),
                user.role(), user.personaId(), scope, Instant.now());
            Object body = handler.handle(request);
            if (body instanceof Response r) {
                status = r.getStatus();
                response = r;
            } else {
                status = 200;
                count = body instanceof ClientApiDto.Paged p ? p.items().size() : 1;
                response = common(Response.ok(body, MediaType.APPLICATION_JSON_TYPE), correlation).build();
            }
        } catch (ClientApiException e) {
            status = e.status;
            code = e.code;
            response = error(e, correlation);
        } catch (RuntimeException e) {
            if (unavailable(e)) {
                status = 503;
                code = "UNAVAILABLE";
                LOG.warnf("[SGI-CLT-API] %s corr=%s dependencia no disponible: %s", interfaceId, correlation, rootMessage(e));
                response = error(ClientApiException.unavailable("SGI Comando no está disponible en este momento.", 30), correlation);
            } else {
                status = 500;
                code = "INTERNAL_ERROR";
                LOG.errorf(e, "[SGI-CLT-API] %s corr=%s error inesperado", interfaceId, correlation);
                response = error(new ClientApiException(500, "INTERNAL_ERROR", "Error inesperado de SGI Comando."), correlation);
            }
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        String subject = user != null ? user.subject() : clean(headers.getHeaderString("X-User-Subject"), 120);
        String role = user != null ? user.role() : clean(headers.getHeaderString("X-User-Role"), 40);
        LOG.infof("[SGI-CLT-API] %s status=%d%s corr=%s client=%s subject=%s role=%s items=%s ms=%d", interfaceId, status,
            code == null ? "" : " code=" + code, correlation, serviceClient, subject, role, count == null ? "-" : count, ms);
        accessLog.record(new ClientApiAccessLog.Entry(t, interfaceId, status, code, correlation, serviceClient, subject,
            user != null ? user.email() : null, role, user != null ? user.personaId() : null, uuidOrNull(pointForLog),
            clean(resourceForLog, 80), count, ms));
        return response;
    }

    // ---------- 1. token M2M ----------
    /** Referencia estable de CORE (sin la versión): SGI_CCC_SGI_COM_0002_v001 → SGI_CCC_SGI_COM_0002. */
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
            throw ClientApiException.unavailable("IDENT no está disponible para validar el token de servicio.", 30);
        } catch (IdentTokenVerifier.InvalidTokenException e) {
            throw unauthorized("Token de servicio no válido: " + e.getMessage() + ".");
        }
        if (!programCode.equals(caller.programCode()))
            throw unauthorized("El token de servicio no es del programa " + programCode + " (program_code).");
        return caller;
    }

    private static ClientApiException unauthorized(String message) {
        return new ClientApiException(401, "INVALID_SERVICE_TOKEN", message);
    }

    // ---------- 2. encabezados ----------
    UserHeaders userHeaders(HttpHeaders headers, String expectedInterconnection) {
        List<ClientApiDto.FieldError> fields = new ArrayList<>();
        List<String> codes = new ArrayList<>();

        String correlation = trim(headers.getHeaderString("X-Correlation-Id"));
        if (correlation == null) reject(fields, codes, "INVALID_HEADER", "X-Correlation-Id", "Es obligatorio.");
        else if (!CORRELATION.matcher(correlation).matches())
            reject(fields, codes, "INVALID_HEADER", "X-Correlation-Id", "Debe tener de 8 a 80 caracteres [A-Za-z0-9._:-].");

        String interconnection = trim(headers.getHeaderString("X-Interconnection-Id"));
        if (interconnection == null) reject(fields, codes, "INVALID_HEADER", "X-Interconnection-Id", "Es obligatorio.");
        else if (!InterconnectionIds.matches(interconnection, expectedInterconnection))
            reject(fields, codes, "UNKNOWN_INTERCONNECTION", "X-Interconnection-Id",
                "Debe ser " + expectedInterconnection + ", la interconexión de este servicio.");

        String version = trim(headers.getHeaderString("X-Contract-Version"));
        if (version == null) reject(fields, codes, "INVALID_HEADER", "X-Contract-Version", "Es obligatorio.");
        else if (!CONTRACT_VERSION.equalsIgnoreCase(version))
            reject(fields, codes, "UNSUPPORTED_CONTRACT_VERSION", "X-Contract-Version", "Solo se admite v1.");

        UUID instance = null;
        String instanceRaw = trim(headers.getHeaderString("X-Instance-Country-Id"));
        if (instanceRaw == null) reject(fields, codes, "INVALID_HEADER", "X-Instance-Country-Id", "Es obligatorio.");
        else instance = uuidOr(instanceRaw, fields, codes, "X-Instance-Country-Id");

        String subject = trim(headers.getHeaderString("X-User-Subject"));
        if (subject == null) reject(fields, codes, "INVALID_HEADER", "X-User-Subject", "Es obligatorio.");
        else if (subject.length() > 120 || !printable(subject))
            reject(fields, codes, "INVALID_HEADER", "X-User-Subject", "Máximo 120 caracteres visibles.");

        String role = upper(headers.getHeaderString("X-User-Role"));
        if (role == null) reject(fields, codes, "INVALID_HEADER", "X-User-Role", "Es obligatorio.");
        else if (!ROLES.contains(role))
            reject(fields, codes, "INVALID_HEADER", "X-User-Role", "Valores permitidos: " + String.join(", ", new java.util.TreeSet<>(ROLES)) + ".");

        String scopeType = upper(headers.getHeaderString("X-User-Scope-Type"));
        if (scopeType == null) reject(fields, codes, "INVALID_HEADER", "X-User-Scope-Type", "Es obligatorio.");
        else if (!SCOPE_TYPES.contains(scopeType))
            reject(fields, codes, "INVALID_HEADER", "X-User-Scope-Type", "Valores permitidos: CLIENT, COMPANY, PE, REGION, ZONE.");

        String scopeIdRaw = trim(headers.getHeaderString("X-User-Scope-Id"));
        UUID scopeId = scopeIdRaw == null ? null : uuidOr(scopeIdRaw, fields, codes, "X-User-Scope-Id");

        String persona = trim(headers.getHeaderString("X-User-Persona-Id"));
        if (persona != null && (persona.length() > 64 || !PERSONA.matcher(persona).matches()))
            reject(fields, codes, "INVALID_HEADER", "X-User-Persona-Id", "Debe ser el persona_id numérico de RRHH.");

        String email = trim(headers.getHeaderString("X-User-Email"));
        if (email != null && (email.length() > 254 || !EMAIL.matcher(email).matches()))
            reject(fields, codes, "INVALID_HEADER", "X-User-Email", "Debe ser un correo válido de máximo 254 caracteres.");

        if (!fields.isEmpty())
            throw new ClientApiException(400, codes.getFirst(), "Encabezado no válido: " + fields.getFirst().field() + ".", fields, null);
        return new UserHeaders(correlation, instance, subject, role, scopeType, scopeId, persona, email);
    }

    private static void reject(List<ClientApiDto.FieldError> fields, List<String> codes, String code, String header, String message) {
        fields.add(new ClientApiDto.FieldError(header, message));
        codes.add(code);
    }

    private static UUID uuidOr(String value, List<ClientApiDto.FieldError> fields, List<String> codes, String header) {
        try { return UUID.fromString(value); }
        catch (IllegalArgumentException e) { reject(fields, codes, "INVALID_HEADER", header, "Debe ser un UUID."); return null; }
    }

    // ---------- 4. contexto del usuario ----------
    ClientScope scope(UserHeaders user, UUID t) {
        if (!t.equals(user.instanceCountryId()))
            throw new ClientApiException(403, "INSTANCE_COUNTRY_MISMATCH",
                "X-Instance-Country-Id no corresponde a la Instancia País de este despliegue de SGI Comando.");
        if ("CLIENTE".equals(user.role()))
            throw new ClientApiException(403, "ROLE_NOT_ENABLED", "El rol CLIENTE se habilita en la fase 2 del CCC.");
        if (!"PE".equals(user.scopeType()))
            throw ClientApiException.scopeMismatch("En la fase 1 el alcance de los roles del CCC es PE (X-User-Scope-Type).");
        if (user.scopeId() != null && !user.scopeId().equals(t))
            throw ClientApiException.scopeMismatch("Con alcance PE, X-User-Scope-Id debe ser la Instancia País.");
        if (NATIONAL_ROLES.contains(user.role())) return ClientScope.country(t);
        if (user.personaId() == null)
            throw ClientApiException.scopeMismatch("El rol " + user.role() + " requiere X-User-Persona-Id: SGI Comando aplica el alcance de la persona.");
        return scopes.forPersona(t, Long.parseLong(user.personaId()));
    }

    // ---------- respuestas ----------
    static Response.ResponseBuilder common(Response.ResponseBuilder b, String correlation) {
        return b.header("X-Correlation-Id", correlation).header("X-Contract-Version", CONTRACT_VERSION).header("Cache-Control", "no-store");
    }

    static Response error(ClientApiException e, String correlation) {
        Response.ResponseBuilder b = common(Response.status(e.status), correlation).type(MediaType.APPLICATION_JSON_TYPE)
            .entity(new ClientApiDto.ErrorBody(e.code, e.getMessage(), correlation, e.fields.isEmpty() ? null : e.fields));
        if (e.status == 401) b.header("WWW-Authenticate", "Bearer");
        if (e.retryAfterSeconds != null) b.header("Retry-After", String.valueOf(e.retryAfterSeconds));
        return b.build();
    }

    /** Base de datos, MinIO o IDENT caídos o lentos: 503 con Retry-After en lugar de 500. */
    static boolean unavailable(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause()) {
            if (c instanceof StorageUnavailableException) return true;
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

    private static String upper(String v) {
        String s = trim(v);
        return s == null ? null : s.toUpperCase(Locale.ROOT);
    }

    private static boolean printable(String v) {
        return v.chars().noneMatch(ch -> ch < 0x20 || ch == 0x7f);
    }

    /** Texto apto para el log y el registro: sin saltos de línea y recortado. */
    static String clean(String v, int max) {
        if (v == null) return null;
        String s = v.trim().replaceAll("[\\p{Cntrl}]", "_");
        if (s.isEmpty()) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static UUID uuidOrNull(String v) {
        if (v == null || v.isBlank()) return null;
        try { return UUID.fromString(v.trim()); } catch (IllegalArgumentException e) { return null; }
    }
}
