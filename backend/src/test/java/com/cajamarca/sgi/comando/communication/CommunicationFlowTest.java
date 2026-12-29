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
    final CommunicationSender.Sender owner = new CommunicationSender.Sender("ruben@" + UUID.randomUUID() + ".ec", 77L, "ESPINOZA MORA RUBÉN DARÍO", "PRESIDENTE");
    boolean agentOnShift = true;

    @Test void bidireccionalUnidireccionalRespuestaYLectura() throws Exception {
        CommunicationService service = service();
        // Bidireccional a dos destinatarios: uno sin app.
        UUID twoWay = UUID.randomUUID();
        var sent = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(twoWay, company, "AGENTS", null,
            List.of(agent, noApp), "TWO_WAY", "Mantener el monitoreo en el punto", List.of(), null, null, null), twoWay.toString()));
        assertEquals(2, sent.recipientsTotal());
        assertEquals(1, sent.unreachable().size());
        assertEquals("NO_PERSONA_LINK", sent.unreachable().getFirst().reason());
        var again = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(twoWay, company, "AGENTS", null,
            List.of(agent, noApp), "TWO_WAY", "Mantener el monitoreo en el punto", List.of(), null, null, null), twoWay.toString()));
        assertEquals(sent.messageId(), again.messageId(), "Reintento idempotente");
        UUID conversation = sent.conversations().stream().filter(c -> c.employeeId().equals(agent)).findFirst().orElseThrow().conversationId();

        // Unidireccional (anónimo) al mismo agente: misma conversación del lado de Comando, sala Cajamarca del lado del agente.
        UUID oneWay = UUID.randomUUID();
        var anon = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(oneWay, company, "ALL", null, null,
            "ONE_WAY", "Recordar la ronda de supervisión", List.of(), null, null, null), oneWay.toString()));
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
        assertEquals("Cajamarca P.S.", rooms.getFirst().title());
        assertFalse(rooms.getFirst().canReply());
        var direct = rooms.stream().filter(r -> r.id().equals(conversation)).findFirst().orElseThrow();
        assertEquals("Espinoza. R • Presidente", direct.title(), "Apellido. Inicial • Cargo; el código de Rol se muestra con su nombre");
        assertTrue(direct.canReply());
        assertEquals("Mantener el monitoreo en el punto", direct.lastMessageText(), "La conversación no muestra el anónimo");

        var sync = tx(() -> operator.sync(null));
        JsonNode anonPayload = sync.messages().stream().map(m -> mapper.valueToTree(m)).map(JsonNode.class::cast)
            .filter(n -> "BROADCAST".equals(n.path("type").asText())).findFirst().orElseThrow();
        assertFalse(anonPayload.has("conversationId"));
        assertEquals("Cajamarca P.S.", anonPayload.path("from").asText());
        String anonJson = mapper.writeValueAsString(anonPayload);
        assertFalse(anonJson.toLowerCase().contains("espinoza") || anonJson.contains(owner.username()) || anonJson.contains("Presidente") || anonJson.contains("PRESIDENTE"), anonJson);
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
        var summaryAll = tx(() -> web.summary(null, null, null, null, null, null));
        assertEquals(summary.total(), summaryAll.total(), "Sin companyId: KPIs de todas las compañías del alcance");
        var page = tx(() -> web.conversations(company, null, null, null, null, null, null, null, null));
        assertEquals(2, page.items().size());
        assertEquals(1, page.items().stream().filter(i -> i.conversationId().equals(conversation)).findFirst().orElseThrow().unreadReplies());
        var allCompanies = tx(() -> web.conversations(null, null, null, null, null, null, null, null, null));
        assertEquals(2, allCompanies.items().size(), "Sin companyId: las conversaciones propias de todas las compañías del alcance");
        assertEquals(company, allCompanies.items().getFirst().companyId());
        var agentItem = allCompanies.items().stream().filter(i -> i.conversationId().equals(conversation)).findFirst().orElseThrow();
        assertEquals("/api/communication/employees/" + agent + "/photo", agentItem.photoUrl());
        assertTrue(agentItem.hasPhoto());
        assertFalse(allCompanies.items().stream().filter(i -> i.employeeId().equals(noApp)).findFirst().orElseThrow().hasPhoto(), "Sin persona en DHO no hay foto");
        var chat = tx(() -> web.messages(conversation, null, null));
        assertEquals(List.of("BIDIRECCIONAL", "ANONIMO"), chat.items().stream().filter(i -> "OUT".equals(i.direction())).map(CommunicationResource.ChatItem::tag).toList());
        assertEquals("Espinoza. R • Presidente", chat.items().getFirst().authorName());
        assertEquals("Bailon. J • Agente de Seguridad", chat.items().getLast().authorName(), "Remitente de la respuesta");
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

    @Test void elDestinatarioVeYRespondeEnLaWeb() {
        // El destinatario (p. ej. un Coordinador) también usa la web: su persona_id es el de su ficha activa de DHO.
        tx(() -> em.createNativeQuery("""
            insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,
                updated_from_source_at,created_at,updated_at,persona_id)
            values (?1,?2,?3,?4,'Bailon Leon Jhonny Ramon','Coordinador de Compañía','ACTIVE',now(),now(),now(),?5)""")
            .setParameter(1, UUID.randomUUID()).setParameter(2, tenant).setParameter(3, agent).setParameter(4, company)
            .setParameter(5, persona).executeUpdate());
        CommunicationService service = service();
        UUID twoWay = UUID.randomUUID(), oneWay = UUID.randomUUID();
        var sent = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(twoWay, company, "AGENTS", null,
            List.of(agent), "TWO_WAY", "Revisar el informe del turno", List.of(), null, null, null), twoWay.toString()));
        tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(oneWay, company, "AGENTS", null,
            List.of(agent), "ONE_WAY", "Aviso general de la compañía", List.of(), null, null, null), oneWay.toString()));
        UUID conversation = sent.conversations().getFirst().conversationId();

        // Sin compañías en su alcance: lo recibido es suyo y se lista igual.
        var coordinator = new CommunicationSender.Sender("coord@" + UUID.randomUUID() + ".ec", persona, "Bailon Leon Jhonny Ramon", "Coordinador de Compañía");
        CommunicationResource inbox = web(service, coordinator, false, Set.of());
        var page = tx(() -> inbox.conversations(null, null, null, null, null, null, null, null, null));
        assertEquals(2, page.items().size(), "La conversación recibida y la sala Cajamarca");
        var direct = page.items().stream().filter(i -> i.conversationId().equals(conversation)).findFirst().orElseThrow();
        assertEquals(CommunicationResource.RECIPIENT, direct.side());
        assertEquals("Espinoza. R • Presidente", direct.agentName(), "El título es el remitente");
        assertEquals("Revisar el informe del turno", direct.lastMessagePreview(), "El anónimo no se muestra en la conversación");
        assertEquals("IN", direct.lastMessageDirection());
        assertEquals(1, direct.unreadReplies());
        var room = page.items().stream().filter(i -> CommunicationResource.BROADCAST.equals(i.side())).findFirst().orElseThrow();
        assertEquals("Cajamarca P.S.", room.agentName());
        assertEquals(1, room.unreadReplies());
        assertTrue(tx(() -> inbox.conversations(null, UUID.randomUUID(), null, null, null, null, null, null, null)).items().isEmpty(),
            "Con filtro de cliente no se listan las recibidas");

        var chat = tx(() -> inbox.messages(conversation, null, null));
        assertEquals(1, chat.items().size(), "Solo lo visible para el destinatario");
        assertEquals("IN", chat.items().getFirst().direction());
        assertEquals("Espinoza. R • Presidente", chat.items().getFirst().authorName());
        var roomChat = tx(() -> inbox.messages(room.conversationId(), null, null));
        assertEquals("Cajamarca P.S.", roomChat.items().getFirst().authorName(), "El unidireccional no identifica al remitente");
        assertFalse(roomChat.items().toString().toLowerCase().contains("espinoza"));

        // Respuesta desde la web sin turno; la sala es de solo lectura.
        agentOnShift = false;
        UUID reply = UUID.randomUUID();
        var answer = tx(() -> inbox.write(conversation, new CommunicationService.ChatRequest(reply, "Recibido, lo reviso.", List.of()), reply.toString()));
        assertEquals("OUT", answer.direction());
        assertEquals(409, assertThrows(WebApplicationException.class, () -> tx(() -> inbox.write(room.conversationId(),
            new CommunicationService.ChatRequest(UUID.randomUUID(), "No", List.of()), null))).getResponse().getStatus());
        agentOnShift = true;
        var ownerView = tx(() -> web(service).messages(conversation, null, null));
        assertEquals("IN", ownerView.items().getLast().direction(), "El dueño la recibe como respuesta");

        // Lectura: recibo READ del destinatario; el dueño lo ve leído.
        assertEquals(1, tx(() -> inbox.read(conversation, null)).marked());
        assertEquals(0, tx(() -> inbox.conversation(conversation)).unreadReplies());
        CommunicationChatMessage readRow = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>find("messageId=?1", sent.messageId()).firstResult());
        assertEquals("READ", readRow.status, "El dueño ve el mensaje leído");
        assertEquals(1, tx(() -> inbox.read(room.conversationId(), null)).marked());
        assertFalse(tx(() -> inbox.changes(null)).cursor().equals("0"));

        // Otro usuario sin esa persona: 404. El destinatario no puede cerrar la conversación del dueño.
        var stranger = new CommunicationSender.Sender("x@" + UUID.randomUUID() + ".ec", persona + 7, "X", null);
        assertThrows(NotFoundException.class, () -> tx(() -> web(service, stranger).messages(conversation, null, null)));
        assertThrows(NotFoundException.class, () -> tx(() -> inbox.close(conversation)));
    }

    @Test void soloPresidenciaYGerenciaGeneralEnvianUnidireccionales() {
        CommunicationService service = service();
        CommunicationResource president = web(service, owner, true);
        var coordinatorUser = new CommunicationSender.Sender("coord@" + UUID.randomUUID() + ".ec", null, "Perez Ruiz Ana Lucia", "COORDINADOR_COMPANIA");
        CommunicationResource coordinator = web(service, coordinatorUser, false);

        var presidentAccess = tx(president::access);
        assertTrue(presidentAccess.canSendOneWay());
        assertEquals(List.of("TWO_WAY", "ONE_WAY"), presidentAccess.allowedModes());
        var coordinatorAccess = tx(coordinator::access);
        assertFalse(coordinatorAccess.canSendOneWay());
        assertEquals(List.of("TWO_WAY"), coordinatorAccess.allowedModes());
        assertEquals("Cajamarca P.S.", coordinatorAccess.broadcastRoomName());
        assertEquals(company, coordinatorAccess.defaultCompanyId(), "Con una sola compañía en el alcance, abre con esa");

        UUID denied = UUID.randomUUID();
        var error = assertThrows(WebApplicationException.class, () -> tx(() -> coordinator.send(new CommunicationService.SendRequest(denied, company,
            "AGENTS", null, List.of(agent), "one_way", "Aviso", List.of(), null, null, null), denied.toString())));
        assertEquals(403, error.getResponse().getStatus());
        assertEquals(0L, tx(() -> CommunicationMessage.count("clientRequestId=?1", denied)), "No se guarda nada");
        UUID allowed = UUID.randomUUID();
        assertEquals(1, tx(() -> coordinator.send(new CommunicationService.SendRequest(allowed, company, "AGENTS", null, List.of(agent),
            "TWO_WAY", "Mantener el monitoreo", List.of(), null, null, null), allowed.toString())).recipientsTotal(), "El bidireccional sí puede");

        // Regla real con la identidad: Presidente y Gerencia General sí; Director Nacional y Coordinador no.
        assertTrue(realSender("PRESIDENTE").canSendOneWay());
        assertTrue(realSender("GERENCIA_GENERAL").canSendOneWay());
        assertFalse(realSender("DIRECTOR_NACIONAL").canSendOneWay());
        assertFalse(realSender("COORDINADOR_COMPANIA").canSendOneWay());
        assertFalse(realSender("DIRECTOR_OPERACIONES_NACIONAL").canSendOneWay());
    }

    @Test void comunicadoOficialSoloConRolesYConPdf() {
        // Cargos de DHO/IDENT: Presidente, Gerente General y Director Nacional de Operaciones (sus dos códigos) sí; el resto no.
        assertTrue(realSender("PRESIDENTE").canSendOfficial());
        assertTrue(realSender("GERENCIA_GENERAL").canSendOfficial());
        assertTrue(realSender("DIRECTOR_OPERACIONES_NACIONAL").canSendOfficial());
        assertTrue(realSender("DIRECTOR_NACIONAL").canSendOfficial());
        assertFalse(realSender("DIRECTOR_OPERACIONES_LATAM").canSendOfficial());
        assertFalse(realSender("DIRECTOR_ZONAL").canSendOfficial());
        assertFalse(realSender("COORDINADOR_COMPANIA").canSendOfficial());

        CommunicationService service = service();
        UUID loose = UUID.randomUUID();
        assertThrows(jakarta.ws.rs.BadRequestException.class, () -> tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(loose,
            company, "AGENTS", null, List.of(agent), "TWO_WAY", "Aviso", List.of(), false, true, false), loose.toString())),
            "Bloqueante sin Comunicado Oficial");
        assertEquals(0L, tx(() -> CommunicationMessage.count("clientRequestId=?1", loose)), "No se guarda nada");

        // Las opciones no dependen de los adjuntos: bloqueante y con firma sin archivos se registra.
        UUID both = UUID.randomUUID();
        var withBoth = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(both, company, "AGENTS", null, List.of(agent),
            "TWO_WAY", "Comunicado", List.of(), true, true, true), both.toString()));
        CommunicationChatMessage bothRow = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>find("messageId=?1", withBoth.messageId()).firstResult());
        assertTrue(bothRow.blocking);
        assertTrue(bothRow.signatureRequired);

        UUID plain = UUID.randomUUID();
        var sent = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(plain, company, "AGENTS", null, List.of(agent),
            "TWO_WAY", "Comunicado", List.of(), true, false, false), plain.toString()));
        CommunicationChatMessage row = tx(() -> CommunicationChatMessage.<CommunicationChatMessage>find("messageId=?1", sent.messageId()).firstResult());
        assertTrue(row.official);
        assertFalse(row.blocking);
        var payload = CommunicationPayloads.agentMessage(row, null, null, false, List.of(), null);
        assertEquals(true, payload.get("official"));
        assertEquals(false, payload.get("blocking"));
        assertEquals(false, payload.get("signatureRequired"));
        assertNull(payload.get("officialDocumentId"));
        assertNull(payload.get("signaturePosition"));
        var position = new PdfIdentificationStamp.Placement(0, 0.3, 0.85);
        assertNull(CommunicationPayloads.agentMessage(row, null, null, false, List.of(), position).get("signaturePosition"), "Sin Firma Digital no viaja");
        assertEquals(position, CommunicationPayloads.agentMessage(bothRow, null, null, false, List.of(), position).get("signaturePosition"));
    }

    @Test void fotoDelAgenteConElAlcanceDeComunicacion() {
        UUID photoCompany = UUID.randomUUID(), withPhoto = UUID.randomUUID(), withoutPersona = UUID.randomUUID();
        long photoPersona = persona + 1;
        tx(() -> {
            em.createNativeQuery("insert into company(id,instance_country_id,code,name,status,created_at,updated_at) values (?1,?2,?3,?4,'ACTIVE',now(),now())")
                .setParameter(1, photoCompany).setParameter(2, tenant).setParameter(3, "COM-" + photoCompany.toString().substring(0, 8))
                .setParameter(4, "Compañía foto " + photoCompany).executeUpdate();
            for (UUID e : List.of(withPhoto, withoutPersona))
                em.createNativeQuery("""
                    insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,
                        updated_from_source_at,created_at,updated_at,persona_id)
                    values (?1,?2,?3,?4,'Bailon Leon Jhonny Ramon','Agente de Seguridad','ACTIVE',now(),now(),now(),cast(nullif(?5,'') as bigint))""")
                    .setParameter(1, UUID.randomUUID()).setParameter(2, tenant).setParameter(3, e).setParameter(4, photoCompany)
                    .setParameter(5, e.equals(withPhoto) ? Long.toString(photoPersona) : "").executeUpdate();
            return null;
        });
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3};
        List<Long> asked = new CopyOnWriteArrayList<>();
        CommunicationResource inScope = web(service(), owner, true, Set.of(photoCompany));
        inScope.dho = new com.cajamarca.sgi.comando.rrhh.DhoEmployeePhotoAdapter() {
            public EmployeePhoto fetch(long p) { asked.add(p); return new EmployeePhoto(jpeg, "image/jpeg"); }
        };
        Response ok = tx(() -> inScope.employeePhoto(withPhoto));
        assertEquals(200, ok.getStatus());
        assertEquals("image/jpeg", ok.getMediaType().toString());
        assertArrayEquals(jpeg, (byte[]) ok.getEntity());
        assertEquals(List.of(photoPersona), asked, "Se pide a DHO con el persona_id del empleado");
        assertThrows(NotFoundException.class, () -> tx(() -> inScope.employeePhoto(withoutPersona)), "Sin persona en DHO");
        assertThrows(NotFoundException.class, () -> tx(() -> inScope.employeePhoto(UUID.randomUUID())), "Empleado inexistente");
        CommunicationResource outOfScope = web(service(), owner, true, Set.of(company));
        outOfScope.dho = inScope.dho;
        assertThrows(NotFoundException.class, () -> tx(() -> outOfScope.employeePhoto(withPhoto)), "Fuera del alcance y sin conversación");

        // Compañía por defecto: la del empleado del usuario si está en su alcance; si no, ninguna (la web muestra "Todos").
        CommunicationResource own = web(service(), owner, true, Set.of(company, photoCompany));
        own.sender = new CommunicationSender() {
            public String username() { return owner.username(); }
            public Sender current() { return owner; }
            public boolean canSendOneWay() { return true; }
            public UUID companyId() { return photoCompany; }
        };
        assertEquals(photoCompany, tx(own::access).defaultCompanyId());
        CommunicationResource foreign = web(service(), owner, true, Set.of(company, UUID.randomUUID()));
        foreign.sender = own.sender;
        assertNull(tx(foreign::access).defaultCompanyId(), "Su compañía fuera del alcance y varias compañías: Todos");
    }

    @Test void remitenteSinEmpleadoUsaCorreoYRol() {
        // Presidencia: no está en employee_operational_snapshot ni trae nombre en el token.
        CommunicationSender president = realSender("PRESIDENTE", "ruben.espinoza@cajamarca.ec");
        var p = tx(president::current);
        assertEquals("Presidente", p.role(), "Cargo desde el Rol");
        assertEquals("Espinoza. R • Presidente", CommunicationNames.display(p.name(), p.role(), p.username()));

        // Sin persona_id pero con correo corporativo en el snapshot: nombre de DHO; cargo del Rol (roles.json), no el de DHO.
        UUID emailCompany = UUID.randomUUID();
        String email = "ana.perez." + UUID.randomUUID().toString().substring(0, 6) + "@cajamarca.ec";
        tx(() -> {
            em.createNativeQuery("insert into company(id,instance_country_id,code,name,status,created_at,updated_at) values (?1,?2,?3,?4,'ACTIVE',now(),now())")
                .setParameter(1, emailCompany).setParameter(2, tenant).setParameter(3, "COM-" + emailCompany.toString().substring(0, 8))
                .setParameter(4, "Compañía correo " + emailCompany).executeUpdate();
            em.createNativeQuery("""
                insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,
                    updated_from_source_at,created_at,updated_at,corporate_email)
                values (?1,?2,?3,?4,'Perez Ruiz Ana Lucia','Coordinador de Compañia','ACTIVE',now(),now(),now(),?5)""")
                .setParameter(1, UUID.randomUUID()).setParameter(2, tenant).setParameter(3, UUID.randomUUID()).setParameter(4, emailCompany)
                .setParameter(5, email.toUpperCase()).executeUpdate();
            return null;
        });
        var c = tx(realSender("COORDINADOR_COMPANIA", email)::current);
        assertEquals("Perez Ruiz Ana Lucia", c.name());
        assertEquals("Coordinador de Compañía", c.role(), "El cargo sale de roles.json, no de DHO");
    }

    @Test void despachoAlSocketYAckDelGateway() {
        CommunicationService service = service();
        UUID oneWay = UUID.randomUUID();
        var anon = tx(() -> service.send(tenant, owner, new CommunicationService.SendRequest(oneWay, company, "AGENTS", null, List.of(agent),
            "ONE_WAY", "Aviso general", List.of(), null, null, null), oneWay.toString()));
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
        assertFalse(published.toString().toLowerCase().contains("espinoza"));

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
                "Acceso Principal", null, "Guardia", null, null, true, null, null, company),
            new CommunicationRecipients.Recipient(noApp, null, "Torres Valencia José", "Agente de Seguridad", false, null, null,
                "Garita Norte", null, "Guardia", null, null, false, null, null, company));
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

    private CommunicationResource web(CommunicationService service) { return web(service, owner, true); }

    private CommunicationResource web(CommunicationService service, CommunicationSender.Sender as) { return web(service, as, false); }

    private CommunicationSender realSender(String role) { return realSender(role, "u@cajamarca.ec"); }

    private CommunicationSender realSender(String role, String user) {
        CommunicationSender s = new CommunicationSender();
        s.config = config;
        s.em = em;
        s.tenant = tenantContext();
        s.identity = io.quarkus.security.runtime.QuarkusSecurityIdentity.builder()
            .setPrincipal(new io.quarkus.security.runtime.QuarkusPrincipal(user)).addRole(role).build();
        return s;
    }

    private CommunicationResource web(CommunicationService service, CommunicationSender.Sender as, boolean oneWay) {
        return web(service, as, oneWay, Set.of(company));
    }

    private CommunicationResource web(CommunicationService service, CommunicationSender.Sender as, boolean oneWay, Set<UUID> companies) {
        CommunicationResource r = new CommunicationResource();
        r.tenant = tenantContext();
        r.scope = new OperationalScopeService() {
            public Set<UUID> allowedCompanyIdsForCompanyRoles() { return companies; }
            public void requireCompanyForCompanyRoles(UUID id) { if (!companies.contains(id)) throw new ForbiddenException(); }
        };
        r.sender = new CommunicationSender() {
            public String username() { return as.username(); }
            public Sender current() { return as; }
            public boolean canSendOneWay() { return oneWay; }
            public UUID companyId() { return null; }
        };
        r.config = config; r.shifts = shifts(); r.service = service; r.attachments = attachments; r.rooms = new CommunicationRooms();
        r.presence = presence; r.em = em;
        ReceivedConversations received = new ReceivedConversations();
        received.em = em; received.receipts = receipts;
        r.received = received;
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
