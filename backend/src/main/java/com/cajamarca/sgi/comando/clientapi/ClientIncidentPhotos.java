package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.cajamarca.sgi.comando.storage.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.resteasy.reactive.multipart.FileUpload;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@ApplicationScoped
public class ClientIncidentPhotos {
    @Inject ClientIncidentActions actions;
    @Inject ObjectMapper mapper;
    @Inject EvidencePhotoStore store;
    @ConfigProperty(name="sgi.client-api.incidents.photo-max-bytes") long maxBytes;

    record Stored(UUID evidenceId, UUID clientEvidenceId, String status, List<String> flags) {}

    @Transactional
    public Response upload(ClientRequest r, String report, String metadata, List<FileUpload> files) {
        actions.access(r, true);
        UUID id = ClientParams.requiredUuid("reportId", report);
        if (r.scope().empty()) throw ClientApiException.notFound();
        var rows = ClientSql.rows(actions.owned(r, "select o.status,o.photo_count,o.latitude,o.longitude,o.accuracy_m ",
            " and o.id=:id for update of o").setParameter("id", id));
        if (rows.isEmpty()) throw ClientApiException.notFound();
        Object[] row = rows.getFirst();
        if (!"CONFIRMED".equals(row[0])) throw new ClientApiException(409, "REPORT_CLOSED", "La novedad ya se procesó.");
        if (Rows.intOr(row[1], 0) != 1) throw photoLimit();
        if (files == null || files.size() != 1 || files.getFirst().size() == 0)
            throw ClientApiException.invalidParameter("file", "Se requiere exactamente una foto.");
        FileUpload file = files.getFirst();
        if (file.size() > Math.min(5242880L, maxBytes)) throw new ClientApiException(413, "PAYLOAD_TOO_LARGE", "La foto supera el tamaño permitido.");
        JsonNode meta;
        try { meta = metadata == null ? null : mapper.readTree(metadata); }
        catch (JsonProcessingException ex) { meta = null; }
        if (meta == null || !meta.isObject()) throw ClientApiException.invalidParameter("metadata", "Se requiere un objeto JSON.");
        UUID clientId = ClientIncidentInput.id(meta, "clientEvidenceId", true);
        Instant captured = ClientParams.instant("capturedAt", ClientIncidentInput.text(meta, "capturedAt", 64));
        String hash = ClientIncidentInput.text(meta, "sha256", 64).toLowerCase(Locale.ROOT);
        if (!hash.matches("[0-9a-f]{64}")) throw ClientApiException.invalidParameter("sha256", "Se requieren 64 dígitos hexadecimales.");
        boolean hasGps = meta.hasNonNull("latitude") || meta.hasNonNull("longitude");
        double lat = hasGps ? ClientIncidentInput.coordinate(meta, "latitude", "", 90) : Rows.dbl(row[2]);
        double lon = hasGps ? ClientIncidentInput.coordinate(meta, "longitude", "", 180) : Rows.dbl(row[3]);
        Double accuracy = ClientIncidentInput.accuracy(meta, "");
        if (!hasGps && accuracy == null) accuracy = Rows.dbl(row[4]);

        try {
            String type = ImageSniffer.detect(file.uploadedFile());
            if (type == null || !type.equalsIgnoreCase(file.contentType()))
                throw new ClientApiException(415, "UNSUPPORTED_MEDIA_TYPE", "La foto debe ser JPEG, PNG o WebP y coincidir con su tipo.");
            if (!hash.equals(Digests.sha256Hex(file.uploadedFile())))
                throw new ClientApiException(400, "CHECKSUM_MISMATCH", "El SHA-256 no coincide con el archivo.");

            actions.lockKey(r.tenant(), "evidence", clientId);
            EvidenceObject previous = EvidenceObject.byClientId(r.tenant(), clientId);
            if (previous != null) {
                if (!id.equals(previous.targetId) || !id.equals(previous.eventId) || !"OPERATIONAL_REPORT".equals(previous.targetType)
                        || !hash.equals(previous.sha256))
                    throw new ClientApiException(409, "IDEMPOTENCY_CONFLICT", "El identificador de evidencia ya está en uso.");
                return result(r, previous, true);
            }
            if (EvidenceObject.count("instanceCountryId=?1 and targetType='OPERATIONAL_REPORT' and targetId=?2", r.tenant(), id) > 0)
                throw photoLimit();

            EvidenceObject e = new EvidenceObject();
            e.id = UUID.randomUUID();
            e.instanceCountryId = r.tenant();
            e.clientEvidenceId = e.uploadBatchId = clientId;
            e.targetId = e.eventId = id;
            e.clientIncidentReportId = id;
            e.targetType = "OPERATIONAL_REPORT";
            e.username = r.email().toLowerCase(Locale.ROOT);
            e.contentType = type;
            e.sizeBytes = file.size();
            e.sha256 = hash;
            e.capturedAt = captured;
            e.receivedAt = r.now();
            e.latitude = lat;
            e.longitude = lon;
            e.accuracyM = accuracy;
            e.source = "GALLERY";
            e.flags = EvidenceObject.count("instanceCountryId=?1 and sha256=?2 and eventId<>?3", r.tenant(), hash, id) > 0
                ? "GALLERY,SUSPECTED_REUSE" : "GALLERY";
            e.status = "STORED";
            store.store(e, file.uploadedFile());
            return result(r, e, false);
        } catch (IOException ex) { throw new StorageUnavailableException("No se pudo leer el archivo de la foto.", ex); }
    }

    private static ClientApiException photoLimit() {
        return new ClientApiException(409, "PHOTO_LIMIT", "La novedad no admite otra foto.");
    }

    private static Response result(ClientRequest r, EvidenceObject e, boolean replay) {
        return ClientIncidentActions.reply(r, replay ? 200 : 201, new Stored(e.id, e.clientEvidenceId,
            replay ? "ALREADY_STORED" : "STORED", List.of(e.flags.split(","))));
    }
}
