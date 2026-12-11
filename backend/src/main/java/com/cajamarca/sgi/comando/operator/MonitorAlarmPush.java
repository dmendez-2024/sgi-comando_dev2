package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.MonitorShiftScope;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** Web Push vacío: despierta el service worker sin exponer cliente, puesto ni tipo de alarma. */
@ApplicationScoped
public class MonitorAlarmPush {
    @ConfigProperty(name="sgi.monitor.push.vapid-public-key", defaultValue="") String publicKey;
    @ConfigProperty(name="sgi.monitor.push.vapid-private-key-pkcs8", defaultValue="") String privateKey;
    @ConfigProperty(name="sgi.monitor.push.vapid-subject", defaultValue="") String subject;
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject MonitorShiftScope monitorShift;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER).build();

    public boolean enabled() { return !publicKey.isBlank() && !privateKey.isBlank() && subject.startsWith("mailto:"); }
    public String publicKey() { return publicKey; }

    /** Se invoca en la misma transacción que crea la alarma; un reintento no duplica entregas. */
    @Transactional
    public void enqueue(UUID alarmId) {
        if (!enabled()) return;
        UUID country = tenant.instanceCountryId();
        Instant now = Instant.now();
        @SuppressWarnings("unchecked")
        List<Object[]> subscriptions = em.createNativeQuery("""
            select id,persona_id from monitor_alarm_push_subscription
            where instance_country_id=:tenant and expires_at>:now
            """).setParameter("tenant", country).setParameter("now", now).getResultList();
        for (Object[] row : subscriptions) {
            long persona = ((Number) row[1]).longValue();
            if (monitorShift.companies(country, persona, now).isEmpty()) continue;
            em.createNativeQuery("""
                insert into monitor_alarm_push_delivery(alarm_id,subscription_id)
                values(:alarm,:subscription) on conflict do nothing
                """).setParameter("alarm", alarmId).setParameter("subscription", row[0]).executeUpdate();
        }
    }

    @Scheduled(every="5s", delayed="15s", concurrentExecution=Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    void deliver() {
        if (!enabled()) return;
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
            select d.alarm_id,d.subscription_id,s.endpoint,a.status
            from monitor_alarm_push_delivery d
            join monitor_alarm_push_subscription s on s.id=d.subscription_id
            join operator_panic_alarm a on a.id=d.alarm_id and a.instance_country_id=s.instance_country_id
            where d.state='PENDING' and d.next_attempt_at<=current_timestamp
              and s.instance_country_id=:tenant and s.expires_at>current_timestamp
            order by d.next_attempt_at limit 20 for update of d skip locked
            """).setParameter("tenant", tenant.instanceCountryId()).getResultList();
        for (Object[] row : rows) {
            UUID alarm=(UUID)row[0], subscription=(UUID)row[1];
            String state="NEW".equals(row[3]) ? send((String)row[2]) : "CANCELLED";
            if ("GONE".equals(state)) {
                em.createNativeQuery("delete from monitor_alarm_push_subscription where id=:id")
                    .setParameter("id", subscription).executeUpdate();
                continue;
            }
            em.createNativeQuery("""
                update monitor_alarm_push_delivery
                set state=case when :state='RETRY' then case when attempts<9 then 'PENDING' else 'FAILED' end else :state end,
                    attempts=attempts+1,
                    next_attempt_at=current_timestamp + (least(600, 10 * power(2,least(attempts,6))) * interval '1 second'),
                    delivered_at=case when :state='SENT' then current_timestamp else delivered_at end
                where alarm_id=:alarm and subscription_id=:subscription
                """).setParameter("state", state).setParameter("alarm", alarm)
                .setParameter("subscription", subscription).executeUpdate();
        }
    }

    private String send(String endpoint) {
        try {
            if (!MonitorAlarmPushResource.allowedEndpoint(endpoint)) return "FAILED";
            URI uri=URI.create(endpoint);
            String audience=uri.getScheme()+"://"+uri.getAuthority();
            String jwt=jwt(audience);
            HttpRequest request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(8))
                .header("Authorization", "vapid t="+jwt+", k="+publicKey)
                .header("TTL", "120").header("Urgency", "high")
                .POST(HttpRequest.BodyPublishers.noBody()).build();
            int status=client.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status==201 || status==202) return "SENT";
            if (status==404 || status==410) return "GONE";
            return status==429 || status>=500 ? "RETRY" : "FAILED";
        } catch (Exception e) { return "RETRY"; }
    }

    String jwt(String audience) throws Exception {
        long expires=Instant.now().plusSeconds(12*3600).getEpochSecond();
        String header=b64("{\"typ\":\"JWT\",\"alg\":\"ES256\"}");
        String payload=b64("{\"aud\":\""+audience+"\",\"exp\":"+expires+",\"sub\":\""+subject+"\"}");
        String message=header+"."+payload;
        byte[] key=Base64.getDecoder().decode(privateKey);
        PrivateKey pk=KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(key));
        Signature signer=Signature.getInstance("SHA256withECDSAinP1363Format");
        signer.initSign(pk);signer.update(message.getBytes(StandardCharsets.UTF_8));
        return message+"."+Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
    }

    private static String b64(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    @Scheduled(every="24h", delayed="1h")
    @Transactional
    void purgeExpired() {
        em.createNativeQuery("delete from monitor_alarm_push_subscription where expires_at<current_timestamp")
            .executeUpdate();
    }
}
