package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.MediaType;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Bandeja única de alertas activas, siempre limitada al alcance del usuario autenticado. */
@Path("/api/notifications")
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
@Produces(MediaType.APPLICATION_JSON)
public class NotificationResource {
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject EntityManager em;
    @Inject SecurityIdentity identity;
    @Inject com.cajamarca.sgi.comando.communication.CommunicationSender sender;
    @Inject com.cajamarca.sgi.comando.communication.ReceivedConversations received;

    public record Item(String id, String type, String destination, String title, String priority, String status,
                       String companyId, String companyName, String clientName, String pointName, String postName,
                       Instant occurredAt) {}
    public record Feed(long total, List<Item> items) {}

    @GET
    public Feed list() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new Feed(0, List.of());
        List<Item> items = activeItems(companies);
        Set<String> readIds = readNotificationIds(items);
        items.removeIf(item -> readIds.contains(item.id()));
        long unread = items.size();
        if (items.size() > 100) items = new ArrayList<>(items.subList(0, 100));
        return new Feed(unread, items);
    }

    /** Casos pendientes: leer la notificación no resuelve el caso operativo. */
    @GET
    @Path("/pending")
    public Feed pending() {
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new Feed(0, List.of());
        List<Item> items = activeItems(companies, true).stream()
            .filter(item -> !Set.of("DRAFT", "FINALIZED", "APPROVED", "DISCARDED", "COMPLETED", "RESOLVED", "CLOSED")
                .contains(item.status().trim().toUpperCase(java.util.Locale.ROOT)))
            .toList();
        return new Feed(items.size(), items);
    }

    @POST
    @Path("/{notificationId}/read")
    @Transactional
    public Response markRead(@PathParam("notificationId") String notificationId) {
        if (notificationId == null || notificationId.isBlank()) throw new BadRequestException("Notificación inválida.");
        UUID tenantId = tenant.instanceCountryId();
        String username = identity.getPrincipal().getName();
        if (isRead(tenantId, username, notificationId)) return Response.noContent().build();

        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty() || activeItems(companies).stream().noneMatch(item -> item.id().equals(notificationId))) {
            throw new NotFoundException("La notificación ya no está activa o no pertenece a tu alcance.");
        }
        em.createNativeQuery("""
            insert into operational_notification_read(instance_country_id,username,notification_id)
            values (:tenant,:username,:notificationId)
            on conflict (instance_country_id,username,notification_id) do nothing
            """)
            .setParameter("tenant", tenantId)
            .setParameter("username", username)
            .setParameter("notificationId", notificationId)
            .executeUpdate();
        return Response.noContent().build();
    }

    private List<Item> activeItems(Set<UUID> companies) {
        return activeItems(companies, false);
    }

    private List<Item> activeItems(Set<UUID> companies, boolean all) {
        List<Item> items = new ArrayList<>();
        items.addAll(panicAlarms(companies, all));
        items.addAll(consoleDrafts(companies, all));
        items.addAll(reports(companies, all));
        items.addAll(consignmentReviews(companies, all));
        items.addAll(activePatrols(companies, all));
        items.addAll(pendingReliefs(companies, all));
        items.addAll(communicationReplies(companies, all));
        items.addAll(communicationReceived(all));
        items.sort(Comparator.comparingInt((Item item) -> priorityRank(item.priority())).reversed()
            .thenComparing(Item::occurredAt, Comparator.reverseOrder()));
        return items;
    }

    private List<Item> panicAlarms(Set<UUID> companies, boolean all) {
        return query("""
          select a.id,a.status,a.triggered_at,p.company_id,co.name,p.client_name,p.name,coalesce(po.name,'—')
          from operator_panic_alarm a
          join point p on p.id=a.point_id and p.instance_country_id=a.instance_country_id
          join post po on po.id=a.post_id and po.instance_country_id=a.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=a.instance_country_id
          where a.instance_country_id=:tenant and p.company_id in (:companies) and a.status<>'RESOLVED'
          order by a.triggered_at desc
          """ + (all ? "" : " limit 100"), companies, row -> item("panic:"+text(row[0]),"PANIC","Consola","Botón de Pánico activado",
            "CRITICAL",text(row[1]),row[3],row[4],row[5],row[6],row[7],row[2]));
    }

    private Set<String> readNotificationIds(List<Item> items) {
        if (items.isEmpty()) return Set.of();
        return new HashSet<>(em.createNativeQuery("""
            select notification_id from operational_notification_read
            where instance_country_id=:tenant and username=:username and notification_id in (:notificationIds)
            """)
            .setParameter("tenant", tenant.instanceCountryId())
            .setParameter("username", identity.getPrincipal().getName())
            .setParameter("notificationIds", items.stream().map(Item::id).toList())
            .getResultList().stream().map(Object::toString).toList());
    }

    private boolean isRead(UUID tenantId, String username, String notificationId) {
        return !em.createNativeQuery("""
            select 1 from operational_notification_read
            where instance_country_id=:tenant and username=:username and notification_id=:notificationId
            """)
            .setParameter("tenant", tenantId)
            .setParameter("username", username)
            .setParameter("notificationId", notificationId)
            .setMaxResults(1).getResultList().isEmpty();
    }

    private List<Item> consoleDrafts(Set<UUID> companies, boolean all) {
        return query("""
          select i.id,i.code,i.payload_json::jsonb ->> 'title',i.payload_json::jsonb ->> 'severity',i.status,i.updated_at,
                 i.company_id,co.name,coalesce(i.payload_json::jsonb ->> 'client',''),coalesce(i.payload_json::jsonb ->> 'point',''),coalesce(i.payload_json::jsonb ->> 'post','')
          from incident_notification i
          left join company co on co.id=i.company_id and co.instance_country_id=i.instance_country_id
          where i.instance_country_id=:tenant and i.company_id in (:companies)
            and i.status not in ('FINALIZED','APPROVED','DISCARDED','COMPLETED','RESOLVED','CLOSED')
          order by i.updated_at desc
          """ + (all ? "" : " limit 100"), companies, row -> item("incident:" + text(row[0]), "CONSOLA", "Consola",
            text(row[2]).isBlank() ? text(row[1]) : text(row[2]), priority(text(row[3])), text(row[4]),
            row[6], row[7], row[8], row[9], row[10], row[5]));
    }

    private List<Item> reports(Set<UUID> companies, boolean all) {
        return query("""
          select r.id,r.title,r.severity,r.status,r.occurred_at,p.company_id,co.name,p.client_name,p.name,coalesce(po.name,'—')
          from operator_operational_report r
          join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
          left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant and p.company_id in (:companies)
            and r.status not in ('FINALIZED','APPROVED','DISCARDED','COMPLETED','RESOLVED','CLOSED')
          order by r.occurred_at desc
          """ + (all ? "" : " limit 100"), companies, row -> item("operator:" + text(row[0]), "NOVEDADES", "Novedades", text(row[1]),
            priority(text(row[2])), text(row[3]), row[5], row[6], row[7], row[8], row[9], row[4]));
    }

    private List<Item> consignmentReviews(Set<UUID> companies, boolean all) {
        return query("""
          select r.id,r.title,r.priority,r.status,r.submitted_at,p.company_id,co.name,p.client_name,p.name,coalesce(po.name,'—')
          from operator_consignment_review_request r
          join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
          left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant and p.company_id in (:companies)
            and r.status not in ('APPROVED','DISCARDED','COMPLETED','RESOLVED','FINALIZED','CLOSED')
          order by r.submitted_at desc
          """ + (all ? "" : " limit 100"), companies, row -> item("opr-review-" + text(row[0]), "CONSIGNAS", "Consignas", text(row[1]),
            priority(text(row[2])), text(row[3]), row[5], row[6], row[7], row[8], row[9], row[4]));
    }

    private List<Item> activePatrols(Set<UUID> companies, boolean all) {
        return query("""
          select e.id,coalesce(d.name,'Patrulla en ejecución'),e.started_at,p.company_id,co.name,p.client_name,p.name,coalesce(po.name,'—')
          from patrol_execution e
          join patrol_plan plan on plan.id=e.patrol_plan_id and plan.instance_country_id=e.instance_country_id
          left join patrol_definition d on d.id=plan.patrol_definition_id and d.instance_country_id=e.instance_country_id
          join post po on po.id=plan.post_id and po.instance_country_id=e.instance_country_id
          join point p on p.id=po.point_id and p.instance_country_id=e.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=e.instance_country_id
          where e.instance_country_id=:tenant and p.company_id in (:companies) and e.finished_at is null
          order by e.started_at desc
          """ + (all ? "" : " limit 100"), companies, row -> item("patrol:" + text(row[0]), "PATRULLAS", "Consignas", text(row[1]),
            "MEDIUM", "IN_PROGRESS", row[3], row[4], row[5], row[6], row[7], row[2]));
    }

    private List<Item> pendingReliefs(Set<UUID> companies, boolean all) {
        return query("""
          select r.id,r.status,r.planned_at,p.company_id,co.name,p.client_name,p.name,coalesce(po.name,'—')
          from relief_event r
          join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          join point p on p.id=po.point_id and p.instance_country_id=r.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant and p.company_id in (:companies) and r.executed_at is null
            and r.status not in ('FINALIZED','APPROVED','DISCARDED','COMPLETED','RESOLVED','CLOSED')
          order by r.planned_at desc nulls last
          """ + (all ? "" : " limit 100"), companies, row -> item("relief:" + text(row[0]), "RELEVOS", "Consignas", "Relevo pendiente",
            isPast(row[2]) ? "HIGH" : "MEDIUM", text(row[1]), row[3], row[4], row[5], row[6], row[7], row[2]));
    }

    /** Comunicación: una alerta por conversación propia con respuestas sin leer (solo el dueño la ve). */
    @SuppressWarnings("unchecked")
    private List<Item> communicationReplies(Set<UUID> companies, boolean all) {
        if (identity == null || identity.isAnonymous()) return List.of();
        List<Object[]> rows = em.createNativeQuery("""
          select c.id,c.agent_name,c.owner_unread,c.last_message_at,c.company_id,co.name,cl.name,c.point_name,coalesce(c.post_name,c.coordination_post_name,'—'),c.agent_role
          from communication_conversation c
          left join company co on co.id=c.company_id and co.instance_country_id=c.instance_country_id
          left join client cl on cl.id=c.client_id and cl.instance_country_id=c.instance_country_id
          where c.instance_country_id=:tenant and c.company_id in (:companies) and c.owner_username=:owner and c.owner_unread>0
          order by c.last_message_at desc nulls last
          """ + (all ? "" : " limit 100")).setParameter("tenant", tenant.instanceCountryId()).setParameter("companies", companies)
            .setParameter("owner", identity.getPrincipal().getName()).getResultList();
        return rows.stream().map(row -> item("communication:" + text(row[0]), "COMUNICACION_RESPUESTA", "Comunicación",
            "Respuesta de " + com.cajamarca.sgi.comando.communication.CommunicationNames.display((String) row[1], (String) row[9], text(row[1]))
                + (((Number) row[2]).intValue() > 1 ? " (" + row[2] + ")" : ""), "MEDIUM", "UNREAD",
            row[4], row[5], row[6], row[7], row[8], row[3])).toList();
    }

    /**
     * Comunicación: una alerta por conversación recibida con mensajes sin leer y otra para la sala Cajamarca (solo el
     * destinatario la ve). Sin compañía: la conversación recibida puede ser de una compañía fuera del alcance del usuario.
     */
    @SuppressWarnings("unchecked")
    private List<Item> communicationReceived(boolean all) {
        if (identity == null || identity.isAnonymous() || sender == null || received == null) return List.of();
        List<UUID> mine = received.employees(tenant.instanceCountryId(), sender.current().personaId());
        if (mine.isEmpty()) return List.of();
        List<Object[]> rows = em.createNativeQuery("""
          select x.id,x.name,x.role,x.username,x.unread,x.last_at,x.room from (
            select c.id,c.owner_name name,c.owner_role role,c.owner_username username,
                   (select count(*) from communication_chat_message u where u.conversation_id=c.id and u.visible_to_agent
                      and u.direction='OUT' and u.status in ('PENDING','SENT','DELIVERED')) unread,
                   (select max(u.sent_at) from communication_chat_message u where u.conversation_id=c.id and u.visible_to_agent) last_at,false room
            from communication_conversation c
            where c.instance_country_id=:tenant and c.agent_visible and c.employee_id in (:mine) and c.owner_username<>:owner
            union all
            select m.room_id,r.name,null,null,count(*),max(m.sent_at),true
            from communication_chat_message m join communication_room r on r.id=m.room_id
            where m.instance_country_id=:tenant and m.employee_id in (:mine) and m.status in ('PENDING','SENT','DELIVERED')
            group by m.room_id,r.name
          ) x where x.unread>0 order by x.last_at desc nulls last
          """ + (all ? "" : " limit 100")).setParameter("tenant", tenant.instanceCountryId()).setParameter("mine", mine)
            .setParameter("owner", identity.getPrincipal().getName()).getResultList();
        return rows.stream().map(row -> {
            boolean room = Boolean.TRUE.equals(row[6]);
            String from = room ? text(row[1]) : com.cajamarca.sgi.comando.communication.CommunicationNames.display((String) row[1], (String) row[2], (String) row[3]);
            int unread = ((Number) row[4]).intValue();
            return item("communication:" + text(row[0]), "COMUNICACION_RECIBIDO", "Comunicación",
                "Mensaje de " + from + (unread > 1 ? " (" + unread + ")" : ""), "MEDIUM", "UNREAD",
                null, null, null, null, null, row[5]);
        }).toList();
    }

    @FunctionalInterface private interface RowMapper { Item map(Object[] row); }
    @SuppressWarnings("unchecked")
    private List<Item> query(String sql, Set<UUID> companies, RowMapper mapper) {
        List<Object[]> rows = em.createNativeQuery(sql).setParameter("tenant", tenant.instanceCountryId())
            .setParameter("companies", companies).getResultList();
        return rows.stream().map(mapper::map).toList();
    }
    private static Item item(String id, String type, String destination, String title, String priority, String status,
                             Object companyId, Object companyName, Object clientName, Object pointName, Object postName, Object occurredAt) {
        return new Item(id, type, destination, title, priority, status, text(companyId), text(companyName), text(clientName),
            text(pointName), text(postName), timestamp(occurredAt));
    }
    private static int priorityRank(String value) { return switch (value) { case "CRITICAL" -> 4; case "HIGH" -> 3; case "MEDIUM" -> 2; default -> 1; }; }
    private static String priority(String value) { return switch (value == null ? "" : value.toUpperCase()) { case "CRÍTICA", "CRITICA", "CRITICAL" -> "CRITICAL"; case "ALTA", "HIGH" -> "HIGH"; default -> "MEDIUM"; }; }
    private static boolean isPast(Object value) { return value != null && timestamp(value).isBefore(Instant.now()); }
    private static Instant timestamp(Object value) {
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime offsetDateTime) return offsetDateTime.toInstant();
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        return value == null ? Instant.now() : Instant.parse(value.toString());
    }
    private static String text(Object value) { return value == null ? "" : value.toString(); }
}
