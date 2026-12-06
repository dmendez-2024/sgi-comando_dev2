package com.cajamarca.sgi.comando.settings;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.jboss.logging.Logger;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Ajustes de los procesos automáticos de sanciones, por instancia (país). Se manejan solo por base, en
 * operational_setting (sin application.properties ni variables de entorno):
 *
 *   sanction.impugnation_window_hours        '72'                 plazo para impugnar, desde el aviso REGISTRADA de DHO
 *   sanction.auto_firm.enabled               'true'               firme sola al vencer el plazo sin impugnación
 *   sanction.auto_firm.interval_seconds      '300'                cada cuánto revisa vencimientos
 *   sanction.auto_firm.batch_size            '50'                 sanciones que deja firmes por revisión
 *   sanction.system.enabled                  'true'               interruptor general de las sanciones automáticas del sistema
 *   sanction.system.patrol_enabled           'true'               sanción leve por patrulla sin nada hecho (al terminar su ventana)
 *   sanction.system.consignment_shift_enabled 'true'              sanción por consigna «todo el tiempo» no cumplida (al cerrar el turno)
 *   sanction.system.consignment_range_enabled 'true'              sanción por consigna con rango específico no cumplida (al terminar su rango)
 *   sanction.system.interval_seconds         '120'                cada cuánto busca faltas nuevas
 *   sanction.system.batch_size               '50'                 faltas que convierte en sanción por revisión
 *   sanction.system.lookback_hours           '48'                 antigüedad máxima de las faltas que toma
 *   sanction.system.patrol_severity          'LOW'                LOW | MEDIUM | HIGH
 *   sanction.system.consignment_severity     'LOW'                LOW | MEDIUM | HIGH  consigna «todo el tiempo» (vale hasta terminar el turno)
 *   sanction.system.consignment_range_severity 'LOW'              LOW | MEDIUM | HIGH  consigna con rango específico (calendario): se sanciona apenas termina su rango
 *   sanction.system.zone                     'America/Guayaquil'  zona de la hora escrita en la descripción
 *   sanction.simulator.enabled               'false'              simulador de pruebas sin token (/api/internal/sanctions/simulator)
 *   sanction.dho_v2.enabled                  'false'              envío a DHO con registroComando v2 (registro único de sanciones)
 *   sanction.delivery_retry.enabled          'false'              reintento sin token de envíos fallidos (/api/internal/sanctions/delivery-retry)
 *
 * Sin fila o con un valor ilegible rige el valor por defecto de esta tabla (y se avisa en el log).
 * Se leen en cada ciclo: un cambio en la base rige sin reiniciar.
 */
@ApplicationScoped
public class SanctionSettings {
    private static final Logger LOG = Logger.getLogger(SanctionSettings.class);
    private static final Set<String> SEVERITIES = Set.of("LOW", "MEDIUM", "HIGH");

    public static final String IMPUGNATION_WINDOW = "sanction.impugnation_window_hours";
    public static final String AUTO_FIRM_ENABLED = "sanction.auto_firm.enabled";
    public static final String AUTO_FIRM_INTERVAL = "sanction.auto_firm.interval_seconds";
    public static final String AUTO_FIRM_BATCH = "sanction.auto_firm.batch_size";
    public static final String SYSTEM_ENABLED = "sanction.system.enabled";
    public static final String SYSTEM_PATROL_ENABLED = "sanction.system.patrol_enabled";
    public static final String SYSTEM_CONSIGNMENT_SHIFT_ENABLED = "sanction.system.consignment_shift_enabled";
    public static final String SYSTEM_CONSIGNMENT_RANGE_ENABLED = "sanction.system.consignment_range_enabled";
    public static final String SYSTEM_INTERVAL = "sanction.system.interval_seconds";
    public static final String SYSTEM_BATCH = "sanction.system.batch_size";
    public static final String SYSTEM_LOOKBACK = "sanction.system.lookback_hours";
    public static final String SYSTEM_PATROL_SEVERITY = "sanction.system.patrol_severity";
    public static final String SYSTEM_CONSIGNMENT_SEVERITY = "sanction.system.consignment_severity";
    public static final String SYSTEM_CONSIGNMENT_RANGE_SEVERITY = "sanction.system.consignment_range_severity";
    public static final String SYSTEM_ZONE = "sanction.system.zone";
    public static final String SIMULATOR_ENABLED = "sanction.simulator.enabled";
    public static final String DHO_V2_ENABLED = "sanction.dho_v2.enabled";
    public static final String DELIVERY_RETRY_ENABLED = "sanction.delivery_retry.enabled";

    /** Valores por defecto: los mismos que crean las migraciones V172, V173, V174 y V182. */
    public static final Map<String, String> DEFAULTS = Map.ofEntries(
        Map.entry(IMPUGNATION_WINDOW, "72"),
        Map.entry(AUTO_FIRM_ENABLED, "true"),
        Map.entry(AUTO_FIRM_INTERVAL, "300"),
        Map.entry(AUTO_FIRM_BATCH, "50"),
        Map.entry(SYSTEM_ENABLED, "true"),
        Map.entry(SYSTEM_PATROL_ENABLED, "true"),
        Map.entry(SYSTEM_CONSIGNMENT_SHIFT_ENABLED, "true"),
        Map.entry(SYSTEM_CONSIGNMENT_RANGE_ENABLED, "true"),
        Map.entry(SYSTEM_INTERVAL, "120"),
        Map.entry(SYSTEM_BATCH, "50"),
        Map.entry(SYSTEM_LOOKBACK, "48"),
        Map.entry(SYSTEM_PATROL_SEVERITY, "LOW"),
        Map.entry(SYSTEM_CONSIGNMENT_SEVERITY, "LOW"),
        Map.entry(SYSTEM_CONSIGNMENT_RANGE_SEVERITY, "LOW"),
        Map.entry(SYSTEM_ZONE, "America/Guayaquil"),
        Map.entry(SIMULATOR_ENABLED, "false"),
        Map.entry(DHO_V2_ENABLED, "false"),
        Map.entry(DELIVERY_RETRY_ENABLED, "false")
    );

