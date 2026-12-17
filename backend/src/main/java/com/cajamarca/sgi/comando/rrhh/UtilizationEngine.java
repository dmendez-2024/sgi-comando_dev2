package com.cajamarca.sgi.comando.rrhh;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Motor de Utilización de Personal (MUP V1.10 de Cajamarca) en Java: mismas fórmulas y validaciones que
 * MUP.calculate de la calculadora. Determinístico y sin base de datos.
 *
 * <p>Diferencias con la calculadora, porque en Comando el aporte y la fase salen de los turnos publicados:
 * <ul>
 *   <li>El horizonte empieza hoy: 7 y 56 días hacia adelante.</li>
 *   <li>Aporte del agente en un puesto = sus horas publicadas en ese puesto / su capacidad, ambas en los días medidos
 *       (semanas con plan publicado o cerrado, desde un ciclo atrás). Es exacto por agente, no un reparto del FHT, y se
 *       proyecta igual a los 56 días: horas asignadas = capacidad del horizonte × aporte, como en la calculadora.</li>
 *   <li>La fecha ancla es la fase de la rotación que mejor coincide con los días trabajados.</li>
 *   <li>Las horas objetivo por día activo son la duración más frecuente de sus turnos (12 h si no hay).</li>
 *   <li>El FHE y el formato solo validan el dimensionamiento del puesto (FHT ≤ FHE ≤ ⌈FHT⌉, Σ aportes = FHE): si no
 *       cumplen, el puesto queda observado. La utilización del agente no usa el FHE, solo la rotación del puesto, así
 *       que se sigue calculando; sale para revisar solo si un puesto no tiene rotación.</li>
 * </ul>
 */
public final class UtilizationEngine {
    private UtilizationEngine() {}

    /** Rotación: días activos y días libres del ciclo. Solo 6-2 es abierta. */
    public static final Map<String,int[]> ROT = Map.of("6-2",new int[]{6,2},"5-2",new int[]{5,2},"6-1",new int[]{6,1},
        "4-2",new int[]{4,2},"14-7",new int[]{14,7});
    public static final String OPEN = "6-2";
    /** Días activos y libres de la rotación, o null si no hay rotación o no es una de las del motor (Map.of no admite get(null)). */
    public static int[] rotation(String rot) { return rot == null ? null : ROT.get(rot); }
    public static final double DEFAULT_TARGET = 12;
    /** Días previos al inicio que se leen para ubicar la fase (el ciclo más largo es 14-7). */
    public static final int LOOKBACK_DAYS = 21;
    private static final Pattern FORMAT = Pattern.compile("^(\\d+(?:[.,]\\d+)?)\\s*[-/]\\s*([1-7])$");

    public record Post(String id, String name, String project, String format, String rot, Double fhe) {}
    /** Agente de la nómina: vigencia laboral, días trabajados (para la fase), duración de cada turno (horas) y días medidos
     *  (los de semanas con plan publicado, donde se comparan sus horas con su capacidad). */
    public record Agent(String id, LocalDate from, LocalDate to, Set<LocalDate> worked, List<Double> shiftHours, Set<LocalDate> measured) {}
    /** Horas publicadas del agente en el puesto dentro de los días medidos. */
    public record Link(String agent, String post, double hours) {}
    public record Absence(String agent, LocalDate from, LocalDate to) {}
    public record Metric(Double cap, double used, Double free, Double pool, double extra, Double iu) {}
    public record Share(String post, String name, double fraction, Double hours) {}
    public record AgentResult(String id, String rot, LocalDate anchor, Double target, double fraction, Metric m7, Metric m56,
        List<String> issues, List<String> alerts, List<Share> posts) {}
    public record PostResult(String id, String name, String project, Double fht, Double fhe, double total, int agents, int slots,
        Double required, List<String> issues) {}
    public record GroupResult(String project, String rot, boolean closed, double fht, double fhe, int members, List<String> issues) {}
    public record Result(LocalDate start, LocalDate end7, LocalDate end56, List<String> errors, Map<String,AgentResult> agents,
        List<PostResult> posts, List<GroupResult> groups) {}

