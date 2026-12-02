package com.cajamarca.sgi.comando.communication;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.util.List;

/**
 * Usuario de la web que envía: dueño de sus conversaciones. Usuario = principal (correo con IDENT, usuario con UAT).
 * El nombre sale de employee_operational_snapshot por su persona_id (del token de IDENT o, con usuario UAT, de
 * operator_employee_binding, igual que MonitorShiftScope) o por su correo corporativo; si no, app_user.display_name o el
 * principal. El cargo es el nombre de su Rol en el catálogo rbac/roles.json (el que SGI publica en IDENT), no el de DHO.
 */
@RequestScoped
public class CommunicationSender {
    @Inject SecurityIdentity identity;
    @Inject TenantContext tenant;
    @Inject EntityManager em;

    public record Sender(String username, Long personaId, String name, String role) {}

    private Sender cached;

    @Inject CommunicationConfig config;

    public String username() { return identity.getPrincipal().getName(); }

    /** Solo Presidencia y Gerencia General (sgi.communication.one-way-roles) envían mensajes unidireccionales. */
    public boolean canSendOneWay() {
        return identity != null && !identity.isAnonymous() && config.oneWayRoles().stream().anyMatch(identity::hasRole);
    }

    /**
     * Solo Presidencia, Gerencia General y Director Nacional de Operaciones (sgi.communication.official-roles). Decide el
     * Rol principal del usuario (el primero de WEB_ROLES, el mismo que se muestra como cargo), no cualquiera de sus roles:
     * un usuario (p. ej. UAT) que además tenga uno de esos roles pero cuyo Rol principal sea otro no ve el botón.
     */
    public boolean canSendOfficial() {
        String role = webRoleCode();
        return role != null && config.officialRoles().contains(role);
    }

    public Sender current() {
        if (cached != null) return cached;
        String username = username();
        Long persona = persona(username);
        String name = null;
        if (persona != null) {
            List<?> rows = em.createNativeQuery("""
                select full_name from employee_operational_snapshot
                where instance_country_id=:tenant and persona_id=:persona order by updated_from_source_at desc limit 1""")
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("persona", persona).getResultList();
            if (!rows.isEmpty() && rows.getFirst() != null) name = rows.getFirst().toString();
        }
        // Sin empleado por persona_id (el token no lo trae o la persona no está en el snapshot): por correo corporativo.
        if ((name == null || name.isBlank()) && username.contains("@")) {
            List<?> rows = em.createNativeQuery("""
                select full_name from employee_operational_snapshot
                where instance_country_id=:tenant and lower(corporate_email)=lower(:email) order by updated_from_source_at desc limit 1""")
                .setParameter("tenant", tenant.instanceCountryId()).setParameter("email", username).getResultList();
            if (!rows.isEmpty() && rows.getFirst() != null) name = rows.getFirst().toString();
        }
        if (name == null || name.isBlank()) {
            List<?> rows = em.createNativeQuery("select display_name from app_user where username=:username and instance_country_id=:tenant")
                .setParameter("username", username).setParameter("tenant", tenant.instanceCountryId()).getResultList();
            // Con IDENT no hay app_user: queda el correo y CommunicationNames arma "Apellido. I" desde él.
            name = rows.isEmpty() || rows.getFirst() == null ? username : rows.getFirst().toString();
        }
        // Cargo = Rol del usuario en el catálogo rbac (PRESIDENTE → "Presidente"), no el cargo de DHO.
        cached = new Sender(username, persona, trim(name, 200), trim(webRole(), 120));
        return cached;
    }

    /** Compañía a la que pertenece el usuario (su empleado en employee_operational_snapshot); null si no tiene persona. */
    public java.util.UUID companyId() {
        Long persona = current().personaId();
        if (persona == null) return null;
        List<?> rows = em.createNativeQuery("""
            select company_id from employee_operational_snapshot
            where instance_country_id=:tenant and persona_id=:persona order by updated_from_source_at desc limit 1""")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("persona", persona).getResultList();
        if (rows.isEmpty() || rows.getFirst() == null) return null;
        Object v = rows.getFirst();
        return v instanceof java.util.UUID u ? u : java.util.UUID.fromString(v.toString());
    }

    private Long persona(String username) {
        Long fromToken = IdentIdentity.personaId(identity);
        if (fromToken != null) return fromToken;
        List<?> rows = em.createNativeQuery("""
            select e.persona_id from operator_employee_binding b
            join employee_operational_snapshot e on e.instance_country_id=b.instance_country_id and e.employee_id=b.employee_id
            where b.instance_country_id=:tenant and b.username=:username and b.active and e.persona_id is not null""")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("username", username).setMaxResults(1).getResultList();
        return rows.isEmpty() ? null : ((Number) rows.getFirst()).longValue();
    }

    /** Roles de la pantalla Comunicación, del más alto al más bajo: si el usuario tiene varios, se muestra el primero. */
    static final List<String> WEB_ROLES = List.of("PRESIDENTE", "GERENCIA_GENERAL", "DIRECTOR_OPERACIONES_LATAM", "DIRECTOR_OPERACIONES_NACIONAL",
        "DIRECTOR_NACIONAL", "DIRECTOR_ZONAL", "JEFE_REGIONAL", "COORDINADOR_COMPANIA", "ASISTENTE_COORDINACION", "MONITOR");

    /** Nombre del Rol del usuario (catálogo rbac), o null si no tiene uno de la pantalla. */
    String webRole() {
        String code = webRoleCode();
        return code == null ? null : CommunicationNames.roleLabel(code);
    }

    /** Código del Rol principal del usuario en la pantalla (PRESIDENTE, GERENCIA_GENERAL…), o null. */
    String webRoleCode() {
        if (identity == null || identity.isAnonymous()) return null;
        return WEB_ROLES.stream().filter(identity::hasRole).findFirst().orElse(null);
    }

    private static String trim(String value, int max) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        return v.length() <= max ? v : v.substring(0, max);
    }
}
