package com.cajamarca.sgi.comando.cmstc;

import com.cajamarca.sgi.comando.cmstc.CmStcTranslator.Source;
import com.cajamarca.sgi.comando.cmstc.CmStcTranslator.Translation;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.consignments.CmStcConsignmentReader;
import com.cajamarca.sgi.comando.interconnections.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;

/**
 * Envía al STC nuevo (CM_STC) las consignas y novedades de SGI: Comando. Cada pasada lee lo reciente y lo que sigue abierto, lo compara
 * con lo último que el STC aceptó (cm_stc_delivery) y manda solo las diferencias. Es independiente de KTASK, que sigue igual.
 */
@ApplicationScoped
public class CmStcPublisher {
    private static final Logger LOG = Logger.getLogger(CmStcPublisher.class);
    static final String PATH = "/api/v1/integraciones/sgi-comando/registros";
    /** Margen de relectura: lo que un teléfono registró sin conexión llega después con su hora original. */
    private static final Duration OVERLAP = Duration.ofHours(48);
    private static final Duration FOLLOW = Duration.ofDays(31), CLOSED_EVERY = Duration.ofHours(6), RETRY_REJECTED = Duration.ofHours(1);
    private static final int FOLLOWED_PER_PASS = 500;
    private static final String REPORTS = " external_id like '" + CmStcReportReader.PREFIX + "%' ", CONSIGNMENTS = " not" + REPORTS;

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject GenericInterconnectionExecutor executor;
    @Inject CmStcConsignmentReader consignments;
    @Inject CmStcReportReader reports;
    @ConfigProperty(name="sgi.cm-stc.enabled", defaultValue="false") boolean enabled;
    @ConfigProperty(name="sgi.cm-stc.since") Optional<String> since;
    @ConfigProperty(name="sgi.cm-stc.batch-size", defaultValue="100") int batchSize;
    @ConfigProperty(name="sgi.cm-stc.interconnection-id") Optional<String> interconnection;
    @ConfigProperty(name="sgi.cm-stc.interface-id") Optional<String> interfaceId;
    private final AtomicBoolean running = new AtomicBoolean();

    public record Pass(int sent, int rejected) {
        Pass plus(Pass o) { return new Pass(sent + o.sent, rejected + o.rejected); }
    }
    private record Sent(Map<String, String> state, String hash, Instant nextAttempt) {}
    private record Pending(Translation translation, Map<String, String> state, Instant startedAt) {}

