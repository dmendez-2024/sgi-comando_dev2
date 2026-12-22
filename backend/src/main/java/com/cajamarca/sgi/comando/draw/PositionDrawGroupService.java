package com.cajamarca.sgi.comando.draw;

import com.cajamarca.sgi.comando.assignments.PostShiftTemplate;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.ClientEntity;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Configuración de los sorteos de puestos: grupos con nombre de puestos de uno o varios puntos del mismo cliente y Compañía.
 *
 * <p>Un puesto está en un solo grupo aunque el grupo esté inactivo; solo se libera al retirarlo del grupo. Cliente y Compañía
 * salen del punto desde el que se crea y no cambian. Crear, editar o activar no ejecuta nada: el cambio vale para el siguiente
 * turno que aún no empieza (ver {@link PositionDrawService#appliesTo}). Los permisos los valida {@link PositionDrawResource}.
 *
 * <p>Dos puestos son compatibles si comparten un código de turno vigente en algún día de la semana, la misma regla con la que el motor
 * arma los subgrupos. Sin ningún par compatible el sorteo se guarda inactivo pero no se puede activar.
 */
@ApplicationScoped
public class PositionDrawGroupService {
    static final int NAME_MAX = 120, REASON_MIN = 10, REASON_MAX = 500, HISTORY_MAX = 200;

    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject PositionDrawService draws;

    /** Turno vigente del puesto según SIC: Comercial. */
    public record ShiftDto(String code, String name, int dayMask) {}
    /** compatible: comparte turno con otro puesto activo del sorteo. */
    public record PostDto(UUID postId, String code, String name, boolean active, List<ShiftDto> shifts, boolean compatible) {}
    public record PointDto(UUID pointId, String code, String name, String city, boolean current, List<PostDto> posts) {}
    public record GroupDto(UUID id, String name, boolean enabled, Instant enabledAt, UUID clientId, String clientName, UUID companyId, int version,
                           Instant createdAt, String createdBy, Instant updatedAt, String updatedBy, int pointCount, int postCount,
                           int currentPointPostCount, Instant nextDrawShiftAt, boolean compatible, List<PointDto> points) {}
    public record HistoryDto(UUID id, String action, String reason, Integer versionBefore, Integer versionAfter, Boolean enabledBefore, boolean enabledAfter,
                             String nameBefore, String nameAfter, List<String> addedPosts, List<String> removedPosts, int postCount,
                             String changedBy, Instant changedAt) {}
    public record EligiblePostDto(UUID postId, String code, String name, boolean active, UUID groupId, String groupName, Boolean groupEnabled,
                                  List<ShiftDto> shifts) {}
    public record EligiblePointDto(UUID pointId, String code, String name, String city, boolean current, List<EligiblePostDto> posts) {}

    // ---------------------------------------------------------------- consulta

    public DrawEntities.Group require(UUID groupId) {
        DrawEntities.Group g = DrawEntities.Group.find("id=?1 and instanceCountryId=?2", groupId, tenant.instanceCountryId()).firstResult();
        if (g == null) throw new NotFoundException("Sorteo no encontrado");
        return g;
    }

    /** Sorteos, activos o no, con al menos un puesto del punto. */
    public List<GroupDto> forPoint(PointEntity point) {
        UUID ic = tenant.instanceCountryId();
        List<UUID> posts = PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId=?2", ic, point.id).stream().map(p -> p.id).toList();
        if (posts.isEmpty()) return List.of();
        Set<UUID> groupIds = DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and postId in ?2", ic, posts)
            .stream().map(m -> m.groupId).collect(Collectors.toSet());
        if (groupIds.isEmpty()) return List.of();
        return DrawEntities.Group.<DrawEntities.Group>list("instanceCountryId=?1 and companyId=?2 and id in ?3 order by createdAt,id", ic, point.companyId, groupIds)
            .stream().map(g -> dto(g, point.id)).toList();
    }

    /**
     * Sorteos del cliente que se quedaron sin puestos. No son de ningún punto, así que se consultan desde cualquiera del mismo cliente
     * y Compañía: es la forma de ver su historial o de volver a agregarles puestos.
     */
    public List<GroupDto> withoutPosts(PointEntity point) {
        UUID ic = tenant.instanceCountryId();
        ServiceEntity service = ServiceEntity.find("id=?1 and instanceCountryId=?2", point.serviceId, ic).firstResult();
        if (service == null || point.companyId == null) return List.of();
        List<DrawEntities.Group> all = DrawEntities.Group.list("instanceCountryId=?1 and clientId=?2 and companyId=?3 order by createdAt,id", ic, service.clientId, point.companyId);
        if (all.isEmpty()) return List.of();
        Set<UUID> used = DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and groupId in ?2", ic, all.stream().map(g -> g.id).toList())
            .stream().map(m -> m.groupId).collect(Collectors.toSet());
        return all.stream().filter(g -> !used.contains(g.id)).map(g -> dto(g, point.id)).toList();
    }

    public GroupDto dto(DrawEntities.Group g, UUID currentPointId) {
        UUID ic = tenant.instanceCountryId();
        List<UUID> ids = memberIds(ic, g.id);
        List<PostEntity> posts = ids.isEmpty() ? List.of() : PostEntity.list("instanceCountryId=?1 and id in ?2", ic, ids);
        List<PointEntity> points = posts.isEmpty() ? List.of() : PointEntity.list("instanceCountryId=?1 and id in ?2 order by city,name,id", ic,
            posts.stream().map(p -> p.pointId).collect(Collectors.toSet()));
        Map<UUID, List<PostEntity>> byPoint = posts.stream().collect(Collectors.groupingBy(p -> p.pointId));
        Map<UUID, List<ShiftDto>> shifts = shiftsByPost(ic, ids);
        Set<UUID> compatible = compatible(shifts, selectable(ic, g.clientId, g.companyId, ids));
        // Un punto que pasó a otra Compañía después de armar el grupo se muestra sin nombres: puede estar fuera del alcance de quien consulta.
        List<PointDto> members = points.stream().map(pt -> {
            boolean sameCompany = Objects.equals(pt.companyId, g.companyId), active = sameCompany && "ACTIVE".equalsIgnoreCase(pt.status);
            List<PostDto> list = byPoint.get(pt.id).stream().sorted(Comparator.comparing((PostEntity p) -> p.code))
                .map(p -> new PostDto(p.id, sameCompany ? p.code : "—", sameCompany ? p.name : "Puesto de otra Compañía", active && isActive(p),
                    sameCompany ? shifts.getOrDefault(p.id, List.of()) : List.of(), compatible.contains(p.id))).toList();
            return new PointDto(pt.id, sameCompany ? pt.code : "—", sameCompany ? pt.name : "Punto de otra Compañía", sameCompany ? pt.city : "—",
                pt.id.equals(currentPointId), list);
        }).toList();
        ClientEntity client =
            ClientEntity.find("id=?1 and instanceCountryId=?2", g.clientId, ic).firstResult();
        return new GroupDto(g.id, g.name, g.enabled, g.enabledAt, g.clientId, client == null ? null : client.name, g.companyId, g.version,
            g.createdAt, g.createdBy, g.updatedAt, g.updatedBy, points.size(), posts.size(),
            currentPointId == null ? 0 : byPoint.getOrDefault(currentPointId, List.of()).size(), draws.nextDrawShift(g, Instant.now()), !compatible.isEmpty(), members);
    }

    public List<HistoryDto> history(UUID groupId) {
        return DrawEntities.GroupHistory.<DrawEntities.GroupHistory>find("instanceCountryId=?1 and groupId=?2 order by createdAt desc,id",
            tenant.instanceCountryId(), groupId).page(0, HISTORY_MAX).<DrawEntities.GroupHistory>list().stream()
            .map(h -> new HistoryDto(h.id, h.action, h.reason, h.versionBefore, h.versionAfter, h.enabledBefore, h.enabledAfter, h.nameBefore, h.nameAfter,
                lines(h.addedPosts), lines(h.removedPosts), h.postCount, h.changedBy, h.createdAt)).toList();
    }

    /** Puntos activos del mismo cliente y Compañía, con sus puestos y el sorteo que los tiene reservados. */
    public List<EligiblePointDto> eligiblePosts(PointEntity context) {
        UUID ic = tenant.instanceCountryId();
        List<PointEntity> points = clientPoints(ic, clientOf(ic, context), context.companyId);
        if (points.isEmpty()) return List.of();
        Map<UUID, List<PostEntity>> posts = PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId in ?2 order by code,id", ic,
            points.stream().map(p -> p.id).toList()).stream().collect(Collectors.groupingBy(p -> p.pointId));
        Map<UUID, UUID> groupByPost = new HashMap<>();
        List<UUID> postIds = posts.values().stream().flatMap(List::stream).map(p -> p.id).toList();
        if (!postIds.isEmpty()) DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and postId in ?2", ic, postIds)
            .forEach(m -> groupByPost.put(m.postId, m.groupId));
        Map<UUID, List<ShiftDto>> shifts = shiftsByPost(ic, postIds);
        Map<UUID, DrawEntities.Group> groups = groupByPost.isEmpty() ? Map.of() : DrawEntities.Group.<DrawEntities.Group>list(
            "instanceCountryId=?1 and id in ?2", ic, new HashSet<>(groupByPost.values())).stream().collect(Collectors.toMap(g -> g.id, g -> g));
        return points.stream().map(pt -> new EligiblePointDto(pt.id, pt.code, pt.name, pt.city, pt.id.equals(context.id),
            posts.getOrDefault(pt.id, List.of()).stream().map(p -> {
                UUID owner = groupByPost.get(p.id);
                DrawEntities.Group g = owner == null ? null : groups.get(owner);
                return new EligiblePostDto(p.id, p.code, p.name, isActive(p), g == null ? null : g.id, g == null ? null : g.name, g == null ? null : g.enabled,
                    shifts.getOrDefault(p.id, List.of()));
            }).toList())).toList();
    }

    // ---------------------------------------------------------------- cambios

    /** Nace inactivo; sus puestos quedan reservados desde ya. */
    @Transactional
    public GroupDto create(PointEntity context, String name, Collection<UUID> requestedPosts, String actor) {
        UUID ic = tenant.instanceCountryId();
        UUID clientId = clientOf(ic, context);
        String cleanName = name(name);
        Set<UUID> postIds = ids(requestedPosts);
        if (postIds.size() < 2) throw new IllegalArgumentException("Selecciona al menos dos puestos.");
        lockClient(ic, clientId);
        requireSelectable(ic, clientId, context.companyId, postIds);
        requireFree(ic, postIds, null);
        DrawEntities.Group g = new DrawEntities.Group();
        g.instanceCountryId = ic; g.clientId = clientId; g.companyId = context.companyId; g.name = cleanName;
        g.enabled = false; g.version = 1; g.createdBy = actor; g.updatedBy = actor;
        g.persist();
        em.flush();
        addPosts(ic, g.id, postIds);
        audit(g, "CREATED", null, null, null, null, labels(ic, postIds), null, postIds.size(), actor);
        em.flush();
        return dto(g, context.id);
    }

    /**
     * Cambia nombre y puestos. Un sorteo activo no puede quedar con menos de dos puestos en condición de sortearse; uno inactivo sí,
     * porque retirar los puestos es la única forma de liberarlos.
     */
    @Transactional
    public GroupDto update(UUID groupId, Integer expectedVersion, String name, Collection<UUID> requestedPosts, String actor, UUID currentPointId) {
        UUID ic = tenant.instanceCountryId();
        DrawEntities.Group g = lock(groupId, expectedVersion);
        String cleanName = name(name);
        if (requestedPosts == null) throw new IllegalArgumentException("Indica los puestos del sorteo.");
        Set<UUID> wanted = ids(requestedPosts), before = new HashSet<>(memberIds(ic, g.id));
        Set<UUID> added = new TreeSet<>(wanted), removed = new TreeSet<>(before);
        added.removeAll(before); removed.removeAll(wanted);
        String oldName = g.name;
        if (added.isEmpty() && removed.isEmpty() && oldName.equals(cleanName)) return dto(g, currentPointId);
        requireSelectable(ic, g.clientId, g.companyId, added);
        requireFree(ic, added, g.id);
        if (g.enabled && selectable(ic, g.clientId, g.companyId, wanted).size() < 2) throw new IllegalArgumentException(
            "Un sorteo activo necesita al menos dos puestos activos. Desactívalo antes de retirar los demás.");
        if (g.enabled && !(added.isEmpty() && removed.isEmpty())) requireCompatible(ic, g, wanted, "Un sorteo activo no puede quedar así");
        List<String> removedLabels = labels(ic, removed);
        if (!removed.isEmpty()) DrawEntities.GroupPost.delete("instanceCountryId=?1 and groupId=?2 and postId in ?3", ic, g.id, removed);
        addPosts(ic, g.id, added);
        int previous = g.version;
        g.name = cleanName; g.version = previous + 1; g.updatedBy = actor;
        if (!added.isEmpty() || !removed.isEmpty()) g.effectiveAfter = Instant.now();     // vale para el siguiente turno que aún no empieza
        audit(g, "UPDATED", null, previous, g.enabled, oldName, labels(ic, added), removedLabels, wanted.size(), actor);
        em.flush();
        return dto(g, currentPointId);
    }

    /** Desactivar no libera puestos ni deshace resultados; activar vale para el siguiente turno que aún no empieza. */
    @Transactional
    public GroupDto setEnabled(UUID groupId, Integer expectedVersion, boolean enabled, String reason, String actor, UUID currentPointId) {
        UUID ic = tenant.instanceCountryId();
        DrawEntities.Group g = lock(groupId, expectedVersion);
        if (g.enabled == enabled) return dto(g, currentPointId);
        String why = reason == null ? "" : reason.trim();
        if (why.length() < REASON_MIN) throw new IllegalArgumentException(
            "Escribe la justificación de por qué " + (enabled ? "activas" : "desactivas") + " el sorteo (mínimo 10 caracteres).");
        if (why.length() > REASON_MAX) throw new IllegalArgumentException("La justificación admite 500 caracteres.");
        List<UUID> members = memberIds(ic, g.id);
        if (enabled && selectable(ic, g.clientId, g.companyId, members).size() < 2) throw new IllegalArgumentException(
            "Para activar el sorteo se necesitan al menos dos puestos activos del mismo cliente y Compañía.");
        if (enabled) requireCompatible(ic, g, members, "No se puede activar el sorteo");
        int previous = g.version;
        g.enabled = enabled; g.version = previous + 1; g.updatedBy = actor;
        if (enabled) { g.enabledAt = Instant.now(); g.effectiveAfter = g.enabledAt; }
        audit(g, enabled ? "ENABLED" : "DISABLED", why, previous, !enabled, g.name, null, null, members.size(), actor);
        em.flush();
        return dto(g, currentPointId);
    }

    // ---------------------------------------------------------------- reglas

    /** Turnos vigentes por puesto, uno por código. */
    private Map<UUID, List<ShiftDto>> shiftsByPost(UUID ic, Collection<UUID> postIds) {
        if (postIds.isEmpty()) return Map.of();
        return PostShiftTemplate.<PostShiftTemplate>list("instanceCountryId=?1 and postId in ?2 and active=true order by startTime,shiftCode", ic, new HashSet<>(postIds))
            .stream().collect(Collectors.groupingBy(t -> t.postId, Collectors.mapping(t -> new ShiftDto(t.shiftCode, t.shiftName, t.dayMask), Collectors.toList())));
    }

    /** De esos puestos, los que comparten código de turno con otro en al menos un día de la semana. */
    static Set<UUID> compatible(Map<UUID, List<ShiftDto>> shifts, Collection<UUID> postIds) {
        return postIds.stream().filter(a -> postIds.stream().anyMatch(b -> !a.equals(b)
            && shifts.getOrDefault(a, List.of()).stream().anyMatch(x -> shifts.getOrDefault(b, List.of()).stream()
                .anyMatch(y -> x.code().equals(y.code()) && (x.dayMask() & y.dayMask()) != 0)))).collect(Collectors.toSet());
    }

    /** Impide activar un sorteo en el que nadie podría intercambiarse, y dice qué turnos tiene cada puesto. */
    private void requireCompatible(UUID ic, DrawEntities.Group g, Collection<UUID> postIds, String prefix) {
        Set<UUID> usable = selectable(ic, g.clientId, g.companyId, postIds);
        Map<UUID, List<ShiftDto>> shifts = shiftsByPost(ic, usable);
        if (!compatible(shifts, usable).isEmpty()) return;
        String detail = PostEntity.<PostEntity>list("instanceCountryId=?1 and id in ?2 order by code", ic, usable).stream().limit(6)
            .map(p -> p.code + ": " + (shifts.containsKey(p.id) ? shifts.get(p.id).stream().map(s -> s.name() + " (" + s.code() + ")").collect(Collectors.joining(", ")) : "sin turnos"))
            .collect(Collectors.joining("; "));
        throw new IllegalArgumentException(prefix + ": ningún puesto comparte turno con otro, no habría con quién intercambiar. " + detail + (usable.size() > 6 ? "; …" : "."));
    }

    private DrawEntities.Group lock(UUID groupId, Integer expectedVersion) {
        DrawEntities.Group g = require(groupId);
        lockClient(tenant.instanceCountryId(), g.clientId);
        em.refresh(g, LockModeType.PESSIMISTIC_WRITE);
        if (expectedVersion == null) throw new IllegalArgumentException("expectedVersion es obligatorio.");
        if (g.version != expectedVersion) throw conflict("Otra persona cambió este sorteo. Se cargó la versión vigente: revísala y vuelve a guardar.");
        return g;
    }

    /** Un cambio de configuración a la vez por cliente: dos personas no pueden tomar el mismo puesto ni bloquearse entre sí. */
    private void lockClient(UUID ic, UUID clientId) {
        em.createNativeQuery("select count(*) from (select pg_advisory_xact_lock(hashtextextended(cast(:key as text), 0))) x")
            .setParameter("key", "position-draw-client:" + ic + ":" + clientId).getSingleResult();
    }

    private UUID clientOf(UUID ic, PointEntity point) {
        ServiceEntity service = ServiceEntity.find("id=?1 and instanceCountryId=?2", point.serviceId, ic).firstResult();
        if (service == null || point.companyId == null) throw new IllegalArgumentException("El punto no tiene cliente o Compañía asignada.");
        return service.clientId;
    }

    private List<PointEntity> clientPoints(UUID ic, UUID clientId, UUID companyId) {
        List<UUID> services = ServiceEntity.<ServiceEntity>list("instanceCountryId=?1 and clientId=?2", ic, clientId).stream().map(s -> s.id).toList();
        if (services.isEmpty()) return List.of();
        return PointEntity.<PointEntity>list("instanceCountryId=?1 and companyId=?2 and serviceId in ?3 order by city,name,id", ic, companyId, services)
            .stream().filter(p -> "ACTIVE".equalsIgnoreCase(p.status)).toList();
    }

    /** De esos puestos, los activos en puntos activos del cliente y la Compañía. */
    private Set<UUID> selectable(UUID ic, UUID clientId, UUID companyId, Collection<UUID> postIds) {
        if (postIds.isEmpty()) return Set.of();
        List<UUID> points = clientPoints(ic, clientId, companyId).stream().map(p -> p.id).toList();
        if (points.isEmpty()) return Set.of();
        return PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId in ?2 and id in ?3", ic, points, new HashSet<>(postIds)).stream()
            .filter(PositionDrawGroupService::isActive).map(p -> p.id).collect(Collectors.toSet());
    }

    private void requireSelectable(UUID ic, UUID clientId, UUID companyId, Set<UUID> postIds) {
        if (!selectable(ic, clientId, companyId, postIds).containsAll(postIds))
            throw new IllegalArgumentException("Hay puestos que no están activos o no pertenecen a este cliente y Compañía.");
    }

    private void requireFree(UUID ic, Set<UUID> postIds, UUID ownGroup) {
        if (postIds.isEmpty()) return;
        for (DrawEntities.GroupPost m : DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and postId in ?2", ic, postIds)) {
            if (m.groupId.equals(ownGroup)) continue;
            PostEntity post = PostEntity.find("id=?1 and instanceCountryId=?2", m.postId, ic).firstResult();
            DrawEntities.Group owner = DrawEntities.Group.find("id=?1 and instanceCountryId=?2", m.groupId, ic).firstResult();
            throw conflict("El puesto " + (post == null ? "seleccionado" : post.code) + " ya pertenece al sorteo «" + (owner == null ? "" : owner.name) + "».");
        }
    }

    /** El UNIQUE por puesto es la última barrera si algo escribió fuera del bloqueo por cliente. */
    private void addPosts(UUID ic, UUID groupId, Set<UUID> postIds) {
        if (postIds.isEmpty()) return;
        try {
            for (UUID postId : new TreeSet<>(postIds)) {
                DrawEntities.GroupPost m = new DrawEntities.GroupPost();
                m.instanceCountryId = ic; m.groupId = groupId; m.postId = postId; m.persist();
            }
            em.flush();
        } catch (PersistenceException e) {
            for (Throwable t = e; t != null; t = t.getCause())
                if (String.valueOf(t.getMessage()).contains("ux_position_draw_group_post")) throw conflict("Uno de los puestos ya pertenece a otro sorteo.");
            throw e;
        }
    }

    private void audit(DrawEntities.Group g, String action, String reason, Integer versionBefore, Boolean enabledBefore, String nameBefore,
                       List<String> added, List<String> removed, int postCount, String actor) {
        DrawEntities.GroupHistory h = new DrawEntities.GroupHistory();
        h.instanceCountryId = g.instanceCountryId; h.groupId = g.id; h.action = action; h.reason = reason;
        h.versionBefore = versionBefore; h.versionAfter = g.version; h.enabledBefore = enabledBefore; h.enabledAfter = g.enabled;
        h.nameBefore = nameBefore; h.nameAfter = g.name;
        h.addedPosts = added == null || added.isEmpty() ? null : String.join("\n", added);
        h.removedPosts = removed == null || removed.isEmpty() ? null : String.join("\n", removed);
        h.postCount = postCount; h.changedBy = actor; h.persist();
    }

    /** «Punto · CÓDIGO · Nombre», tal como se llamaban al momento del cambio. */
    private List<String> labels(UUID ic, Set<UUID> postIds) {
        if (postIds.isEmpty()) return List.of();
        List<PostEntity> posts = PostEntity.list("instanceCountryId=?1 and id in ?2", ic, postIds);
        if (posts.isEmpty()) return List.of();
        Map<UUID, String> points = PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2", ic,
            posts.stream().map(p -> p.pointId).collect(Collectors.toSet())).stream().collect(Collectors.toMap(p -> p.id, p -> p.name));
        return posts.stream().map(p -> (points.getOrDefault(p.pointId, "Punto") + " · " + p.code + " · " + p.name).replaceAll("\\R", " ")).sorted().toList();
    }

    private static List<UUID> memberIds(UUID ic, UUID groupId) {
        return DrawEntities.GroupPost.<DrawEntities.GroupPost>list("instanceCountryId=?1 and groupId=?2", ic, groupId).stream().map(m -> m.postId).toList();
    }

    private static boolean isActive(PostEntity p) { return "ACTIVE".equalsIgnoreCase(p.commercialStatus); }

    private static List<String> lines(String text) { return text == null || text.isBlank() ? List.of() : List.of(text.split("\n")); }

    static Set<UUID> ids(Collection<UUID> requested) {
        return requested == null ? Set.of() : requested.stream().filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    static String name(String raw) {
        String name = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (name.isEmpty()) throw new IllegalArgumentException("Ingresa un nombre para el sorteo.");
        if (name.length() > NAME_MAX) throw new IllegalArgumentException("El nombre del sorteo admite 120 caracteres.");
        return name;
    }

    private static WebApplicationException conflict(String message) {
        return new WebApplicationException(message, Response.status(Response.Status.CONFLICT).entity(Map.of("message", message)).type(MediaType.APPLICATION_JSON).build());
    }
}
