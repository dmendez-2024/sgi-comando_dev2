package com.cajamarca.sgi.comando.obsint;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Agregación del consolidado OBSINT. Cada tarea respondida cuenta una vez, por {@code answeredAt}.
 * Cumplimiento = Sí / (Sí + No). Verificabilidad = (Sí + No) / ejecutadas. Incierto no entra al cumplimiento.
 */
public final class ObsintManagerialMath {
    public enum Decision { YES, NO, UNCERTAIN }

    /** period end is exclusive. */
    public record Period(String periodicity, LocalDate start, LocalDate endExclusive) {}

    public record Scope(String type, String key, String label) {
        public static Scope instance() { return new Scope("INSTANCE", "INSTANCE", "Instancia"); }
        public static Scope company(UUID id, String name) { return new Scope("COMPANY", "COMPANY:" + id, name); }
        public static Scope client(String name) { return new Scope("CLIENT", "CLIENT:" + name, name); }
        /** Mismo cliente, solo los puntos de una Compañía. No comparte la fila nacional. */
        public static Scope clientCompany(String name, UUID companyId) { return new Scope("CLIENT", "CLIENT:" + name + "|COMPANY:" + companyId, name); }
        public static Scope point(UUID id, String client, String point) { return new Scope("POINT", "POINT:" + id, client + " · " + point); }
    }

    public record KnownPoint(UUID id, String client, String point) {}

    public record Fact(UUID taskId, UUID pointId, String client, String point, String code, String title, Instant answeredAt,
                        Decision decision, Integer secondsUsed, String observation, String evidence, boolean linked) {}

    public record Totals(int executed, int yes, int no, int uncertain, Double compliance, Double verifiability) {}

    public record PointLine(UUID pointId, String client, String point, int executed, int yes, int no, int uncertain, Double compliance, boolean unlinked) {}

    public record FailureLine(UUID taskId, Instant answeredAt, String client, String point, String code, String title, String observation, String evidence) {}

    public record Report(Period period, Scope scope, ZoneId zone, Totals totals, Integer averageSeconds, String status, String focus,
                         List<String> notes, List<PointLine> points, List<FailureLine> failures, String canonical) {}

    private static final int MAX_SECONDS = 24 * 3600;
    private static final String[] MONTHS = {"ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"};
    private static final String[] MONTHS_LONG = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"};

    private ObsintManagerialMath() {}

    public static boolean inPeriod(Instant at, LocalDate start, LocalDate endExclusive, ZoneId zone) {
        Instant from = start.atStartOfDay(zone).toInstant();
        Instant to = endExclusive.atStartOfDay(zone).toInstant();
        return at != null && !at.isBefore(from) && at.isBefore(to);
    }

    public static boolean closed(LocalDate endExclusive, ZoneId zone, Instant now) {
        return !endExclusive.atStartOfDay(zone).toInstant().isAfter(now);
    }

    /** Cortes ya cerrados que se cruzan con el rango inclusive [from, to]. */
    public static List<Period> closedPeriods(String periodicity, LocalDate from, LocalDate to, ZoneId zone, Instant now) {
        List<Period> out = new ArrayList<>();
        if ("WEEK".equals(periodicity)) {
            LocalDate start = from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            LocalDate last = to.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            for (LocalDate day = start; !day.isAfter(last); day = day.plusWeeks(1)) addIfClosed(out, "WEEK", day, day.plusWeeks(1), from, to, zone, now);
        } else if ("MONTH".equals(periodicity)) {
            LocalDate start = from.withDayOfMonth(1);
            LocalDate last = to.withDayOfMonth(1);
            for (LocalDate day = start; !day.isAfter(last); day = day.plusMonths(1)) addIfClosed(out, "MONTH", day, day.plusMonths(1), from, to, zone, now);
        }
        return out;
    }

    private static void addIfClosed(List<Period> out, String periodicity, LocalDate start, LocalDate end, LocalDate from, LocalDate to, ZoneId zone, Instant now) {
        if (start.isAfter(to) || !end.isAfter(from)) return;
        if (closed(end, zone, now)) out.add(new Period(periodicity, start, end));
    }

