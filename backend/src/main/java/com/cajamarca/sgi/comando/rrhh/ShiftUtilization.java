package com.cajamarca.sgi.comando.rrhh;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * Utilización por turno del ADS (requerimiento de Gerencia, diapositiva 14; ajustes DEV-01 a DEV-03 del 16/12/2026).
 *
 * <pre>
 * C = horas de capacidad del ADS en el período (días activos de su rotación y fase × horas objetivo, dentro de la
 *     vigencia laboral y sin indisponibilidades)
 * P = horas reales de sus turnos publicados o cerrados dentro del período (cada turno una sola vez, recortado en los
 *     límites del período; si dos turnos se cruzan, la hora cruzada se cuenta una vez y queda como conflicto)
 * Utilización (%) = P / C × 100 · Subutilización (%) = 100 − Utilización · Horas sin programar = max(0, C − P)
 * </pre>
 *
 * <p>Reglas que toma de {@link UtilizationEngine} (calculadora MUP V1.10): rotaciones, fecha ancla por fase de los
 * días trabajados y horas objetivo por la duración más frecuente de los turnos. No usa FHT, FHE, aportes ni
 * promedios del puesto: las horas son las de cada turno del agente.
 *
 * <p>Puestos con rotaciones distintas: prevalece siempre la más exigente ({@link #mostDemanding}) para todo el período,
 * aunque sea un solo turno. Trabajar en un descanso de esa rotación no es un conflicto, porque el agente sigue también
 * el calendario de sus otros puestos: sus horas cuentan en P y se informa en las notas. Los permisos, la vigencia
 * laboral y los turnos cruzados sí siguen siendo conflicto. Con un puesto sin rotación no se determina la capacidad.
 *
 * <p>Período: {@code days} días calendario desde las 00:00 de {@code start} (zona del período), inicio incluido y fin
 * excluido. Los turnos anteriores al inicio solo se usan para ubicar la fase de la rotación, nunca como horas.
 *
 * <p>Limitaciones documentadas: una indisponibilidad quita el día activo completo (DHO no siempre envía la franja de
 * la jornada); un agente sin turnos en el período no tiene capacidad determinada aunque haya tenido turnos antes
 * (decisión pendiente de Gerencia sobre la fuente del régimen de agentes sin puesto).
 *
 * <p>Determinístico y sin base de datos. No redondea: el redondeo es de presentación.
 */
public final class ShiftUtilization {
    private ShiftUtilization() {}

    public enum Status {
        /** Plan completo, sin conflictos y P ≤ C. */
        CALCULADO,
        /** Faltan días del período sin plan publicado o cerrado: no hay porcentaje del período completo. */
        PROYECCION_INCOMPLETA,
        /** Sin rotación, fase u horas objetivo conocidas: no se inventa capacidad ni porcentaje. */
        CAPACIDAD_NO_DETERMINADA,
        /** Capacidad cero en el período (fuera de vigencia o sin días activos disponibles) y sin horas asignadas. */
        NO_APLICA,
        /** P > C: se muestra el porcentaje real, sin tope de 100 %. */
        SOBREASIGNACION,
        /** Turnos cruzados u horas en días sin capacidad: el resultado no se certifica. */
        REVISAR_CONFLICTO
    }

    /** Puesto del turno. observed: formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉ (control de dimensionamiento,
     *  separado del porcentaje del ADS: se informa y no cambia el cálculo). */
    public record Post(String id, String name, String rotation, boolean observed) {}
    /** Turno del agente (efectivo después de reasignaciones). {@code localDate} es el día operativo; si falta, el del inicio. */
    public record Shift(String id, String post, Instant startsAt, Instant endsAt, LocalDate localDate) {}
    public record Unavailability(Instant from, Instant to) {}
    /**
     * @param shifts        turnos publicados o cerrados del agente, incluidos los de los días previos que ubican la fase
     * @param publishedDays días del período con plan publicado o cerrado para la compañía del agente
     */
    public record Agent(String id, LocalDate employmentStart, LocalDate employmentEnd, List<Shift> shifts,
                        List<Unavailability> absences, Set<LocalDate> publishedDays) {}

    /**
     * Resultado de un período. utilization y underutilization son null cuando no hay porcentaje válido del período.
     * unscheduled = max(0, C − P) (saldo libre); excess = max(0, P − C) (horas sobre la capacidad). Ambos son null si la
     * capacidad no se conoce. underutilization = max(0, 100 − utilization): con sobreasignación es 0, no negativa.
     */
    public record Period(LocalDate from, LocalDate to, int days, int publishedDays, Double capacity, double scheduled,
                         Double utilization, Double underutilization, Double unscheduled, Status status, Double excess) {
        /** Período sin el exceso (resultados guardados antes de este campo y llamadas existentes). */
        public Period(LocalDate from, LocalDate to, int days, int publishedDays, Double capacity, double scheduled,
                      Double utilization, Double underutilization, Double unscheduled, Status status) {
            this(from, to, days, publishedDays, capacity, scheduled, utilization, underutilization, unscheduled, status, null);
        }
    }
    public record PostHours(String post, String name, double hours) {}
    /**
     * @param p7        primeros 7 días del período
     * @param p56       período completo
     * @param published subtotal de los días con plan publicado (con su propio denominador); null si el período está completo
     * @param emptyDays días activos con capacidad y sin ningún turno (jornadas completas sin programar)
     */
    public record AgentResult(String id, String rotation, LocalDate anchor, Double targetHours, boolean unassigned,
                              Period p7, Period p56, Period published, List<PostHours> posts, List<LocalDate> emptyDays,
                              List<String> conflicts, List<String> notes) {}

    public static final int DAYS = 56;
    public static final int SHORT_DAYS = 7;
    public static final String NO_CAPACITY_ALERT = "Sin asignación · capacidad horaria no determinada";
    /** Inicio del texto de cada tipo de conflicto: identifica su causa en {@link AgentResult#conflicts}.
     *  ROTATIONS_PREFIX: solo en cortes guardados antes de usar la rotación más exigente. */
    public static final String CROSSING_PREFIX = "Turnos cruzados: ", OFF_DAYS_PREFIX = "Turnos en días sin capacidad",
        ROTATIONS_PREFIX = "Rotaciones incompatibles: ";
    public static final String OBSERVED_PREFIX = "Puesto observado: ";

    public static Map<String,AgentResult> calculate(LocalDate start, ZoneId zone, Map<String,Post> posts, List<Agent> agents) {
        Map<String,AgentResult> out = new LinkedHashMap<>();
        for (Agent a : agents) out.put(a.id(), calculate(start, zone, posts, a));
        return out;
    }

    public static AgentResult calculate(LocalDate start, ZoneId zone, Map<String,Post> posts, Agent a) {
        LocalDate end = start.plusDays(DAYS);
        Instant from = start.atStartOfDay(zone).toInstant(), to = end.atStartOfDay(zone).toInstant();
        List<String> conflicts = new ArrayList<>(), notes = new ArrayList<>();

        // Turnos únicos (una ocurrencia = un turno aunque llegue repetido).
        Map<String,Shift> unique = new LinkedHashMap<>();
        for (Shift s : a.shifts()) if (s != null && s.endsAt().isAfter(s.startsAt())) unique.putIfAbsent(s.id(), s);

        // Turnos del período (recortados) y su rotación; los previos solo dan la fase.
        List<Shift> inWindow = new ArrayList<>();
        Set<String> rotations = new TreeSet<>(), noRotation = new TreeSet<>(), observed = new TreeSet<>();
        Set<LocalDate> worked = new TreeSet<>();
        List<Double> durations = new ArrayList<>();
        for (Shift s : unique.values()) {
            worked.add(day(s, zone));
            durations.add(hours(s.startsAt(), s.endsAt()));
            if (!s.endsAt().isAfter(from) || !s.startsAt().isBefore(to)) continue;
            inWindow.add(s);
            Post p = posts.get(s.post());
            String rot = p == null ? null : p.rotation();
            if (UtilizationEngine.rotation(rot) == null) noRotation.add(p == null ? s.post() : label(p));
            else rotations.add(rot);
            if (p != null && p.observed()) observed.add(label(p));
        }
        boolean unassigned = inWindow.isEmpty();

        // Rotación, fase y horas objetivo.
        String rot = noRotation.isEmpty() ? mostDemanding(rotations) : null;
        boolean mixed = rot != null && rotations.size() > 1;
        if (mixed) notes.add("Puestos con rotaciones distintas (" + String.join(", ", rotations) + "): se usa la más exigente, " + rot + ".");
        if (!noRotation.isEmpty()) notes.add("Puesto sin rotación: " + String.join(", ", noRotation));
        if (!observed.isEmpty()) notes.add(OBSERVED_PREFIX + String.join(", ", observed) + " (formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉)");
        LocalDate anchor = rot == null ? null : UtilizationEngine.inferAnchor(rot, worked, start);
        Double target = unassigned ? null : UtilizationEngine.inferTarget(durations);
        if (unassigned) notes.add(NO_CAPACITY_ALERT);
        boolean validRange = a.employmentStart() == null || a.employmentEnd() == null || !a.employmentStart().isAfter(a.employmentEnd());
        if (!validRange) notes.add("Vigencia laboral inválida");
        boolean capacityKnown = rot != null && anchor != null && target != null && target > 0 && target <= 24 && validRange;

        // Indisponibilidades: días civiles completos (limitación documentada).
        List<UtilizationEngine.Absence> absences = new ArrayList<>();
        for (Unavailability u : a.absences() == null ? List.<Unavailability>of() : a.absences())
            if (u != null && u.to().isAfter(u.from()))
                absences.add(new UtilizationEngine.Absence(a.id(), LocalDate.ofInstant(u.from(), zone), LocalDate.ofInstant(u.to().minusSeconds(1), zone)));

        // Horas: unión de intervalos recortados al período; lo cruzado se cuenta una vez y se informa.
        List<Instant[]> pieces = new ArrayList<>();
        Map<String,Double> byPost = new LinkedHashMap<>();
        for (Shift s : inWindow) {
            Instant f = max(s.startsAt(), from), t = min(s.endsAt(), to);
            pieces.add(new Instant[]{f, t});
            byPost.merge(s.post(), hours(f, t), Double::sum);
        }
        List<Instant[]> union = union(pieces);
        double raw = pieces.stream().mapToDouble(p -> hours(p[0], p[1])).sum(), net = measure(union);
        if (raw - net > 1e-9) conflicts.add(crossingConflict(raw - net));

        // Turnos en días sin capacidad (descanso de la fase, indisponibilidad o fuera de vigencia).
        Set<LocalDate> active = capacityKnown ? activeDays(rot, anchor, a, absences, start, DAYS) : Set.of();
        Set<LocalDate> off = new TreeSet<>();
        if (capacityKnown) {
            for (Shift s : inWindow) {
                LocalDate d = day(s, zone);
                if (d.isBefore(start) || !d.isBefore(end) || active.contains(d)) continue;
                // Con rotaciones distintas, un descanso de la más exigente puede ser día laborable de otro puesto.
                if (mixed && canWork(d, a, absences)) continue;
                off.add(d);
            }
            if (!off.isEmpty()) conflicts.add(offDaysConflict(off));
        }
        // Cada ventana se certifica con sus propios conflictos: uno del día 30 no invalida los primeros 7 días.
        Issues issues = new Issues(pieces, union, off);

        Set<LocalDate> published = a.publishedDays() == null ? Set.of() : a.publishedDays();
        Period p56 = period(start, DAYS, zone, union, capacityKnown, active, target, published, issues);
        Period p7 = period(start, SHORT_DAYS, zone, union, capacityKnown, active, target, published, issues);
        Period sub = null;
        if (capacityKnown && p56.status() == Status.PROYECCION_INCOMPLETA) sub = publishedSubtotal(start, zone, union, active, target, published, issues);

        // Jornadas completas sin programar: días activos del período con plan publicado y ningún turno ese día.
        List<LocalDate> emptyDays = new ArrayList<>();
        if (capacityKnown) {
            Set<LocalDate> withShift = new HashSet<>();
            for (Shift s : inWindow) withShift.add(day(s, zone));
            for (LocalDate d : active) if (published.contains(d) && !withShift.contains(d)) emptyDays.add(d);
        }

        List<PostHours> postHours = new ArrayList<>();
        byPost.forEach((id, h) -> { Post p = posts.get(id); postHours.add(new PostHours(id, p == null ? id : label(p), h)); });
        return new AgentResult(a.id(), rot, anchor, capacityKnown ? target : null, unassigned, p7, p56, sub,
            List.copyOf(postHours), List.copyOf(emptyDays), List.copyOf(conflicts), List.copyOf(notes));
    }

    /** Conflictos del agente para recortarlos a cada ventana: los turnos cruzados y los días sin capacidad. */
    private record Issues(List<Instant[]> pieces, List<Instant[]> union, Set<LocalDate> offDays) {
        List<String> within(List<Instant[]> ranges, Set<LocalDate> days) {
            List<String> out = new ArrayList<>();
            double raw = 0;
            for (Instant[] piece : pieces) raw += measure(intersect(List.<Instant[]>of(piece), ranges));
            double crossed = raw - measure(intersect(union, ranges));
            if (crossed > 1e-9) out.add(crossingConflict(crossed));
            Set<LocalDate> off = new TreeSet<>();
            for (LocalDate d : offDays) if (days.contains(d)) off.add(d);
            if (!off.isEmpty()) out.add(offDaysConflict(off));
            return out;
        }
    }
    private static String crossingConflict(double hours) { return CROSSING_PREFIX + fmt(hours) + " h no se suman dos veces"; }
    private static String offDaysConflict(Set<LocalDate> off) { return OFF_DAYS_PREFIX + " (descanso, indisponibilidad o fuera de vigencia): " + join(off); }

    private static Period period(LocalDate start, int n, ZoneId zone, List<Instant[]> union, boolean known, Set<LocalDate> active,
                                 Double target, Set<LocalDate> published, Issues issues) {
        LocalDate end = start.plusDays(n);
        List<Instant[]> window = List.<Instant[]>of(new Instant[]{start.atStartOfDay(zone).toInstant(), end.atStartOfDay(zone).toInstant()});
        Set<LocalDate> days = new HashSet<>();
        for (LocalDate d = start; d.isBefore(end); d = d.plusDays(1)) days.add(d);
        List<String> conflicts = issues.within(window, days);
        double p = measure(intersect(union, window));
        int pub = 0;
        for (LocalDate d = start; d.isBefore(end); d = d.plusDays(1)) if (published.contains(d)) pub++;
        if (!known) return new Period(start, end.minusDays(1), n, pub, null, p, null, null, null,
            conflicts.isEmpty() ? Status.CAPACIDAD_NO_DETERMINADA : Status.REVISAR_CONFLICTO);
        double c = 0;
        for (LocalDate d = start; d.isBefore(end); d = d.plusDays(1)) if (active.contains(d)) c += target;
        return result(start, end.minusDays(1), n, pub, c, p, pub < n, conflicts);
    }

    /** Subtotal de los días publicados: su capacidad y sus horas, con su propio denominador. */
    private static Period publishedSubtotal(LocalDate start, ZoneId zone, List<Instant[]> union, Set<LocalDate> active, double target,
                                            Set<LocalDate> published, Issues issues) {
        List<Instant[]> ranges = new ArrayList<>();
        LocalDate first = null, last = null;
        double c = 0;
        int n = 0;
        for (int i = 0; i < DAYS; i++) {
            LocalDate d = start.plusDays(i);
            if (!published.contains(d)) continue;
            n++;
            if (first == null) first = d;
            last = d;
            if (active.contains(d)) c += target;
            ranges.add(new Instant[]{d.atStartOfDay(zone).toInstant(), d.plusDays(1).atStartOfDay(zone).toInstant()});
        }
        if (n == 0) return null;
        List<Instant[]> covered = union(ranges);
        Set<LocalDate> days = new HashSet<>();
        for (int i = 0; i < DAYS; i++) if (published.contains(start.plusDays(i))) days.add(start.plusDays(i));
        double p = measure(intersect(union, covered));
        return result(first, last, n, n, c, p, false, issues.within(covered, days));
    }

    private static Period result(LocalDate from, LocalDate to, int n, int pub, double c, double p, boolean incomplete, List<String> conflicts) {
        Double util = c > 0 ? p / c * 100 : null;
        Double free = Math.max(0, c - p);
        Status st;
        if (!conflicts.isEmpty() || c == 0 && p > 0) st = Status.REVISAR_CONFLICTO;
        else if (c == 0) st = Status.NO_APLICA;
        else if (incomplete) st = Status.PROYECCION_INCOMPLETA;
        else if (p > c + 1e-9) st = Status.SOBREASIGNACION;
        else st = Status.CALCULADO;
        // Sin plan completo no hay porcentaje del período completo (sí horas y capacidad).
        if (incomplete) util = null;
        return new Period(from, to, n, pub, c, p, util, util == null ? null : Math.max(0, 100 - util), free, st, Math.max(0, p - c));
    }

    /**
     * Rotación más exigente: la de mayor proporción de días activos por ciclo (6-1 > 6-2 > 5-2 > 14-7 y 4-2). Si la
     * proporción es igual (14-7 y 4-2), la de más días activos seguidos. null sin rotaciones.
     */
    static String mostDemanding(Collection<String> rotations) {
        return rotations.stream().max(Comparator
            .comparingDouble((String code) -> { int[] r = UtilizationEngine.rotation(code); return (double) r[0] / (r[0] + r[1]); })
            .thenComparingInt(code -> UtilizationEngine.rotation(code)[0])).orElse(null);
    }

    /** Dentro de la vigencia laboral y sin indisponibilidad (sin mirar la rotación). */
    private static boolean canWork(LocalDate d, Agent a, List<UtilizationEngine.Absence> absences) {
        return !(a.employmentStart() != null && d.isBefore(a.employmentStart()) || a.employmentEnd() != null && d.isAfter(a.employmentEnd()))
            && absences.stream().noneMatch(x -> !d.isBefore(x.from()) && !d.isAfter(x.to()));
    }

    private static Set<LocalDate> activeDays(String rot, LocalDate anchor, Agent a, List<UtilizationEngine.Absence> absences, LocalDate start, int n) {
        int[] r = UtilizationEngine.rotation(rot);
        Set<LocalDate> out = new TreeSet<>();
        for (int i = 0; i < n; i++) {
            LocalDate d = start.plusDays(i);
            if (!canWork(d, a, absences)) continue;
            if (Math.floorMod(java.time.temporal.ChronoUnit.DAYS.between(anchor, d), r[0] + r[1]) >= r[0]) continue;
            out.add(d);
        }
        return out;
    }

    // ── Intervalos ──

    static List<Instant[]> union(List<Instant[]> in) {
        List<Instant[]> xs = new ArrayList<>(in);
        xs.sort(Comparator.comparing(x -> x[0]));
        List<Instant[]> out = new ArrayList<>();
        for (Instant[] x : xs) {
            if (!x[1].isAfter(x[0])) continue;
            Instant[] lastOne = out.isEmpty() ? null : out.get(out.size() - 1);
            if (lastOne != null && !x[0].isAfter(lastOne[1])) lastOne[1] = max(lastOne[1], x[1]);
            else out.add(new Instant[]{x[0], x[1]});
        }
        return out;
    }
    static List<Instant[]> intersect(List<Instant[]> a, List<Instant[]> b) {
        List<Instant[]> out = new ArrayList<>();
        for (Instant[] x : a) for (Instant[] y : b) {
            Instant f = max(x[0], y[0]), t = min(x[1], y[1]);
            if (t.isAfter(f)) out.add(new Instant[]{f, t});
        }
        return out;
    }
    static double measure(List<Instant[]> xs) { return xs.stream().mapToDouble(x -> hours(x[0], x[1])).sum(); }

    private static double hours(Instant f, Instant t) { return (t.getEpochSecond() - f.getEpochSecond()) / 3600d; }
    private static Instant max(Instant a, Instant b) { return a.isAfter(b) ? a : b; }
    private static Instant min(Instant a, Instant b) { return a.isBefore(b) ? a : b; }
    private static LocalDate day(Shift s, ZoneId zone) { return s.localDate() != null ? s.localDate() : LocalDate.ofInstant(s.startsAt(), zone); }
    private static String label(Post p) { return p.name() == null || p.name().isBlank() ? p.id() : p.name(); }
    private static String fmt(double h) { return String.format(Locale.ROOT, "%.2f", h); }
    private static String join(Collection<LocalDate> ds) { return String.join(", ", ds.stream().map(LocalDate::toString).toList()); }
}
