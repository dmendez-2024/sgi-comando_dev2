package com.cajamarca.sgi.comando.rrhh;

/**
 * Niveles de utilización de Gerencia (diapositiva 15, Sistemas diciembre 2026). Única regla de clasificación para
 * Recurso Humano y Subutilización: la pantalla solo traduce la clave a texto y color.
 *
 * <pre>
 * none        0 %                Sin utilización              Intervención inmediata
 * critical    más de 0, < 50     Subutilización crítica       Prioridad muy alta
 * significant 50 a < 80          Subutilización significativa Prioridad alta
 * moderate    80 a < 95          Subutilización moderada      Capacidad aprovechable
 * adequate    95 a 100           Utilización adecuada         Monitoreo ordinario
 * over        más de 100         Sobreasignación
 * </pre>
 *
 * Para cambiar un límite se cambia aquí y solo aquí.
 */
public final class UtilizationLevels {
    private UtilizationLevels() {}

    public static final double CRITICAL_BELOW = 50, SIGNIFICANT_BELOW = 80, MODERATE_BELOW = 95, ADEQUATE_UP_TO = 100;
    /** Tolerancia para no clasificar mal por decimales de coma flotante (p. ej. 94,9999999 por 95). */
    private static final double EPS = 1e-9;

    /** Clave del nivel o null si no hay porcentaje válido (no se clasifica un resultado sin datos). */
    public static String of(Double pct) {
        if (pct == null || pct.isNaN()) return null;
        if (pct > ADEQUATE_UP_TO + EPS) return "over";
        if (pct >= MODERATE_BELOW - EPS) return "adequate";
        if (pct >= SIGNIFICANT_BELOW - EPS) return "moderate";
        if (pct >= CRITICAL_BELOW - EPS) return "significant";
        if (pct > EPS) return "critical";
        return "none";
    }

    /** Niveles de subutilización (por debajo del 95 %). */
    public static boolean underutilized(String level) {
        return "none".equals(level) || "critical".equals(level) || "significant".equals(level) || "moderate".equals(level);
    }
}
