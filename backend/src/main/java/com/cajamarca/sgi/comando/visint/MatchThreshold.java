package com.cajamarca.sgi.comando.visint;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ForbiddenException;
import io.quarkus.security.identity.SecurityIdentity;
import java.math.*;
import java.util.*;

/** Umbral de coincidencia de VISINT (matchThreshold): 0.00 a 1.00, dos decimales. null = predeterminado de SGI. */
public final class MatchThreshold {
    private static final Set<String> EDITOR_ROLES = Set.of(
        "PRESIDENTE", "GERENCIA_GENERAL", "DIRECTOR_OPERACIONES_NACIONAL", "DIRECTOR_NACIONAL"
    );
    /** Hasta este valor el umbral es bajo: VISINT podría aceptar fotos poco parecidas a las estándar. */
    public static final double LOW = 0.40;
    private MatchThreshold() {}

    /** Valida y redondea a dos decimales el umbral que llega de la web. */
    public static Double normalize(Double value) {
        if (value == null) return null;
        if (value.isNaN() || value < 0 || value > 1) throw new BadRequestException("El umbral de coincidencia debe estar entre 0.00 y 1.00");
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /** Impide modificar el porcentaje desde la API a cualquier otro Rol. Un valor igual al guardado no cuenta como cambio. */
    public static void requireEditorForChange(SecurityIdentity identity, Double current, Double requested) {
        if (Objects.equals(current, requested) || canEdit(identity.getRoles())) return;
        throw new ForbiddenException("Solo Presidencia, Gerencia General y Dirección Nacional pueden modificar el porcentaje de VISINT");
    }

    static boolean canEdit(Set<String> roles) { return roles != null && roles.stream().anyMatch(EDITOR_ROLES::contains); }

    /** Texto que se envía a VISINT: siempre con dos decimales y punto (por ejemplo, "0.60"). */
    public static String format(double value) { return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toPlainString(); }
}
