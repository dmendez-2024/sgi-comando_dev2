package com.cajamarca.sgi.comando.obsint;

import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.secelec.SecElecComponent;
import com.cajamarca.sgi.comando.settings.ObsintReportingSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Publica cortes cerrados de OBSINT y los consulta. La misma foto de los hechos reutiliza la versión;
 * si cambian las respuestas, conserva la anterior y emite otra. La publicación automática viene encendida
 * (operational_setting); si se apaga, consultar un corte ya cerrado igual lo consolida.
 */
@ApplicationScoped
public class ObsintManagerialService {
    @Inject ObsintPlatform platform;
    @Inject ObsintReportingSettings reportingSettings;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;

    public boolean scheduleEnabled() { return reportingSettings.enabled(platform.instanceCountryId()); }

    @Transactional
    public void publishDue(Instant now) {
        if (!scheduleEnabled()) return;
        ZoneId zone = platform.zone();
        LocalDate today = now.atZone(zone).toLocalDate();
        int catchupDays = reportingSettings.catchupDays(platform.instanceCountryId());
        LocalDate from = today.minusDays(catchupDays);
        ensureClosed("WEEK", from, today, ObsintManagerialMath.Scope.instance(), now);
        ensureClosed("MONTH", from, today, ObsintManagerialMath.Scope.instance(), now);
    }

    @Transactional
    public void ensureClosed(String periodicity, LocalDate from, LocalDate to, ObsintManagerialMath.Scope scope, Instant now) {
        ZoneId zone = platform.zone();
        UUID tenant = platform.instanceCountryId();
        Set<UUID> enabled = platform.allEnabledPoints();
        for (ObsintManagerialMath.Period period : ObsintManagerialMath.closedPeriods(periodicity, from, to, zone, now))
            publish(tenant, period, scope, zone, enabled, now);
    }

    public ObsintManagerialMath.Scope resolve(String client, UUID pointId) {
        String name = client == null ? "" : client.trim();
        UUID tenant = platform.instanceCountryId();
        if (pointId != null) {
            PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", pointId, tenant).firstResult();
            if (point == null) throw new NotFoundException("Punto no encontrado");
            if (!name.isEmpty() && !name.equals(point.clientName)) throw new BadRequestException("El punto no corresponde al cliente seleccionado.");
            return ObsintManagerialMath.Scope.point(point.id, point.clientName, point.name);
        }
        if (!name.isEmpty()) return ObsintManagerialMath.Scope.client(name);
        return ObsintManagerialMath.Scope.instance();
    }

    /**
     * Nacional: un corte de la instancia, del cliente o del punto. Coordinador: un corte por cada Compañía suya,
     * o el punto si pertenece a una de ellas.
     */
    public List<ObsintManagerialMath.Scope> scopesFor(String client, UUID pointId, boolean national, Set<UUID> companies) {
        if (national) return List.of(resolve(client, pointId));
        if (companies == null || companies.isEmpty()) return List.of();
        if (pointId != null) {
            ObsintManagerialMath.Scope point = resolve(client, pointId);
            PointEntity row = PointEntity.find("id=?1 and instanceCountryId=?2", pointId, platform.instanceCountryId()).firstResult();
            if (row == null || row.companyId == null || !companies.contains(row.companyId)) throw new NotFoundException("Punto no encontrado");
            return List.of(point);
        }
        String name = client == null ? "" : client.trim();
        List<ObsintManagerialMath.Scope> out = new ArrayList<>();
        for (UUID companyId : companies) {
            Company company = Company.find("id=?1 and instanceCountryId=?2", companyId, platform.instanceCountryId()).firstResult();
            if (company == null) continue;
            out.add(name.isEmpty() ? ObsintManagerialMath.Scope.company(companyId, company.name) : ObsintManagerialMath.Scope.clientCompany(name, companyId));
        }
        return out;
    }

    public ObjectNode emptyList() {
        ObjectNode out = mapper.createObjectNode();
        out.putArray("items");
        return out.put("hasMore", false);
    }