    public record AutoFirm(boolean enabled, Duration interval, int batchSize) {}
    public record SystemFaults(boolean enabled, boolean patrolEnabled, boolean consignmentShiftEnabled, boolean consignmentRangeEnabled, Duration interval, int batchSize, Duration lookback,
                               String patrolSeverity, String consignmentSeverity, String consignmentRangeSeverity, ZoneId zone) {}

    @Inject EntityManager em;

    /** Plazo para impugnar (1 a 720 h); corre desde que DHO confirma REGISTRADA. */
    public Duration impugnationWindow(UUID instance) { return impugnationWindow(values(instance)); }

    public static Duration impugnationWindow(Map<String, String> v) {
        return Duration.ofHours(integer(v, IMPUGNATION_WINDOW, 1, 720));
    }

    public AutoFirm autoFirm(UUID instance) { return autoFirm(values(instance)); }

    public SystemFaults systemFaults(UUID instance) { return systemFaults(values(instance)); }

    /** Simulador de pruebas (sin token): apagado salvo que la base diga 'true'. */
    public boolean simulatorEnabled(UUID instance) { return simulatorEnabled(values(instance)); }

    public static boolean simulatorEnabled(Map<String, String> v) { return bool(v, SIMULATOR_ENABLED); }

    /**
     * Envío a DHO con el contrato v2 (registroComando): apagado salvo que la base diga 'true'. Apagado, las
     * sanciones de supervisión quedan en cola y las de incidentes usan el envío anterior.
     */
    public boolean dhoV2Enabled(UUID instance) { return dhoV2Enabled(values(instance)); }

    public static boolean dhoV2Enabled(Map<String, String> v) { return bool(v, DHO_V2_ENABLED); }

    /** Reintento sin token de los envíos a DHO que quedaron FAILED: apagado salvo que la base diga 'true'. */
    public boolean deliveryRetryEnabled(UUID instance) { return deliveryRetryEnabled(values(instance)); }

    public static boolean deliveryRetryEnabled(Map<String, String> v) { return bool(v, DELIVERY_RETRY_ENABLED); }

    public static AutoFirm autoFirm(Map<String, String> v) {
        return new AutoFirm(bool(v, AUTO_FIRM_ENABLED), Duration.ofSeconds(integer(v, AUTO_FIRM_INTERVAL, 30, 86_400)),
            integer(v, AUTO_FIRM_BATCH, 1, 500));
    }

    public static SystemFaults systemFaults(Map<String, String> v) {
        return new SystemFaults(bool(v, SYSTEM_ENABLED), bool(v, SYSTEM_PATROL_ENABLED), bool(v, SYSTEM_CONSIGNMENT_SHIFT_ENABLED),
            bool(v, SYSTEM_CONSIGNMENT_RANGE_ENABLED), Duration.ofSeconds(integer(v, SYSTEM_INTERVAL, 30, 86_400)),
            integer(v, SYSTEM_BATCH, 1, 500), Duration.ofHours(integer(v, SYSTEM_LOOKBACK, 1, 720)),
            severity(v, SYSTEM_PATROL_SEVERITY), severity(v, SYSTEM_CONSIGNMENT_SEVERITY), severity(v, SYSTEM_CONSIGNMENT_RANGE_SEVERITY), zone(v));
    }

    @SuppressWarnings("unchecked")
    Map<String, String> values(UUID instance) {
        List<Object[]> rows = em.createNativeQuery(
                "select setting_key,setting_value from operational_setting where instance_country_id=:t and setting_key like 'sanction.%'")
            .setParameter("t", instance).getResultList();
        Map<String, String> out = new HashMap<>();
        for (Object[] r : rows) if (r[1] != null) out.put(r[0].toString(), r[1].toString().trim());
        return out;
    }

    private static String raw(Map<String, String> v, String key) {
        String value = v.get(key);
        return value == null || value.isBlank() ? DEFAULTS.get(key) : value.trim();
    }

    private static boolean bool(Map<String, String> v, String key) {
        String value = raw(v, key).toLowerCase(Locale.ROOT);
        if (value.equals("true") || value.equals("false")) return Boolean.parseBoolean(value);
        return fallback(key, value, Boolean.parseBoolean(DEFAULTS.get(key)));
    }

    private static int integer(Map<String, String> v, String key, int min, int max) {
        String value = raw(v, key);
        try {
            int n = Integer.parseInt(value);
            if (n >= min && n <= max) return n;
        } catch (NumberFormatException ignored) { /* cae al valor por defecto */ }
        return fallback(key, value, Integer.parseInt(DEFAULTS.get(key)));
    }

    private static String severity(Map<String, String> v, String key) {
        String value = raw(v, key).toUpperCase(Locale.ROOT);
        return SEVERITIES.contains(value) ? value : fallback(key, value, DEFAULTS.get(key));
    }

    private static ZoneId zone(Map<String, String> v) {
        String value = raw(v, SYSTEM_ZONE);
        try { return ZoneId.of(value); }
        catch (DateTimeException e) { return ZoneId.of(fallback(SYSTEM_ZONE, value, DEFAULTS.get(SYSTEM_ZONE))); }
    }

    private static <T> T fallback(String key, String value, T def) {
        LOG.warnf("sanction_setting_invalid key=%s value=%s default=%s", key, value, def);
        return def;
    }
}