    // ── Reglas de la calculadora ──

    /** FHT = turnos semanales / (7 × activos / ciclo); hasta 12 h por turno y un agente simultáneo. */
    public static Double fht(String format, String rot) {
        int[] r = rotation(rot);
        double[] hd = hoursDays(format);
        if (hd == null || r == null) return null;
        double weekly = Math.ceil(hd[0] / 12) * hd[1];
        return weekly / (7.0 * r[0] / (r[0] + r[1]));
    }
    /** FHT ≤ FHE ≤ ceil(FHT). */
    public static boolean validFhe(String format, String rot, Double fhe) {
        Double f = fht(format, rot);
        return f != null && fhe != null && Double.isFinite(fhe) && fhe >= f - 1e-8 && fhe <= Math.ceil(f - 1e-10) + 1e-8;
    }
    /** FHE sugerido: el FHT redondeado hacia arriba a 4 decimales. */
    public static Double defaultFhe(String format, String rot) {
        Double f = fht(format, rot);
        return f == null ? null : Math.ceil(f * 10000 - 1e-8) / 10000;
    }
    /** Horas de servicio del cliente en n días = horas/día × días/semana × n / 7. */
    public static Double serviceHours(String format, int n) {
        double[] hd = hoursDays(format);
        return hd == null ? null : hd[0] * hd[1] * n / 7;
    }
    /** Rotación cuando el puesto no la trae: la regla formato-rotación de Comando (24/7 y 12/7 → 6-2, 12/6 → 6-1, 12/5 → 5-2). */
    public static String rotationFromFormat(String format) {
        String f = format == null ? "" : format.trim().replace(" ", "");
        return switch (f) { case "24/7", "12/7" -> "6-2"; case "12/6" -> "6-1"; case "12/5" -> "5-2"; default -> null; };
    }
    private static double[] hoursDays(String format) {
        Matcher m = FORMAT.matcher(String.valueOf(format == null ? "" : format).trim());
        if (!m.matches()) return null;
        double h = Double.parseDouble(m.group(1).replace(',', '.'));
        int d = Integer.parseInt(m.group(2));
        if (!(h > 0 && h <= 24 && Math.abs(h * 4 - Math.rint(h * 4)) < 1e-9)) return null;
        return new double[]{h, d};
    }

    // ── Datos que en Comando salen de los turnos ──

