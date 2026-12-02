package com.cajamarca.sgi.comando.communication;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import java.time.Instant;
import java.util.*;

@ApplicationScoped
public class PointThreads {
    public record Send(UUID clientRequestId, String text) {
        public boolean valid(String key) {
            return clientRequestId != null && clientRequestId.toString().equals(key)
                    && text != null && !text.isBlank() && text.length() <= 500;
        }
    }
    public record Message(UUID id, String direction, String text, Instant sentAt) {
        static Message of(CommunicationChatMessage m) { return new Message(m.id, m.direction, m.text, m.sentAt); }
    }
    public record History(List<Message> items, UUID nextBefore) {}

    @Inject EntityManager em;
    @Inject CommunicationService service;

    History history(UUID conversation, UUID before, boolean recipient) {
        String filter = "m.conversation_id=:id" + (recipient ? " and m.visible_to_agent=true" : "");
        var rows = CommunicationResource.page(em, filter, Map.of("id", conversation), before, 51);
        boolean more = rows.size() > 50;
        if (more) rows.removeFirst();
        return new History(rows.stream().map(Message::of).toList(), more ? rows.getFirst().id : null);
    }

    public History ownerHistory(UUID tenant, String owner, UUID employee, UUID before) {
        var c = CommunicationConversation.<CommunicationConversation>find(
                "instanceCountryId=?1 and ownerUsername=?2 and employeeId=?3", tenant, owner, employee).firstResult();
        return c == null ? new History(List.of(), null) : history(c.id, before, false);
    }

    public Message send(UUID tenant, CommunicationSender.Sender sender, UUID company, UUID client, UUID point,
                        String pointName, UUID employee, boolean web, Send body) {
        // El destinatario ya fue validado como responsable del punto (coordinador, supervisor o monitor) en
        // PointChatActions. Ese responsable puede estar contratado en otra compañía (p. ej. el coordinador de una
        // compañía es empleado de otra): se prefiere su ficha en la compañía del punto y, si no la hay, su ficha
        // activa más reciente. La conversación sigue a nombre de la compañía del punto.
        var rows = em.createNativeQuery("""
            select persona_id, full_name, role_code from employee_operational_snapshot
            where instance_country_id=:tenant and employee_id=:employee
              and employment_status='ACTIVE' and persona_id is not null
            order by (company_id=:company) desc, updated_from_source_at desc limit 1
            """).setParameter("tenant",tenant).setParameter("employee",employee).setParameter("company",company).getResultList();
        if (rows.isEmpty()) throw new NotFoundException();
        Object[] e = (Object[]) rows.getFirst();
        var recipient = new CommunicationRecipients.Recipient(employee, ((Number)e[0]).longValue(),
                (String)e[1], (String)e[2], !web, client, point, pointName, null, null, null, null, false, null, null, company);
        var conversation = service.conversation(tenant, company, sender, recipient);
        var req = new CommunicationService.ChatRequest(body.clientRequestId(), body.text(), List.of());
        return Message.of(service.sendResolved(tenant, sender, conversation, req, body.clientRequestId().toString(), recipient, web));
    }
}
