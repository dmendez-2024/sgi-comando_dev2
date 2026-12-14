package com.cajamarca.sgi.comando.console;

import com.cajamarca.sgi.comando.common.TenantContext;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.time.Instant;
import java.util.*;

/**
 * Consola · Textos prearmados del comentario de revisión. Son un catálogo del país: cualquiera con acceso a la
 * revisión ve las mismas opciones y puede elegir una para gestionar el caso. Viven en la base, no en el navegador.
 * Como máximo {@link #LIMIT} por tipo. El usuario reservado {@link #CATALOG} no es una persona.
 */
@Path("/api/console/quick-phrases")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleQuickPhraseResource {
    /** Dueño de las filas del catálogo compartido. No corresponde a ninguna cuenta. */
    static final String CATALOG = "sgi-catalogo";
    static final int LIMIT = 5;
    /** COM-03: mensajes pregrabados al agente, por tipo de consigna (relevo, patrulla, control de accesos, consigna ad hoc). */
    static final List<String> AGENT_KINDS = List.of("AGENT_RELIEF", "AGENT_PATROL", "AGENT_ACCESS", "AGENT_ADHOC");
    /** Los mensajes al agente son «uno de cuatro»: su catálogo admite 4 por tipo. */
    static final int AGENT_LIMIT = 4;
    static final List<String> REVIEW_KINDS = List.of("CONFIRM", "DISMISS", "PATROL_CONFIRM", "PATROL_DISMISS", "PANIC", "DURESS");
    static final Set<String> KINDS = Set.copyOf(java.util.stream.Stream.concat(REVIEW_KINDS.stream(), AGENT_KINDS.stream()).toList());
    static final int MAX_LENGTH = 300;

    @Inject EntityManager em;
    @Inject TenantContext tenant;

    public record Phrase(UUID id, String kind, String body, int position) {}
    public record AddRequest(String kind, String body) {}

    /** Textos del catálogo del país, agrupados por tipo. Los ve cualquiera con acceso a la revisión. */
    @GET
    @SuppressWarnings("unchecked")
    public Map<String, List<Phrase>> list() {
        List<Object[]> rows = em.createNativeQuery("""
            select id, kind, body, position from console_quick_phrase
            where instance_country_id=:tenant and username=:catalog order by kind, position, created_at
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("catalog", CATALOG).getResultList();
        Map<String, List<Phrase>> out = new LinkedHashMap<>();
        for (String kind : REVIEW_KINDS) out.put(kind, new ArrayList<>());
        for (String kind : AGENT_KINDS) out.put(kind, new ArrayList<>());
        for (Object[] row : rows) {
            out.computeIfAbsent(row[1].toString(), k -> new ArrayList<>())
                .add(new Phrase((UUID) row[0], row[1].toString(), row[2].toString(), ((Number) row[3]).intValue()));
        }
        return out;
    }

    /** Agrega un texto al catálogo del país. Si ya existe (sin distinguir mayúsculas) responde 409. */
    @POST
    @Transactional
    public Phrase add(AddRequest body) {
        String kind = kind(body == null ? null : body.kind());
        String text = text(body == null ? null : body.body());
        if (exists(kind, text)) throw new ClientErrorException("Ese texto ya está guardado.", 409);
        long count = ((Number) em.createNativeQuery("""
            select count(*) from console_quick_phrase where instance_country_id=:tenant and username=:catalog and kind=:kind
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("catalog", CATALOG)
            .setParameter("kind", kind).getSingleResult()).longValue();
        int limit = limit(kind);
        if (count >= limit) throw new ClientErrorException("Máximo " + limit + " textos por tipo: quite uno para guardar otro.", 409);
        UUID id = UUID.randomUUID();
        em.createNativeQuery("""
            insert into console_quick_phrase(id, instance_country_id, username, kind, body, position, created_at)
            values(:id, :tenant, :catalog, :kind, :body, :position, :now)
            """).setParameter("id", id).setParameter("tenant", tenant.instanceCountryId()).setParameter("catalog", CATALOG)
            .setParameter("kind", kind).setParameter("body", text).setParameter("position", (int) count)
            .setParameter("now", Instant.now()).executeUpdate();
        return new Phrase(id, kind, text, (int) count);
    }

    /** Quita un texto del catálogo del país. Deja de estar disponible para quien abre la revisión. */
    @DELETE @Path("/{id}")
    @Transactional
    public void remove(@PathParam("id") UUID id) {
        int removed = em.createNativeQuery("""
            delete from console_quick_phrase where id=:id and instance_country_id=:tenant and username=:catalog
            """).setParameter("id", id).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("catalog", CATALOG).executeUpdate();
        if (removed == 0) throw new NotFoundException("Texto prearmado no encontrado.");
    }

    private boolean exists(String kind, String text) {
        return ((Number) em.createNativeQuery("""
            select count(*) from console_quick_phrase
            where instance_country_id=:tenant and username=:catalog and kind=:kind and lower(body)=lower(:body)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("catalog", CATALOG)
            .setParameter("kind", kind).setParameter("body", text).getSingleResult()).longValue() > 0;
    }

    static int limit(String kind) { return AGENT_KINDS.contains(kind) ? AGENT_LIMIT : LIMIT; }

    private static String kind(String value) {
        String kind = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
        if (!KINDS.contains(kind)) throw new BadRequestException("Tipo de texto prearmado no válido.");
        return kind;
    }

    private static String text(String value) {
        String text = value == null ? "" : value.trim().replaceAll("\\s+", " ");
        if (text.isEmpty()) throw new BadRequestException("Escriba el texto prearmado.");
        if (text.length() > MAX_LENGTH) throw new BadRequestException("El texto prearmado no puede pasar de " + MAX_LENGTH + " caracteres.");
        return text;
    }
}