    @Scheduled(every="${sgi.cm-stc.every-seconds:300}s", delayed="${sgi.cm-stc.every-seconds:300}s",
        concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    void tick() {
        if (!enabled) return;
        try {
            Pass pass = publish();
            if (pass.sent() + pass.rejected() > 0) LOG.infof("Envío a CM_STC: %d enviados, %d rechazados", pass.sent(), pass.rejected());
        } catch (InterconnectionException e) { LOG.warn("Envío a CM_STC pendiente: " + e.code()); }
        catch (RuntimeException e) { LOG.warn("Envío a CM_STC pendiente: " + e.getClass().getSimpleName(), e); }
    }

    /** Una pasada completa. Si el STC no responde, lanza y lo que faltó sale en la siguiente. */
    public Pass publish() {
        Instant start = configuredSince();
        if (start == null || !running.compareAndSet(false, true)) return new Pass(0, 0);
        try {
            UUID pe = tenant.instanceCountryId();
            // Primero las consignas: el STC enlaza el incidente con su consigna solo si ya la tiene.
            return publish(pe, start, CONSIGNMENTS, consignments::since, consignments::byExternalId)
                .plus(publish(pe, start, REPORTS, reports::since, reports::byExternalId));
        } finally { running.set(false); }
    }

    private Instant configuredSince() {
        try {
            if (since.isPresent() && !since.get().isBlank()) return OffsetDateTime.parse(since.get().trim()).toInstant();
        } catch (DateTimeParseException e) { /* mismo aviso que si falta */ }
        LOG.warn("Envío a CM_STC detenido: SGI_CM_STC_SINCE debe tener una fecha ISO-8601 con zona, por ejemplo 2026-12-27T00:00:00-05:00.");
        return null;
    }

    private Pass publish(UUID pe, Instant start, String kind, BiFunction<UUID, Instant, List<Source>> recent,
                         BiFunction<UUID, Collection<String>, List<Source>> byExternalId) {
        Instant now = Instant.now();
        List<String> followed = new ArrayList<>();
        Map<String, Source> cases = new LinkedHashMap<>();
        Map<String, Sent> sent = new HashMap<>();
        QuarkusTransaction.requiringNew().run(() -> {
            Instant from = windowStart(pe, kind, start, now);
            followed.addAll(followed(pe, kind, from, now));
            byExternalId.apply(pe, followed).forEach(s -> cases.put(s.externalId(), s));
            recent.apply(pe, from).forEach(s -> cases.put(s.externalId(), s));
            sent.putAll(sent(pe, cases.keySet()));
        });

        Pass pass = new Pass(0, 0);
        List<Pending> batch = new ArrayList<>();
        int size = Math.max(1, Math.min(batchSize, 500));
        // Del más antiguo al más nuevo: si se corta a la mitad, windowStart retoma desde el último aceptado.
        for (Source s : cases.values().stream().sorted(Comparator.comparing(Source::createdAt)).toList()) {
            Sent last = sent.getOrDefault(s.externalId(), new Sent(Map.of(), null, null));
            if (last.nextAttempt() != null && last.nextAttempt().isAfter(now)) continue;
            Instant startedAt = s.createdAt().isAfter(now) ? now : s.createdAt();
            Translation t;
            try { t = CmStcTranslator.translate(s, last.state(), now); }
            catch (CmStcTranslator.UnknownValue e) {
                reject(pe, s.externalId(), startedAt, e.getMessage());
                pass = pass.plus(new Pass(0, 1));
                continue;
            }
            if (!t.hasNews(last.hash())) continue;
            // Lo que el STC ya tenía y SGI dejó de informar sigue en el STC: se conserva para comparar bien la próxima vez.
            Map<String, String> state = new LinkedHashMap<>(last.state());
            state.putAll(t.state());
            batch.add(new Pending(t, state, startedAt));
            if (batch.size() == size) { pass = pass.plus(send(pe, batch)); batch = new ArrayList<>(); }
        }
        if (!batch.isEmpty()) pass = pass.plus(send(pe, batch));
        if (!followed.isEmpty())
            QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("update cm_stc_delivery set checked_at=:now where instance_country_id=:tenant and external_id in (:ids)")
                .setParameter("now", now).setParameter("tenant", pe).setParameter("ids", followed).executeUpdate());
        return pass;
    }

    /** Primera vez, desde la fecha configurada; después, desde el último aceptado, para no perder lo ocurrido si el STC estuvo caído. */
    private Instant windowStart(UUID pe, String kind, Instant start, Instant now) {
        Object last = em.createNativeQuery("select max(started_at) from cm_stc_delivery where instance_country_id=:tenant and sent_at is not null and" + kind, Instant.class)
            .setParameter("tenant", pe).getSingleResult();
        if (last == null) return start;
        Instant from = ((Instant) last).minus(OVERLAP), recent = now.minus(OVERLAP);
        if (from.isAfter(recent)) from = recent;
        return from.isBefore(start) ? start : from;
    }

