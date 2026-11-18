package com.cajamarca.sgi.comando.settings;

import com.cajamarca.sgi.comando.visint.MatchThreshold;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.*;

/**
 * Validación del rostro del agente entrante en el relevo (VISINT FACE), por instancia (país). Se maneja solo por base,
 * en operational_setting:
 *   visint.relief_face.enabled          'true' / 'false'  (sin fila: apagada)
 *   visint.relief_face.match_threshold  '0.00'–'1.00'     (sin fila o ilegible: 0.60)
 * Se lee en cada relevo: un cambio en la base rige para los relevos siguientes, sin reiniciar.
 */
@ApplicationScoped
public class VisintFaceSettings {
    public static final String ENABLED_KEY = "visint.relief_face.enabled";
    public static final String THRESHOLD_KEY = "visint.relief_face.match_threshold";
    /** Umbral sugerido por la Guía de integración VISINT para domain=face (provisional, calibrar con fotos reales). */
    public static final double DEFAULT_THRESHOLD = 0.60;

    @Inject EntityManager em;

    /** true si la instancia valida el rostro del entrante en el relevo. */
    public boolean enabled(UUID instance) {
        String v = value(instance, ENABLED_KEY);
        return v != null && Boolean.parseBoolean(v.trim());
    }

    /** Umbral de coincidencia (0 a 1, dos decimales) que se envía a VISINT para el rostro. */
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
