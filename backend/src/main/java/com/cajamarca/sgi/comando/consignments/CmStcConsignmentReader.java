package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.cmstc.CmStcTranslator;
import com.cajamarca.sgi.comando.cmstc.CmStcTranslator.Source;
import com.cajamarca.sgi.comando.visint.VisintExceptionResource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.time.Instant;
import java.util.*;

/**
 * Consignas para el STC nuevo (CM_STC): relevos, patrullas, consignas ad hoc y bitácora. Solo lee. Reutiliza la consulta de la
 * pantalla Consignas ({@link ConsignmentExecutionResource#MANAGED_INDEX_SQL}), por eso vive en este paquete, y resuelve VISINT y
 * Comando con las reglas de la Consola (VisintExceptionResource, NonComplianceResource y trayStates.ts).
 * <p>En la bandeja un relevo cambia de id al programarse, iniciarse y enviarse; aquí todos usan el de su asignación, para que en el
 * STC sea un solo registro.
 */
@ApplicationScoped
public class CmStcConsignmentReader {
    private static final String RELIEF = "RELEVO:", PATROL = "PATRULLA:", OMITTED = "PATRULLA_OMITIDA:", ADHOC = "CONSIGNA:", LOGBOOK = "BITACORA:";
    private static final String PATROL_ROW = "patrol-execution-", ADHOC_ROW = "protocol-compliance-", RELIEF_ROW = "relief-";
    private static final int CHUNK = 500;

    @Inject EntityManager em;

    private record Row(String id, String type, String code, String name, Instant startedAt, String client, String city, String point,
                       String post, String responsible, String management) {}
    private record Relief(String assignment, String submission, Instant at) {}
    private record Review(String visint, Instant visintAt, String command, Instant commandAt) {}
    private record Command(String value, Instant at) {}

    /** Casos que empezaron desde {@code from}. */
    public List<Source> since(UUID tenant, Instant from) {
        List<Source> out = new ArrayList<>(inbox(tenant, query(INBOX + " and started_at>=:from", tenant).setParameter("from", from)));
        out.addAll(logbook(tenant, query(LOGBOOK_SQL + " and l.captured_at>=:from", tenant).setParameter("from", from)));
        return out;
    }

    /** Los casos indicados por el id con que se enviaron; se ignoran los de otras fuentes. */
    public List<Source> byExternalId(UUID tenant, Collection<String> externalIds) {
        List<Source> out = new ArrayList<>();
        for (List<String> part : chunks(externalIds)) {
            List<String> rows = new ArrayList<>();
            List<UUID> assignments = new ArrayList<>(), entries = new ArrayList<>();
            for (String id : part) {
                if (id.startsWith(RELIEF)) { assignments.add(uuid(id, RELIEF)); rows.add(ConsignmentExecutionResource.SCHEDULED_RELIEF_PREFIX + id.substring(RELIEF.length())); }
                else if (id.startsWith(PATROL)) rows.add(PATROL_ROW + id.substring(PATROL.length()));
                else if (id.startsWith(OMITTED)) rows.add(ConsignmentExecutionResource.OMITTED_PATROL_PREFIX + id.substring(OMITTED.length()));
                else if (id.startsWith(ADHOC)) {
                    rows.add(ADHOC_ROW + id.substring(ADHOC.length()));
                    rows.add(ConsignmentExecutionResource.MISSED_CONSIGNMENT_PREFIX + id.substring(ADHOC.length()));
                } else if (id.startsWith(LOGBOOK)) entries.add(uuid(id, LOGBOOK));
            }
            if (!assignments.isEmpty())
                for (Object x : query("""
                        select id::text from operator_relief_submission where instance_country_id=:tenant and assignment_id in (:ids)
                        union select id::text from operator_relief_start where instance_country_id=:tenant and assignment_id in (:ids)
                        """, tenant).setParameter("ids", assignments).getResultList()) rows.add(RELIEF_ROW + x);
            if (!rows.isEmpty()) out.addAll(inbox(tenant, query(INBOX + " and id in (:rows)", tenant).setParameter("rows", rows)));
            if (!entries.isEmpty()) out.addAll(logbook(tenant, query(LOGBOOK_SQL + " and l.id in (:ids)", tenant).setParameter("ids", entries)));
        }
        return out;
    }