    /**
     * Casos anteriores a la ventana que aún pueden cambiar: los abiertos y, cada 6 h, los cerrados (una sanción puede anularse después).
     * Se siguen 31 días; una novedad abierta, hasta que se cierre.
     */
    @SuppressWarnings("unchecked")
    private List<String> followed(UUID pe, String kind, Instant from, Instant now) {
        return em.createNativeQuery("select external_id from cm_stc_delivery where instance_country_id=:tenant and" + kind + """
                 and started_at<:from and (open or checked_at<:closedBefore) and (next_attempt_at is null or next_attempt_at<=:now)
                 and (started_at>=:oldest or (open and""" + REPORTS + ")) order by checked_at limit " + FOLLOWED_PER_PASS, String.class)
            .setParameter("tenant", pe).setParameter("from", from).setParameter("now", now)
            .setParameter("closedBefore", now.minus(CLOSED_EVERY)).setParameter("oldest", now.minus(FOLLOW)).getResultList();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Sent> sent(UUID pe, Collection<String> ids) {
        Map<String, Sent> out = new HashMap<>();
        List<String> all = new ArrayList<>(ids);
        for (int i = 0; i < all.size(); i += 1000)
            for (Object[] x : (List<Object[]>) em.createNativeQuery("select external_id,state_json::text,data_hash,cast(extract(epoch from next_attempt_at) as bigint)"
                    + " from cm_stc_delivery where instance_country_id=:tenant and external_id in (:ids)")
                    .setParameter("tenant", pe).setParameter("ids", all.subList(i, Math.min(all.size(), i + 1000))).getResultList())
                try {
                    out.put((String) x[0], new Sent(mapper.readValue((String) x[1], new TypeReference<Map<String, String>>() {}), (String) x[2],
                        x[3] == null ? null : Instant.ofEpochSecond(((Number) x[3]).longValue())));
                } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        return out;
    }

    /**
     * El STC rechaza el lote entero (400) si un registro no le sirve: se parte en dos hasta dejar solo al que falla, que queda anotado
     * con su error, y los demás entran. Cualquier otro fallo detiene la pasada.
     */
    private Pass send(UUID pe, List<Pending> batch) {
        IntegrationRequest request = new IntegrationRequest();
        request.body = Map.of("registros", batch.stream().map(p -> p.translation().registro()).toList());
        try { request.idempotencyKey = UUID.nameUUIDFromBytes(mapper.writeValueAsBytes(request.body)).toString(); }
        catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        request.requireOpenBaoCredentials = true;
        request.requireOAuth2ClientCredentials = true;
        request.expectedMethod = "POST";
        request.expectedPath = PATH;
        IntegrationResult result = executor.execute(interconnection.orElseThrow(() ->
            new InterconnectionException("INTERCONNECTION_NOT_CONFIGURED", "Falta SGI_CM_STC_INTERCONNECTION_ID")), interfaceId.orElse(null), request);
        if (result.successful()) {
            QuarkusTransaction.requiringNew().run(() -> batch.forEach(p -> accept(pe, p)));
            return new Pass(batch.size(), 0);
        }
        if (result.statusCode != 400 && result.statusCode != 413) throw new InterconnectionException("HTTP_" + result.statusCode, "CM_STC no aceptó el envío");
        if (batch.size() == 1) {
            Pending p = batch.get(0);
            reject(pe, p.translation().registro().idExterno(), p.startedAt(), "HTTP " + result.statusCode + ": " + result.body);
            return new Pass(0, 1);
        }
        int half = batch.size() / 2;
        return send(pe, batch.subList(0, half)).plus(send(pe, batch.subList(half, batch.size())));
    }

    private void accept(UUID pe, Pending p) {
        String state;
        try { state = mapper.writeValueAsString(p.state()); } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
        Instant now = Instant.now();
        em.createNativeQuery("""
            insert into cm_stc_delivery(instance_country_id,external_id,state_json,data_hash,open,started_at,sent_at,checked_at)
            values (:tenant,:id,cast(:state as jsonb),:hash,:open,:started,:now,:now)
            on conflict (instance_country_id,external_id) do update set state_json=excluded.state_json,data_hash=excluded.data_hash,open=excluded.open,
              started_at=excluded.started_at,sent_at=excluded.sent_at,checked_at=excluded.checked_at,last_error=null,next_attempt_at=null
            """).setParameter("tenant", pe).setParameter("id", p.translation().registro().idExterno()).setParameter("state", state)
            .setParameter("hash", p.translation().dataHash()).setParameter("open", p.translation().open()).setParameter("started", p.startedAt())
            .setParameter("now", now).executeUpdate();
    }

    private void reject(UUID pe, String externalId, Instant startedAt, String error) {
        String cut = error.length() > 500 ? error.substring(0, 500) : error;
        LOG.warnf("CM_STC: %s no se envió y se reintenta en 1 h (detalle en cm_stc_delivery.last_error)", externalId);
        Instant now = Instant.now();
        QuarkusTransaction.requiringNew().run(() -> em.createNativeQuery("""
            insert into cm_stc_delivery(instance_country_id,external_id,started_at,checked_at,last_error,next_attempt_at)
            values (:tenant,:id,:started,:now,:error,:retry)
            on conflict (instance_country_id,external_id) do update set checked_at=excluded.checked_at,last_error=excluded.last_error,
              next_attempt_at=excluded.next_attempt_at
            """).setParameter("tenant", pe).setParameter("id", externalId).setParameter("started", startedAt).setParameter("now", now)
            .setParameter("error", cut).setParameter("retry", now.plus(RETRY_REJECTED)).executeUpdate());
    }
}