    /** companies null: todo el país. Si no, solo los puntos de esas compañías (coordinador). */
    public ObjectNode options(Set<UUID> companies) {
        ObjectNode out = mapper.createObjectNode();
        UUID tenant = platform.instanceCountryId();
        out.put("scheduleEnabled", reportingSettings.enabled(tenant));
        out.put("proposedWeeklyCut", reportingSettings.proposedWeeklyCut(tenant));
        Map<String, List<PointEntity>> byClient = new java.util.TreeMap<>();
        for (PointEntity point : catalog()) {
            if (companies != null && (point.companyId == null || !companies.contains(point.companyId))) continue;
            byClient.computeIfAbsent(point.clientName, key -> new ArrayList<>()).add(point);
        }
        ArrayNode clients = out.putArray("clients");
        byClient.forEach((name, points) -> {
            points.sort(Comparator.comparing(point -> point.name, String.CASE_INSENSITIVE_ORDER));
            ObjectNode client = clients.addObject().put("name", name);
            ArrayNode rows = client.putArray("points");
            for (PointEntity point : points) rows.addObject().put("id", point.id.toString()).put("name", point.name);
        });
        return out;
    }

    @SuppressWarnings("unchecked")
    public ObjectNode list(String periodicity, LocalDate from, LocalDate to, List<ObsintManagerialMath.Scope> scopes, String status, boolean history, int page) {
        if (scopes.isEmpty()) return emptyList();
        List<Object[]> rows = em.createQuery("""
            select r.id, r.periodicity, r.periodStart, r.periodEnd, r.scopeLabel, r.status, r.reportVersion, r.generatedAt,
                   r.executed, r.yesCount, r.noCount, r.uncertainCount, r.averageSeconds, r.focus, r.scopeKey
            from ObsintManagerialReport r
            where r.instanceCountryId = :tenant and r.periodicity = :periodicity and r.scopeKey in :scopes
              and r.periodStart <= :to and r.periodEnd > :from
            order by r.periodStart desc, r.scopeLabel, r.reportVersion desc
            """).setParameter("tenant", platform.instanceCountryId()).setParameter("periodicity", periodicity)
            .setParameter("scopes", scopes.stream().map(ObsintManagerialMath.Scope::key).toList())
            .setParameter("to", to).setParameter("from", from).getResultList();
        List<Object[]> visible = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Object[] row : rows) {
            if (!history && !seen.add(row[2] + "|" + row[14])) continue;
            if (status != null && !status.equals(row[5])) continue;
            visible.add(row);
        }
        ObjectNode out = mapper.createObjectNode();
        ArrayNode items = out.putArray("items");
        int fromIndex = Math.min(visible.size(), page * 50);
        for (Object[] row : visible.subList(fromIndex, Math.min(visible.size(), fromIndex + 50))) items.add(item(row));
        out.put("hasMore", fromIndex + 50 < visible.size());
        return out;
    }

    public ObsintManagerialReport pdf(UUID id) {
        ObsintManagerialReport report = ObsintManagerialReport.find("id=?1 and instanceCountryId=?2", id, platform.instanceCountryId()).firstResult();
        if (report == null) throw new NotFoundException("Reporte OBSINT no encontrado");
        return report;
    }

    private void publish(UUID tenant, ObsintManagerialMath.Period period, ObsintManagerialMath.Scope scope, ZoneId zone, Set<UUID> enabled, Instant now) {
        Instant start = period.start().atStartOfDay(zone).toInstant();
        Instant end = period.endExclusive().atStartOfDay(zone).toInstant();
        List<ObsintCaseTask> tasks = tasks(tenant, start, end);
        Map<UUID, PointEntity> points = points(ids(enabled, tasks, scope));
        Map<UUID, String> evidence = evidence(tasks);
        UUID companyLimit = companyOf(scope);
        List<ObsintManagerialMath.Fact> facts = new ArrayList<>();
        for (ObsintCaseTask task : tasks) {
            PointEntity point = points.get(task.consigna.pointId);
            boolean linked = point != null;
            if (companyLimit != null && (point == null || !companyLimit.equals(point.companyId))) continue;
            ObsintManagerialMath.Fact fact = new ObsintManagerialMath.Fact(task.id, linked ? point.id : null, linked ? point.clientName : "", linked ? point.name : "",
                task.consignaCode, task.consigna.title, task.answeredAt, decision(task.decision), task.secondsUsed,
                task.justification == null ? "" : task.justification, evidence.getOrDefault(task.id, "Sin evidencia fotográfica"), linked);
            if (keep(fact, scope)) facts.add(fact);
        }
        List<ObsintManagerialMath.KnownPoint> known = known(scope, enabled, points, companyLimit);
        if (known.isEmpty() && facts.isEmpty()) return;
        ObsintManagerialMath.Report model = ObsintManagerialMath.aggregate(facts, known, period, scope, zone);
        String digest = sha(model.canonical().getBytes(StandardCharsets.UTF_8));
        @SuppressWarnings("unchecked")
        List<Object[]> current = em.createNativeQuery("""
            select report_version, source_sha256 from obsint_managerial_report
            where instance_country_id=:tenant and periodicity=:periodicity and period_start=:start and scope_key=:scope
            order by report_version desc limit 1
            """).setParameter("tenant", tenant).setParameter("periodicity", period.periodicity()).setParameter("start", period.start()).setParameter("scope", scope.key()).getResultList();
        if (!current.isEmpty() && digest.equals(current.get(0)[1].toString())) return;
        int version = current.isEmpty() ? 1 : ((Number) current.get(0)[0]).intValue() + 1;
        byte[] pdf = ObsintManagerialPdf.render(model, now, version);
        if (!current.isEmpty()) em.createNativeQuery("""
            update obsint_managerial_report set status='REPLACED'
            where instance_country_id=:tenant and periodicity=:periodicity and period_start=:start and scope_key=:scope and status<>'REPLACED'
            """).setParameter("tenant", tenant).setParameter("periodicity", period.periodicity()).setParameter("start", period.start()).setParameter("scope", scope.key()).executeUpdate();
        ObsintManagerialReport row = new ObsintManagerialReport();
        row.id = UUID.randomUUID();
        row.instanceCountryId = tenant;
        row.periodicity = period.periodicity();
        row.periodStart = period.start();
        row.periodEnd = period.endExclusive();
        row.zoneId = zone.getId();
        row.scopeType = scope.type();
        row.scopeKey = trim(scope.key(), 500);
        row.scopeLabel = trim(scope.label(), 400);
        row.status = model.status();
        row.reportVersion = version;
        row.sourceSha256 = digest;
        row.pdfSha256 = sha(pdf);
        row.snapshotJson = snapshot(model);
        row.pdfBytes = pdf;
        row.generatedAt = now;
        row.cutoffAt = end;
        row.executed = model.totals().executed();
        row.yesCount = model.totals().yes();
        row.noCount = model.totals().no();
        row.uncertainCount = model.totals().uncertain();
        row.averageSeconds = model.averageSeconds();
        row.focus = trim(model.focus(), 400);
        row.persist();
    }

    private List<ObsintCaseTask> tasks(UUID tenant, Instant start, Instant end) {
        return em.createQuery("""
            select distinct t from ObsintCaseTask t join fetch t.consigna
            where t.instanceCountryId = :tenant and t.answeredAt >= :start and t.answeredAt < :end and t.decision is not null
            """, ObsintCaseTask.class).setParameter("tenant", tenant).setParameter("start", start).setParameter("end", end).getResultList();
    }

    private Map<UUID, String> evidence(List<ObsintCaseTask> tasks) {
        List<UUID> ids = tasks.stream().filter(task -> task.decision == ObsintCaseTask.Decision.NO).map(task -> task.id).toList();
        Map<UUID, String> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        List<ObsintEvidence> evidences = ObsintEvidence.list("taskId in ?1 order by capturedAt", ids);
        Map<UUID, UUID> cameraByTask = new LinkedHashMap<>();
        for (ObsintEvidence evidence : evidences) cameraByTask.putIfAbsent(evidence.taskId, evidence.cameraId);
        Map<UUID, SecElecComponent> cameras = new HashMap<>();
        if (!cameraByTask.isEmpty()) {
            for (SecElecComponent camera : SecElecComponent.<SecElecComponent>list("id in ?1", cameraByTask.values())) cameras.put(camera.id, camera);
        }
        cameraByTask.forEach((taskId, cameraId) -> {
            SecElecComponent camera = cameras.get(cameraId);
            if (camera == null) out.put(taskId, "Evidencia sin cámara");
            else {
                String where = camera.location == null || camera.location.isBlank() ? camera.name : camera.location;
                out.put(taskId, where + " - " + camera.code);
            }
        });
        return out;
    }

    private Map<UUID, PointEntity> points(Set<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<UUID, PointEntity> out = new HashMap<>();
        for (PointEntity point : PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2", platform.instanceCountryId(), ids)) out.put(point.id, point);
        return out;
    }

    private Set<UUID> ids(Set<UUID> enabled, List<ObsintCaseTask> tasks, ObsintManagerialMath.Scope scope) {
        Set<UUID> ids = new HashSet<>(enabled);
        for (ObsintCaseTask task : tasks) if (task.consigna.pointId != null) ids.add(task.consigna.pointId);
        if ("POINT".equals(scope.type())) ids.add(UUID.fromString(scope.key().substring("POINT:".length())));
        return ids;
    }

    private static boolean keep(ObsintManagerialMath.Fact fact, ObsintManagerialMath.Scope scope) {
        return switch (scope.type()) {
            case "CLIENT" -> fact.linked() && scope.label().equals(fact.client());
            case "POINT" -> fact.linked() && scope.key().equals("POINT:" + fact.pointId());
            default -> true;
        };
    }

    private static List<ObsintManagerialMath.KnownPoint> known(ObsintManagerialMath.Scope scope, Set<UUID> enabled, Map<UUID, PointEntity> points, UUID companyLimit) {
        Set<UUID> ids = new HashSet<>(enabled);
        ids.addAll(points.keySet());
        if ("POINT".equals(scope.type())) ids = Set.of(UUID.fromString(scope.key().substring("POINT:".length())));
        List<ObsintManagerialMath.KnownPoint> out = new ArrayList<>();
        for (UUID id : ids) {
            PointEntity point = points.get(id);
            if (point == null) continue;
            if (companyLimit != null && !companyLimit.equals(point.companyId)) continue;
            if ("CLIENT".equals(scope.type()) && !scope.label().equals(point.clientName)) continue;
            if ("POINT".equals(scope.type()) && !scope.key().equals("POINT:" + id)) continue;
            out.add(new ObsintManagerialMath.KnownPoint(point.id, point.clientName, point.name));
        }
        return out;
    }

    /** Nacional ve todos los cortes. Coordinador: solo los de sus compañías, nunca el de la instancia. */
    public boolean visible(ObsintManagerialReport report, boolean national, Set<UUID> companies) {
        if (national) return true;
        if (companies == null || companies.isEmpty()) return false;
        UUID company = companyOf(new ObsintManagerialMath.Scope(report.scopeType, report.scopeKey, report.scopeLabel));
        if (company != null) return companies.contains(company);
        if (!"POINT".equals(report.scopeType)) return false;
        PointEntity point = PointEntity.find("id=?1 and instanceCountryId=?2", UUID.fromString(report.scopeKey.substring("POINT:".length())), report.instanceCountryId).firstResult();
        return point != null && point.companyId != null && companies.contains(point.companyId);
    }

    private static UUID companyOf(ObsintManagerialMath.Scope scope) {
        int mark = scope.key().indexOf("COMPANY:");
        if (mark < 0) return null;
        return UUID.fromString(scope.key().substring(mark + "COMPANY:".length()));
    }

    private List<PointEntity> catalog() {
        Set<UUID> ids = new HashSet<>(platform.allEnabledPoints());
        @SuppressWarnings("unchecked")
        List<UUID> answered = em.createQuery("""
            select distinct c.pointId from ObsintCaseTask t join t.consigna c
            where t.instanceCountryId = ?1 and t.answeredAt is not null
            """, UUID.class).setParameter(1, platform.instanceCountryId()).getResultList();
        ids.addAll(answered);
        if (ids.isEmpty()) return List.of();
        return PointEntity.list("instanceCountryId=?1 and id in ?2", platform.instanceCountryId(), ids);
    }

    private ObjectNode item(Object[] row) {
        int yes = ((Number) row[9]).intValue(), no = ((Number) row[10]).intValue(), uncertain = ((Number) row[11]).intValue(), executed = ((Number) row[8]).intValue();
        LocalDate start = (LocalDate) row[2], end = ((LocalDate) row[3]).minusDays(1);
        ObjectNode item = mapper.createObjectNode();
        item.put("id", row[0].toString());
        item.put("periodicity", row[1].toString());
        item.put("reportType", "WEEK".equals(row[1]) ? "Semanal" : "Mensual");
        item.put("periodStart", start.toString());
        item.put("periodEnd", end.toString());
        item.put("periodLabel", ObsintManagerialMath.rangeLabel(start, end));
        item.put("scopeLabel", row[4].toString());
        item.put("status", row[5].toString());
        item.put("reportVersion", ((Number) row[6]).intValue());
        item.put("generatedAt", row[7].toString());
        item.put("executed", executed);
        item.put("yes", yes);
        item.put("no", no);
        item.put("uncertain", uncertain);
        putRatio(item, "compliance", ObsintManagerialMath.compliance(yes, no));
        putRatio(item, "verifiability", ObsintManagerialMath.verifiability(yes, no, executed));
        if (row[12] == null) item.putNull("averageSeconds"); else item.put("averageSeconds", ((Number) row[12]).intValue());
        item.put("focus", row[13].toString());
        return item;
    }

    private static void putRatio(ObjectNode item, String name, Double ratio) {
        if (ratio == null) item.putNull(name); else item.put(name, ratio);
    }

    private String snapshot(ObsintManagerialMath.Report model) {
        ObjectNode node = mapper.createObjectNode();
        node.put("periodicity", model.period().periodicity());
        node.put("start", model.period().start().toString());
        node.put("end", model.period().endExclusive().toString());
        node.put("scope", model.scope().key());
        node.put("status", model.status());
        node.put("focus", model.focus());
        node.put("canonical", model.canonical());
        ArrayNode points = node.putArray("points");
        for (ObsintManagerialMath.PointLine line : model.points())
            points.addObject().put("client", line.client()).put("point", line.point()).put("executed", line.executed())
                .put("yes", line.yes()).put("no", line.no()).put("uncertain", line.uncertain());
        ArrayNode failures = node.putArray("failures");
        for (ObsintManagerialMath.FailureLine line : model.failures())
            failures.addObject().put("taskId", line.taskId().toString()).put("answeredAt", line.answeredAt().toString())
                .put("client", line.client()).put("point", line.point()).put("code", line.code()).put("title", line.title())
                .put("observation", line.observation()).put("evidence", line.evidence());
        return node.toString();
    }

    private static ObsintManagerialMath.Decision decision(ObsintCaseTask.Decision decision) {
        return switch (decision) {
            case YES -> ObsintManagerialMath.Decision.YES;
            case NO -> ObsintManagerialMath.Decision.NO;
            case UNCERTAIN -> ObsintManagerialMath.Decision.UNCERTAIN;
        };
    }

    private static String trim(String value, int max) { return value.length() <= max ? value : value.substring(0, max); }

    static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
