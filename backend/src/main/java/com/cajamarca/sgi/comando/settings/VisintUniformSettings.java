package com.cajamarca.sgi.comando.settings;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.*;

/**
 * VISINT Porte (uniforme y presentación del agente entrante en el relevo), por instancia (país). Se maneja solo por base,
 * en operational_setting: visint.relief_uniform.enabled 'true' / 'false' (sin fila: apagada; V258 la deja en 'true').
 */
@ApplicationScoped
public class VisintUniformSettings {
    public static final String ENABLED_KEY = "visint.relief_uniform.enabled";

    @Inject EntityManager em;

    @SuppressWarnings("unchecked")
    public boolean enabled(UUID instance) {
        List<Object> rows = em.createNativeQuery("select setting_value from operational_setting where instance_country_id=:t and setting_key=:k")
            .setParameter("t", instance).setParameter("k", ENABLED_KEY).getResultList();
        return !rows.isEmpty() && rows.get(0) != null && Boolean.parseBoolean(rows.get(0).toString().trim());
    }
}
