package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.clientapi.ClientApiDto.*;
import com.cajamarca.sgi.comando.operation.NonComplianceResource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * IF04: relevos, patrullas y consignas del rango con su cumplimiento calculado por Comando (CR §IF04).
 * <ul>
 *   <li><b>RELIEF</b> (un turno con Agente asignado en un plan publicado, como en Incumplimientos de Consola):
 *       COMPLIED con relevo registrado (operator_relief_submission); MISSED si pasó la tolerancia
 *       ({@code console.non_compliance.relief_grace_minutes}) sin registrarlo; IN_PROGRESS si solo se inició; PENDING
 *       antes de eso.</li>
 *   <li><b>PATROL</b> (patrol_execution): COMPLETA → COMPLIED, INCOMPLETA → PARTIAL, NO_EJECUTADA → MISSED; sin cerrar
 *       cuando ya terminó su ventana o el turno → PARTIAL; si no, IN_PROGRESS. Las patrullas omitidas
 *       (operator_shift_patrol_omission) salen como MISSED.</li>
 *   <li><b>CONSIGNMENT</b> (consignment_compliance): CUMPLIDA → COMPLIED; CON_NOVEDAD → COMPLIED con la novedad en
 *       {@code observation}; NO_CUMPLIDA → MISSED. NO_APLICA no sale.</li>
 * </ul>
 * Además se listan las patrullas y consignas de la agenda del turno que todavía no tienen registro, con la misma agenda que
 * concilia el cierre del turno ({@code ShiftSyncService}) y que vigilan las sanciones del sistema: por cada asignación de un
 * plan publicado, cada ventana de patrulla programada del Puesto y cada consigna vigente del Punto/Puesto (una por turno si es
 * «todo el tiempo», una por rango si es de calendario). Salen PENDING mientras su ventana no termina y MISSED cuando terminó
 * sin registro; al llegar el registro (ejecución, omisión o cumplimiento) la fila de agenda deja de salir y sale la real.
 * Así el total del día incluye lo pendiente y lo no realizado por el agente. Orden: scheduledAt ascendente.
 */
@ApplicationScoped
public class ClientOrderQueries {
    static final Set<String> TYPES = Set.of("RELIEF", "PATROL", "CONSIGNMENT");

    @Inject EntityManager em;
    @ConfigProperty(name = "sgi.client-api.statement-timeout-ms", defaultValue = "15000") int timeoutMs;

    private static final String RELIEF_KEYS = """
        select 'RELIEF' kind, a.id key_id, sh.starts_at scheduled_at, null::uuid ref_a, null::uuid ref_b, null::timestamptz due_at, pt.id point_id
        from operational_assignment a
        join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
        join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id and ap.status in ('PUBLISHED','CLOSED')
        join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
        join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
        where a.instance_country_id=:t and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
          and sh.starts_at>=:from and sh.starts_at<:to and %s
        """;
    /*
     * La hora de una patrulla es la ventana de su ocurrencia o, sin ocurrencia, su inicio: coalesce(o.window_start,
     * pe.started_at). Filtrar por ese coalesce no usa índices (mezcla dos tablas), así que se parte en dos ramas
     * equivalentes: con ocurrencia (filtra o.window_start, ix_patrol_occurrence_window) y sin ella (filtra pe.started_at,
     * ix_patrol_inbox_time). Cada ejecución cae en una sola rama.
     */
    private static final String PATROL_KEYS = """
        select 'PATROL' kind, pe.id key_id, o.window_start scheduled_at, null::uuid ref_a, null::uuid ref_b, null::timestamptz due_at, pt.id point_id
        from patrol_occurrence o
        join patrol_execution pe on pe.occurrence_id=o.id and pe.instance_country_id=o.instance_country_id
        left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
        join patrol_definition pd on pd.id=coalesce(pe.patrol_definition_id, pp.patrol_definition_id) and pd.instance_country_id=pe.instance_country_id
        join point pt on pt.id=pd.point_id and pt.instance_country_id=pd.instance_country_id
        where o.instance_country_id=:t and o.window_start>=:from and o.window_start<:to and %s
        union all
        select 'PATROL' kind, pe.id key_id, pe.started_at scheduled_at, null::uuid ref_a, null::uuid ref_b, null::timestamptz due_at, pt.id point_id
        from patrol_execution pe
        left join patrol_occurrence o on o.id=pe.occurrence_id and o.instance_country_id=pe.instance_country_id
        left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
        join patrol_definition pd on pd.id=coalesce(pe.patrol_definition_id, pp.patrol_definition_id) and pd.instance_country_id=pe.instance_country_id
        join point pt on pt.id=pd.point_id and pt.instance_country_id=pd.instance_country_id
        where pe.instance_country_id=:t and o.id is null and pe.started_at>=:from and pe.started_at<:to and %s
        union all
        select 'OMISSION' kind, om.id key_id, om.window_start scheduled_at, null::uuid ref_a, null::uuid ref_b, null::timestamptz due_at, pt.id point_id
        from operator_shift_patrol_omission om
        join point pt on pt.id=om.point_id and pt.instance_country_id=om.instance_country_id
        where om.instance_country_id=:t and om.window_start>=:from and om.window_start<:to and %s
        """;
    private static final String CONSIGNMENT_KEYS = """
        select 'CONSIGNMENT' kind, cc.id key_id, coalesce(cc.executed_at, cc.confirmed_at) scheduled_at, null::uuid ref_a, null::uuid ref_b, null::timestamptz due_at,
               pt.id point_id
        from consignment_compliance cc
        join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
        join point pt on pt.id=c.point_id and pt.instance_country_id=c.instance_country_id
        where cc.instance_country_id=:t and cc.result<>'NO_APLICA'
          and coalesce(cc.executed_at, cc.confirmed_at)>=:from and coalesce(cc.executed_at, cc.confirmed_at)<:to and %s
        """;

