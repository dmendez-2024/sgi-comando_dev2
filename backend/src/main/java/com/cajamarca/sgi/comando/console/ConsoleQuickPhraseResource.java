package com.cajamarca.sgi.comando.console;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.time.Instant;
import java.util.*;

/**
 * Consola · Textos prearmados del comentario de revisión. Cada monitorista guarda los suyos por tipo de decisión
 * (aprobar, descartar, hitos de patrulla, atención de alarma) y los ve solo él, en cualquier equipo: viven en la base,
 * no en el navegador. Como máximo {@link #LIMIT} por tipo.
 */
@Path("/api/console/quick-phrases")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleQuickPhraseResource {
    static final int LIMIT = 5;
    static final Set<String> KINDS = Set.of("CONFIRM", "DISMISS", "PATROL_CONFIRM", "PATROL_DISMISS", "PANIC", "DURESS");
    static final int MAX_LENGTH = 300;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;

    public record Phrase(UUID id, String kind, String body, int position) {}
    public record AddRequest(String kind, String body) {}

    /** Textos del usuario, agrupados por tipo y en el orden en que los guardó. */
    @GET
    @SuppressWarnings("unchecked")
    public Map<String, List<Phrase>> list() {
        List<Object[]> rows = em.createNativeQuery("""
            select id, kind, body, position from console_quick_phrase
            where instance_country_id=:tenant and username=:user order by kind, position, created_at
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("user", scope.username()).getResultList();
        Map<String, List<Phrase>> out = new LinkedHashMap<>();
        for (String kind : List.of("CONFIRM", "DISMISS", "PATROL_CONFIRM", "PATROL_DISMISS", "PANIC", "DURESS")) out.put(kind, new ArrayList<>());
        for (Object[] row : rows) {
            out.computeIfAbsent(row[1].toString(), k -> new ArrayList<>())
                .add(new Phrase((UUID) row[0], row[1].toString(), row[2].toString(), ((Number) row[3]).intValue()));
        }
        return out;
    }

    /** Guarda un texto nuevo al final del tipo. Si ya existe (sin distinguir mayúsculas) responde 409. */
    @POST
    @Transactional
    public Phrase add(AddRequest body) {
        String kind = kind(body == null ? null : body.kind());
        String text = text(body == null ? null : body.body());
        if (exists(kind, text)) throw new ClientErrorException("Ese texto ya está guardado.", 409);
        long count = ((Number) em.createNativeQuery("""
            select count(*) from console_quick_phrase where instance_country_id=:tenant and username=:user and kind=:kind
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("user", scope.username())
            .setParameter("kind", kind).getSingleResult()).longValue();
        if (count >= LIMIT) throw new ClientErrorException("Máximo " + LIMIT + " textos por tipo: quite uno para guardar otro.", 409);
        UUID id = UUID.randomUUID();
        em.createNativeQuery("""
            insert into console_quick_phrase(id, instance_country_id, username, kind, body, position, created_at)
            values(:id, :tenant, :user, :kind, :body, :position, :now)
            """).setParameter("id", id).setParameter("tenant", tenant.instanceCountryId()).setParameter("user", scope.username())
            .setParameter("kind", kind).setParameter("body", text).setParameter("position", (int) count)
            .setParameter("now", Instant.now()).executeUpdate();
        return new Phrase(id, kind, text, (int) count);
    }

    /** Quita un texto del usuario. */
    @DELETE @Path("/{id}")
    @Transactional
    public void remove(@PathParam("id") UUID id) {
        int removed = em.createNativeQuery("""
            delete from console_quick_phrase where id=:id and instance_country_id=:tenant and username=:user
            """).setParameter("id", id).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("user", scope.username()).executeUpdate();
        if (removed == 0) throw new NotFoundException("Texto prearmado no encontrado.");
    }

    private boolean exists(String kind, String text) {
        return ((Number) em.createNativeQuery("""
            select count(*) from console_quick_phrase
            where instance_country_id=:tenant and username=:user and kind=:kind and lower(body)=lower(:body)
            """).setParameter("tenant", tenant.instanceCountryId()).setParameter("user", scope.username())
            .setParameter("kind", kind).setParameter("body", text).getSingleResult()).longValue() > 0;
    }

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