    /** Fecha ancla: primer día activo de la fase de la rotación que más días trabajados cubre (empate: la más cercana al inicio). */
    public static LocalDate inferAnchor(String rot, Set<LocalDate> worked, LocalDate start) {
        int[] r = rotation(rot);
        if (r == null || worked == null || worked.isEmpty()) return null;
        int cycle = r[0] + r[1], best = -1;
        LocalDate anchor = null;
        for (int k = 0; k < cycle; k++) {
            LocalDate candidate = start.minusDays(k);
            int score = 0;
            for (LocalDate d : worked) if (Math.floorMod(ChronoUnit.DAYS.between(candidate, d), cycle) < r[0]) score++;
            if (score > best) { best = score; anchor = candidate; }
        }
        return anchor;
    }
    /** Horas objetivo por día activo: duración más frecuente de los turnos (múltiplo de 0,25 h, hasta 24 h); 12 h sin turnos. */
    public static double inferTarget(List<Double> shiftHours) {
        if (shiftHours == null || shiftHours.isEmpty()) return DEFAULT_TARGET;
        Map<Double,Integer> counts = new TreeMap<>();
        for (Double h : shiftHours) if (h != null && h > 0) counts.merge(Math.min(24, Math.round(h * 4) / 4.0), 1, Integer::sum);
        return counts.entrySet().stream().max(Map.Entry.<Double,Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
            .map(Map.Entry::getKey).filter(h -> h > 0).orElse(DEFAULT_TARGET);
    }
    /** Capacidad en n días: días activos de la fase, dentro de la vigencia laboral y sin indisponibilidad, por las horas objetivo. */
    public static Double capacity(String rot, LocalDate anchor, double target, LocalDate from, LocalDate to,
                                  List<Absence> absences, LocalDate start, int n) {
        List<LocalDate> days = new ArrayList<>();
        for (int i = 0; i < n; i++) days.add(start.plusDays(i));
        return capacity(rot, anchor, target, from, to, absences, days);
    }
    /** La misma capacidad sobre un conjunto de días (los días medidos). */
    public static Double capacity(String rot, LocalDate anchor, double target, LocalDate from, LocalDate to,
                                  List<Absence> absences, Collection<LocalDate> days) {
        int[] r = rotation(rot);
        if (r == null || anchor == null) return null;
        double c = 0;
        for (LocalDate d : days) {
            if (from != null && d.isBefore(from) || to != null && d.isAfter(to)) continue;
            if (Math.floorMod(ChronoUnit.DAYS.between(anchor, d), r[0] + r[1]) >= r[0]) continue;
            if (absences.stream().anyMatch(a -> !d.isBefore(a.from) && !d.isAfter(a.to))) continue;
            c += target;
        }
        return c;
    }

    // ── Cálculo ──

    public static Result calculate(LocalDate start, List<Post> posts, List<Agent> agents, List<Link> links, List<Absence> absences) {
        List<String> errors = new ArrayList<>();
        Map<String,Post> ps = new LinkedHashMap<>();
        posts.forEach(p -> ps.put(p.id(), p));
        Map<String,List<Absence>> absenceByAgent = new HashMap<>();
        for (Absence a : absences) absenceByAgent.computeIfAbsent(a.agent(), k -> new ArrayList<>()).add(a);

        // Paso 1: puestos, su FHT y su grupo (proyecto, rotación). postValid: dimensionamiento válido (formato, rotación y
        // FHE); usable: tiene rotación, que es lo único que necesita la utilización de sus agentes.
        Map<String,Boolean> postValid = new HashMap<>(), usable = new HashMap<>();
        Map<String,MutableGroup> groups = new LinkedHashMap<>();
        for (Post p : ps.values()) {
            boolean ok = validFhe(p.format(), p.rot(), p.fhe());
            postValid.put(p.id(), ok);
            usable.put(p.id(), rotation(p.rot()) != null);
            if (rotation(p.rot()) == null) { errors.add("Puesto " + label(p) + ": sin rotación (planificación ni formato-rotación)."); continue; }
            if (!ok) { errors.add("Puesto " + label(p) + ": formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉ (no bloquea la utilización de sus agentes)."); continue; }
            MutableGroup g = groups.computeIfAbsent(p.project() + "|" + p.rot(), k -> new MutableGroup(p.project(), p.rot()));
            g.fht += fht(p.format(), p.rot()); g.fhe += p.fhe();
        }

        // Paso 2: asignaciones por agente (consolidadas por ID).
        Map<String,List<Link>> byAgent = new LinkedHashMap<>();
        Map<String,List<Link>> byPost = new LinkedHashMap<>();
        for (Link x : links) {
            if (!ps.containsKey(x.post())) { errors.add("Asignación con puesto inexistente: " + x.post()); continue; }
            if (!(x.hours() > 0)) continue;
            byAgent.computeIfAbsent(x.agent(), k -> new ArrayList<>()).add(x);
            byPost.computeIfAbsent(x.post(), k -> new ArrayList<>()).add(x);
        }

        // Pasos 3 a 5 por agente de la nómina: rotación, fase, capacidad, aporte y utilización.
        Map<String,AgentResult> rows = new LinkedHashMap<>();
        Map<String,Map<String,Double>> fractions = new HashMap<>();
        for (Agent a : agents) {
            List<Link> xs = byAgent.getOrDefault(a.id(), List.of());
            List<String> issues = new ArrayList<>(), alerts = new ArrayList<>();
            Set<String> invalidPosts = new TreeSet<>();
            for (Link x : xs) if (!usable.get(x.post())) invalidPosts.add(label(ps.get(x.post())));
            if (!invalidPosts.isEmpty()) issues.add("Puesto sin rotación: " + String.join(", ", invalidPosts));
            Set<String> rots = new TreeSet<>();
            for (Link x : xs) if (usable.get(x.post())) rots.add(ps.get(x.post()).rot());
            String rot = rots.size() == 1 ? rots.iterator().next() : null;
            if (rots.size() > 1) { issues.add("Puestos con rotaciones incompatibles: " + String.join(", ", rots)); errors.add(a.id() + ": rotaciones incompatibles"); }
            LocalDate anchor = rot == null ? null : inferAnchor(rot, a.worked(), start);
            double target = inferTarget(a.shiftHours());
            List<Absence> own = absenceByAgent.getOrDefault(a.id(), List.of());
            boolean validRange = a.from() == null || a.to() == null || !a.from().isAfter(a.to());
            Double measuredCap = rot == null ? null : capacity(rot, anchor, target, a.from(), a.to(), own, a.measured());
            if (!xs.isEmpty() && (rot == null && rots.size() <= 1 && invalidPosts.isEmpty() || rot != null && (anchor == null || !(target > 0 && target <= 24) || !validRange)))
                issues.add("Capacidad individual inválida");
            if (rot != null && !xs.isEmpty() && measuredCap != null && measuredCap == 0 && issues.isEmpty())
                issues.add("Sin capacidad en las semanas publicadas (vigencia laboral o indisponibilidad)");

            // Aporte por puesto = horas publicadas / capacidad individual, en los días medidos.
            Map<String,Double> own56 = new LinkedHashMap<>();
            for (Link x : xs) own56.merge(x.post(), x.hours(), Double::sum);
            Map<String,Double> share = new LinkedHashMap<>();
            for (var e : own56.entrySet()) share.put(e.getKey(), measuredCap != null && measuredCap > 0 ? round(e.getValue() / measuredCap) : 0d);
            fractions.put(a.id(), share);
            double fraction = round(share.values().stream().mapToDouble(Double::doubleValue).sum());

            if (rot != null && !OPEN.equals(rot)) {
                Set<String> projects = new TreeSet<>();
                for (String post : own56.keySet()) if (usable.get(post)) projects.add(ps.get(post).project());
                if (projects.size() > 1) { issues.add("Rotación cerrada en múltiples proyectos"); errors.add(a.id() + ": dedicación cerrada incompatible"); }
            }
            if (fraction > 1 + 1e-7) { alerts.add("Sobreasignación: " + round(fraction)); errors.add(a.id() + ": sobreasignación nominal"); }
            if (xs.isEmpty()) alerts.add("Sin asignación · capacidad horaria no determinada");
            // Puesto con rotación pero mal dimensionado: el % del agente se calcula, pero se avisa que el puesto está observado.
            Set<String> observedPosts = new TreeSet<>();
            for (Link x : xs) if (usable.get(x.post()) && !postValid.get(x.post())) observedPosts.add(label(ps.get(x.post())));
            if (!observedPosts.isEmpty())
                alerts.add("Puesto observado: " + String.join(", ", observedPosts) + " (formato o FHE fuera de la regla FHT ≤ FHE ≤ ⌈FHT⌉)");

            Metric m7 = issues.isEmpty() ? metric(rot, anchor, target, a, own, start, 7, fraction) : null;
            Metric m56 = issues.isEmpty() ? metric(rot, anchor, target, a, own, start, 56, fraction) : null;
            List<Share> shares = new ArrayList<>();
            for (var e : share.entrySet()) {
                Post p = ps.get(e.getKey());
                shares.add(new Share(p.id(), p.name(), e.getValue(), m56 != null && m56.cap() != null ? round(m56.cap() * e.getValue()) : null));
            }
            rows.put(a.id(), new AgentResult(a.id(), rot, anchor, xs.isEmpty() ? null : target, fraction, m7, m56,
                List.copyOf(issues), List.copyOf(alerts), List.copyOf(shares)));
        }

        // Validación por puesto: ⌈FHE⌉ agentes y Σ aportes = FHE.
        List<PostResult> postRows = new ArrayList<>();
        for (Post p : ps.values()) {
            boolean ok = postValid.get(p.id());
            List<Link> xs = byPost.getOrDefault(p.id(), List.of());
            Set<String> members = new TreeSet<>();
            double total = 0;
            for (Link x : xs) if (members.add(x.agent())) total += fractions.getOrDefault(x.agent(), Map.of()).getOrDefault(p.id(), 0d);
            total = round(total);
            List<String> issues = new ArrayList<>();
            int slots = ok ? (int) Math.ceil(p.fhe() - 1e-9) : 0;
            if (ok) {
                if (members.size() != slots) issues.add("Agentes: " + members.size() + " / " + slots);
                if (Math.abs(total - p.fhe()) > 1e-7) issues.add("Aporte " + total + " / " + p.fhe());
                if (!issues.isEmpty()) errors.add(label(p) + ": " + String.join(" · ", issues));
                MutableGroup g = groups.get(p.project() + "|" + p.rot());
                g.members.addAll(members);
            }
            postRows.add(new PostResult(p.id(), p.name(), p.project(), ok ? fht(p.format(), p.rot()) : null, p.fhe(), total, members.size(), slots,
                serviceHours(p.format(), 56), List.copyOf(issues)));
        }

        // Validación por proyecto y rotación cerrada: FHE entero y dotación = FHE.
        List<GroupResult> groupRows = new ArrayList<>();
        for (MutableGroup g : groups.values()) {
            List<String> issues = new ArrayList<>();
            boolean closed = !OPEN.equals(g.rot);
            if (closed && Math.abs(g.fhe - Math.round(g.fhe)) > 1e-7) issues.add("FHE cerrado no entero");
            if (closed && Math.abs(g.fhe - g.members.size()) > 1e-7) issues.add("Dotación " + g.members.size() + " / " + round(g.fhe));
            if (!issues.isEmpty()) errors.add(g.project + " (" + g.rot + "): " + String.join(" · ", issues));
            groupRows.add(new GroupResult(g.project, g.rot, closed, round(g.fht), round(g.fhe), g.members.size(), List.copyOf(issues)));
        }
        return new Result(start, start.plusDays(6), start.plusDays(55), List.copyOf(errors), rows, postRows, groupRows);
    }

    /** Capacidad, horas equivalentes, saldo, pool 6-2, exceso e IU nominal (100 × Σ aportes) en n días. */
    private static Metric metric(String rot, LocalDate anchor, double target, Agent a, List<Absence> own, LocalDate start, int n, double fraction) {
        Double c = rot == null ? null : capacity(rot, anchor, target, a.from(), a.to(), own, start, n);
        if (c == null) return new Metric(null, 0, null, null, 0, 0d);
        double used = round(c * fraction), free = round(Math.max(0, c - used));
        return new Metric(c, used, free, OPEN.equals(rot) ? free : 0d, round(Math.max(0, used - c)), c > 0 ? round(fraction * 100) : null);
    }

    public static double round(double n) { return Math.round(n * 1e8) / 1e8; }
    private static String label(Post p) { return p.name() == null || p.name().isBlank() ? p.id() : p.name(); }

    private static final class MutableGroup {
        final String project, rot; double fht, fhe; final Set<String> members = new TreeSet<>();
        MutableGroup(String project, String rot) { this.project = project; this.rot = rot; }
    }
}
