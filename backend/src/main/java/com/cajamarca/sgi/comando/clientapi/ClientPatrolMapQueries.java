package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * IF04 · Mapa de patrullas de un Punto ({@code GET /points/{pointId}/patrol-map}), para el plano de Comando del CCC.
 * <ul>
 *   <li><b>Última patrulla</b>: la {@code patrol_execution} del Punto cerrada más reciente (con {@code finished_at} y
 *       resultado distinto de NO_EJECUTADA) de los últimos {@link #MAX_DAYS} días. Su recorrido son las muestras de
 *       {@code patrol_gps_sample} entre el inicio y el cierre, sin las de precisión peor que
 *       {@code sgi.patrols.distance.max-accuracy-m} ({@link #DEFAULT_MAX_ACCURACY_M} m si no está definida) y con
 *       como máximo {@link #MAX_TRACK} muestras (si hay más se toma una de cada N, siempre con la primera y la última).</li>
 *   <li><b>Calor</b>: las marcaciones CUMPLIDO de las patrullas cerradas del Punto en {@code [now − days, now)},
 *       agrupadas por Hito si está ubicado en el plano vigente o, si no, por posición GPS (≈1 m).</li>
 * </ul>
 * Posición de un Hito, en este orden: la marcación de la app ({@code task_execution} PATROL_CHECKPOINT o, para los Hitos
 * creados en campo, la muestra GPS con la misma hora), la posición configurada del Hito ({@code patrol_checkpoint}) y,
 * por último, su ubicación en el plano ATS vigente ({@code ats_x}/{@code ats_y}, normalizados). En el calor va primero
 * la ubicación en el plano vigente ({@link #planFirst}), igual que en la ruta planificada: se dibuja sin georreferencia
 * del plano.
 */
@ApplicationScoped
public class ClientPatrolMapQueries {
    static final int DEFAULT_DAYS = 15, MAX_DAYS = 31, MAX_TRACK = 2000, MAX_RAW_TRACK = 50_000, MAX_READINGS = 20_000,
        MAX_HEAT_POINTS = 5000, MAX_TRACK_HEAT_POINTS = 5000;
    /** Celdas del calor del recorrido: 1/50 000 de grado ≈ 2,2 m. */
    static final int TRACK_CELLS_PER_DEGREE = 50_000;
    static final double DEFAULT_MAX_ACCURACY_M = 50;

    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;
    @ConfigProperty(name = "sgi.patrols.distance.max-accuracy-m") Optional<Double> maxAccuracy;

    /** Ejecuciones cerradas del Punto (alias pe, pp, pd, pt); el WHERE lo completa {@link #executionsWhere}. */
    private static final String EXECUTIONS = """
        from patrol_execution pe
        left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
        join patrol_definition pd on pd.id=coalesce(pe.patrol_definition_id, pp.patrol_definition_id) and pd.instance_country_id=pe.instance_country_id
        join point pt on pt.id=pd.point_id and pt.instance_country_id=pd.instance_country_id
        """;

    private static String executionsWhere(ClientRequest r) {
        return " where pe.instance_country_id=:t and " + r.scope().points("pt")
            + " and pt.id=:point and pe.finished_at is not null and coalesce(pe.result,'')<>'NO_EJECUTADA' ";
    }

    /**
     * Marcaciones de Hito con sus posiciones posibles; {@code %s} va justo después de la tabla base (filtro por
     * ejecuciones). Columnas: 0 ejecución, 1 Hito, 2 nombre, 3 hora, 4 resultado, 5–7 GPS de la marcación (lat, lon,
     * precisión), 8–9 posición configurada, 10–12 plano (x, y, paquete ATS).
     */
    private static final String READINGS = """
        select pce.patrol_execution_id, pce.checkpoint_id, coalesce(pc.name, pce.dynamic_name), pce.validated_at, pce.result,
               coalesce(te.latitude, gs.latitude), coalesce(te.longitude, gs.longitude), coalesce(te.accuracy_m, gs.accuracy_m),
               pc.latitude, pc.longitude, pc.ats_x, pc.ats_y, pc.ats_package_id
        from patrol_checkpoint_execution pce
        %s
        left join patrol_checkpoint pc on pc.id=pce.checkpoint_id and pc.instance_country_id=pce.instance_country_id
        left join lateral (
            select t.latitude, t.longitude, t.accuracy_m from task_execution t
            where t.instance_country_id=pce.instance_country_id and t.patrol_execution_id=pce.patrol_execution_id
              and t.target_type='PATROL_CHECKPOINT' and t.target_id=pce.checkpoint_id
              and t.latitude is not null and t.longitude is not null
            order by t.executed_at desc, t.capture_no desc limit 1) te on pce.checkpoint_id is not null
        left join lateral (
            select cast(g.latitude as double precision) latitude, cast(g.longitude as double precision) longitude,
                   cast(g.accuracy_m as double precision) accuracy_m
            from patrol_gps_sample g
            where g.instance_country_id=pce.instance_country_id and g.patrol_execution_id=pce.patrol_execution_id
              and g.captured_at=pce.validated_at
            limit 1) gs on pce.checkpoint_id is null and pce.validated_at is not null
        where pce.instance_country_id=:t
        """;

    /** Posición resuelta de un Hito: GPS, CONFIGURED, PLAN o NONE. */
    record Position(Double latitude, Double longitude, Double accuracyM, String source, Double x, Double y) {
        static final Position NONE = new Position(null, null, null, "NONE", null, null);
    }

    @Transactional
    public PatrolMap patrolMap(ClientRequest r, UUID pointId, int days) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        Instant now = r.now(), from = now.minus(Duration.ofDays(days));
        UUID currentPackage = currentPackage(r.tenant(), pointId);
        return new PatrolMap(pointId, now, from, days, lastPatrol(r, pointId, currentPackage),
            heat(r, pointId, from, now, currentPackage));
    }

    private UUID currentPackage(UUID t, UUID pointId) {
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select ap.id, ap.revision_no from ats_point_package ap
            where ap.instance_country_id=:t and ap.point_id=:point and ap.is_current=true order by ap.revision_no desc limit 1
            """).setParameter("t", t).setParameter("point", pointId));
        return rows.isEmpty() ? null : Rows.uuid(rows.getFirst()[0]);
    }

    // ---------- última patrulla ----------
    private LastPatrol lastPatrol(ClientRequest r, UUID pointId, UUID currentPackage) {
        List<Object[]> rows = ClientSql.rows(ClientSql.scoped(em.createNativeQuery("""
            select pe.id, pd.id, pd.name, po.id, po.name, pe.employee_id, e.full_name, pe.started_at, pe.finished_at, pe.result,
                   dm.kilometers
            """ + EXECUTIONS + """
            left join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
            left join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            left join post po on po.id=coalesce(pp.post_id, sh.post_id) and po.instance_country_id=pe.instance_country_id
            left join employee_operational_snapshot e on e.employee_id=pe.employee_id and e.instance_country_id=pe.instance_country_id
            left join patrol_distance_measurement dm on dm.id=pe.id
            """ + executionsWhere(r) + """
              and pe.finished_at>=:since and pe.finished_at<=:now
            order by pe.finished_at desc, pe.id desc limit 1
            """), r).setParameter("point", pointId).setParameter("since", r.now().minus(Duration.ofDays(MAX_DAYS)))
            .setParameter("now", r.now()));
        if (rows.isEmpty()) return null;
        Object[] x = rows.getFirst();
        UUID run = Rows.uuid(x[0]);
        Instant started = Rows.instant(x[7]), finished = Rows.instant(x[8]);

        List<PatrolMapCheckpoint> checkpoints = new ArrayList<>();
        Set<UUID> done = new HashSet<>();
        for (Object[] c : ClientSql.rows(em.createNativeQuery(READINGS.formatted("") + """
              and pce.patrol_execution_id=:run
            order by pce.validated_at nulls last, pce.created_at, pce.id
            """).setParameter("t", r.tenant()).setParameter("run", run))) {
            Position p = position(c, currentPackage);
            String result = Rows.str(c[4]);
            if (c[1] != null && "CUMPLIDO".equals(result)) done.add(Rows.uuid(c[1]));
            checkpoints.add(new PatrolMapCheckpoint(checkpoints.size() + 1, Rows.uuid(c[1]), Rows.text(c[2]), Rows.instant(c[3]),
                result, p.latitude(), p.longitude(), p.accuracyM(), p.source(), p.x(), p.y()));
        }
        int total = planned(r.tenant(), Rows.uuid(x[1]));
        if (total == 0) total = (int) checkpoints.stream().map(PatrolMapCheckpoint::checkpointId).filter(Objects::nonNull).distinct().count();

        List<TrackSample> raw = new ArrayList<>();
        if (started != null && finished != null) {
            for (Object[] s : ClientSql.rows(em.createNativeQuery("""
                select captured_at, latitude, longitude, accuracy_m from patrol_gps_sample
                where instance_country_id=:t and patrol_execution_id=:run and captured_at>=:start and captured_at<=:end
                  and (accuracy_m is null or accuracy_m<=:accuracy)
                order by captured_at, id
                """).setParameter("t", r.tenant()).setParameter("run", run).setParameter("start", started)
                .setParameter("end", finished).setParameter("accuracy", maxAccuracy.orElse(DEFAULT_MAX_ACCURACY_M))
                .setMaxResults(MAX_RAW_TRACK))) {
                Double lat = Rows.dbl(s[1]), lon = Rows.dbl(s[2]);
                if (valid(lat, lon)) raw.add(new TrackSample(Rows.instant(s[0]), lat, lon, Rows.dbl(s[3])));
            }
        }
        List<TrackSample> track = decimate(raw, MAX_TRACK);
        return new LastPatrol(run, Rows.text(x[2]), Rows.uuid(x[3]), Rows.text(x[4]),
            ClientSql.person(Rows.uuid(x[5]), Rows.text(x[6]), "Agente de seguridad"), started, finished, Rows.str(x[9]),
            total, Math.min(done.size(), Math.max(total, done.size())), Rows.dbl(x[10]), track.size() < raw.size(), track, checkpoints,
            plannedRoute(r.tenant(), Rows.uuid(x[1]), currentPackage));
    }

    /**
     * Ruta planificada: los Hitos de la definición que usó la ejecución (aunque hoy esté inactiva), en el orden
     * configurado, con su ubicación en el plano ATS vigente o, si no la tiene, su posición configurada
     * ({@link #planFirst}).
     */
    private List<PlannedCheckpoint> plannedRoute(UUID t, UUID definition, UUID currentPackage) {
        if (definition == null) return List.of();
        List<PlannedCheckpoint> out = new ArrayList<>();
        for (Object[] c : ClientSql.rows(em.createNativeQuery("""
            select pc.id, pc.sequence_no, pc.name, pc.latitude, pc.longitude, pc.ats_x, pc.ats_y, pc.ats_package_id
            from patrol_checkpoint pc
            where pc.instance_country_id=:t and pc.patrol_definition_id=:d
            order by pc.sequence_no, pc.id
            """).setParameter("t", t).setParameter("d", definition))) {
            // Misma resolución que el calor (sin GPS de marcación): plano ATS vigente y, si falta, posición configurada.
            Position p = planFirst(new Object[] {null, null, null, null, null, null, null, null, c[3], c[4], c[5], c[6], c[7]},
                currentPackage);
            out.add(new PlannedCheckpoint(Rows.intOr(c[1], out.size() + 1), Rows.uuid(c[0]), Rows.text(c[2]), p.latitude(),
                p.longitude(), p.source(), p.x(), p.y()));
        }
        return out;
    }

    private int planned(UUID t, UUID definition) {
        if (definition == null) return 0;
        return (int) ClientSql.count(em.createNativeQuery(
            "select count(*) from patrol_checkpoint where instance_country_id=:t and patrol_definition_id=:d")
            .setParameter("t", t).setParameter("d", definition));
    }

    /** Como máximo {@code max} muestras: una de cada N, siempre con la primera y la última. */
    static List<TrackSample> decimate(List<TrackSample> in, int max) {
        if (in.size() <= max || max < 2) return in;
        double step = (in.size() - 1) / (double) (max - 1);
        List<TrackSample> out = new ArrayList<>(max);
        for (int i = 0; i < max; i++) out.add(in.get((int) Math.round(i * step)));
        return out;
    }

    // ---------- calor ----------
    private PatrolHeat heat(ClientRequest r, UUID pointId, Instant from, Instant to, UUID currentPackage) {
        String window = " and pe.finished_at>=:from and pe.finished_at<:to";
        int patrols = (int) ClientSql.count(ClientSql.scoped(em.createNativeQuery("select count(*) " + EXECUTIONS
            + executionsWhere(r) + window), r).setParameter("point", pointId).setParameter("from", from).setParameter("to", to));
        if (patrols == 0) return new PatrolHeat(0, 0, 0, List.of());

        String runs = "join (select pe.id " + EXECUTIONS + executionsWhere(r) + window + ") ex on ex.id=pce.patrol_execution_id";
        List<Object[]> rows = ClientSql.rows(ClientSql.scoped(em.createNativeQuery(READINGS.formatted(runs)
            + " and pce.result='CUMPLIDO'"), r).setParameter("point", pointId).setParameter("from", from).setParameter("to", to)
            .setMaxResults(MAX_READINGS));

        record Acc(String source, double[] sum, int[] n) {}
        Map<String, Acc> groups = new LinkedHashMap<>();
        int unplaced = 0;
        for (Object[] c : rows) {
            Position p = planFirst(c, currentPackage);
            String key;
            double a, b;
            switch (p.source()) {
                case "NONE" -> { unplaced++; continue; }
                case "PLAN" -> { key = "P:" + (c[1] != null ? Rows.uuid(c[1]) : p.x() + "," + p.y()); a = p.x(); b = p.y(); }
                default -> {
                    key = "G:" + Math.round(p.latitude() * 1e5) + "," + Math.round(p.longitude() * 1e5);
                    a = p.latitude(); b = p.longitude();
                }
            }
            Acc acc = groups.computeIfAbsent(key, k -> new Acc("PLAN".equals(p.source()) ? "PLAN" : "GPS", new double[2], new int[1]));
            acc.sum()[0] += a;
            acc.sum()[1] += b;
            acc.n()[0]++;
        }
        List<HeatPoint> points = new ArrayList<>();
        for (Acc acc : groups.values()) {
            int n = acc.n()[0];
            double a = acc.sum()[0] / n, b = acc.sum()[1] / n;
            points.add("PLAN".equals(acc.source()) ? new HeatPoint(null, null, a, b, "PLAN", n) : new HeatPoint(a, b, null, null, "GPS", n));
        }
        points.sort(Comparator.comparingInt(HeatPoint::weight).reversed());
        if (points.size() > MAX_HEAT_POINTS) points = new ArrayList<>(points.subList(0, MAX_HEAT_POINTS));
        points.addAll(trackHeat(r, pointId, from, to, "join (select pe.id " + EXECUTIONS + executionsWhere(r) + window
            + ") ex on ex.id=g.patrol_execution_id"));
        return new PatrolHeat(patrols, rows.size(), unplaced, points);
    }

    /**
     * Calor del recorrido: muestras GPS de las mismas patrullas cerradas (sin las de precisión peor que la configurada),
     * en celdas de ≈2 m. Cada celda pesa por cuántas patrullas pasaron por ella, no por cuántas muestras tiene, para que
     * una espera larga en un sitio no tape el resto del camino. Salen con origen {@code TRACK}.
     */
    private List<HeatPoint> trackHeat(ClientRequest r, UUID pointId, Instant from, Instant to, String runs) {
        List<Object[]> cells = ClientSql.rows(ClientSql.scoped(em.createNativeQuery("""
            select avg(cast(g.latitude as double precision)), avg(cast(g.longitude as double precision)),
                   count(distinct g.patrol_execution_id)
            from patrol_gps_sample g
            """ + runs + """
             where g.instance_country_id=:t and (g.accuracy_m is null or g.accuracy_m<=:accuracy)
              and g.latitude is not null and g.longitude is not null
            group by round(cast(g.latitude as numeric)*:cell), round(cast(g.longitude as numeric)*:cell)
            order by 3 desc
            """), r).setParameter("point", pointId).setParameter("from", from).setParameter("to", to)
            .setParameter("accuracy", maxAccuracy.orElse(DEFAULT_MAX_ACCURACY_M)).setParameter("cell", TRACK_CELLS_PER_DEGREE)
            .setMaxResults(MAX_TRACK_HEAT_POINTS));
        List<HeatPoint> out = new ArrayList<>(cells.size());
        for (Object[] c : cells) {
            Double lat = Rows.dbl(c[0]), lon = Rows.dbl(c[1]);
            int weight = (int) Math.min(Integer.MAX_VALUE, ((Number) c[2]).longValue());
            if (valid(lat, lon) && weight > 0) out.add(new HeatPoint(lat, lon, null, null, "TRACK", weight));
        }
        return out;
    }

    // ---------- posición ----------
    static Position position(Object[] c, UUID currentPackage) {
        Double lat = Rows.dbl(c[5]), lon = Rows.dbl(c[6]);
        if (valid(lat, lon)) return new Position(lat, lon, Rows.dbl(c[7]), "GPS", null, null);
        Double clat = Rows.dbl(c[8]), clon = Rows.dbl(c[9]);
        if (valid(clat, clon)) return new Position(clat, clon, null, "CONFIGURED", null, null);
        Position plan = planPosition(c, currentPackage);
        return plan != null ? plan : Position.NONE;
    }

    /**
     * Posición de un Hito en el calor y en la ruta planificada: primero su ubicación en el plano ATS vigente y, si no la
     * tiene, la misma resolución que {@link #position}. El CCC solo puede dibujar un GPS si el plano está
     * georreferenciado (al menos 2 puestos con GPS y ubicación en el plano); la ubicación en el plano se dibuja siempre.
     * Las marcaciones de un mismo Hito quedan en un solo punto. Los Hitos marcados de la última patrulla siguen con
     * {@link #position} (GPS real de la marcación).
     */
    static Position planFirst(Object[] c, UUID currentPackage) {
        Position plan = planPosition(c, currentPackage);
        return plan != null ? plan : position(c, currentPackage);
    }

    /** Ubicación del Hito en el plano ATS vigente ({@code ats_x}/{@code ats_y} de ese paquete o sin paquete), o null. */
    private static Position planPosition(Object[] c, UUID currentPackage) {
        Double x = Rows.unit(c[10]), y = Rows.unit(c[11]);
        UUID pkg = Rows.uuid(c[12]);
        if (x != null && y != null && currentPackage != null && (pkg == null || pkg.equals(currentPackage)))
            return new Position(null, null, null, "PLAN", x, y);
        return null;
    }

    static boolean valid(Double lat, Double lon) {
        return lat != null && lon != null && Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90
            && Math.abs(lon) <= 180 && (lat != 0 || lon != 0);
    }
}
