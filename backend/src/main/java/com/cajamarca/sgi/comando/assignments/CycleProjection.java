package com.cajamarca.sgi.comando.assignments;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Proyección de asignaciones a 56 días (respuestas de Sistemas v2 del 17/12/2026 y decisiones posteriores). Cálculo puro,
 * sin base de datos: recibe las filas, las celdas del horizonte y las ediciones del coordinador, y devuelve qué cambiar.
 *
 * <ul>
 *   <li>Fila: un turno de un Puesto (Puesto + plantilla). Su ciclo es el de la rotación del Puesto (6-2 = 8 días,
 *       6-1 y 5-2 = 7). Sin rotación no se proyecta: «Puesto sin rotación».</li>
 *   <li>Posición: {@code 1 + floorMod(días desde el inicio del ciclo, duración)}. El ciclo empieza en la primera
 *       asignación de la fila y sigue por días de calendario: la semana visible no lo reinicia.</li>
 *   <li>En cada posición manda la edición más reciente del coordinador, desde su fecha en adelante: si el día 9 se cambió
 *       después que el día 1, desde el día 9 se repite lo del día 9.</li>
 *   <li>Ciclo incompleto: solo se repiten las posiciones editadas. Una celda nunca editada no borra nada; una celda de la
 *       que el coordinador quitó a alguien lo quita también en sus repeticiones.</li>
 *   <li>Las celdas bloqueadas (ya no editables o tocadas por Consola: cobertura o Adelanto) no se cambian.</li>
 * </ul>
 */
public final class CycleProjection {
    private CycleProjection() {}

    public static final int HORIZON_DAYS = 56;
    /** Motivo de los cambios que hace la proyección: sus propios eventos no cuentan como ediciones del coordinador. */
    public static final String REASON = "Proyección 56 días";
    public static final String NO_ROTATION = "Puesto sin rotación";

    /** Fila del horizonte. cycleLength null o menor que 1: el Puesto no tiene una rotación válida. */
    public record Row(String key, String label, Integer cycleLength) {}
    /**
     * Turno de la fila en una fecha. occupant: quien lo ocupa ahora (con el Borrador encima). locked: no se cambia (ya no
     * es editable, el plan está cerrado o Consola lo tocó).
     */
    public record Cell(String rowKey, LocalDate date, UUID shiftId, UUID occupant, boolean locked) {}
    /** Edición del coordinador en una celda. employee null: quitó a la persona. */
    public record Edit(String rowKey, LocalDate date, UUID employee, Instant at) {}
    public enum Action { ASSIGN, REMOVE }
    /** Cambio a aplicar. before: quien ocupa la celda ahora (null si está vacía). */
    public record Op(String rowKey, LocalDate date, UUID shiftId, Action action, UUID employee, UUID before) {}
    public record Skipped(String rowKey, String label, String reason) {}
    public record Result(LocalDate from, LocalDate to, List<Op> ops, List<Skipped> skipped, int rows) {}

    public static LocalDate lastDay(LocalDate from) { return from.plusDays(HORIZON_DAYS - 1L); }

    /** Posición (1..duración) de una fecha en el ciclo que empieza en cycleStart. También para fechas anteriores. */
    public static int position(LocalDate cycleStart, LocalDate date, int length) {
        return 1 + (int) Math.floorMod(ChronoUnit.DAYS.between(cycleStart, date), (long) length);
    }

    /**
     * @param from    primer día del horizonte (el día en que se guarda); el último es from + 55
     * @param project filas a proyectar (las editadas desde la última proyección); las demás no se tocan
     */
    public static Result plan(LocalDate from, Collection<Row> rows, Collection<Cell> cells, Collection<Edit> edits, Set<String> project) {
        LocalDate to = lastDay(from);
        Map<String,List<Cell>> cellsByRow = new HashMap<>();
        for (Cell c : cells) if (!c.date().isBefore(from) && !c.date().isAfter(to)) cellsByRow.computeIfAbsent(c.rowKey(), k -> new ArrayList<>()).add(c);
        Map<String,List<Edit>> editsByRow = new HashMap<>();
        for (Edit e : edits) editsByRow.computeIfAbsent(e.rowKey(), k -> new ArrayList<>()).add(e);

        List<Op> ops = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        int projected = 0;
        List<Row> ordered = new ArrayList<>(rows);
        ordered.sort(Comparator.comparing(Row::key));
        for (Row row : ordered) {
            if (!project.contains(row.key())) continue;
            List<Edit> rowEdits = editsByRow.getOrDefault(row.key(), List.of());
            if (rowEdits.isEmpty()) continue;
            if (row.cycleLength() == null || row.cycleLength() < 1) { skipped.add(new Skipped(row.key(), row.label(), NO_ROTATION)); continue; }
            projected++;
            int length = row.cycleLength();
            LocalDate start = cycleStart(rowEdits);
            Map<Integer,List<Edit>> byPosition = new HashMap<>();
            for (Edit e : rowEdits) byPosition.computeIfAbsent(position(start, e.date(), length), k -> new ArrayList<>()).add(e);
            List<Cell> rowCells = new ArrayList<>(cellsByRow.getOrDefault(row.key(), List.of()));
            rowCells.sort(Comparator.comparing(Cell::date));
            for (Cell cell : rowCells) {
                if (cell.locked()) continue;
                Edit seed = latest(byPosition.getOrDefault(position(start, cell.date(), length), List.of()), cell.date());
                if (seed == null) continue; // posición nunca editada: no se toca
                if (Objects.equals(seed.employee(), cell.occupant())) continue;
                if (seed.employee() == null) ops.add(new Op(row.key(), cell.date(), cell.shiftId(), Action.REMOVE, null, cell.occupant()));
                else ops.add(new Op(row.key(), cell.date(), cell.shiftId(), Action.ASSIGN, seed.employee(), cell.occupant()));
            }
        }
        return new Result(from, to, List.copyOf(ops), List.copyOf(skipped), projected);
    }

    /** Inicio del ciclo: la primera asignación de la fila (o la primera edición si solo hay retiros). */
    static LocalDate cycleStart(List<Edit> edits) {
        return edits.stream().filter(e -> e.employee() != null).map(Edit::date).min(Comparator.naturalOrder())
            .orElseGet(() -> edits.stream().map(Edit::date).min(Comparator.naturalOrder()).orElseThrow());
    }

    /** La edición más reciente de la posición cuya fecha no es posterior a la celda. A igual momento, la de fecha mayor. */
    static Edit latest(List<Edit> edits, LocalDate date) {
        Edit best = null;
        for (Edit e : edits) {
            if (e.date().isAfter(date)) continue;
            if (best == null || e.at().isAfter(best.at()) || e.at().equals(best.at()) && e.date().isAfter(best.date())) best = e;
        }
        return best;
    }
}
