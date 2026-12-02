package com.cajamarca.sgi.comando.clientapi;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Alcance territorial de un rol del CCC (DIRECTOR_ZONA, COORDINADOR_COMPANIA, ASISTENTE_OPERACIONES): el
 * {@code user_operational_scope} de la persona (X-User-Persona-Id), con las mismas reglas que Comando ya aplica a
 * SIC:RRMM ({@code RrmmPersonOperationalStructure}): COUNTRY, ZONE, REGION (incluidas las regiones secundarias de
 * {@code company_region}) y COMPANY. El turno del monitor no da alcance en el CCC.
 */
@ApplicationScoped
public class ClientScopeResolver {
    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    @Transactional
    ClientScope forPersona(UUID t, long personaId) {
        ClientSql.timeout(em, timeoutMs);
        List<Object[]> grants = ClientSql.rows(em.createNativeQuery("""
            select s.scope_type, s.scope_id, coalesce(z.name, r.name, c.name)
            from user_operational_scope s
            left join territory_zone z on s.scope_type='ZONE' and z.id=s.scope_id and z.instance_country_id=s.instance_country_id
            left join territory_region r on s.scope_type='REGION' and r.id=s.scope_id and r.instance_country_id=s.instance_country_id
            left join company c on s.scope_type='COMPANY' and c.id=s.scope_id and c.instance_country_id=s.instance_country_id
            where s.instance_country_id=:t and s.persona_id=:person
            order by s.scope_type, 3
            """).setParameter("t", t).setParameter("person", personaId));
        if (grants.isEmpty())
            throw ClientApiException.scopeMismatch("La persona no tiene alcance operativo (user_operational_scope) en SGI Comando.");
        if (grants.stream().anyMatch(g -> "COUNTRY".equals(Rows.str(g[0])))) return ClientScope.country(t);

        List<?> ids = em.createNativeQuery("""
            select c.id from company c where c.instance_country_id=:t and exists (
              select 1 from user_operational_scope s where s.instance_country_id=c.instance_country_id and s.persona_id=:person
              and ((s.scope_type='COMPANY' and s.scope_id=c.id)
                or (s.scope_type='ZONE' and s.scope_id=c.zone_id)
                or exists (
                  select 1 from company_region cr
                  join territory_region r on r.id=cr.region_id and r.instance_country_id=cr.instance_country_id
                  where cr.instance_country_id=c.instance_country_id and cr.company_id=c.id
                    and ((s.scope_type='REGION' and s.scope_id=r.id) or (s.scope_type='ZONE' and s.scope_id=r.zone_id))
                )
                or (c.region_id is not null and not exists (
                  select 1 from company_region cr where cr.instance_country_id=c.instance_country_id and cr.company_id=c.id
                ) and exists (
                  select 1 from territory_region r where r.instance_country_id=c.instance_country_id and r.id=c.region_id
                    and ((s.scope_type='REGION' and s.scope_id=r.id) or (s.scope_type='ZONE' and s.scope_id=r.zone_id))
                )))
            )
            """).setParameter("t", t).setParameter("person", personaId).getResultList();
        Set<UUID> companies = new LinkedHashSet<>();
        for (Object id : ids) companies.add(Rows.uuid(id));

        // Etiqueta del encabezado del CCC: "Zona Norte", "Compañía Piura – La Libertad" o varias separadas por coma.
        String type = broadest(grants);
        List<String> labels = new ArrayList<>();
        for (Object[] g : grants) labels.add(label(Rows.str(g[0]), Rows.text(g[2])));
        UUID id = grants.size() == 1 ? Rows.uuid(grants.getFirst()[1]) : null;
        return ClientScope.companies(companies, type, id, join(labels));
    }

    private static String broadest(List<Object[]> grants) {
        for (String type : List.of("ZONE", "REGION", "COMPANY"))
            for (Object[] g : grants) if (type.equals(Rows.str(g[0]))) return type;
        return "COMPANY";
    }

    static String label(String type, String name) {
        String prefix = switch (type == null ? "" : type) {
            case "ZONE" -> "Zona";
            case "REGION" -> "Región";
            default -> "Compañía";
        };
        if (name == null) return prefix + " sin nombre";
        return name.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT)) ? name : prefix + " " + name;
    }

    static String join(List<String> labels) {
        List<String> unique = labels.stream().distinct().toList();
        if (unique.size() <= 3) return String.join(", ", unique);
        return String.join(", ", unique.subList(0, 3)) + " y " + (unique.size() - 3) + " más";
    }
}
