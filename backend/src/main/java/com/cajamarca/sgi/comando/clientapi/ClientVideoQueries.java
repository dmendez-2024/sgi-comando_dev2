package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.VideoStream;
import com.cajamarca.sgi.comando.clientapi.ClientApiDto.VideoStreamPage;
import com.cajamarca.sgi.comando.secelec.SecElecComponent;
import com.cajamarca.sgi.comando.secelec.VideoGateway;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * IF07: URL de video en vivo firmadas por Comando con {@link VideoGateway#liveUrl(SecElecComponent, Instant)}, la misma
 * firma que usa su consola, con vencimiento de máximo 10 minutos. MediaMTX la valida contra
 * {@code /api/internal/video/auth}, como hoy.
 *
 * <p>Sin transacción: registrar la cámara en MediaMTX es una llamada HTTP y no debe retener una conexión a la base.
 * Hay un presupuesto de tiempo por consulta ({@code sgi.client-api.video-budget-ms}); las cámaras que no alcanzan, o
 * que MediaMTX no acepta, no salen en {@code items} ({@code total} cuenta las cámaras candidatas).</p>
 */
@ApplicationScoped
public class ClientVideoQueries {
    private static final Logger LOG = Logger.getLogger(ClientVideoQueries.class);
    static final Duration MAX_TTL = Duration.ofMinutes(10);

    @Inject ClientDeviceQueries devices;
    @Inject VideoGateway video;
    @ConfigProperty(name = "sgi.video.mediamtx.protocol", defaultValue = "hls") String protocol;
    @ConfigProperty(name = "sgi.client-api.video-url-ttl", defaultValue = "PT10M") Duration ttl;
    @ConfigProperty(name = "sgi.client-api.video-budget-ms", defaultValue = "4000") long budgetMs;

    public VideoStreamPage liveUrls(ClientRequest r, UUID pointId, UUID componentId, ClientParams.Paging paging) {
        ClientDeviceQueries.VideoCandidates candidates = devices.videoCandidates(r, pointId, componentId, paging);
        if (candidates.cameras().isEmpty())
            return new VideoStreamPage(paging.page(), paging.size(), candidates.total(), null, List.of());
        if (!video.configured())
            throw ClientApiException.unavailable("El servidor de video de SGI Comando no está configurado.", 300);
        Instant expires = Instant.ofEpochSecond(r.now().plus(effectiveTtl()).getEpochSecond());
        String kind = "webrtc".equalsIgnoreCase(protocol) ? "WEBRTC" : "HLS";
        long deadline = System.nanoTime() + Math.max(500, budgetMs) * 1_000_000L;
        List<VideoStream> items = new ArrayList<>();
        int skipped = 0;
        for (SecElecComponent c : candidates.cameras()) {
            if (System.nanoTime() > deadline) { skipped++; continue; }
            var url = video.liveUrl(c, expires);
            if (url.isPresent()) items.add(new VideoStream(c.id, c.pointId, c.code, kind, url.get(), null, expires));
            else skipped++;
        }
        if (skipped > 0)
            LOG.infof("[SGI-CLT-API] %s corr=%s camaras_sin_url=%d de %d", r.interfaceId(), r.correlationId(), skipped,
                candidates.cameras().size());
        return new VideoStreamPage(paging.page(), paging.size(), candidates.total(), null, items);
    }

    Duration effectiveTtl() {
        if (ttl == null || ttl.isNegative() || ttl.isZero() || ttl.compareTo(MAX_TTL) > 0) return MAX_TTL;
        return ttl;
    }
}
