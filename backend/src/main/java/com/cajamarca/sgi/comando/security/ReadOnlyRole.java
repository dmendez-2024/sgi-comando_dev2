package com.cajamarca.sgi.comando.security;

import io.quarkus.security.identity.SecurityIdentity;

import java.util.Set;

/**
 * Rol de consulta: ve lo mismo que el Presidente (se le suma el rol PRESIDENTE para pasar los @RolesAllowed y el alcance
 * nacional) pero no puede cambiar nada: {@link ReadOnlyAccessFilter} rechaza todo metodo que no sea de lectura.
 */
public final class ReadOnlyRole {
    public static final String ROLE = "CONSULTA";
    /** Rol del que hereda lo que puede ver. */
    public static final String VIEWS_AS = "PRESIDENTE";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private ReadOnlyRole() {}

    public static boolean isReadOnly(SecurityIdentity identity) {
        return identity != null && !identity.isAnonymous() && identity.hasRole(ROLE);
    }

    public static boolean isSafeMethod(String method) {
        return method != null && SAFE_METHODS.contains(method.toUpperCase(java.util.Locale.ROOT));
    }
}