    /**
     * Turno asignado de un plan publicado sobre un Puesto del Punto visible (alias po, pt, sh, a), que toca el rango.
     * Los turnos del rango se filtran primero en una subconsulta cercada con {@code offset 0} (por
     * ix_shift_occurrence_required_ends, V216): con los turnos futuros ya publicados el planificador sobrestimaba los turnos
     * del rango y prefería recorrer todas las asignaciones del país buscando el turno de cada una (8 s de 15 con volumen de
     * producción, docs/perf/REPORTE_TIMEOUT_ORDERS.md).
     */
    private static final String ASSIGNED_SHIFTS = """
        join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
        join (select s0.id, s0.post_id, s0.instance_country_id, s0.starts_at, s0.ends_at from shift_occurrence s0
              where s0.instance_country_id=:t and s0.required=true and s0.starts_at<:to and s0.ends_at>:from
              offset 0) sh on sh.post_id=po.id and sh.instance_country_id=po.instance_country_id
        join operational_assignment a on a.shift_occurrence_id=sh.id and a.instance_country_id=sh.instance_country_id
            and a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null
        join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
            and ap.status in ('PUBLISHED','CLOSED')
        """;
    /**
     * Ventanas de patrulla programada de cada turno asignado (misma agenda que ShiftSyncService y SystemSanctionDetector) que
     * todavía no tienen ejecución iniciada en la ventana ni omisión registrada.
     */
    private static final String PATROL_SLOT_KEYS = """
        select 'PATROL_SLOT' kind, md5(s.assignment_id::text||':'||s.definition_id::text||':'||s.window_start::text)::uuid key_id,
               s.window_start scheduled_at, s.assignment_id ref_a, s.definition_id ref_b, s.window_end due_at, s.point_id
        from (
            select d.id definition_id, a.id assignment_id, pt.id point_id, sh.starts_at shift_start, sh.ends_at shift_end,
                   (g.day::date+d.window_start) at time zone :zone window_start,
                   ((case when d.window_end>d.window_start then g.day::date else g.day::date+1 end)+d.window_end) at time zone :zone window_end
            from patrol_definition d
            join patrol_protocol pr on pr.id=d.protocol_id and pr.instance_country_id=d.instance_country_id and pr.status='ACTIVO'
            join patrol_protocol_post_scope ps on ps.protocol_id=pr.id and ps.instance_country_id=pr.instance_country_id
            join post po on po.id=ps.post_id and po.instance_country_id=ps.instance_country_id
            """ + ASSIGNED_SHIFTS + """
            cross join lateral generate_series(
                ((sh.starts_at at time zone :zone)::date-1)::timestamp,
                ((sh.ends_at-interval '1 microsecond') at time zone :zone)::date::timestamp,
                interval '1 day') as g(day)
            where d.instance_country_id=:t and d.status='ACTIVO' and d.structure_type='CLOSED' and d.schedule_type='PROGRAMMED'
              and d.window_start is not null and d.window_end is not null and d.window_start<>d.window_end and %s
        ) s
        where s.window_start>=s.shift_start and s.window_end<=s.shift_end and s.window_start>=:from and s.window_start<:to
          and not exists (select 1 from patrol_execution pe
              left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
              where pe.instance_country_id=:t and pe.assignment_id=s.assignment_id
                and coalesce(pe.patrol_definition_id,pp.patrol_definition_id)=s.definition_id
                and pe.started_at>=s.window_start and pe.started_at<s.window_end)
          and not exists (select 1 from operator_shift_patrol_omission om
              where om.instance_country_id=:t and om.assignment_id=s.assignment_id and om.patrol_definition_id=s.definition_id
                and om.window_start=s.window_start)
        """;
    /**
     * Consignas vigentes de cada turno asignado (misma agenda que ShiftSyncService y el cumplimiento del Dashboard): las «todo el
     * tiempo» una vez por turno (ventana = turno), las de calendario una vez por rango dentro del turno. Salen mientras no tengan
     * cumplimiento del agente de esa asignación (de cualquier resultado, NO_APLICA incluido) ni foto de evidencia en su ventana.
     */
    private static final String CONSIGNMENT_SLOT_KEYS = """
        select 'CONSIGNMENT_SLOT' kind, md5(s.assignment_id::text||':'||s.consignment_id::text||':'||s.window_start::text)::uuid key_id,
               s.window_start scheduled_at, s.assignment_id ref_a, s.consignment_id ref_b, s.due_at, s.point_id
        from (
            select c.id consignment_id, c.application_type, c.validity_from, c.validity_until, a.id assignment_id, sh.id shift_id, pt.id point_id,
                   sh.starts_at shift_start, sh.ends_at shift_end,
                   case when c.application_type='CALENDAR' then (d.day::date+c.application_time_from) at time zone :zone
                        else sh.starts_at end window_start,
                   case when c.application_type='CALENDAR' then (d.day::date+c.application_time_to
                            + case when c.application_time_to<=c.application_time_from then interval '1 day' else interval '0 day' end)
                            at time zone :zone
                        else sh.ends_at end due_at
            from consignment c
            join consignment_protocol cp on cp.id=c.protocol_id and cp.instance_country_id=c.instance_country_id
                and cp.point_id=c.point_id and cp.status='ACTIVO'
            join post po on po.point_id=c.point_id and po.instance_country_id=c.instance_country_id
            """ + ASSIGNED_SHIFTS + """
            cross join lateral generate_series(
                (sh.starts_at at time zone :zone)::date,
                ((sh.ends_at-interval '1 microsecond') at time zone :zone)::date,
                interval '1 day') as d(day)
            where c.instance_country_id=:t and c.status='VIGENTE'
              and (c.scope_type='POINT' or c.post_id=po.id or exists (select 1 from consignment_post_scope cps
                  where cps.consignment_id=c.id and cps.instance_country_id=c.instance_country_id and cps.post_id=po.id))
              and (c.application_type<>'CALENDAR' and d.day::date=(sh.starts_at at time zone :zone)::date
                or c.application_type='CALENDAR' and c.application_time_from is not null and c.application_time_to is not null
                  and jsonb_exists(c.application_days_json::jsonb, case extract(isodow from d.day::date)::int
                      when 1 then 'MON' when 2 then 'TUE' when 3 then 'WED' when 4 then 'THU'
                      when 5 then 'FRI' when 6 then 'SAT' else 'SUN' end))
              and %s
        ) s
        where s.window_start>=s.shift_start and s.due_at<=s.shift_end and s.window_start<s.due_at
          and s.window_start>=:from and s.window_start<:to
          and (s.validity_from is null or s.validity_from<=s.due_at)
          and (s.validity_until is null or s.validity_until>=s.window_start)
          and not exists (select 1 from consignment_compliance cc
              where cc.instance_country_id=:t and cc.consignment_id=s.consignment_id and cc.assignment_id=s.assignment_id
                and (s.application_type<>'CALENDAR' or cc.confirmed_at>=s.window_start and cc.confirmed_at<=s.due_at
                  or cast(cc.payload_json as jsonb)->>'source'='SHIFT_SYNC_COMPLETION'))
          and not exists (select 1 from consignment_evidence ce
              join task_execution te on te.target_id=ce.id and te.instance_country_id=ce.instance_country_id
                  and te.target_type='CONSIGNMENT_EVIDENCE' and te.shift_occurrence_id=s.shift_id
              where ce.instance_country_id=:t and ce.consignment_id=s.consignment_id
                and te.executed_at>=s.window_start and te.executed_at<=s.due_at)
        """;

