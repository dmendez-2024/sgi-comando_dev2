package com.cajamarca.sgi.comando.operation;

import jakarta.persistence.Query;
import jakarta.ws.rs.BadRequestException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Página de una fuente de la Consola paginada en el servidor (Incumplimientos, Excepciones VISINT): los mismos filtros que
 * aplica la pantalla, el total real que cumple esos filtros y solo las filas pedidas (offset/limit). La pantalla mezcla
 * estas páginas con las demás fuentes ordenando por la misma fecha, por eso se piden por offset y no por número de página.
 */
public record ConsolePage<T>(List<T> items, long total) {
    /** Tope de filas por petición: alcanza para mezclar en "Todos" las primeras páginas y para exportar. */
    public static final int MAX_LIMIT = 10_000;

    public static void checkWindow(int offset, int limit) {
        if (offset < 0) throw new BadRequestException("offset no puede ser negativo.");
        if (limit < 0 || limit > MAX_LIMIT) throw new BadRequestException("limit debe estar entre 0 y " + MAX_LIMIT + ".");
    }

    /**
     * Filtros de la bandeja. Vacío o "ALL" no filtra. Compañía, Cliente, Ciudad, Punto, Puesto y Responsable comparan el
     * texto que muestra la pantalla (vacío se muestra como "—"); la búsqueda es por contenido, sin distinguir mayúsculas.
     */
    public record Filters(String query, String company, String client, String city, String point, String post,
                          String responsible, String status) {
        public static Filters of(String query, String company, String client, String city, String point, String post,
                                 String responsible, String status) {
            return new Filters(v(query), v(company), v(client), v(city), v(point), v(post), v(responsible), v(status));
        }

        private static String v(String value) {
            return value == null || value.isBlank() || "ALL".equals(value.trim()) ? null : value.trim();
        }

        /** Columnas de la consulta tal como las muestra la pantalla (expresiones SQL). */
        public record Columns(String company, String client, String city, String point, String post, String responsible,
                              String status, String haystack) {}

        /** Condición " and …" sobre las columnas; los valores van como parámetros en {@code params}. */
        public String where(Columns c, Map<String, Object> params) {
            StringBuilder w = new StringBuilder();
            eq(w, params, "fCompany", company, shown(c.company()));
            eq(w, params, "fClient", client, shown(c.client()));
            eq(w, params, "fCity", city, shown(c.city()));
            eq(w, params, "fPoint", point, shown(c.point()));
            eq(w, params, "fPost", post, shown(c.post()));
            eq(w, params, "fResponsible", responsible, "trim(" + c.responsible() + ")");
            if (status != null && status.contains(",")) {
                // Varios estados separados por coma (las tarjetas cuentan, por ejemplo, PENDING,CRITICAL,ESCALATED).
                w.append(" and ").append(c.status()).append(" in (:fStatus)");
                params.put("fStatus", java.util.Arrays.stream(status.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList());
            } else eq(w, params, "fStatus", status, c.status());
            if (query != null) {
                w.append(" and strpos(lower(").append(c.haystack()).append("), lower(:fQuery))>0");
                params.put("fQuery", query);
            }
            return w.toString();
        }

        /** Como se ve en pantalla y sin espacios sobrantes: el valor elegido llega recortado y debe coincidir igual. */
        private static String shown(String column) { return "coalesce(nullif(trim(" + column + "),''),'—')"; }

        private static void eq(StringBuilder w, Map<String, Object> params, String name, String value, String column) {
            if (value == null) return;
            w.append(" and ").append(column).append("=:").append(name);
            params.put(name, value);
        }
    }

    static Map<String, Object> params() { return new LinkedHashMap<>(); }

    public static Query bind(Query query, Map<String, Object> params) {
        params.forEach(query::setParameter);
        return query;
    }
}
