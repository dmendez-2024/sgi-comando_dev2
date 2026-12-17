package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.interconnections.GenericInterconnectionExecutor;
import com.cajamarca.sgi.comando.interconnections.IntegrationRequest;
import com.cajamarca.sgi.comando.interconnections.IntegrationResult;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Consulta en DHO el catálogo de reglamentos de sanción (reglamentosComando), por empresa de la instancia.
 * Solo trae los reglamentos activos con descuento mayor que cero; Comando usa el id elegido como reglamentoId
 * al registrar la sanción (ver DhoSanctionAdapter / SanctionDhoPayload). CORE resuelve URL, método y credencial.
 */
@ApplicationScoped
public class DhoSanctionCatalogAdapter {
    @Inject GenericInterconnectionExecutor executor;
    @Inject ObjectMapper mapper;

    public record Reglamento(long id, String nombre, String descripcion, String orden, String tipo,
                             String nivelFalta, Integer porcentajeDescuento) {}

    /** Catálogo vigente para la Instancia-País; vacío cuando DHO no tiene opciones. */
    public List<Reglamento> fetch(UUID instanceCountryId) {
        IntegrationRequest request = new IntegrationRequest();
        request.body = Map.of("instanceCountryId", instanceCountryId.toString());
        // Consulta de solo lectura sin Idempotency-Key; un único reintento ante corte de transporte.
        request.maxRetriesOverride = 1;
        request.retryServerErrors = false;
        request.retryOnlyTimeouts = true;

        IntegrationResult result = executor.execute(
            InterconnectionIds.DHO_SANCTION_REGISTRATION,
            InterconnectionIds.DHO_SANCTION_CATALOG_INTERFACE,
            request
        );
        if (!result.successful()) {
            throw new InterconnectionException(
                "DHO_SANCTION_CATALOG_HTTP_" + result.statusCode,
                "DHO rejected the sanction catalog query"
            );
        }
        if (result.body == null || result.body.isBlank()) return List.of();

        try {
            JsonNode response = mapper.readTree(result.body);
            JsonNode list = response.path("reglamentos");
            if (!list.isArray()) throw invalid("Missing reglamentos array");
            List<Reglamento> out = new ArrayList<>();
            for (JsonNode item : list) {
                if (!item.path("id").canConvertToLong()) throw invalid("Invalid reglamento id");
                out.add(new Reglamento(
                    item.path("id").asLong(),
                    item.path("nombre").asText(""),
                    item.path("descripcion").asText(""),
                    item.path("orden").asText(""),
                    item.path("tipo").asText(""),
                    item.path("nivelFalta").asText(""),
                    item.path("porcentajeDescuento").isIntegralNumber() ? item.path("porcentajeDescuento").asInt() : null
                ));
            }
            return out;
        } catch (InterconnectionException error) {
            throw error;
        } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException error) {
            throw new InterconnectionException(
                "DHO_SANCTION_CATALOG_INVALID_RESPONSE",
                "DHO returned an invalid sanction catalog response",
                error
            );
        }
    }

    private static InterconnectionException invalid(String detail) {
        return new InterconnectionException("DHO_SANCTION_CATALOG_INVALID_RESPONSE", detail);
    }

    /**
     * true solo si DHO respondió con reglamentos configurados. Mientras RRHH no tenga el catálogo listo (o la
     * integración no esté disponible), elegir un reglamento no puede ser obligatorio para registrar/aprobar la sanción.
     */
    public boolean hasEntries(UUID instanceCountryId) {
        try { return !fetch(instanceCountryId).isEmpty(); }
        catch (InterconnectionException error) { return false; }
    }
}
