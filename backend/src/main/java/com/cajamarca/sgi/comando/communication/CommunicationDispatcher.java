package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.obsint.ObsintMessageDispatcher;
import com.cajamarca.sgi.comando.push.PushPublisher;
import com.cajamarca.sgi.comando.socket.SocketConfig;
import com.cajamarca.sgi.comando.socket.SocketPublisher;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.TransactionPhase;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jboss.logging.Logger;

/**
 * Cola de entrega de Comunicación al socket (com.mensaje en persona.&lt;personaId&gt;) y al push FCM. Clase propia: no toca
 * el despacho OBSINT. Una fila por transacción con "for update skip locked" (seguro con varias réplicas) y el mismo
 * backoff que OBSINT. A diferencia de OBSINT, el mensaje no vence: pasado sgi.communication.socket-retry-ttl-hours se deja
 * de reintentar el socket, pero la fila sigue PENDING y la app la recibe por la 0041.
 */
@ApplicationScoped
public class CommunicationDispatcher {
    private static final Logger LOG = Logger.getLogger(CommunicationDispatcher.class);

    @Inject SocketConfig socket;
    @Inject SocketPublisher publisher;
    @Inject PushPublisher push;
    @Inject CommunicationConfig config;
    @Inject CommunicationShifts shifts;
    @Inject CommunicationAttachments attachments;
    @Inject CommunicationOfficialPdf officialPdf;
    @Inject EntityManager em;
    private final AtomicBoolean running = new AtomicBoolean();

    void queued(@Observes(during = TransactionPhase.AFTER_SUCCESS) CommunicationEvents.Queued event) {
        Infrastructure.getDefaultWorkerPool().execute(this::tick);
    }

    /** Aviso sin push (com.leido, com.conversacion); si falla, la app lo recupera en la siguiente sincronización. */
    void notice(@Observes(during = TransactionPhase.AFTER_SUCCESS) CommunicationEvents.AgentNotice notice) {
        if (!socket.enabled()) return;
        Infrastructure.getDefaultWorkerPool().execute(() -> {
            var result = publisher.publish(UUID.randomUUID(), socket.channelFor(notice.personaId()), notice.event(), notice.payload());
            if (result.outcome() != SocketPublisher.Outcome.ACCEPTED) LOG.debugf("Aviso %s no publicado: %s", notice.event(), result.reason());
        });
    }

    @Scheduled(every = "${sgi.communication.dispatch-every:5s}", delayed = "25s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (!config.enabled() || !socket.enabled() || !running.compareAndSet(false, true)) return;
        try {
            for (int i = 0; i < config.dispatchBatchSize(); i++) {
                if (!QuarkusTransaction.requiringNew().timeout(transactionSeconds()).call(this::deliverOne)) break;
            }
        } catch (RuntimeException e) {
            LOG.warn("Despacho de Comunicación pendiente; se reintentará en el siguiente ciclo");
        } finally {
            running.set(false);
        }
    }

    boolean deliverOne() {
        List<?> ids = em.createNativeQuery("""
            select id from communication_chat_message
            where status='PENDING' and direction='OUT' and next_attempt_at is not null and next_attempt_at<=now()
            order by next_attempt_at limit 1 for update skip locked""").getResultList();
        if (ids.isEmpty()) return false;
        CommunicationChatMessage m = CommunicationChatMessage.findById(CommunicationShifts.uuid(ids.getFirst()));
        Instant now = Instant.now();
        if (m.personaId == null) {
            m.status = CommunicationChatMessage.FAILED; m.lastError = "NO_PERSONA_LINK"; m.nextAttemptAt = null;
        } else if (m.createdAt.isBefore(now.minus(config.socketRetryTtl()))) {
            // Sigue PENDING: la app lo recibe por la 0041 y lo confirma.
            m.nextAttemptAt = null; m.lastError = "SOCKET_RETRY_EXPIRED";
        } else {
            Map<String, Object> payload = payload(m, now);
            String channel = socket.channelFor(m.personaId);
            var result = publisher.publish(m.id, channel, config.event(), payload);
            switch (result.outcome()) {
                case ACCEPTED -> {
                    m.status = CommunicationChatMessage.SENT; m.nextAttemptAt = null; m.lastError = null;
                    m.localRecipients = result.localRecipients();
                    notifyPush(m, channel, payload);
                }
                case REJECTED -> { m.status = CommunicationChatMessage.FAILED; m.nextAttemptAt = null; m.lastError = result.reason(); }
                case UNAVAILABLE -> { m.attempts++; m.nextAttemptAt = now.plus(ObsintMessageDispatcher.backoff(m.attempts)); m.lastError = result.reason(); }
            }
        }
        CommunicationReceipts.refreshAggregate(em, m.messageId);
        return true;
    }

    Map<String, Object> payload(CommunicationChatMessage m, Instant now) {
        boolean broadcast = CommunicationChatMessage.ONE_WAY.equals(m.kind);
        CommunicationConversation c = broadcast ? null : CommunicationConversation.findById(m.conversationId);
        String roomName = null;
        if (broadcast && m.roomId != null) {
            CommunicationRoom room = CommunicationRoom.findById(m.roomId);
            roomName = room == null ? CommunicationRooms.BROADCAST_DEFAULT_NAME : room.name;
        }
        boolean reply = !broadcast && c != null && c.agentVisible && CommunicationConversation.OPEN.equals(c.status)
            && shifts.onShift(m.instanceCountryId, m.employeeId, now);
        var files = attachments.forChatMessages(List.of(m)).getOrDefault(m.id, List.of());
        return CommunicationPayloads.agentMessage(m, c, roomName, reply, files, officialPdf.signaturePositions(List.of(m)).get(m.messageId));
    }

    /** Push solo de datos al topic del empleado; mejor esfuerzo, una vez, cuando el gateway aceptó. */
    private void notifyPush(CommunicationChatMessage m, String topic, Map<String, Object> payload) {
        if (!push.enabled()) return;
        var result = push.send(topic, config.event(), m.id, payload, config.pushTtl());
        m.pushSentAt = result.sent() ? Instant.now() : null;
        m.pushError = result.error();
    }

    private int transactionSeconds() {
        long seconds = socket.httpTimeout().toSeconds() + 10;
        if (push.enabled()) seconds += 2 * push.timeout().toSeconds();
        return (int) seconds;
    }
}
