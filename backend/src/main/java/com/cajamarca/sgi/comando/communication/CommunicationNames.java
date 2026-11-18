package com.cajamarca.sgi.comando.communication;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.util.*;

/**
 * Nombre que se muestra en los chats de Comunicación y como remitente de los mensajes bidireccionales:
 * primer apellido + ". " + inicial del primer nombre + " • " + cargo. Ejemplo: "Bailon Leon Jhonny Ramon" con cargo
 * "Agente de Seguridad" → "Bailon. J • Agente de Seguridad".
 * <p>El nombre llega de DHO (employee_operational_snapshot.full_name) como "Apellido1 Apellido2 Nombre1 Nombre2".
 * Los apellidos compuestos con partículas (De, Del, La, Los, San...) se toman completos: "De La Torre Pérez Ana" →
 * "De La Torre. A". Con dos palabras se toma la primera como apellido y la segunda como nombre. El cargo puede venir como
 * texto de DHO ("Agente de Seguridad") o como código de Rol ("PRESIDENTE"); el código se traduce con rbac/roles.json.
 */
public final class CommunicationNames {
    private static final Set<String> PARTICLES = Set.of("de", "del", "la", "las", "los", "san", "santa", "da", "das", "do", "dos", "van", "von", "y", "mc");
    private static volatile Map<String, String> roleNames;

    private CommunicationNames() {}

    /**
     * Con cargo: "Apellido. I • Cargo". Sin cargo: el nombre completo. Nunca el correo: si solo se conoce el correo
     * (remitentes sin empleado en employee_operational_snapshot, p. ej. Presidencia), el nombre se arma desde él
     * ("ruben.espinoza@…" → "Espinoza. R" o "Ruben Espinoza").
     */
    public static String display(String fullName, String role, String fallback) {
        String source = fullName != null && !fullName.isBlank() ? fullName : fallback;
        String cargo = roleLabel(role);
        if (cargo == null) return fullDisplay(source);
        String person = isEmail(source) ? fromEmail(source) : person(source);
        if (person == null) person = fullDisplay(source);
        return person == null ? cargo : person + " • " + cargo;
    }

    /** Nombre completo para mostrar; de un correo, el nombre que contiene (sin el dominio). Null si no hay nada. */
    static String fullDisplay(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.trim();
        if (isEmail(text)) {
            String[] parts = text.substring(0, text.indexOf('@')).split("[._-]+");
            List<String> words = new ArrayList<>();
            for (String part : parts) if (!part.isBlank()) words.add(capitalize(part));
            return words.isEmpty() ? null : String.join(" ", words);
        }
        // DHO suele enviar el nombre en mayúsculas: se muestra con mayúscula inicial en cada palabra.
        return text.equals(text.toUpperCase(Locale.ROOT))
            ? String.join(" ", Arrays.stream(text.split("\\s+")).map(CommunicationNames::capitalize).toList()) : text;
    }

    public static String display(String fullName, String role) { return display(fullName, role, null); }

    static boolean isEmail(String value) { return value != null && value.matches("[^@\\s]+@[^@\\s]+"); }

    /**
     * "Apellido. I" desde un correo corporativo nombre.apellido@dominio (convención de Cajamarca). Si la parte local no
     * tiene exactamente dos palabras de letras, null (no se adivina).
     */
    static String fromEmail(String email) {
        if (!isEmail(email)) return null;
        String[] parts = email.substring(0, email.indexOf('@')).split("[._-]+");
        if (parts.length != 2 || !parts[0].matches("\\p{L}+") || !parts[1].matches("\\p{L}+")) return null;
        return person(parts[1] + " " + parts[0]);
    }

    /** "Apellido. I" o null si no hay nombre. */
    static String person(String fullName) {
        if (fullName == null || fullName.isBlank()) return null;
        List<String> tokens = new ArrayList<>(Arrays.asList(fullName.trim().split("\\s+")));
        int[] cursor = {0};
        String surname = surname(tokens, cursor);
        if (surname == null) return null;
        int remaining = tokens.size() - cursor[0];
        if (remaining >= 2) surname(tokens, cursor); // segundo apellido
        String name = cursor[0] < tokens.size() ? tokens.get(cursor[0]) : null;
        if (name == null && remaining == 1) name = tokens.get(tokens.size() - 1);
        String initial = name == null ? "" : name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
        return initial.isEmpty() ? surname : surname + ". " + initial;
    }

    /** Toma un apellido desde cursor: partículas más la palabra que las sigue. */
    private static String surname(List<String> tokens, int[] cursor) {
        List<String> parts = new ArrayList<>();
        while (cursor[0] < tokens.size()) {
            String t = tokens.get(cursor[0]++);
            parts.add(capitalize(t));
            if (!PARTICLES.contains(t.toLowerCase(Locale.ROOT))) break;
        }
        return parts.isEmpty() ? null : String.join(" ", parts);
    }

    /** Cargo legible: el texto de DHO tal cual, o el nombre del Rol si viene su código. */
    static String roleLabel(String role) {
        if (role == null || role.isBlank()) return null;
        String value = role.trim();
        if (value.matches("[A-Z0-9_]+")) {
            String name = roles().get(value);
            if (name != null) return name;
        }
        return value;
    }

    private static String capitalize(String word) {
        if (word.isEmpty()) return word;
        StringBuilder out = new StringBuilder();
        boolean start = true;
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            out.appendCodePoint(start ? Character.toUpperCase(cp) : Character.toLowerCase(cp));
            start = cp == '-' || cp == '\'';
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    private static Map<String, String> roles() {
        Map<String, String> cached = roleNames;
        if (cached != null) return cached;
        Map<String, String> out = new HashMap<>();
        for (String file : List.of("rbac/roles.json", "rbac/roles-comando.json", "rbac/roles-operador.json")) {
            try (InputStream in = CommunicationNames.class.getClassLoader().getResourceAsStream(file)) {
                if (in == null) continue;
                JsonNode root = new ObjectMapper().readTree(in);
                for (JsonNode r : root.path("roles")) if (r.hasNonNull("code") && r.hasNonNull("name")) out.putIfAbsent(r.get("code").asText(), r.get("name").asText());
            } catch (Exception ignored) {
                // Sin catálogo se muestra el código tal cual.
            }
        }
        roleNames = Map.copyOf(out);
        return roleNames;
    }
}
