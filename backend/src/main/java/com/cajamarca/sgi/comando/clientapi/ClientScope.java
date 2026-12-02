package com.cajamarca.sgi.comando.clientapi;

import jakarta.persistence.Query;

import java.util.Set;
import java.util.UUID;

/**
 * Alcance que Comando aplicó al usuario del CCC (contrato, "Contexto del usuario"). Todo listado de la API filtra los
 * puntos con {@link #points(String)}: solo puntos ACTIVE y ASSIGNED de la Instancia País y, para los roles
 * territoriales, solo los de las compañías del {@code user_operational_scope} de la persona.
 */
final class ClientScope {
    /** true: todos los puntos de la Instancia País (roles nacionales o alcance COUNTRY). */
    final boolean all;
    /** Compañías visibles cuando {@link #all} es false (puede quedar vacío: una zona sin compañías no ve puntos). */
    final Set<UUID> companyIds;
    /** Lo que se informa en IF02 {@code scope}. */
    final String type;
    final UUID id;
    final String label;

    private ClientScope(boolean all, Set<UUID> companyIds, String type, UUID id, String label) {
        this.all = all;
        this.companyIds = companyIds == null ? Set.of() : Set.copyOf(companyIds);
        this.type = type;
        this.id = id;
        this.label = label;
    }

    static ClientScope country(UUID instanceCountryId) {
        return new ClientScope(true, Set.of(), "PE", instanceCountryId, "Todos los clientes");
    }

    static ClientScope companies(Set<UUID> companyIds, String type, UUID id, String label) {
        return new ClientScope(false, companyIds, type, id, label);
    }

    /** true si el alcance no puede ver ningún punto (las consultas responden vacío sin ir a la base). */
    boolean empty() {
        return !all && companyIds.isEmpty();
    }

    /**
     * Condición SQL de los puntos visibles sobre el alias {@code p} de la tabla {@code point}. Usa {@code :t} (Instancia
     * País) y, si aplica, {@code :scopeCompanies}; ver {@link #bind(Query)}.
     */
    String points(String p) {
        String base = p + ".instance_country_id=:t and " + p + ".status='ACTIVE' and " + p + ".operational_assignment_status='ASSIGNED'";
        return all ? base : base + " and " + p + ".company_id in (:scopeCompanies)";
    }

    /** Agrega a la consulta el parámetro de compañías si el alcance lo usa. */
    <Q extends Query> Q bind(Q query) {
        if (!all) query.setParameter("scopeCompanies", companyIds);
        return query;
    }
}
