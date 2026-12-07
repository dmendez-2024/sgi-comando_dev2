package com.cajamarca.sgi.comando.settings;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.util.*;

/**
 * Margen para cambiar una asignación antes de que empiece su turno, por instancia (país). Se maneja solo por base,
 * en operational_setting:
 *   assignments.edit_margin_minutes  minutos (0–1440; sin fila o ilegible: 60)
 * Un turno se puede asignar, reemplazar o retirar desde Asignaciones (Borrador o publicado) hasta ese margen antes de su
 * inicio; después, solo la cobertura de incidentes de Consola lo cambia. Se lee en cada operación: rige sin reiniciar.
 */
@ApplicationScoped
public class AssignmentEditSettings {
    public static final String MARGIN_KEY = "assignments.edit_margin_minutes";
    public static final int DEFAULT_MARGIN_MINUTES = 60;
    static final int MAX_MARGIN_MINUTES = 1440;

    @Inject EntityManager em;

    public Duration margin(UUID instance) { return Duration.ofMinutes(minutes(value(instance))); }

    static int minutes(String value) {
        if (value == null) return DEFAULT_MARGIN_MINUTES;
        try {
            int m = Integer.parseInt(value.trim());
            return m < 0 || m > MAX_MARGIN_MINUTES ? DEFAULT_MARGIN_MINUTES : m;
        } catch (RuntimeException e) { return DEFAULT_MARGIN_MINUTES; }
    }

    @SuppressWarnings("unchecked")
    String value(UUID instance) {
        List<Object> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", instance).setParameter("k", MARGIN_KEY).getResultList();
        return rows.isEmpty() || rows.get(0) == null ? null : rows.get(0).toString();
    }
}