    @Transactional
    public OrderPage orders(ClientRequest r, UUID pointId, String type, ClientParams.Range range, ClientParams.Paging paging) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (r.scope().empty()) return new OrderPage(paging.page(), paging.size(), 0, null, List.of());
        String union = keys(r, pointId, type);
        String zone = union.contains(":zone") ? zone(r.tenant()) : null;

        // Una sola ejecución del union: el total sale con count(*) over() en la misma consulta de la página (antes se
        // ejecutaba dos veces, una para contar y otra para la página). Solo una página fuera de rango vuelve a contar.
        Query keys = bind(em.createNativeQuery("select kind, key_id, scheduled_at, ref_a, ref_b, due_at, count(*) over() total from ("
            + union + ") k order by scheduled_at, kind, key_id"), r, pointId, range, zone);
        List<Object[]> page = ClientSql.rows(keys.setFirstResult(paging.offset()).setMaxResults(paging.size()));
        long total = !page.isEmpty() ? ((Number) page.getFirst()[6]).longValue()
            : paging.offset() == 0 ? 0
            : ClientSql.count(bind(em.createNativeQuery("select count(*) from (" + union + ") k"), r, pointId, range, zone));

        Map<String, List<UUID>> ids = new HashMap<>();
        Map<String, List<Object[]>> slots = new HashMap<>();
        for (Object[] k : page) {
            String kind = Rows.str(k[0]);
            if (kind.endsWith("_SLOT")) slots.computeIfAbsent(kind, x -> new ArrayList<>()).add(k);
            else ids.computeIfAbsent(kind, x -> new ArrayList<>()).add(Rows.uuid(k[1]));
        }
        Map<UUID, Order> built = new HashMap<>();
        built.putAll(reliefs(r, ids.getOrDefault("RELIEF", List.of())));
        built.putAll(patrols(r, ids.getOrDefault("PATROL", List.of())));
        built.putAll(omissions(r, ids.getOrDefault("OMISSION", List.of())));
        built.putAll(consignments(r, ids.getOrDefault("CONSIGNMENT", List.of())));
        built.putAll(patrolSlots(r, slots.getOrDefault("PATROL_SLOT", List.of())));
        built.putAll(consignmentSlots(r, slots.getOrDefault("CONSIGNMENT_SLOT", List.of())));
        List<Order> items = new ArrayList<>();
        for (Object[] k : page) {
            Order o = built.get(Rows.uuid(k[1]));
            if (o != null) items.add(o);
        }
        return new OrderPage(paging.page(), paging.size(), total, null, items);
    }

    /**
     * Unión de claves de las órdenes del alcance (columnas kind, key_id, scheduled_at, ref_a, ref_b, due_at, point_id). La
     * comparten {@code /orders} y {@code /orders/summary}: las dos cuentan exactamente las mismas órdenes.
     */
    private static String keys(ClientRequest r, UUID pointId, String type) {
        String scope = r.scope().points("pt") + (pointId != null ? " and pt.id=:point" : "");
        List<String> parts = new ArrayList<>();
        if (type == null || type.equals("RELIEF")) parts.add(RELIEF_KEYS.formatted(scope));
        if (type == null || type.equals("PATROL")) {
            parts.add(PATROL_KEYS.formatted(scope, scope, scope));
            parts.add(PATROL_SLOT_KEYS.formatted(scope));
        }
        if (type == null || type.equals("CONSIGNMENT")) {
            parts.add(CONSIGNMENT_KEYS.formatted(scope));
            parts.add(CONSIGNMENT_SLOT_KEYS.formatted(scope));
        }
        return String.join(" union all ", parts);
    }

    /*
     * Estado de cada clave en SQL, con las mismas reglas que arman la orden en Java (reliefs, patrols, omissions,
     * consignments, patrolSlots, consignmentSlots): «evaluada» es COMPLIED, PARTIAL o MISSED; «cumplida» es COMPLIED.
     *   RELIEF: COMPLIED con relevo registrado; MISSED pasada la tolerancia (:reliefCutoff = now - tolerancia).
     *   PATROL: COMPLETA → COMPLIED; INCOMPLETA/NO_EJECUTADA → PARTIAL/MISSED; sin resultado final, cerrada → COMPLIED;
     *           sin cerrar con la ventana o el turno terminados → PARTIAL; si no, IN_PROGRESS (no evaluada).
     *   OMISSION: MISSED. CONSIGNMENT: NO_CUMPLIDA → MISSED, lo demás COMPLIED.
     *   *_SLOT: MISSED cuando venció su ventana (due_at), si no PENDING (no evaluada).
     * El Punto pasa por POINT_CLIENT como el detalle de cada orden: sin servicio o cliente la orden no sale en /orders.
     */
    private static final String SUMMARY = """
        select k.point_id,
               count(*) filter (where st.evaluated) evaluated,
               count(*) filter (where st.complied) complied,
               max(k.scheduled_at) filter (where k.kind='RELIEF' and k.scheduled_at<=:now) last_relief,
               min(k.scheduled_at) filter (where k.kind='RELIEF' and k.scheduled_at>:now) next_relief
        from (%s) k
        join point pt on pt.id=k.point_id and pt.instance_country_id=:t
        """ + ClientSql.POINT_CLIENT + """
        -- lateral con limit: búsqueda por id de cada clave. Como left join, el planificador estimaba la unión en decenas
        -- de miles de filas y armaba un hash con todas las ejecuciones y todos los cumplimientos del país.
        left join lateral (
            select pe.result, pe.finished_at, o.window_end, psh.ends_at shift_end
            from patrol_execution pe
            left join patrol_occurrence o on o.id=pe.occurrence_id and o.instance_country_id=pe.instance_country_id
            left join operational_assignment pa on pa.id=pe.assignment_id and pa.instance_country_id=pe.instance_country_id
            left join shift_occurrence psh on psh.id=pa.shift_occurrence_id and psh.instance_country_id=pa.instance_country_id
            where k.kind='PATROL' and pe.id=k.key_id and pe.instance_country_id=:t
            limit 1) pe on true
        left join lateral (
            select cc.result from consignment_compliance cc
            where k.kind='CONSIGNMENT' and cc.id=k.key_id and cc.instance_country_id=:t
            limit 1) cc on true
        cross join lateral (
            select case k.kind
                     when 'RELIEF' then rl.relieved or k.scheduled_at<=:reliefCutoff
                     when 'PATROL' then coalesce(pe.result,'') in ('COMPLETA','INCOMPLETA','NO_EJECUTADA') or pe.finished_at is not null
                          or coalesce(pe.window_end<=:now, false) or coalesce(pe.shift_end<=:now, false)
                     when 'OMISSION' then true
                     when 'CONSIGNMENT' then true
                     else coalesce(k.due_at<=:now, false)
                   end evaluated,
                   case k.kind
                     when 'RELIEF' then rl.relieved
                     when 'PATROL' then coalesce(pe.result,'')='COMPLETA'
                          or coalesce(pe.result,'') not in ('INCOMPLETA','NO_EJECUTADA') and pe.finished_at is not null
                     when 'CONSIGNMENT' then coalesce(cc.result,'')<>'NO_CUMPLIDA'
                     else false
                   end complied
            from (select k.kind='RELIEF' and exists (select 1 from operator_relief_submission sub
                      where sub.instance_country_id=:t and sub.assignment_id=k.key_id) relieved) rl
        ) st
        group by k.point_id
        order by k.point_id
        """;

    /**
     * IF04 {@code /orders/summary}: por Punto del alcance con órdenes en el rango, cuántas están evaluadas (COMPLIED,
     * PARTIAL o MISSED) y cuántas cumplidas, y el relevo anterior y el siguiente a {@code now}. Son los contadores que el
     * CCC calculaba descargando todas las órdenes del rango página a página; aquí la unión se ejecuta una vez y se agrega
     * en la base. Los Puntos sin órdenes en el rango no salen.
     */
    @Transactional
    public OrderSummaryPage summary(ClientRequest r, UUID pointId, ClientParams.Range range) {
        ClientSql.timeout(em, timeoutMs);
        ClientSql.requireVisiblePoint(em, r, pointId);
        if (r.scope().empty()) return new OrderSummaryPage(0, 0, 0, null, range.from(), range.to(), r.now(), List.of());
        String union = keys(r, pointId, null);
        Instant cutoff = r.now().minus(Duration.ofMinutes(NonComplianceResource.reliefGraceMinutes(em, r.tenant())));
        Query q = bind(em.createNativeQuery(SUMMARY.formatted(union)), r, pointId, range,
            union.contains(":zone") ? zone(r.tenant()) : null)
            .setParameter("now", r.now()).setParameter("reliefCutoff", cutoff);
        List<PointOrderSummary> items = new ArrayList<>();
        for (Object[] x : ClientSql.rows(q))
            items.add(new PointOrderSummary(Rows.uuid(x[0]), Rows.intOr(x[1], 0), Rows.intOr(x[2], 0), Rows.instant(x[3]),
                Rows.instant(x[4])));
        return new OrderSummaryPage(0, items.size(), items.size(), null, range.from(), range.to(), r.now(), items);
    }

    private static Query bind(Query q, ClientRequest r, UUID pointId, ClientParams.Range range, String zone) {
        ClientSql.scoped(q, r).setParameter("from", range.from()).setParameter("to", range.to());
        if (pointId != null) q.setParameter("point", pointId);
        if (zone != null) q.setParameter("zone", zone);
        return q;
    }

    private static final String DEFAULT_ZONE = "America/Guayaquil";

    /** Zona horaria de la Instancia País (la misma con la que el cierre del turno arma la agenda); por defecto Guayaquil. */
    private String zone(UUID tenant) {
        List<?> rows = em.createNativeQuery("select timezone from core_instance_country_snapshot where instance_country_id=:t limit 1")
            .setParameter("t", tenant).getResultList();
        String zone = rows.isEmpty() || rows.getFirst() == null ? null : rows.getFirst().toString();
        if (zone == null || zone.isBlank()) return DEFAULT_ZONE;
        try { return java.time.ZoneId.of(zone).getId(); } catch (RuntimeException e) { return DEFAULT_ZONE; }
    }

    // ---------- agenda sin registro (patrullas y consignas por hacer o no realizadas) ----------

    /** Punto, Puesto, cliente y Agente de cada asignación (claves de la agenda). */
    private Map<UUID, Object[]> assignments(ClientRequest r, Collection<UUID> ids) {
        Map<UUID, Object[]> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select a.id, pt.id, cl.id, po.id, po.name, coalesce(a.actual_employee_id,a.employee_id), e.full_name,
                   """ + PLACE + """
            from operational_assignment a
            join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
            join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
            """ + ClientSql.POINT_CLIENT + COMPANY + """
            left join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id
              and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
            where a.instance_country_id=:t and a.id in (:ids)
            """).setParameter("t", r.tenant()).setParameter("ids", ids)))
            out.put(Rows.uuid(x[0]), x);
        return out;
    }

    private Map<UUID, Order> patrolSlots(ClientRequest r, List<Object[]> keys) {
        Map<UUID, Order> out = new HashMap<>();
        if (keys.isEmpty()) return out;
        Map<UUID, Object[]> assignments = assignments(r, keys.stream().map(k -> Rows.uuid(k[3])).collect(java.util.stream.Collectors.toSet()));
        List<UUID> definitionIds = keys.stream().map(k -> Rows.uuid(k[4])).distinct().toList();
        Map<UUID, Object[]> definitions = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select d.id, d.name, d.code, pr.code from patrol_definition d
            left join patrol_protocol pr on pr.id=d.protocol_id and pr.instance_country_id=d.instance_country_id
            where d.instance_country_id=:t and d.id in (:ids)
            """).setParameter("t", r.tenant()).setParameter("ids", definitionIds)))
            definitions.put(Rows.uuid(x[0]), x);
        Map<UUID, Integer> planned = planned(r.tenant(), definitionIds);
        for (Object[] k : keys) {
            UUID id = Rows.uuid(k[1]);
            Object[] a = assignments.get(Rows.uuid(k[3])), d = definitions.get(Rows.uuid(k[4]));
            if (a == null || d == null) continue;
            Instant start = Rows.instant(k[2]), end = Rows.instant(k[5]);
            boolean missed = !r.now().isBefore(end);
            int total = planned.getOrDefault(Rows.uuid(k[4]), 0);
            String name = Rows.text(d[1]);
            out.put(id, new Order("PATROL:" + id, "PATROL", Rows.uuid(a[1]), Rows.uuid(a[2]), Rows.uuid(a[3]), Rows.str(a[4]),
                name == null ? "Patrulla" : name, start, end, null, missed ? "MISSED" : "PENDING",
                missed ? "Patrulla no realizada en su ventana." : null,
                ClientSql.person(Rows.uuid(a[5]), Rows.text(a[6]), "Agente de seguridad"), new Checkpoints(total, 0, List.of()), PLAN,
                List.of(), Rows.text(d[2]), Rows.text(a[7]), Rows.text(a[8]), Rows.text(a[9]), Rows.text(a[10]), null,
                missed ? "MISSING" : "PENDING", progress(0, total, Rows.text(d[3]))));
        }
        return out;
    }

    private Map<UUID, Order> consignmentSlots(ClientRequest r, List<Object[]> keys) {
        Map<UUID, Order> out = new HashMap<>();
        if (keys.isEmpty()) return out;
        Map<UUID, Object[]> assignments = assignments(r, keys.stream().map(k -> Rows.uuid(k[3])).collect(java.util.stream.Collectors.toSet()));
        Map<UUID, Object[]> consignments = new HashMap<>();
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select c.id, c.title, c.code from consignment c where c.instance_country_id=:t and c.id in (:ids)
            """).setParameter("t", r.tenant()).setParameter("ids", keys.stream().map(k -> Rows.uuid(k[4])).distinct().toList())))
            consignments.put(Rows.uuid(x[0]), x);
        for (Object[] k : keys) {
            UUID id = Rows.uuid(k[1]);
            Object[] a = assignments.get(Rows.uuid(k[3])), c = consignments.get(Rows.uuid(k[4]));
            if (a == null || c == null) continue;
            Instant start = Rows.instant(k[2]), due = Rows.instant(k[5]);
            boolean missed = !r.now().isBefore(due);
            out.put(id, new Order("CONSIGNMENT:" + id, "CONSIGNMENT", Rows.uuid(a[1]), Rows.uuid(a[2]), Rows.uuid(a[3]), Rows.str(a[4]),
                Rows.str(c[1]), start, due, null, missed ? "MISSED" : "PENDING",
                missed ? "Consigna no realizada por el agente." : null,
                ClientSql.person(Rows.uuid(a[5]), Rows.text(a[6]), "Agente de seguridad"), NO_CHECKPOINTS, PLAN, List.of(),
                Rows.text(c[2]), Rows.text(a[7]), Rows.text(a[8]), Rows.text(a[9]), Rows.text(a[10]), null, null, null));
        }
        return out;
    }

    /** Columnas de ubicación de la tabla de Consignas (punto, cliente, compañía, ciudad); requieren {@link #COMPANY}. */
    private static final String PLACE = "pt.name, coalesce(nullif(pt.client_name,''), cl.name), co.name, pt.city ";
    private static final String COMPANY = "left join company co on co.id=pt.company_id and co.instance_country_id=pt.instance_country_id\n";

    private static final Checkpoints NO_CHECKPOINTS = new Checkpoints(0, 0, List.of());
    private static final Origin PLAN = new Origin("OPERATIONAL_PLAN", null);

    // ---------- relevos ----------
    private Map<UUID, Order> reliefs(ClientRequest r, List<UUID> ids) {
        Map<UUID, Order> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        Duration grace = Duration.ofMinutes(NonComplianceResource.reliefGraceMinutes(em, r.tenant()));
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select a.id, sh.id, pt.id, cl.id, po.id, po.name, sh.starts_at, sh.shift_name,
                   coalesce(a.actual_employee_id,a.employee_id), e.full_name, rs.started_at, sub.received_at,
                   """ + PLACE + """
            from operational_assignment a
            join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            join post po on po.id=sh.post_id and po.instance_country_id=sh.instance_country_id
            join point pt on pt.id=po.point_id and pt.instance_country_id=po.instance_country_id
            """ + ClientSql.POINT_CLIENT + COMPANY + """
            left join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id
              and e.employee_id=coalesce(a.actual_employee_id,a.employee_id)
            left join operator_relief_start rs on rs.instance_country_id=a.instance_country_id and rs.assignment_id=a.id
            left join operator_relief_submission sub on sub.instance_country_id=a.instance_country_id and sub.assignment_id=a.id
            where a.instance_country_id=:t and a.id in (:ids)
            """).setParameter("t", r.tenant()).setParameter("ids", ids))) {
            Instant starts = Rows.instant(x[6]), started = Rows.instant(x[10]), submitted = Rows.instant(x[11]);
            Instant due = starts.plus(grace);
            String compliance, observation = null;
            if (submitted != null) compliance = "COMPLIED";
            else if (!r.now().isBefore(due)) { compliance = "MISSED"; observation = "No registró el relevo al iniciar el turno."; }
            else if (started != null) compliance = "IN_PROGRESS";
            else compliance = "PENDING";
            String shiftName = Rows.text(x[7]);
            out.put(Rows.uuid(x[0]), new Order("RELIEF:" + Rows.uuid(x[1]), "RELIEF", Rows.uuid(x[2]), Rows.uuid(x[3]), Rows.uuid(x[4]),
                Rows.str(x[5]), shiftName == null ? "Relevo" : "Relevo · " + shiftName, starts, due, submitted, compliance, observation,
                ClientSql.person(Rows.uuid(x[8]), Rows.text(x[9]), "Agente de seguridad"), NO_CHECKPOINTS, PLAN, List.of(),
                null, Rows.text(x[12]), Rows.text(x[13]), Rows.text(x[14]), Rows.text(x[15]), null, null, null));
        }
        return out;
    }

    // ---------- patrullas ----------
    private Map<UUID, Order> patrols(ClientRequest r, List<UUID> ids) {
        Map<UUID, Order> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select pe.id, pt.id, cl.id, po.id, po.name, pd.id, pd.name, pe.started_at, pe.finished_at, pe.result,
                   o.window_start, o.window_end, pe.employee_id, e.full_name, sh.ends_at,
                   """ + PLACE + ", pd.code, pr.code " + """
            from patrol_execution pe
            left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
            join patrol_definition pd on pd.id=coalesce(pe.patrol_definition_id, pp.patrol_definition_id) and pd.instance_country_id=pe.instance_country_id
            join point pt on pt.id=pd.point_id and pt.instance_country_id=pd.instance_country_id
            """ + ClientSql.POINT_CLIENT + COMPANY + """
            left join patrol_occurrence o on o.id=pe.occurrence_id and o.instance_country_id=pe.instance_country_id
            left join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
            left join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            left join post po on po.id=coalesce(pp.post_id, sh.post_id) and po.instance_country_id=pe.instance_country_id
            left join employee_operational_snapshot e on e.employee_id=pe.employee_id and e.instance_country_id=pe.instance_country_id
            left join patrol_protocol pr on pr.id=pd.protocol_id and pr.instance_country_id=pd.instance_country_id
            where pe.instance_country_id=:t and pe.id in (:ids)
            """).setParameter("t", r.tenant()).setParameter("ids", ids));
        Map<UUID, Integer> planned = planned(r.tenant(), rows.stream().map(x -> Rows.uuid(x[5])).toList());
        Map<UUID, List<Object[]>> readings = new HashMap<>();
        for (Object[] c : ClientSql.rows(em.createNativeQuery("""
            select pce.patrol_execution_id, pce.checkpoint_id, coalesce(pc.name, pce.dynamic_name), pce.validated_at, pce.result
            from patrol_checkpoint_execution pce
            left join patrol_checkpoint pc on pc.id=pce.checkpoint_id and pc.instance_country_id=pce.instance_country_id
            where pce.instance_country_id=:t and pce.patrol_execution_id in (:ids)
            order by pce.patrol_execution_id, coalesce(pc.sequence_no, 2147483647), pce.validated_at nulls last, pce.created_at, pce.id
            """).setParameter("t", r.tenant()).setParameter("ids", ids)))
            readings.computeIfAbsent(Rows.uuid(c[0]), k -> new ArrayList<>()).add(c);
        Map<UUID, List<EvidenceRef>> evidence = ClientSql.evidence(em, r.tenant(), """
            select te.patrol_execution_id, e.id, e.content_type, e.captured_at
            from task_execution te
            """ + ClientSql.TASK_EVIDENCE + """
            where te.instance_country_id=:t and te.patrol_execution_id in (:ids)
            order by e.captured_at, e.id
            """, ids);

        for (Object[] x : rows) {
            UUID id = Rows.uuid(x[0]);
            List<Object[]> marks = readings.getOrDefault(id, List.of());
            List<CheckpointReading> list = new ArrayList<>();
            Set<UUID> done = new HashSet<>();
            for (Object[] c : marks) {
                list.add(new CheckpointReading(list.size() + 1, Rows.text(c[2]), Rows.instant(c[3]), Rows.str(c[4])));
                if (c[1] != null && "CUMPLIDO".equals(Rows.str(c[4]))) done.add(Rows.uuid(c[1]));
            }
            int total = planned.getOrDefault(Rows.uuid(x[5]), 0);
            if (total == 0) total = (int) marks.stream().filter(c -> c[1] != null).map(c -> c[1]).distinct().count();
            int completed = Math.min(done.size(), Math.max(total, done.size()));
            int missing = Math.max(0, total - completed);
            String result = Rows.str(x[9]);
            Instant windowEnd = Rows.instant(x[11]), shiftEnd = Rows.instant(x[14]), finished = Rows.instant(x[8]);
            String compliance, observation = null;
            if ("COMPLETA".equals(result)) compliance = "COMPLIED";
            else if ("INCOMPLETA".equals(result)) { compliance = "PARTIAL"; observation = missing(missing); }
            else if ("NO_EJECUTADA".equals(result)) { compliance = "MISSED"; observation = "Patrulla no ejecutada."; }
            else if (finished == null && (windowEnd != null && !r.now().isBefore(windowEnd) || shiftEnd != null && !r.now().isBefore(shiftEnd))) {
                compliance = "PARTIAL";
                observation = "Patrulla sin cerrar al terminar su ventana" + (missing > 0 ? " · " + missing(missing) : "") + ".";
            } else compliance = finished == null ? "IN_PROGRESS" : "COMPLIED";
            Instant scheduled = Rows.instant(x[10]) != null ? Rows.instant(x[10]) : Rows.instant(x[7]);
            out.put(id, new Order("PATROL:" + id, "PATROL", Rows.uuid(x[1]), Rows.uuid(x[2]), Rows.uuid(x[3]), Rows.str(x[4]),
                Rows.str(x[6]), scheduled, windowEnd, finished, compliance, observation,
                ClientSql.person(Rows.uuid(x[12]), Rows.text(x[13]), "Agente de seguridad"),
                new Checkpoints(total, completed, list), PLAN, evidence.getOrDefault(id, List.of()),
                Rows.text(x[19]), Rows.text(x[15]), Rows.text(x[16]), Rows.text(x[17]), Rows.text(x[18]), Rows.instant(x[7]),
                executionStatus(result), progress(completed, total, Rows.text(x[20]))));
        }
        return out;
    }

    /**
     * Estado de ejecución de la patrulla con el mismo criterio que Consignas · Ejecuciones (índice de la bandeja):
     * COMPLETA → COMPLETED, en curso o sin resultado → IN_PROGRESS, INCOMPLETA → MISSING ("Faltante"), lo demás → PENDING.
     */
    static String executionStatus(String result) {
        if (result == null || "EN_CURSO".equals(result)) return "IN_PROGRESS";
        return switch (result) {
            case "COMPLETA" -> "COMPLETED";
            case "INCOMPLETA" -> "MISSING";
            default -> "PENDING";
        };
    }

    /** "Resultado / Progreso" de la tabla de Consignas: {@code 6/8 hitos · PROTOCOLO}. */
    static String progress(int completed, int total, String protocolCode) {
        return completed + "/" + total + " hitos" + (protocolCode == null ? "" : " · " + protocolCode);
    }

    private static String missing(int n) {
        return n == 1 ? "1 punto de control sin marcar" : n + " puntos de control sin marcar";
    }

    private Map<UUID, Integer> planned(UUID t, List<UUID> definitions) {
        Map<UUID, Integer> out = new HashMap<>();
        List<UUID> ids = definitions.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return out;
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select patrol_definition_id, count(*) from patrol_checkpoint where instance_country_id=:t and patrol_definition_id in (:ids)
            group by patrol_definition_id
            """).setParameter("t", t).setParameter("ids", ids)))
            out.put(Rows.uuid(x[0]), Rows.intOr(x[1], 0));
        return out;
    }

    private Map<UUID, Order> omissions(ClientRequest r, List<UUID> ids) {
        Map<UUID, Order> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        List<Object[]> rows = ClientSql.rows(em.createNativeQuery("""
            select om.id, pt.id, cl.id, po.id, po.name, pd.id, pd.name, om.window_start, om.window_end, om.employee_id, e.full_name,
                   """ + PLACE + ", pd.code, pr.code " + """
            from operator_shift_patrol_omission om
            join point pt on pt.id=om.point_id and pt.instance_country_id=om.instance_country_id
            """ + ClientSql.POINT_CLIENT + COMPANY + """
            left join post po on po.id=om.post_id and po.instance_country_id=om.instance_country_id
            left join patrol_definition pd on pd.id=om.patrol_definition_id and pd.instance_country_id=om.instance_country_id
            left join employee_operational_snapshot e on e.employee_id=om.employee_id and e.instance_country_id=om.instance_country_id
            left join patrol_protocol pr on pr.id=pd.protocol_id and pr.instance_country_id=pd.instance_country_id
            where om.instance_country_id=:t and om.id in (:ids)
            """).setParameter("t", r.tenant()).setParameter("ids", ids));
        Map<UUID, Integer> planned = planned(r.tenant(), rows.stream().map(x -> Rows.uuid(x[5])).toList());
        for (Object[] x : rows) {
            UUID id = Rows.uuid(x[0]);
            int total = planned.getOrDefault(Rows.uuid(x[5]), 0);
            String name = Rows.text(x[6]);
            out.put(id, new Order("PATROL:" + id, "PATROL", Rows.uuid(x[1]), Rows.uuid(x[2]), Rows.uuid(x[3]), Rows.str(x[4]),
                name == null ? "Patrulla" : name, Rows.instant(x[7]), Rows.instant(x[8]), null, "MISSED",
                "Patrulla no realizada en su ventana.", ClientSql.person(Rows.uuid(x[9]), Rows.text(x[10]), "Agente de seguridad"),
                new Checkpoints(total, 0, List.of()), PLAN, List.of(),
                Rows.text(x[15]), Rows.text(x[11]), Rows.text(x[12]), Rows.text(x[13]), Rows.text(x[14]), null,
                "MISSING", progress(0, total, Rows.text(x[16]))));
        }
        return out;
    }

    // ---------- consignas ----------
    private Map<UUID, Order> consignments(ClientRequest r, List<UUID> ids) {
        Map<UUID, Order> out = new HashMap<>();
        if (ids.isEmpty()) return out;
        Map<UUID, List<EvidenceRef>> evidence = ClientSql.evidence(em, r.tenant(), """
            select cc.id, e.id, e.content_type, e.captured_at
            from consignment_compliance cc
            join consignment_evidence ce on ce.consignment_id=cc.consignment_id and ce.instance_country_id=cc.instance_country_id
            join task_execution te on te.instance_country_id=cc.instance_country_id and te.target_type='CONSIGNMENT_EVIDENCE'
              and te.target_id=ce.id and te.group_id=cc.assignment_id
            """ + ClientSql.TASK_EVIDENCE + """
            where cc.instance_country_id=:t and cc.id in (:ids)
            order by e.captured_at, e.id
            """, ids);
        for (Object[] x : ClientSql.rows(em.createNativeQuery("""
            select cc.id, pt.id, cl.id, po.id, po.name, c.title, coalesce(cc.executed_at, cc.confirmed_at), cc.result, cc.comment,
                   cc.employee_id, e.full_name, """ + PLACE + ", c.code " + """
            from consignment_compliance cc
            join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
            join point pt on pt.id=c.point_id and pt.instance_country_id=c.instance_country_id
            """ + ClientSql.POINT_CLIENT + COMPANY + """
            left join operational_assignment a on a.id=cc.assignment_id and a.instance_country_id=cc.instance_country_id
            left join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
            left join post po on po.id=coalesce(c.post_id, sh.post_id) and po.instance_country_id=cc.instance_country_id
            left join employee_operational_snapshot e on e.employee_id=cc.employee_id and e.instance_country_id=cc.instance_country_id
            where cc.instance_country_id=:t and cc.id in (:ids)
            """).setParameter("t", r.tenant()).setParameter("ids", ids))) {
            UUID id = Rows.uuid(x[0]);
            String result = Rows.str(x[7]), comment = Rows.text(x[8]);
            String compliance = "NO_CUMPLIDA".equals(result) ? "MISSED" : "COMPLIED";
            String observation = "CON_NOVEDAD".equals(result) ? "Con novedad" + (comment == null ? "." : ": " + comment)
                : "NO_CUMPLIDA".equals(result) ? (comment == null ? "Consigna no cumplida." : comment) : null;
            Instant at = Rows.instant(x[6]);
            out.put(id, new Order("CONSIGNMENT:" + id, "CONSIGNMENT", Rows.uuid(x[1]), Rows.uuid(x[2]), Rows.uuid(x[3]), Rows.str(x[4]),
                Rows.str(x[5]), at, null, at, compliance, observation,
                ClientSql.person(Rows.uuid(x[9]), Rows.text(x[10]), "Agente de seguridad"), NO_CHECKPOINTS, PLAN,
                evidence.getOrDefault(id, List.of()),
                Rows.text(x[15]), Rows.text(x[11]), Rows.text(x[12]), Rows.text(x[13]), Rows.text(x[14]), null, null, null));
        }
        return out;
    }
}
