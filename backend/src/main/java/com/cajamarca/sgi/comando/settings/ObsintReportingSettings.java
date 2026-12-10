package com.cajamarca.sgi.comando.settings;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jboss.logging.Logger;

/**
 * Cortes de Reportería OBSINT, por instancia. Solo en operational_setting (V225 los crea; no se pisan si ya se cambiaron):
 *   obsint.reporting.enabled               'true'          publicación automática del consolidado
 *   obsint.reporting.catchup_days          '21'            días hacia atrás que revisa cuando está encendida (1–366)
 *   obsint.reporting.proposed_weekly_cut   'lunes 07:50'   horario propuesto, visible en la pantalla hasta que Operaciones lo confirme
 * Sin fila o con un valor ilegible rige el valor por defecto. Se lee en cada ciclo: un cambio en la base rige sin reiniciar.
 */
@ApplicationScoped
public class ObsintReportingSettings {
    private static final Logger LOG = Logger.getLogger(ObsintReportingSettings.class);
    public static final String ENABLED = "obsint.reporting.enabled";
    public static final String CATCHUP_DAYS = "obsint.reporting.catchup_days";
    public static final String PROPOSED_WEEKLY_CUT = "obsint.reporting.proposed_weekly_cut";
    public static final int DEFAULT_CATCHUP_DAYS = 21;
    public static final String DEFAULT_WEEKLY_CUT = "lunes 07:50";

    @Inject EntityManager em;

    public boolean enabled(UUID instance) { return "true".equals(text(instance, ENABLED, "true").toLowerCase(Locale.ROOT)); }

    public int catchupDays(UUID instance) {
        String value = text(instance, CATCHUP_DAYS, String.valueOf(DEFAULT_CATCHUP_DAYS));
        try {
            int days = Integer.parseInt(value.trim());
            if (days >= 1 && days <= 366) return days;
        } catch (NumberFormatException ignored) { /* valor por defecto */ }
        LOG.warnf("obsint_reporting_setting_invalid key=%s value=%s default=%s", CATCHUP_DAYS, value, DEFAULT_CATCHUP_DAYS);
        return DEFAULT_CATCHUP_DAYS;
    }

    public String proposedWeeklyCut(UUID instance) {
        String value = text(instance, PROPOSED_WEEKLY_CUT, DEFAULT_WEEKLY_CUT).trim();
        return value.isEmpty() ? DEFAULT_WEEKLY_CUT : value;
    }

    @SuppressWarnings("unchecked")
    private String text(UUID instance, String key, String fallback) {
        List<Object> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", instance).setParameter("k", key).getResultList();
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).toString().isBlank()) return fallback;
        return rows.get(0).toString();
    }
}