    /**
     * Quedan fuera las solicitudes de revisión del Operador (opr-review-) y los cierres de puesto (post-closure-): no son la ejecución
     * de una consigna y en el STC quedarían abiertos para siempre.
     */
    private static final String INBOX = "select id,type,code,name,started_at,client,city,point,post,responsible,management from "
        + ConsignmentExecutionResource.MANAGED_INDEX_SQL + " where instance_country_id=:tenant and id not like 'opr-review-%' and id not like 'post-closure-%'";

    private static final String LOGBOOK_SQL = """
        select l.id::text,l.status,l.captured_at,l.exited_at,pt.client_name,pt.city,pt.name,po.name,coalesce(nullif(btrim(e.full_name),''),l.username)
          from operator_logbook_record l
          join point pt on pt.id=l.point_id and pt.instance_country_id=l.instance_country_id
          left join post po on po.id=l.post_id and po.instance_country_id=l.instance_country_id
          left join employee_operational_snapshot e on e.employee_id=l.employee_id and e.instance_country_id=l.instance_country_id
         where l.instance_country_id=:tenant""";

    @SuppressWarnings("unchecked")
    private List<Source> inbox(UUID tenant, Query query) {
        List<Row> rows = ((List<Object[]>) query.getResultList()).stream().map(x -> new Row(str(x[0]), str(x[1]), str(x[2]), str(x[3]), instant(x[4]),
            str(x[5]), str(x[6]), str(x[7]), str(x[8]), str(x[9]), str(x[10]))).toList();
        Map<String, Relief> reliefs = reliefs(tenant, ids(rows, RELIEF_ROW));
        Map<String, Instant> patrolEnds = patrolEnds(tenant, ids(rows, PATROL_ROW));
        Map<String, Review> reviews = new HashMap<>();
        reviews.putAll(reviews(tenant, RELIEF_REVIEWS, reliefs.values().stream().map(Relief::submission).filter(Objects::nonNull).map(UUID::fromString).toList()));
        reviews.putAll(reviews(tenant, PATROL_REVIEWS, ids(rows, PATROL_ROW)));
        reviews.putAll(reviews(tenant, ADHOC_REVIEWS, ids(rows, ADHOC_ROW)));

        Map<String, Source> cases = new LinkedHashMap<>();
        Map<String, Instant> latest = new HashMap<>();
        Map<String, String> faults = new HashMap<>();
        for (Row r : rows) {
            String external, key, fault; Instant at = r.startedAt(); Review review = null;
            if (r.id().startsWith(ConsignmentExecutionResource.SCHEDULED_RELIEF_PREFIX)) {
                key = r.id().substring(ConsignmentExecutionResource.SCHEDULED_RELIEF_PREFIX.length());
                external = RELIEF + key; fault = RELIEF + key;
            } else if (r.id().startsWith(RELIEF_ROW)) {
                Relief relief = reliefs.get(r.id().substring(RELIEF_ROW.length()));
                if (relief == null) continue;
                external = RELIEF + relief.assignment(); fault = external; at = relief.at();
                if (relief.submission() != null) review = reviews.get(relief.submission());
            } else if (r.id().startsWith(PATROL_ROW)) {
                key = r.id().substring(PATROL_ROW.length());
                external = PATROL + key; fault = "PATRULLA_INCOMPLETA:" + key; at = patrolEnds.getOrDefault(key, at); review = reviews.get(key);
            } else if (r.id().startsWith(ADHOC_ROW)) {
                key = r.id().substring(ADHOC_ROW.length()); external = ADHOC + key; fault = external; review = reviews.get(key);
            } else if (r.id().startsWith(ConsignmentExecutionResource.MISSED_CONSIGNMENT_PREFIX)) {
                external = ADHOC + r.id().substring(ConsignmentExecutionResource.MISSED_CONSIGNMENT_PREFIX.length()); fault = external;
            } else if (r.id().startsWith(ConsignmentExecutionResource.OMITTED_PATROL_PREFIX)) {
                key = r.id().substring(ConsignmentExecutionResource.OMITTED_PATROL_PREFIX.length()); external = OMITTED + key; fault = "PATRULLA:" + key;
            } else continue;
            // Un turno reasignado puede tener dos envíos de relevo: cuenta el último.
            if (latest.containsKey(external) && latest.get(external).isAfter(at)) continue;
            latest.put(external, at);
            // SGI no guarda la hora en que un relevo pasó a Tardío o No efectuado: se usa la de detección.
            boolean dated = !"Tardío".equals(r.management()) && !"Pendiente".equals(r.management()) && !"No efectuado".equals(r.management());
            if ("No efectuado".equals(r.management())) faults.put(external, fault); else faults.remove(external);
            cases.put(external, new Source(external, CmStcTranslator.CONSIGNMENT, r.type(), r.name(), place(r.type(), r.code(), r.point(), r.city()),
                r.client(), r.post(), r.responsible(), false, null, r.startedAt(), null, null, r.management(), dated ? at : null,
                review == null ? null : review.visint(), review == null ? null : review.visintAt(),
                review == null ? null : review.command(), review == null ? null : review.commandAt(), null, null));
        }
        Map<String, Command> commands = commands(tenant, faults.values());
        List<Source> out = new ArrayList<>(cases.size());
        for (Source s : cases.values()) {
            String fault = faults.get(s.externalId());
            Command c = fault == null ? null : commands.get(fault);
            out.add(c == null ? s : new Source(s.externalId(), s.type(), s.category(), s.title(), s.description(), s.client(), s.post(), s.agent(),
                s.automatic(), null, s.createdAt(), null, null, s.execution(), s.executionAt(), null, null, c.value(), c.at(), null, null));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Source> logbook(UUID tenant, Query query) {
        List<Object[]> rows = query.getResultList();
        Map<String, Review> reviews = reviews(tenant, LOGBOOK_REVIEWS, rows.stream().map(x -> UUID.fromString(str(x[0]))).toList());
        List<Source> out = new ArrayList<>(rows.size());
        for (Object[] x : rows) {
            Review review = reviews.get(str(x[0]));
            boolean inside = "INSIDE".equals(str(x[1]));
            String execution = inside ? "En curso" : review != null && "Rechazado".equals(review.visint()) ? "Efectuado (con obs)" : "Efectuado";
            Instant captured = instant(x[2]), exited = instant(x[3]);
            // Sin datos del visitante: el STC solo necesita saber que el registro existe y cómo terminó.
            out.add(new Source(LOGBOOK + x[0], CmStcTranslator.CONSIGNMENT, "LOGBOOK", "Registro de ingreso", place("LOGBOOK", null, str(x[6]), str(x[5])),
                str(x[4]), str(x[7]), str(x[8]), false, null, captured, null, null, execution, inside || exited == null ? captured : exited,
                review == null ? null : review.visint(), review == null ? null : review.visintAt(),
                review == null ? null : review.command(), review == null ? null : review.commandAt(), null, null));
        }
        return out;
    }

    /** El contrato del STC no tiene campo para el Punto: va en la descripción. El código del relevo cambia con su id, así que no se envía. */
    private static String place(String type, String code, String point, String city) {
        StringBuilder text = new StringBuilder("Punto: ").append(point == null ? "—" : point);
        if (city != null && !city.isBlank() && !"—".equals(city)) text.append(" · ").append(city);
        if (code != null && !"RELIEF".equals(type)) text.append(" · Código SGI: ").append(code);
        return text.toString();
    }

    /** Id de la bandeja (envío o inicio) → su asignación. */
    @SuppressWarnings("unchecked")
    private Map<String, Relief> reliefs(UUID tenant, List<UUID> ids) {
        Map<String, Relief> out = new HashMap<>();
        for (List<UUID> part : chunks(ids)) {
            for (Object[] x : (List<Object[]>) query("select id::text,assignment_id::text,started_at from operator_relief_start"
                    + " where instance_country_id=:tenant and id in (:ids)", tenant).setParameter("ids", part).getResultList())
                out.put(str(x[0]), new Relief(str(x[1]), null, instant(x[2])));
            for (Object[] x : (List<Object[]>) query("select s.id::text,s.assignment_id::text,coalesce(r.executed_at,s.received_at) from operator_relief_submission s"
                    + " left join relief_event r on r.id=s.id and r.instance_country_id=s.instance_country_id"
                    + " where s.instance_country_id=:tenant and s.id in (:ids)", tenant).setParameter("ids", part).getResultList())
                out.put(str(x[0]), new Relief(str(x[1]), str(x[0]), instant(x[2])));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Instant> patrolEnds(UUID tenant, List<UUID> ids) {
        Map<String, Instant> out = new HashMap<>();
        for (List<UUID> part : chunks(ids))
            for (Object[] x : (List<Object[]>) query("select id::text,finished_at from patrol_execution where instance_country_id=:tenant"
                    + " and id in (:ids) and finished_at is not null", tenant).setParameter("ids", part).getResultList()) out.put(str(x[0]), instant(x[1]));
        return out;
    }

    /** Sanción vigente de un incidente emitido desde la revisión r, como VisintExceptionResource.HAS_LIVE_SANCTION. */
    private static final String LIVE_SANCTION = """
        exists(select 1 from incident_notification i join sanction s on s.origin_id=i.id and s.instance_country_id=i.instance_country_id
                where i.instance_country_id=r.instance_country_id and i.status<>'DRAFT' and i.payload_json like '%"visintReviewId"%'
                  and cast(i.payload_json as jsonb)->>'visintReviewId'=r.id::text and s.origin_type='INCIDENT' and s.status not in ('ANNULLED','REJECTED'))""";

    /**
     * VISINT y Comando de cada caso: Rechazado si alguna foto no pasó, Pendiente si alguna espera y Aprobado si pasaron todas. Ante un
     * rechazo decide el monitorista: Pendiente si falta alguna decisión, Rechazado (con o sin sanción vigente) si confirmó alguna y
     * Aprobado si las descartó todas. El porte (UNIFORM) no cuenta, como en la Consola.
     */
    private static String reviewSql(String key, String joins, String where, String failed) {
        return """
            select x.k, case when bool_or(x.failed) then 'Rechazado' when bool_or(x.waiting) then 'Pendiente' else 'Aprobado' end,
                   case when bool_or(x.failed) then max(x.reviewed_at) filter (where x.failed) when bool_or(x.waiting) then min(x.created_at) else max(x.reviewed_at) end,
                   case when not bool_or(x.failed) then null when bool_or(x.failed and x.monitor_decision is null) then 'Pendiente'
                        when bool_or(x.failed and x.monitor_decision='CONFIRMED') then case when bool_or(x.failed and x.live) then 'Rechazado con sanción' else 'Rechazado sin sanción' end
                        else 'Aprobado' end,
                   case when bool_or(x.failed and x.monitor_decision is null) then max(x.reviewed_at) filter (where x.failed) else max(x.monitor_at) filter (where x.failed) end
              from (select\s""" + key + "::text k, (r.status='FAILED'" + failed + ") failed, r.status in ('QUEUED_FOR_VISINT','ERROR_RETRYABLE','ERROR_FINAL') waiting,"
            + " r.reviewed_at, r.created_at, r.monitor_decision, r.monitor_at, (r.monitor_decision='CONFIRMED' and " + LIVE_SANCTION + ") live"
            + " from visual_review r join task_execution t on t.id=r.task_execution_id and t.instance_country_id=r.instance_country_id" + joins
            + " where r.instance_country_id=:tenant and r.validation_type is distinct from 'UNIFORM'" + where + ") x group by x.k";
    }
    private static final String RELIEF_REVIEWS = reviewSql("t.group_id", "", " and t.group_id in (:ids) and " + VisintExceptionResource.IS_RELIEF, "");
    /** De cada hito cuenta solo la última foto. */
    private static final String PATROL_REVIEWS = reviewSql("t.patrol_execution_id", "", """
         and t.patrol_execution_id in (:ids) and not exists(select 1 from task_execution t3 where t3.instance_country_id=t.instance_country_id
           and t3.patrol_execution_id=t.patrol_execution_id and t3.target_id=t.target_id and t3.capture_no>t.capture_no)""", "");
    private static final String ADHOC_REVIEWS = reviewSql("cc.id", " join consignment_compliance cc on cc.assignment_id=t.group_id and cc.instance_country_id=t.instance_country_id"
        + " join consignment_evidence ce on ce.consignment_id=cc.consignment_id and ce.instance_country_id=cc.instance_country_id and ce.id=t.target_id",
        " and t.target_type='CONSIGNMENT_EVIDENCE' and cc.id in (:ids)", "");
    /** Los documentos de un visitante son alternativos: si uno pasó, los que fallaron no cuentan. */
    private static final String LOGBOOK_REVIEWS = reviewSql("t.group_id", "", " and t.group_id in (:ids) and r.standard_target_type='LOGBOOK_FIELD'", """
         and not exists(select 1 from visual_review v2 join task_execution t2 on t2.id=v2.task_execution_id and t2.instance_country_id=v2.instance_country_id
           where v2.instance_country_id=r.instance_country_id and t2.group_id=t.group_id and v2.standard_target_type='LOGBOOK_FIELD' and v2.status='PASSED')""");

    @SuppressWarnings("unchecked")
    private Map<String, Review> reviews(UUID tenant, String sql, List<UUID> ids) {
        Map<String, Review> out = new HashMap<>();
        for (List<UUID> part : chunks(ids))
            for (Object[] x : (List<Object[]>) query(sql, tenant).setParameter("ids", part).getResultList())
                out.put(str(x[0]), new Review(str(x[1]), instant(x[2]), str(x[3]), instant(x[4])));
        return out;
    }

    /**
     * Resolución de los «No efectuado», como Incumplimientos: resuelto si el sistema generó la sanción o si el incidente más reciente
     * dejó de ser borrador; «con sanción» si está vigente. Lo que no aparece aquí sigue Pendiente. Un relevo puede tener un caso por
     * agente (RELEVO:asignación:agente): cuenta el más reciente.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Command> commands(UUID tenant, Collection<String> faults) {
        Map<String, Command> out = new HashMap<>();
        for (List<String> part : chunks(faults)) {
            for (Object[] x : (List<Object[]>) query("""
                    select distinct on (q.k) q.k, q.status, q.updated_at, exists(select 1 from sanction s where s.instance_country_id=:tenant
                             and s.origin_type='INCIDENT' and s.origin_id=q.id and s.status not in ('ANNULLED','REJECTED'))
                      from (select split_part(n.nc,':',1)||':'||split_part(n.nc,':',2) k, n.id, n.status, n.updated_at
                              from (select i.id,i.status,i.updated_at,cast(i.payload_json as jsonb)->>'nonComplianceId' nc from incident_notification i
                                     where i.instance_country_id=:tenant and i.payload_json like '%"nonComplianceId"%') n) q
                     where q.k in (:keys) order by q.k, q.updated_at desc
                    """, tenant).setParameter("keys", part).getResultList())
                if (!"DRAFT".equals(str(x[1])))
                    out.put(str(x[0]), new Command(Boolean.TRUE.equals(x[3]) ? "Rechazado con sanción" : "Rechazado sin sanción", instant(x[2])));
            // La sanción automática manda sobre el incidente.
            Map<UUID, String> origins = new HashMap<>();
            for (String k : part)
                if (k.startsWith(ADHOC) || k.startsWith("PATRULLA:")) origins.put(UUID.fromString(k.substring(k.indexOf(':') + 1)), k);
            if (!origins.isEmpty())
                for (Object[] x : (List<Object[]>) query("select origin_id::text,bool_or(status not in ('ANNULLED','REJECTED')),max(created_at) from sanction"
                        + " where instance_country_id=:tenant and origin_type='SYSTEM' and origin_id in (:ids) group by origin_id", tenant)
                        .setParameter("ids", origins.keySet()).getResultList())
                    out.put(origins.get(UUID.fromString(str(x[0]))), new Command(Boolean.TRUE.equals(x[1]) ? "Rechazado con sanción" : "Rechazado sin sanción", instant(x[2])));
        }
        return out;
    }

    private Query query(String sql, UUID tenant) { return em.createNativeQuery(sql).setParameter("tenant", tenant); }
    private static List<UUID> ids(List<Row> rows, String prefix) {
        return rows.stream().filter(r -> r.id().startsWith(prefix)).map(r -> uuid(r.id(), prefix)).toList();
    }
    private static <T> List<List<T>> chunks(Collection<T> all) {
        List<T> list = new ArrayList<>(all);
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += CHUNK) out.add(list.subList(i, Math.min(list.size(), i + CHUNK)));
        return out;
    }
    private static UUID uuid(String id, String prefix) { return UUID.fromString(id.substring(prefix.length())); }
    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static Instant instant(Object v) {
        return switch (v) {
            case null -> null;
            case Instant i -> i;
            case java.sql.Timestamp t -> t.toInstant();
            case java.time.OffsetDateTime o -> o.toInstant();
            default -> Instant.parse(v.toString());
        };
    }
}
