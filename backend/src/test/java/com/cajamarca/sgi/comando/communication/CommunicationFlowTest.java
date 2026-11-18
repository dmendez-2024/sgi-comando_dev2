package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operator.OperatorContext;
import com.cajamarca.sgi.comando.socket.SocketConfig;
import com.cajamarca.sgi.comando.socket.SocketPresence;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.annotation.security.PermitAll;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Flujo de Comunicación con Postgres real y un gateway REST local: envío bidireccional y unidireccional, anonimato,
 * respuesta solo en turno, lecturas, recibos, despacho al socket y ACK. Destinatarios y turno simulados.
 */
@QuarkusTest
@TestProfile(CommunicationFlowTest.Profile.class)
class CommunicationFlowTest {
    public static class Profile implements QuarkusTestProfile {
        public Map<String, String> getConfigOverrides() {
            return Map.of("sgi.socket.enabled", "true", "sgi.socket.url", "http://localhost:8081/test-com-socket",
                "sgi.socket.dispatch-every", "1h", "sgi.socket.presence-enabled", "false",
                "sgi.socket.ack.token", "ack-com", "sgi.socket.ack.allowed-ips", "127.0.0.1/32,::1/128",
                "sgi.communication.enabled", "true", "sgi.communication.dispatch-every", "off", "sgi.smc.enabled", "false");
        }
    }

    @Path("/test-com-socket") @PermitAll @Produces(MediaType.APPLICATION_JSON)
    public static class FakeGateway {
        public static final List<JsonNode> received = new CopyOnWriteArrayList<>();
        @POST @Path("/api/v1/publish") @Consumes(MediaType.APPLICATION_JSON)
        public Response publish(JsonNode body) {
            received.add(body);
            return Response.status(202).entity(Map.of("id", body.path("id").asText(), "channel", body.path("channel").asText(), "localRecipients", 1)).build();
        }
    }

    @Inject EntityManager em;
    @Inject CommunicationConfig config;
    @Inject CommunicationAttachments attachments;
    @Inject CommunicationReceipts receipts;
    @Inject CommunicationDispatcher dispatcher;
    @Inject SocketConfig socket;
    @Inject SocketPresence presence;
    @Inject ObjectMapper mapper;

    final UUID tenant = UUID.randomUUID(), company = UUID.randomUUID(), agent = UUID.randomUUID(), noApp = UUID.randomUUID();
    final long persona = 900_000_000L + new Random().nextInt(1_000_000);
    final CommunicationSender.Sender owner = new CommunicationSender.Sender("ruben@" + UUID.randomUUID() + ".ec", 77L, "Rubén Espinoza", "Presidente");
    boolean agentOnShift = true;

