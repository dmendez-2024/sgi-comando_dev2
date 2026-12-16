package com.cajamarca.sgi.comando.operator;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;

class EscortRunSearchTest {
    /** Palabra clave de SQL pegada a lo que sigue (por ejemplo «andlower»): un text block quita los espacios finales. */
    private static final Pattern GLUED = Pattern.compile("(?i)\\b(and|or|where|from|join|select|by|limit|offset)(lower|cast|r\\.|e\\.|p\\.|select|order|limit|\\()");

    private static List<EscortRunSearch.Status> statuses() {
        List<EscortRunSearch.Status> all = new ArrayList<>(Arrays.asList(EscortRunSearch.Status.values()));
        all.add(null);
        return all;
    }

    @Test void elFiltroDeCargoQuedaSeparadoDelAnd() {
        assertTrue(EscortRunSearch.FROM.contains(" and lower(regexp_replace("), EscortRunSearch.FROM);
    }

    @Test void ningunaConsultaTienePalabrasPegadas() {
        for (EscortRunSearch.Status status : statuses()) {
            for (String sql : List.of(EscortRunSearch.countSql(status), EscortRunSearch.pageSql(status)))
                assertFalse(GLUED.matcher(sql).find(), () -> "SQL con palabras pegadas (" + status + "):\n" + sql);
        }
    }
}