    public static Report aggregate(List<Fact> facts, List<KnownPoint> known, Period period, Scope scope, ZoneId zone) {
        Map<UUID, Fact> once = new LinkedHashMap<>();
        for (Fact fact : facts) {
            Fact previous = once.get(fact.taskId());
            if (previous == null || fact.answeredAt().isAfter(previous.answeredAt())) once.put(fact.taskId(), fact);
        }
        Map<UUID, Acc> byPoint = new LinkedHashMap<>();
        Acc unlinked = new Acc(null, "Dato incompleto", "Sin vínculo de punto");
        List<FailureLine> failures = new ArrayList<>();
        long seconds = 0;
        int timed = 0;
        int anomalous = 0;
        for (Fact fact : once.values()) {
            Acc acc = fact.linked() && fact.pointId() != null ? byPoint.computeIfAbsent(fact.pointId(), id -> new Acc(id, fact.client(), fact.point())) : unlinked;
            if (!fact.linked() || fact.pointId() == null) acc = unlinked;
            acc.add(fact.decision());
            if (fact.decision() == Decision.NO) {
                failures.add(new FailureLine(fact.taskId(), fact.answeredAt(), blank(fact.client(), "Dato incompleto"), blank(fact.point(), "Sin vínculo de punto"),
                    fact.code(), fact.title(), fact.observation() == null ? "" : fact.observation(), blank(fact.evidence(), "Sin evidencia fotográfica")));
            }
            if (fact.secondsUsed() == null || fact.secondsUsed() < 0 || fact.secondsUsed() > MAX_SECONDS) {
                if (fact.secondsUsed() != null) anomalous++;
            } else { seconds += fact.secondsUsed(); timed++; }
        }
        List<PointLine> lines = new ArrayList<>();
        for (Acc acc : byPoint.values()) lines.add(acc.line(false));
        for (KnownPoint point : known) {
            if (byPoint.containsKey(point.id())) continue;
            lines.add(new PointLine(point.id(), point.client(), point.point(), 0, 0, 0, 0, null, false));
        }
        if (unlinked.executed > 0) lines.add(unlinked.line(true));
        lines.sort(Comparator.comparing(PointLine::unlinked).thenComparing(PointLine::client, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(PointLine::point, String.CASE_INSENSITIVE_ORDER).thenComparing(line -> line.pointId() == null ? "" : line.pointId().toString()));
        failures.sort(Comparator.comparing(FailureLine::answeredAt).reversed().thenComparing(line -> line.taskId().toString(), Comparator.reverseOrder()));

        int executed = lines.stream().mapToInt(PointLine::executed).sum();
        int yes = lines.stream().mapToInt(PointLine::yes).sum();
        int no = lines.stream().mapToInt(PointLine::no).sum();
        int uncertain = lines.stream().mapToInt(PointLine::uncertain).sum();
        Totals totals = new Totals(executed, yes, no, uncertain, compliance(yes, no), verifiability(yes, no, executed));
        Integer average = timed == 0 ? null : (int) Math.round((double) seconds / timed);
        List<String> notes = new ArrayList<>();
        if (unlinked.executed > 0) notes.add(unlinked.executed == 1
            ? "Hay 1 verificación sin vínculo de punto. No se atribuye a otro cliente."
            : "Hay " + unlinked.executed + " verificaciones sin vínculo de punto. No se atribuyen a otro cliente.");
        if (anomalous > 0) notes.add(anomalous == 1
            ? "Se omitió 1 duración anómala del tiempo promedio."
            : "Se omitieron " + anomalous + " duraciones anómalas del tiempo promedio.");
        if (executed == 0) notes.add("No hubo verificaciones en el período.");
        String status = unlinked.executed > 0 ? "INCOMPLETE" : executed == 0 ? "SIN_VERIFICACIONES" : "AVAILABLE";
        String focus = focus(lines, no);
        String canonical = canonical(period, scope, totals, average, status, lines, failures, notes);
        return new Report(period, scope, zone, totals, average, status, focus, List.copyOf(notes), List.copyOf(lines), List.copyOf(failures), canonical);
    }

    public static Double compliance(int yes, int no) { return yes + no == 0 ? null : (double) yes / (yes + no); }
    public static Double verifiability(int yes, int no, int executed) { return executed == 0 ? null : (double) (yes + no) / executed; }

    public static String percentLabel(Double ratio) {
        if (ratio == null) return "N/A";
        return String.format(Locale.forLanguageTag("es-EC"), "%.1f %%", ratio * 100.0);
    }

    public static String dayLabel(LocalDate day) { return day.getDayOfMonth() + " " + MONTHS[day.getMonthValue() - 1] + " " + day.getYear(); }
    public static String dayLong(LocalDate day) { return day.getDayOfMonth() + " de " + MONTHS_LONG[day.getMonthValue() - 1] + " de " + day.getYear(); }

    public static String rangeLabel(LocalDate start, LocalDate endInclusive) {
        if (start.equals(endInclusive)) return dayLabel(start);
        if (start.getYear() == endInclusive.getYear() && start.getMonth() == endInclusive.getMonth())
            return start.getDayOfMonth() + " al " + endInclusive.getDayOfMonth() + " " + MONTHS[start.getMonthValue() - 1] + " " + start.getYear();
        if (start.getYear() == endInclusive.getYear())
            return start.getDayOfMonth() + " " + MONTHS[start.getMonthValue() - 1] + " al " + endInclusive.getDayOfMonth() + " " + MONTHS[endInclusive.getMonthValue() - 1] + " " + start.getYear();
        return dayLabel(start) + " al " + dayLabel(endInclusive);
    }

    public static String rangeLong(LocalDate start, LocalDate endInclusive) {
        if (start.getYear() == endInclusive.getYear() && start.getMonth() == endInclusive.getMonth())
            return start.getDayOfMonth() + " al " + endInclusive.getDayOfMonth() + " de " + MONTHS_LONG[start.getMonthValue() - 1] + " de " + start.getYear();
        return dayLong(start) + " al " + dayLong(endInclusive);
    }

    static String focus(List<PointLine> lines, int totalNo) {
        PointLine worst = lines.stream().filter(line -> !line.unlinked() && line.no() > 0)
            .min(Comparator.comparingInt(PointLine::no).reversed().thenComparing(PointLine::point, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(line -> line.pointId() == null ? "" : line.pointId().toString()))
            .orElse(null);
        if (worst == null || totalNo == 0) return "No hay incumplimientos en el período.";
        return "El foco de revisión es " + worst.point() + " (" + worst.client() + "), con " + worst.no() + " de los " + totalNo + " incumplimientos.";
    }

    private static String canonical(Period period, Scope scope, Totals totals, Integer average, String status, List<PointLine> lines, List<FailureLine> failures, List<String> notes) {
        StringBuilder out = new StringBuilder();
        out.append(period.periodicity()).append('|').append(period.start()).append('|').append(period.endExclusive()).append('|').append(scope.key()).append('\n');
        out.append(totals.executed()).append('|').append(totals.yes()).append('|').append(totals.no()).append('|').append(totals.uncertain()).append('|').append(average).append('\n');
        for (PointLine line : lines)
            out.append("P|").append(line.pointId()).append('|').append(line.client()).append('|').append(line.point()).append('|')
                .append(line.executed()).append('|').append(line.yes()).append('|').append(line.no()).append('|').append(line.uncertain()).append('\n');
        for (FailureLine line : failures)
            out.append("F|").append(line.taskId()).append('|').append(line.answeredAt()).append('|').append(line.code()).append('|').append(line.evidence()).append('\n');
        for (String note : notes) out.append("N|").append(note).append('\n');
        out.append(status);
        return out.toString();
    }

    private static String blank(String value, String fallback) { return value == null || value.isBlank() ? fallback : value; }

    private static final class Acc {
        final UUID id;
        final String client;
        final String point;
        int executed, yes, no, uncertain;
        Acc(UUID id, String client, String point) { this.id = id; this.client = client == null ? "" : client; this.point = point == null ? "" : point; }
        void add(Decision decision) {
            executed++;
            if (decision == Decision.YES) yes++;
            else if (decision == Decision.NO) no++;
            else uncertain++;
        }
        PointLine line(boolean unlinked) { return new PointLine(id, client, point, executed, yes, no, uncertain, compliance(yes, no), unlinked); }
    }
}