    @Test void bidireccionalUnidireccionalRespuestaYLectura() throws Exception {
        CommunicationService service = service();
        // Bidireccional a dos destinatarios: uno sin app.
        UUID twoWay = UUID.randomUUID();
        var sent = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(twoWay, company, "AGENTS", null,
            List.of(agent, noApp), "TWO_WAY", "Mantener el monitoreo en el punto", List.of()), twoWay.toString()));
        assertEquals(2, sent.recipientsTotal());
        assertEquals(1, sent.unreachable().size());
        assertEquals("NO_PERSONA_LINK", sent.unreachable().getFirst().reason());
        var again = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(twoWay, company, "AGENTS", null,
            List.of(agent, noApp), "TWO_WAY", "Mantener el monitoreo en el punto", List.of()), twoWay.toString()));
        assertEquals(sent.messageId(), again.messageId(), "Reintento idempotente");
        UUID conversation = sent.conversations().stream().filter(c -> c.employeeId().equals(agent)).findFirst().orElseThrow().conversationId();

        // Unidireccional (anónimo) al mismo agente: misma conversación del lado de Comando, sala Cajamarca del lado del agente.
        UUID oneWay = UUID.randomUUID();
        var anon = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(oneWay, company, "ALL", null, null,
            "ONE_WAY", "Recordar la ronda de supervisión", List.of()), oneWay.toString()));
        assertEquals(conversation, anon.conversations().stream().filter(c -> c.employeeId().equals(agent)).findFirst().orElseThrow().conversationId());
        CommunicationChatMessage anonRow = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>find("messageId=?1 and employeeId=?2", anon.messageId(), agent).firstResult());
        assertFalse(anonRow.visibleToAgent);
        CommunicationRoom room = tx(() -> CommunicationRoom.<CommunicationRoom>find("instanceCountryId=?1 and code=?2", tenant, CommunicationRooms.BROADCAST_CODE).firstResult());
        assertEquals(room.id, anonRow.roomId);
        assertEquals(0, room.sortOrder, "Cajamarca va primero");

        // SGI Operador: salas, sincronización e historial sin datos del remitente en lo anónimo.
        OperatorCommunicationResource operator = operator(service);
        var rooms = tx(operator::conversations);
        assertEquals(CommunicationPayloads.BROADCAST, rooms.getFirst().type());
        assertEquals("Cajamarca", rooms.getFirst().title());
        assertFalse(rooms.getFirst().canReply());
        var direct = rooms.stream().filter(r -> r.id().equals(conversation)).findFirst().orElseThrow();
        assertEquals("Rubén Espinoza • Presidente", direct.title());
        assertTrue(direct.canReply());
        assertEquals("Mantener el monitoreo en el punto", direct.lastMessageText(), "La conversación no muestra el anónimo");

        var sync = tx(() -> operator.sync(null));
        JsonNode anonPayload = sync.messages().stream().map(m -> mapper.valueToTree(m)).map(JsonNode.class::cast)
            .filter(n -> "BROADCAST".equals(n.path("type").asText())).findFirst().orElseThrow();
        assertFalse(anonPayload.has("conversationId"));
        assertEquals("Cajamarca", anonPayload.path("from").asText());
        String anonJson = mapper.writeValueAsString(anonPayload);
        assertFalse(anonJson.contains("Rubén") || anonJson.contains(owner.username()) || anonJson.contains("Presidente"), anonJson);
        var history = tx(() -> operator.messages(conversation, null, null));
        assertEquals(1, history.items().size(), "El 1 a 1 del agente no incluye el anónimo");
        assertEquals(1, tx(() -> operator.messages(room.id, null, null)).items().size());

        // Respuesta: fuera de turno no; en sala Cajamarca no; en turno sí e idempotente.
        UUID clientMessage = UUID.randomUUID();
        agentOnShift = false;
        assertEquals(409, assertThrows(WebApplicationException.class, () -> tx(() -> operator.reply(conversation,
            new CommunicationService.ReplyRequest(clientMessage, "Recibido", List.of(), null), clientMessage.toString()))).getResponse().getStatus());
        agentOnShift = true;
        assertEquals(409, assertThrows(WebApplicationException.class, () -> tx(() -> operator.reply(room.id,
            new CommunicationService.ReplyRequest(clientMessage, "Recibido", List.of(), null), clientMessage.toString()))).getResponse().getStatus());
        assertEquals(201, tx(() -> operator.reply(conversation, new CommunicationService.ReplyRequest(clientMessage, "Recibido, en ejecución.",
            List.of(), null), clientMessage.toString())).getStatus());
        assertEquals(200, tx(() -> operator.reply(conversation, new CommunicationService.ReplyRequest(clientMessage, "Recibido, en ejecución.",
            List.of(), null), clientMessage.toString())).getStatus());

        // Web: KPIs, lista, historial con etiquetas, cambios y lectura.
        CommunicationResource web = web(service);
        var summary = tx(() -> web.summary(company, null, null, null, null, null));
        assertEquals(5, summary.total(), "4 salientes (2 bidireccionales + 2 anónimos) y 1 respuesta");
        assertEquals(4, summary.sent());
        assertEquals(1, summary.newReplies());
        var page = tx(() -> web.conversations(company, null, null, null, null, null, null, null, null));
        assertEquals(2, page.items().size());
        assertEquals(1, page.items().stream().filter(i -> i.conversationId().equals(conversation)).findFirst().orElseThrow().unreadReplies());
        var chat = tx(() -> web.messages(conversation, null, null));
        assertEquals(List.of("BIDIRECCIONAL", "ANONIMO"), chat.items().stream().filter(i -> "OUT".equals(i.direction())).map(CommunicationResource.ChatItem::tag).toList());
        assertEquals("Rubén Espinoza", chat.items().getFirst().authorName());
        var changes = tx(() -> web.changes(null));
        assertEquals(1, changes.newReplies());
        var none = tx(() -> web.changes(Long.parseLong(changes.cursor())));
        assertTrue(none.conversationIds().isEmpty());
        var read = tx(() -> web.read(conversation, null));
        assertEquals(1, read.marked());
        assertEquals(0, read.unreadReplies());
        assertFalse(tx(() -> web.changes(Long.parseLong(changes.cursor()))).conversationIds().isEmpty(), "La lectura cambia el cursor");
        var other = new CommunicationSender.Sender("otro@" + UUID.randomUUID() + ".ec", null, "Otro", null);
        assertThrows(NotFoundException.class, () -> tx(() -> web(service, other).messages(conversation, null, null)), "Lo ajeno es 404");

        // Recibos de la app: READ del bidireccional baja los no leídos del agente; id ajeno se ignora.
        CommunicationChatMessage twoWayRow = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>find("messageId=?1 and employeeId=?2", sent.messageId(), agent).firstResult());
        var applied = tx(() -> operator.receipts(new OperatorCommunicationResource.ReceiptBatch(List.of(
            new OperatorCommunicationResource.ReceiptItem(twoWayRow.id, "READ"), new OperatorCommunicationResource.ReceiptItem(UUID.randomUUID(), "READ")))));
        assertEquals(1, applied.applied());
        assertEquals("READ", tx(() -> CommunicationChatMessage.<CommunicationChatMessage>findById(twoWayRow.id)).status);
        assertEquals(0, tx(() -> CommunicationConversation.<CommunicationConversation>findById(conversation)).agentUnread);
    }

    @Test void despachoAlSocketYAckDelGateway() {
        CommunicationService service = service();
        UUID oneWay = UUID.randomUUID();
        var anon = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(oneWay, company, "AGENTS", null, List.of(agent),
            "ONE_WAY", "Aviso general", List.of()), oneWay.toString()));
        CommunicationChatMessage row = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>find("messageId=?1", anon.messageId()).firstResult());
        FakeGateway.received.clear();
        // Despachar hasta llegar a esta fila (puede haber filas de otras pruebas en la cola).
        for (int i = 0; i < 50 && "PENDING".equals(tx(() -> CommunicationChatMessage.<CommunicationChatMessage>findById(row.id)).status); i++)
            tx(dispatcher::deliverOne);
        CommunicationChatMessage after = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>findById(row.id));
        assertEquals("SENT", after.status);
        JsonNode published = FakeGateway.received.stream().filter(n -> n.path("id").asText().equals(row.id.toString())).findFirst().orElseThrow();
        assertEquals("com.mensaje", published.path("event").asText());
        assertEquals("persona." + persona, published.path("channel").asText());
        assertFalse(published.path("payload").has("conversationId"), "El anónimo no lleva conversationId");
        assertFalse(published.toString().contains("Rubén"));

        given().header("X-Socket-Ack-Token", "ack-com").contentType("application/json")
            .body(Map.of("messageId", row.id.toString(), "channel", "persona.0", "status", "READ")).post("/api/internal/socket/acks").then().statusCode(409);
        given().header("X-Socket-Ack-Token", "ack-com").contentType("application/json")
            .body(Map.of("messageId", row.id.toString(), "channel", "persona." + persona, "status", "DELIVERED")).post("/api/internal/socket/acks").then().statusCode(204);
        CommunicationChatMessage acked = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>findById(row.id));
        assertEquals("DELIVERED", acked.status);
        assertEquals("SOCKET_ACK", acked.deliveredVia);
    }

    // ---- apoyo ----

    private List<CommunicationRecipients.Recipient> agents() {
        return List.of(
            new CommunicationRecipients.Recipient(agent, persona, "Bailon Leon Jhonny Ramon", "Agente de Seguridad", false, null, null,
                "Acceso Principal", null, "Guardia", null, null, true, null, null),
            new CommunicationRecipients.Recipient(noApp, null, "Torres Valencia José", "Agente de Seguridad", false, null, null,
                "Garita Norte", null, "Guardia", null, null, false, null, null));
    }

    private CommunicationService service() {
        CommunicationService s = new CommunicationService();
        s.em = em; s.config = config; s.rooms = new CommunicationRooms(); s.attachments = attachments;
        s.recipients = new CommunicationRecipients() {
            public List<Recipient> list(UUID t, UUID c, Filter f, Instant now) { return agents(); }
            public Recipient one(UUID t, UUID c, UUID e, Instant now) { return agents().stream().filter(r -> r.employeeId().equals(e)).findFirst().orElse(null); }
        };
        s.shifts = shifts();
        s.queued = noEvent(); s.notices = noEvent();
        return s;
    }

    private CommunicationShifts shifts() {
        return new CommunicationShifts() {
            public boolean onShift(UUID t, UUID e, Instant now) { return agentOnShift; }
            public Map<UUID, Reference> references(UUID t, Collection<UUID> employees, Instant now) { return Map.of(); }
        };
    }

    private OperatorCommunicationResource operator(CommunicationService service) {
        OperatorCommunicationResource r = new OperatorCommunicationResource();
        r.context = new OperatorContext() {
            public UUID employee() { return agent; }
            public String username() { return "sub-agente"; }
        };
        r.tenant = tenantContext();
        r.em = em; r.config = config; r.rooms = new CommunicationRooms(); r.shifts = shifts(); r.service = service;
        r.receipts = receipts; r.attachments = attachments;
        return r;
    }

    private CommunicationResource web(CommunicationService service) { return web(service, owner); }

    private CommunicationResource web(CommunicationService service, CommunicationSender.Sender as) {
        CommunicationResource r = new CommunicationResource();
        r.tenant = tenantContext();
        r.scope = new OperationalScopeService() {
            public Set<UUID> allowedCompanyIds() { return Set.of(company); }
            public void requireCompany(UUID id) { if (!company.equals(id)) throw new ForbiddenException(); }
        };
        r.sender = new CommunicationSender() {
            public String username() { return as.username(); }
            public Sender current() { return as; }
        };
        r.config = config; r.shifts = shifts(); r.service = service; r.attachments = attachments; r.rooms = new CommunicationRooms();
        r.presence = presence; r.em = em;
        return r;
    }

    private TenantContext tenantContext() { return new TenantContext() { public UUID instanceCountryId() { return tenant; } }; }

    @SuppressWarnings("unchecked")
    private static <T> Event<T> noEvent() {
        return (Event<T>) Proxy.newProxyInstance(Event.class.getClassLoader(), new Class[]{Event.class}, (p, m, a) -> null);
    }

    private static <T> T tx(java.util.concurrent.Callable<T> work) {
        try { return QuarkusTransaction.requiringNew().call(work); }
        catch (WebApplicationException e) { throw e; }
    }
}
