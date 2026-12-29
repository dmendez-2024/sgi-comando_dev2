package com.cajamarca.sgi.comando.assignments;

import jakarta.enterprise.context.ApplicationScoped;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@ApplicationScoped
public class AssignmentRolePolicy {
    private static final Set<String> ASSIGNABLE_KEYS = Set.of(
        key("Agente de Seguridad"),
        key("AGENTE_SEGURIDAD"),
        key("Agente de Consola de Monitoreo Senior"),
        key("Supervisor de Seguridad"),
        key("Supervisor de Seguridad CL"),
        key("Monitor"),
        key("Escolta Líder"),
        key("Escolta Líder JT"),
        key("Responsable de Punto")
    );

    private static final List<String> ASSIGNABLE_ROLE_CODES = List.of(
        "Agente de Seguridad",
        "Agente de Consola de Monitoreo Senior",
        "Supervisor de Seguridad",
        "Supervisor de Seguridad CL",
        "Monitor",
        "Escolta Líder",
        "Escolta Líder JT",
        "Responsable de Punto",
        "AGENTE_SEGURIDAD",
        "SUPERVISOR_SEGURIDAD",
        "MONITOR",
        "ESCOLTA_SEGURIDAD"
    );

    /** NARE scope used by Dashboard Human Factor; coordination-layer roles are intentionally excluded. */
    private static final List<String> HUMAN_FACTOR_NARE_ROLE_CODES = List.of(
        "Agente de Seguridad",
        "AGENTE_SEGURIDAD",
        "Monitor",
        "MONITOR",
        "Escolta Líder",
        "Escolta Líder JT",
        "ESCOLTA_SEGURIDAD"
    );

    public List<String> assignableRoleCodes() { return ASSIGNABLE_ROLE_CODES; }

    public List<String> humanFactorNareRoleCodes() { return HUMAN_FACTOR_NARE_ROLE_CODES; }

    public boolean isAssignable(String roleCode) { return ASSIGNABLE_KEYS.contains(key(roleCode)); }

    /** Operational filter grouping only; the employee's RRHH role is never rewritten. */
    public String personnelFilterRole(String roleCode) {
        String role = key(roleCode);
        return role.equals("AGENTE_SEGURIDAD") || role.equals(key("Agente de Seguridad"))
            || role.equals(key("Responsable de Punto")) ? "AGENTE_SEGURIDAD" : roleCode;
    }

    public List<String> roleCodesForFilter(String roleCode) {
        return "AGENTE_SEGURIDAD".equals(personnelFilterRole(roleCode))
            ? List.of("Agente de Seguridad", "AGENTE_SEGURIDAD", "Responsable de Punto")
            : List.of(roleCode);
    }

    /** Cargo que pide un Puesto de Coordinación según su tipo. */
    public String coordinationRequiredRole(String postType) { return "SUPERVISION".equals(postType) ? "SUPERVISOR_SEGURIDAD" : "MONITOR"; }

    public boolean matchesRequiredRole(String requiredRoleCode, String employeeRoleCode) {
        String required = key(requiredRoleCode);
        String employee = key(employeeRoleCode);
        if (required.equals(employee)) return true;
        return switch (required) {
            case "AGENTE_SEGURIDAD", "AGENTE_DE_SEGURIDAD" -> employee.equals("AGENTE_SEGURIDAD")
                || employee.equals(key("Agente de Seguridad"))
                || employee.equals(key("Responsable de Punto"))
                || employee.equals(key("Agente de Consola de Monitoreo Senior"));
            case "SUPERVISOR_SEGURIDAD" -> employee.equals(key("Supervisor de Seguridad"))
                || employee.equals(key("Supervisor de Seguridad CL"));
            case "MONITOR" -> employee.equals(key("Monitor"))
                || employee.equals(key("Agente de Consola de Monitoreo Senior"));
            case "ESCOLTA_SEGURIDAD" -> employee.equals(key("Escolta Líder"))
                || employee.equals(key("Escolta Líder JT"));
            default -> false;
        };
    }

    private static String key(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "")
            .replace('-', '_')
            .replace(' ', '_')
            .toUpperCase(Locale.ROOT);
    }
}
