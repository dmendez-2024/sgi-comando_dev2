package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.security.IdentIdentity;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.*;

@Path("/api/communication/received")
@RolesAllowed({"COORDINADOR_COMPANIA","MONITOR"})
@Produces(MediaType.APPLICATION_JSON)
@Transactional
public class ReceivedPointChats {
    @Inject SecurityIdentity identity;
    @Inject CommunicationConfig config;
    @Inject EntityManager em;
    @Inject CommunicationService service;
    @Inject PointThreads threads;
    public record Item(UUID id, String sender) {}

    private List<CommunicationConversation> owned(UUID conversation) {
        if (!config.enabled()) throw new ServiceUnavailableException();
        var tenant = IdentIdentity.instanceCountryId(identity);
        var persona = IdentIdentity.personaId(identity);
        if (!"SGI_COM".equals(identity.getAttribute(IdentIdentity.PROGRAM)) || tenant == null || persona == null)
            throw new ForbiddenException();
        String sql = """
            select c.id from communication_conversation c
            where c.instance_country_id=:t and c.agent_visible and c.agent_persona_id=:p
              and exists (select 1 from employee_operational_snapshot e where e.instance_country_id=:t
               and e.employee_id=c.employee_id and e.persona_id=:p and e.employment_status='ACTIVE')
            """;
        if (conversation != null) sql += " and c.id=:id";
        var query = em.createNativeQuery(sql + " order by c.last_message_at desc, c.id").setParameter("t",tenant).setParameter("p",persona);
        if (conversation != null) query.setParameter("id",conversation);
        List<?> ids = query.getResultList();
        if (ids.isEmpty()) return List.of();
        return CommunicationConversation.list("id in ?1 order by lastMessageAt desc,id", ids);
    }
    private CommunicationConversation one(UUID id) {
        return owned(id).stream().findFirst().orElseThrow(NotFoundException::new);
    }

    @GET public List<Item> inbox() {
        return owned(null).stream().map(c -> new Item(c.id, c.ownerName != null ? c.ownerName : c.ownerUsername)).toList();
    }
    @GET @Path("/{id}/messages")
    public PointThreads.History history(@PathParam("id") UUID id,@QueryParam("before") UUID before) {
        return threads.history(one(id).id, before, true);
    }
    @POST @Path("/{id}/messages") @Consumes(MediaType.APPLICATION_JSON)
    public PointThreads.Message reply(@PathParam("id") UUID id, @HeaderParam("Idempotency-Key") String key, PointThreads.Send body) {
        if (body == null || !body.valid(key)) throw new BadRequestException("Mensaje o clave inválida.");
        var c = one(id);
        var req = new CommunicationService.ReplyRequest(body.clientRequestId(), body.text(), List.of(), null);
        return PointThreads.Message.of(service.reply(c.instanceCountryId, c.employeeId, identity.getPrincipal().getName(),
                id, req, key, false));
    }
}
