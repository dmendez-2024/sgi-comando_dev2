package com.cajamarca.sgi.comando.operation;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.visint.VisintExceptionResource;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.time.*;
import java.util.*;

/**
 * Consola · Reincidencias del caso: cuántos eventos de la misma categoría y tipo del ticket abierto hubo antes de su fecha en
 * su Cliente, Punto y Puesto, y qué agentes distintos estuvieron involucrados en el Punto. Solo consulta; no sanciona ni bloquea.
 * <p>Fuentes del historial: excepciones VISINT (sin las descartadas) e Incumplimientos del turno (Incidente · Relevo, Bitácora,
 * Patrulla, Consigna), alarmas de pánico y coacción (Incidente · Alarma) y reportes del Operador de Hallazgo y Vulnerabilidad
 * (sin los descartados; su tipo es la categoría del reporte). El ticket en revisión se excluye. El Incidente reportado a mano
 * no entra: su tipo se calcula en pantalla y no existe en la base.</p>
 * <p>Un relevo cuenta una sola vez aunque tenga varios registros (su incumplimiento por tardanza y cada foto rechazada), y el del
 * ticket no cuenta con ninguno de ellos.</p>
 */
@Path("/api/console/recurrence")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleRecurrenceResource {
    static final int DEFAULT_DAYS = 30, MAX_DAYS = 92;
    static final String CATEGORY = "Incidente", CONSIGNA = "Consigna";
    /** Prefijo del id de un relevo en Incumplimientos: «RELEVO:asignación», o «RELEVO:asignación:agente» si otro agente ya tiene el suyo. */
    static final String RELIEF_PREFIX = "RELEVO:";
    static final Set<String> REPORT_CATEGORIES = Set.of("Hallazgo", "Vulnerabilidad");

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;

    /**
     * Un contador null significa «No aplica» (el ticket no trae esa entidad); 0 es «sin antecedentes». Con agente en el ticket,
     * Cliente, Punto y Puesto cuentan solo sus casos en ese lugar; sin agente, los de cualquier agente.
     */
    public record Recurrence(String category, String type, int days, Instant from, Instant to,
                             Long client, Long point, Long post, Long agent, UUID employeeId, String employeeName, List<Case> cases) {}
    /**
     * Caso previo del historial; las banderas dicen en cuál de los alcances (Cliente, Punto, Puesto, Agente) cuenta. pointName y
     * postName («código · nombre») dicen dónde fue, para la columna Lugar (Cliente) y Puesto (Punto) de la lista. employeeId e
     * identification (cédula) identifican al agente: la vista del lugar cuenta agentes distintos por identificador, no por nombre.
     */
    public record Case(String code, Instant at, boolean client, boolean point, boolean post, boolean agent, String employeeName,
                       UUID pointId, UUID postId, String pointName, String postName, UUID employeeId, String identification) {
        Case(String code, Instant at, boolean client, boolean point, boolean post, boolean agent, String employeeName, UUID pointId, UUID postId) {
            this(code, at, client, point, post, agent, employeeName, pointId, postId, null, null, null, null);
        }
        Case withEmployee(UUID id) {
            return new Case(code, at, client, point, post, agent, employeeName, pointId, postId, pointName, postName, id, identification);
        }
        Case named(Map<UUID, String> points, Map<UUID, String> posts) { return named(points, posts, Map.of()); }
        Case named(Map<UUID, String> points, Map<UUID, String> posts, Map<UUID, String> identifications) {
            return new Case(code, at, client, point, post, agent, employeeName, pointId, postId,
                pointId == null ? null : points.get(pointId), postId == null ? null : posts.get(postId),
                employeeId, employeeId == null ? null : identifications.get(employeeId));
        }
    }

    /** Combinaciones con historial: los cinco tipos de Incidente con origen en la base y cualquier tipo de Hallazgo o Vulnerabilidad. */
    static boolean supported(String category, String type) {
        if (type == null || type.isBlank()) return false;
        // Consigna (Relevo, Bitácora, Patrulla, Consigna) e Incidente · Alarma. Incidente con un tipo de consigna se acepta por compatibilidad.
        if (CONSIGNA.equals(category)) return visintModule(type) != null;
        if (CATEGORY.equals(category)) return "Alarma".equals(type) || visintModule(type) != null;
        return REPORT_CATEGORIES.contains(category);
    }
    /** Evento del historial ya normalizado, venga de la fuente que venga. */
    record Event(String key, UUID pointId, UUID postId, String client, UUID employeeId, String employeeName, String code, Instant at) {}
    private static Instant instant(Object v) {
        if (v instanceof Instant i) return i;
        if (v instanceof java.sql.Timestamp t) return t.toInstant();
        if (v instanceof OffsetDateTime o) return o.toInstant();
        return null;
    }

    /**
     * Módulo VISINT de cada tipo de la bandeja. Se decide como lo muestra la Consola (OperationResource.row): el Relevo es toda
     * ejecución de captura de relevo (estación, rostro o porte) sea cual sea su tarea; los demás salen del tipo de tarea de la revisión.
     */
    static final String IS_RELIEF = "t.execution_type in ('RELIEF_STATION_CAPTURED','RELIEF_FACE_CAPTURED','RELIEF_UNIFORM_CAPTURED')";
    static final String VISINT_MODULE = "case when " + IS_RELIEF + " then 'RELEVO' "
        + "when r.standard_target_type='PATROL_CHECKPOINT' then 'PATRULLA' when r.standard_target_type='CONSIGNMENT_EVIDENCE' then 'CONSIGNA' "
        + "when r.standard_target_type='LOGBOOK_FIELD' then 'BITACORA' end";
    /** Asignación del relevo de una revisión VISINT; null si la revisión no es de un relevo. */
    static final String RELIEF_ASSIGNMENT = "case when " + IS_RELIEF + " then t.assignment_id end";
    /**
     * Clave del relevo de un agente: la comparten su incumplimiento por tardanza y cada una de sus fotos rechazadas. Lleva al agente
     * porque el relevo de otro no cierra la asignación (NonComplianceResource.RELIEF_BY_EFFECTIVE_AGENT): son dos hechos.
     */
    static String reliefKey(Object assignmentId, Object employeeId) { return "RELEVO:" + assignmentId + ":" + employeeId; }
    static String visintModule(String type) {
        return switch (type == null ? "" : type) {
            case "Relevo" -> "RELEVO";
            case "Bitácora" -> "BITACORA";
            case "Patrulla" -> "PATRULLA";
            case "Consigna ad hoc", "Consigna" -> "CONSIGNA";
            default -> null;
        };
    }
    static List<String> nonComplianceKinds(String type) {
        return switch (type == null ? "" : type) {
            case "Relevo" -> List.of("RELEVO");
            case "Patrulla" -> List.of("PATRULLA", "PATRULLA_INCOMPLETA");
            case "Consigna ad hoc", "Consigna" -> List.of("CONSIGNA");
            default -> List.of();
        };
    }

    @GET
    @SuppressWarnings("unchecked")
    public Recurrence recurrence(@QueryParam("type") String type, @QueryParam("category") @DefaultValue(CATEGORY) String category,
                                 @QueryParam("client") String client, @QueryParam("pointId") UUID pointId, @QueryParam("postId") UUID postId,
                                 @QueryParam("at") String at, @QueryParam("exclude") String exclude, @QueryParam("employee") UUID employee, @QueryParam("days") Integer days,
                                 @QueryParam("view") String view) {
        // Vista: «agent» (por defecto) cuenta solo los casos del agente del ticket; «place», los de cualquier agente en el lugar.
        boolean placeView = "place".equals(view);
        if (!supported(category, type))
            throw new BadRequestException("Sin historial de reincidencias para esa categoría y tipo.");
        int window = days == null ? DEFAULT_DAYS : Math.max(1, Math.min(MAX_DAYS, days));
        Instant to = parseInstant(at);
        Instant from = to.minus(Duration.ofDays(window));
        String clientKey = client == null || client.isBlank() || "—".equals(client.trim()) ? null : client.trim().toLowerCase(Locale.ROOT);
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        UUID who = employee;
        String whoName = null;
        if (who == null) { Object[] t = ticketAgent(category, type, exclude); if (t != null) { who = (UUID) t[0]; whoName = str(t[1]); } }
        else { Object[] t = agentName(who); if (t != null) whoName = str(t[1]); }
        if (companies.isEmpty() || (clientKey == null && pointId == null && postId == null && who == null))
            return build(category, type, window, from, to, clientKey, pointId, postId, who, whoName, List.of(), placeView);

        List<Event> events = new ArrayList<>();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        params.put("start", from); params.put("end", to);
        params.put("excluded", exclude == null ? "" : exclude);
        params.put("client", clientKey == null ? "" : clientKey);
        params.put("pointId", pointId == null ? new UUID(0, 0) : pointId);
        params.put("postId", postId == null ? new UUID(0, 0) : postId);
        params.put("employee", who == null ? new UUID(0, 0) : who);

        if (visintModule(type) != null && (CONSIGNA.equals(category) || CATEGORY.equals(category))) {
            Query visint = em.createNativeQuery("""
                select ref_id, point_id, post_id, client_name, employee_id, employee_name, code, at, relief_assignment from (
                  select r.id::text ref_id, t.point_id, t.post_id, p.client_name, t.employee_id,
                         coalesce(nullif(e.full_name,''),nullif(t.username,''),'Agente sin ficha') employee_name, 'VIS-'||upper(left(r.id::text,8)) code, r.reviewed_at at, %s as relief_assignment, %s as console_status,
                         row_number() over (partition by %s order by case when r.monitor_decision is null then 0 else 1 end, r.reviewed_at desc, r.id) as rn
                  from visual_review r
                  join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id
                  join point p on p.id=t.point_id and p.instance_country_id=t.instance_country_id
                  left join employee_operational_snapshot e on e.employee_id=t.employee_id and e.instance_country_id=t.instance_country_id
                  where r.instance_country_id=:tenant and r.status='FAILED' and p.company_id in (:companies)
                    and (%s)=:module and r.reviewed_at>=:start and r.reviewed_at<:end
                    %s) x
                where rn=1 and console_status<>'DISCARDED' and ref_id<>:excluded
                  and (lower(trim(client_name))=:client or point_id=:pointId or post_id=:postId or employee_id=:employee)
                order by at, ref_id
                """.formatted(RELIEF_ASSIGNMENT, VisintExceptionResource.CONSOLE_STATUS, VisintExceptionResource.VISITOR_GROUP, VISINT_MODULE, VisintExceptionResource.EXCEPTION_FILTERS));
            ConsolePage.bind(visint, params).setParameter("module", visintModule(type));
            List<Event> photos = new ArrayList<>();
            for (Object[] row : (List<Object[]>) visint.getResultList())
                photos.add(new Event(row[8] == null ? "V:" + row[0] : reliefKey(row[8], row[4]), (UUID) row[1], (UUID) row[2], str(row[3]), (UUID) row[4], str(row[5]), str(row[6]), instant(row[7])));

            List<String> kinds = nonComplianceKinds(type);
            if (!kinds.isEmpty()) {
                Instant now = Instant.now();
                int grace = NonComplianceResource.lateCoverageGraceMinutes(em, tenant.instanceCountryId());
                Map<String, Object> nc = new LinkedHashMap<>(params);
                nc.put("now", now); nc.put("reliefDue", now);
                nc.put("lateCoverageDue", now.minus(Duration.ofMinutes(grace))); nc.put("lateCoverageGrace", grace);
                Query q = em.createNativeQuery("select id, point_id, post_id, client_name, employee_id, employee_name, " + NonComplianceResource.KIND_CODE + "||'-'||upper(left(split_part(id,':',2),8)), expected_from from ("
                    + NonComplianceResource.UNION_BY_AGENT + ") as x(" + NonComplianceResource.PAGE_COLUMNS + ") where kind in (:kinds) and id<>:excluded"
                    // Un relevo a tiempo no es antecedente, aunque siga en la lista por su incidente.
                    + " and title<>'" + NonComplianceResource.MANAGED_ON_TIME_TITLE + "'"
                    + " and (lower(trim(client_name))=:client or point_id=:pointId or post_id=:postId or employee_id=:employee)");
                ConsolePage.bind(q, nc).setParameter("kinds", kinds);
                for (Object[] row : (List<Object[]>) q.getResultList()) {
                    String id = row[0].toString();
                    events.add(new Event(id.startsWith(RELIEF_PREFIX) ? reliefKey(id.split(":")[1], row[4]) : "N:" + id,
                        (UUID) row[1], (UUID) row[2], str(row[3]), (UUID) row[4],
                        row[5] == null ? "Agente sin ficha" : row[5].toString(), str(row[6]), instant(row[7])));
                }
            }
            // Después de los incumplimientos: de un relevo con los dos registros queda en la lista el REV-, con la hora de su turno.
            events.addAll(photos);
            String openRelief = "RELEVO".equals(visintModule(type)) ? openReliefKey(exclude, who) : null;
            if (openRelief != null) events.removeIf(e -> openRelief.equals(e.key()));
        }
        if (CATEGORY.equals(category) && "Alarma".equals(type)) {
            Query q = em.createNativeQuery("""
                select a.id::text, a.point_id, a.post_id, p.client_name, a.employee_id,
                       coalesce(nullif(e.full_name,''),nullif(a.username,''),'Agente sin ficha'),
                       -- Mismo código que la bandeja: COA- el código de coacción, PAN- el botón de pánico.
                       case when a.source_type='DURESS' then 'COA-' else 'PAN-' end||upper(left(a.id::text,8)), a.triggered_at
                from operator_panic_alarm a
                join point p on p.id=a.point_id and p.instance_country_id=a.instance_country_id
                left join employee_operational_snapshot e on e.employee_id=a.employee_id and e.instance_country_id=a.instance_country_id
                where a.instance_country_id=:tenant and p.company_id in (:companies) and a.triggered_at>=:start and a.triggered_at<:end
                  and a.id::text<>:excluded and (lower(trim(p.client_name))=:client or a.point_id=:pointId or a.post_id=:postId or a.employee_id=:employee)
                """);
            ConsolePage.bind(q, params);
            for (Object[] row : (List<Object[]>) q.getResultList())
                events.add(new Event("A:" + row[0], (UUID) row[1], (UUID) row[2], str(row[3]), (UUID) row[4], str(row[5]), str(row[6]), instant(row[7])));
        }
        if (REPORT_CATEGORIES.contains(category)) {
            Query q = em.createNativeQuery("""
                select r.id::text, r.point_id, r.post_id, p.client_name, r.employee_id,
                       coalesce(nullif(e.full_name,''),nullif(r.reporter_name,''),nullif(r.username,''),'Agente sin ficha'), coalesce(r.code,'OPR-'||upper(left(r.id::text,8))), r.occurred_at
                from operator_operational_report r
                join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
                left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id
                where r.instance_country_id=:tenant and p.company_id in (:companies) and r.occurred_at>=:start and r.occurred_at<:end
                  and r.report_type=:reportType and lower(trim(r.category))=:reportCategory and upper(trim(r.status))<>'DISCARDED'
                  and r.id::text<>:excluded and (lower(trim(p.client_name))=:client or r.point_id=:pointId or r.post_id=:postId or r.employee_id=:employee)
                """);
            ConsolePage.bind(q, params).setParameter("reportType", "Hallazgo".equals(category) ? "FINDING" : "VULNERABILITY")
                .setParameter("reportCategory", type.trim().toLowerCase(Locale.ROOT));
            for (Object[] row : (List<Object[]>) q.getResultList())
                events.add(new Event("R:" + row[0], (UUID) row[1], (UUID) row[2], str(row[3]), (UUID) row[4], str(row[5]), str(row[6]), instant(row[7])));
        }
        return withPlaces(build(category, type, window, from, to, clientKey, pointId, postId, who, whoName, events, placeView));
    }

    /**
     * Pone a cada caso previo el nombre de su punto y de su puesto («código · nombre») y la cédula de su agente, con una sola
     * consulta por tabla.
     */
    @SuppressWarnings("unchecked")
    private Recurrence withPlaces(Recurrence r) {
        Set<UUID> pointIds = new HashSet<>(), postIds = new HashSet<>(), employeeIds = new HashSet<>();
        for (Case c : r.cases()) {
            if (c.pointId() != null) pointIds.add(c.pointId());
            if (c.postId() != null) postIds.add(c.postId());
            if (c.employeeId() != null) employeeIds.add(c.employeeId());
        }
        Map<UUID, String> points = new HashMap<>(), posts = new HashMap<>(), identifications = new HashMap<>();
        if (!pointIds.isEmpty())
            for (Object[] x : (List<Object[]>) em.createNativeQuery("select id, name from point where instance_country_id=:tenant and id in (:ids)")
                    .setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", pointIds).getResultList())
                points.put((UUID) x[0], str(x[1]));
        if (!postIds.isEmpty())
            for (Object[] x : (List<Object[]>) em.createNativeQuery("select id, concat_ws(' · ', nullif(trim(code),''), nullif(trim(name),'')) from post where instance_country_id=:tenant and id in (:ids)")
                    .setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", postIds).getResultList())
                posts.put((UUID) x[0], str(x[1]));
        if (!employeeIds.isEmpty())
            for (Object[] x : (List<Object[]>) em.createNativeQuery("select employee_id, nullif(btrim(identification_number),'') from employee_operational_snapshot where instance_country_id=:tenant and employee_id in (:ids)")
                    .setParameter("tenant", tenant.instanceCountryId()).setParameter("ids", employeeIds).getResultList())
                if (x[1] != null) identifications.put((UUID) x[0], str(x[1]));
        if (points.isEmpty() && posts.isEmpty() && identifications.isEmpty()) return r;
        return new Recurrence(r.category(), r.type(), r.days(), r.from(), r.to(), r.client(), r.point(), r.post(), r.agent(),
            r.employeeId(), r.employeeName(), r.cases().stream().map(c -> c.named(points, posts, identifications)).toList());
    }

    /** Clave del relevo del ticket abierto, sea su incumplimiento («RELEVO:asignación») o una de sus fotos; null si no es de un relevo. */
    @SuppressWarnings("unchecked")
    private String openReliefKey(String exclude, UUID employee) {
        if (exclude == null || exclude.isBlank()) return null;
        if (exclude.startsWith(RELIEF_PREFIX)) return reliefKey(exclude.split(":")[1], employee);
        List<Object[]> rows = em.createNativeQuery("select t.assignment_id, t.employee_id from visual_review r join task_execution t on t.id=r.task_execution_id"
                + " and t.instance_country_id=r.instance_country_id where r.instance_country_id=:tenant and r.id::text=:id and " + IS_RELIEF)
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("id", exclude).getResultList();
        return rows.isEmpty() ? null : reliefKey(rows.get(0)[0], rows.get(0)[1]);
    }

    /** Agente del caso abierto, según la fuente de su identificador (revisión VISINT, alarma o reporte del Operador). */
    @SuppressWarnings("unchecked")
    private Object[] ticketAgent(String category, String type, String exclude) {
        if (exclude == null || exclude.isBlank()) return null;
        String table = REPORT_CATEGORIES.contains(category) ? "operator_operational_report"
            : "Alarma".equals(type) ? "operator_panic_alarm" : null;
        String sql = table != null
            ? "select x.employee_id, coalesce(nullif(e.full_name,''),'Agente sin ficha') from " + table + " x left join employee_operational_snapshot e on e.employee_id=x.employee_id and e.instance_country_id=x.instance_country_id where x.instance_country_id=:tenant and x.id::text=:id"
            : "select t.employee_id, coalesce(nullif(e.full_name,''),'Agente sin ficha') from visual_review r join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id left join employee_operational_snapshot e on e.employee_id=t.employee_id and e.instance_country_id=t.instance_country_id where r.instance_country_id=:tenant and r.id::text=:id";
        List<Object[]> rows = em.createNativeQuery(sql).setParameter("tenant", tenant.instanceCountryId()).setParameter("id", exclude).getResultList();
        return rows.isEmpty() || rows.get(0)[0] == null ? null : rows.get(0);
    }

    @SuppressWarnings("unchecked")
    private Object[] agentName(UUID employee) {
        List<Object[]> rows = em.createNativeQuery("select employee_id, coalesce(nullif(full_name,''),'Agente sin ficha') from employee_operational_snapshot where instance_country_id=:tenant and employee_id=:id")
            .setParameter("tenant", tenant.instanceCountryId()).setParameter("id", employee).getResultList();
        return rows.isEmpty() ? new Object[]{employee, "Agente sin ficha"} : rows.get(0);
    }

    /**
     * Cuenta cada evento una sola vez. Si el ticket trae agente, todo es suyo: Cliente, Punto y Puesto cuentan sus casos en ese
     * lugar, y Agente sus casos en ese mismo Cliente, Punto o Puesto (en cualquier lugar solo si el ticket no trae lugar). Sin
     * agente (agent null), Cliente, Punto y Puesto cuentan los de cualquier agente.
     */
    static Recurrence build(String category, String type, int days, Instant from, Instant to, String clientKey, UUID pointId, UUID postId,
                            UUID employee, String employeeName, List<Event> events) {
        return build(category, type, days, from, to, clientKey, pointId, postId, employee, employeeName, events, false);
    }

    /**
     * placeView: vista por lugar. Cliente, Punto y Puesto cuentan los casos de cualquier agente aunque el ticket traiga agente;
     * Agente sigue contando solo los suyos y cada caso marca si es del mismo agente.
     */
    static Recurrence build(String category, String type, int days, Instant from, Instant to, String clientKey, UUID pointId, UUID postId,
                            UUID employee, String employeeName, List<Event> events, boolean placeView) {
        Set<String> seen = new HashSet<>();
        long byClient = 0, byPoint = 0, byPost = 0, byAgent = 0;
        List<Case> cases = new ArrayList<>();
        for (Event e : events) {
            if (!seen.add(e.key())) continue;
            // Con agente identificado, el cuadro es solo suyo: Cliente, Punto y Puesto cuentan sus casos en ese lugar, no los de
            // otros agentes. Sin agente, cuentan los de cualquier agente en el lugar.
            boolean mine = employee != null && employee.equals(e.employeeId());
            boolean counts = employee == null || mine || placeView;
            boolean c = counts && clientKey != null && e.client() != null && clientKey.equals(e.client().trim().toLowerCase(Locale.ROOT));
            boolean p = counts && pointId != null && pointId.equals(e.pointId()), q = counts && postId != null && postId.equals(e.postId());
            // Agente: sus casos en el mismo Cliente, Punto o Puesto del ticket; los de otros lugares no son reincidencia de este caso.
            // Solo si el ticket no trae lugar cuentan todos los suyos.
            boolean located = clientKey != null || pointId != null || postId != null;
            boolean a = mine && (!located || c || p || q);
            if (c) byClient++;
            if (p) byPoint++;
            if (q) byPost++;
            if (a) byAgent++;
            if (c || p || q || a) cases.add(new Case(e.code(), e.at(), c, p, q, a, e.employeeName(), e.pointId(), e.postId()).withEmployee(e.employeeId()));
        }
        cases.sort(Comparator.comparing(Case::at, Comparator.nullsLast(Comparator.reverseOrder())));
        return new Recurrence(category, type, days, from, to, clientKey == null ? null : byClient,
            pointId == null ? null : byPoint, postId == null ? null : byPost, employee == null ? null : byAgent, employee, employeeName, cases);
    }

    private static Instant parseInstant(String value) {
        if (value == null || value.isBlank()) return Instant.now();
        try { return Instant.parse(value); } catch (RuntimeException ignored) { /* intenta con fecha */ }
        try { return OffsetDateTime.parse(value).toInstant(); }
        catch (RuntimeException e) { throw new BadRequestException("La fecha del hecho no es válida."); }
    }
    private static String str(Object v) { return v == null ? null : v.toString(); }
}
