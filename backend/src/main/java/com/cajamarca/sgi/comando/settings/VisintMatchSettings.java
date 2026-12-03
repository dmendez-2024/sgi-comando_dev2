package com.cajamarca.sgi.comando.settings;

import com.cajamarca.sgi.comando.visint.MatchThreshold;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;

import java.util.List;
import java.util.UUID;

/**
 * Umbral de coincidencia por defecto de VISINT (fotos del lugar: patrullas, consignas, bitácora y fotos del puesto del relevo),
 * por instancia (país). Se maneja solo por base, en operational_setting (V168 lo crea en 0.70; V208 lo deja en 0.50):
 *   visint.match_threshold  '0.00'–'1.00'   (sin fila o ilegible: 0.50)
 * Rige cuando la tarea no tiene umbral propio. Se lee en cada revisión: un cambio en la base aplica a las siguientes, sin reiniciar.
 * El rostro del relevo tiene su propio ajuste ({@link VisintFaceSettings}).
 */
@ApplicationScoped
public class VisintMatchSettings {
    public static final String THRESHOLD_KEY = "visint.match_threshold";
    public static final double DEFAULT_THRESHOLD = 0.50;

    @Inject EntityManager em;

    /** Umbral por defecto (0 a 1, dos decimales) de la instancia. */
    public double threshold(UUID instance) {
        String v = value(instance, THRESHOLD_KEY);
        if (v == null) return DEFAULT_THRESHOLD;
        try { return MatchThreshold.normalize(Double.parseDouble(v.trim())); }
        catch (RuntimeException e) { return DEFAULT_THRESHOLD; }
    }

    @SuppressWarnings("unchecked")
    String value(UUID instance, String key) {
        List<Object> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", instance).setParameter("k", key).getResultList();
        return rows.isEmpty() || rows.get(0) == null ? null : rows.get(0).toString();
    }
}
