package com.cajamarca.sgi.comando.console;

import com.cajamarca.sgi.comando.assignments.AssignmentHistory;
import com.cajamarca.sgi.comando.assignments.AssignmentHistory.Move;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.communication.CommunicationConfig;
import com.cajamarca.sgi.comando.communication.CommunicationMessage;
import com.cajamarca.sgi.comando.communication.CommunicationSender;
import com.cajamarca.sgi.comando.communication.CommunicationService;
import com.cajamarca.sgi.comando.operation.ConsoleStateFilter;
import com.cajamarca.sgi.comando.operation.NonComplianceResource;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * COM-03 · Caso de la Consola: mensajes pregrabados al agente y trazabilidad cronológica.
 * <ul>
 *   <li>{@code POST /{caseId}/messages}: envía un mensaje bidireccional de Comunicación al agente del caso y deja
 *       constancia en {@code console_case_message}. Mismos roles y alcance que Comunicación; no reenvía el mismo texto
 *       al mismo caso dentro de {@link #DUPLICATE_WINDOW_MINUTES} minutos.</li>
 *   <li>{@code GET /{caseId}/timeline}: cada cambio de estado con fecha y hora, quién (si aplica), qué hizo (si aplica) y
 *       si fue automático, del agente o manual. Se arma con lo que ya guarda cada fuente (ejecución, VISINT, decisión de
 *       Monitoreo, incidente, sanción y su historial, mensajes), así que sirve también para casos anteriores.</li>
 * </ul>
 */
@Path("/api/console/cases")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","MONITOR"})
public class ConsoleCaseResource {
    static final int DUPLICATE_WINDOW_MINUTES = 10;
    /** Origen del evento: lo hizo el sistema, el agente desde la app o un usuario de Comando. */
    public static final String AUTOMATIC = "AUTOMATIC", AGENT = "AGENT", MANUAL = "MANUAL";

    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject CommunicationSender sender;
    @Inject CommunicationConfig config;
    @Inject CommunicationService communication;
    @Inject CountryZone countryZone;

    public record MessageRequest(UUID clientRequestId, UUID employeeId, UUID companyId, String phraseKind, String text) {}
    public record MessageResult(UUID messageId, Instant sentAt, String deliveryStatus) {}
    /**
     * reasonCode y validationType: solo en el resultado de VISINT, para que la pantalla explique el código en palabras. fault: solo en
     * el relevo de un turno con faltas de más de un agente, de quién es la falta a la que se refiere el paso (cada una se resuelve aparte).
     */
    public record Event(Instant at, String state, String actor, String actorRole, String action, String detail, String origin,
                        String reasonCode, String validationType, String fault) {
        public Event(Instant at, String state, String actor, String actorRole, String action, String detail, String origin, String reasonCode, String validationType) {
            this(at, state, actor, actorRole, action, detail, origin, reasonCode, validationType, null);
        }
        Event of(String agent) { return new Event(at, state, actor, actorRole, action, detail, origin, reasonCode, validationType, agent); }
        public Event(Instant at, String state, String actor, String actorRole, String action, String detail, String origin) {
            this(at, state, actor, actorRole, action, detail, origin, null, null);
        }
    }

    @POST @Path("/{caseId}/messages") @Transactional
    public MessageResult send(@PathParam("caseId") String caseId, MessageRequest body) {
        if (!config.enabled()) throw new NotFoundException("Comunicación no está habilitada");
        String id = caseId(caseId);
        if (body == null || body.clientRequestId() == null) throw new BadRequestException("clientRequestId es obligatorio");
        if (body.employeeId() == null) throw new BadRequestException("El caso no tiene un agente al que escribir.");
        if (body.companyId() == null) throw new BadRequestException("El caso no tiene compañía.");
        String kind = body.phraseKind() == null || body.phraseKind().isBlank() ? null : body.phraseKind().trim();
        if (kind != null && !ConsoleQuickPhraseResource.AGENT_KINDS.contains(kind)) throw new BadRequestException("Tipo de mensaje no válido.");
        String text = body.text() == null ? "" : body.text().strip();
        if (text.isEmpty()) throw new BadRequestException("Elija el mensaje a enviar.");
        if (text.length() > 1000) throw new BadRequestException("El mensaje admite hasta 1000 caracteres.");
        scope.requireCompanyForCompanyRoles(body.companyId());
        UUID t = tenant.instanceCountryId();

        // Reintento del mismo envío (misma clientRequestId): devuelve lo ya registrado, sin un segundo mensaje.
        List<?> again = em.createNativeQuery("""
            select cm.communication_message_id, cm.sent_at, m.delivery_status from console_case_message cm
              join communication_message m on m.id=cm.communication_message_id
             where cm.instance_country_id=:t and cm.case_id=:c and m.client_request_id=:r""")
            .setParameter("t", t).setParameter("c", id).setParameter("r", body.clientRequestId()).getResultList();
        if (!again.isEmpty()) return result((Object[]) again.getFirst());
        Number recent = (Number) em.createNativeQuery("""
            select count(*) from console_case_message where instance_country_id=:t and case_id=:c and employee_id=:e
               and lower(text)=lower(:text) and sent_at>:since""")
            .setParameter("t", t).setParameter("c", id).setParameter("e", body.employeeId()).setParameter("text", text)
            .setParameter("since", Instant.now().minus(DUPLICATE_WINDOW_MINUTES, ChronoUnit.MINUTES)).getSingleResult();
        if (recent.longValue() > 0)
            throw new WebApplicationException(jakarta.ws.rs.core.Response.status(409).type(MediaType.APPLICATION_JSON).entity(Map.of(
                "code", "DUPLICATE_MESSAGE",
                "message", "Este mensaje ya se envió al agente hace menos de " + DUPLICATE_WINDOW_MINUTES + " minutos.")).build());

        CommunicationSender.Sender who = sender.current();
        CommunicationService.SendResult sent = communication.send(t, who, new CommunicationService.SendRequest(body.clientRequestId(),
            body.companyId(), CommunicationMessage.TARGET_AGENTS, null, List.of(body.employeeId()), CommunicationMessage.TWO_WAY, text,
            List.of(), false, false, false), body.clientRequestId().toString());
        Instant now = Instant.now();
        em.createNativeQuery("""
            insert into console_case_message(id, instance_country_id, case_id, communication_message_id, employee_id, phrase_kind,
                                             text, sent_by, sent_by_role, sent_at)
            values(:id, :t, :c, :m, :e, :k, :text, :by, :role, :at)""")
            .setParameter("id", UUID.randomUUID()).setParameter("t", t).setParameter("c", id).setParameter("m", sent.messageId())
            .setParameter("e", body.employeeId()).setParameter("k", kind).setParameter("text", text)
            .setParameter("by", who.username()).setParameter("role", who.role()).setParameter("at", now).executeUpdate();
        CommunicationMessage m = CommunicationMessage.findById(sent.messageId());
        return new MessageResult(sent.messageId(), now, m == null ? null : m.deliveryStatus);
    }

    @GET @Path("/{caseId}/timeline") @Transactional
    public List<Event> timeline(@PathParam("caseId") String caseId) {
        String id = timelineCaseId(caseId);
        UUID t = tenant.instanceCountryId();
        List<Event> out = new ArrayList<>();
        UUID relief = reliefAssignment(id);
        if (relief != null) {
            // Un relevo es un solo caso (mismo código REV-…) aunque cambie de fuente (Tardío, En curso, Incumplimiento o Efectuado) o de
            // agente: su Historial reúne lo que pasó en el turno. Con más de un agente, cada incidente y mensaje dice de quién es.
            boolean several = relief(t, id, relief, out);
            incidents(t, "RELEVO:" + relief, true, several, out);
            messages(t, reliefCaseIds(relief), "noncompliance:RELEVO:" + relief + ":%", several, out);
        } else {
            // Un caso VISINT puede reunir varias revisiones: los mensajes enviados desde cualquiera de ellas son del mismo caso.
            List<String> caseIds = List.of(id);
            if (id.startsWith("visint:")) caseIds = visint(t, uuid(id.substring("visint:".length())), out).stream().map(r -> "visint:" + r).toList();
            boolean late = id.startsWith("visint:") && lateRelief(t, uuid(id.substring("visint:".length())), caseIds, out);
            if (late) caseIds = List.of();
            else if (id.startsWith("panic:")) panic(t, uuid(id.substring("panic:".length())), out);
            else if (id.startsWith("noncompliance:")) {
                String key = id.substring("noncompliance:".length());
                nonCompliance(t, key, out);
                incidents(t, key, false, false, out);
            }
            if (!caseIds.isEmpty()) messages(t, caseIds, out);
        }
        out.sort(Comparator.comparing(Event::at, Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    /**
     * El relevo observado por VISINT que además se registró tarde es un solo caso: su Historial suma a la evaluación y la decisión de las
     * fotos las etapas del relevo, sus cambios de agente, los incidentes del turno y los mensajes enviados desde cualquiera de sus códigos.
     * false si la excepción no es de un relevo tardío.
     */
    @SuppressWarnings("unchecked")
    private boolean lateRelief(UUID t, UUID reviewId, List<String> caseIds, List<Event> out) {
        List<Object[]> rows = em.createNativeQuery("select x.assignment_id, x.employee_id, p.company_id from visual_review r"
                + " join task_execution x on x.id=r.task_execution_id and x.instance_country_id=r.instance_country_id"
                + " join point p on p.id=x.point_id and p.instance_country_id=x.instance_country_id"
                + " where r.instance_country_id=:t and r.id=:r and x.group_id is not null and x.assignment_id is not null and x.execution_type like 'RELIEF%'")
            .setParameter("t", t).setParameter("r", reviewId).getResultList();
        if (rows.isEmpty() || rows.getFirst()[2] == null) return false;
        Object[] row = rows.getFirst();
        UUID assignment = nullableUuid(row[0]), employee = nullableUuid(row[1]);
        NonComplianceResource.LateRelief late = NonComplianceResource.lateReliefs(em, t, Set.of(nullableUuid(row[2])), "", List.of(assignment)).stream()
            .filter(l -> employee != null && employee.equals(l.employeeId())).findFirst().orElse(null);
        if (late == null) return false;
        List<Event> steps = new ArrayList<>();
        boolean several = relief(t, "noncompliance:" + late.caseId(), assignment, steps);
        // El envío ya lo cuenta la parte de VISINT, con lo que escribió el agente.
        steps.removeIf(e -> AGENT.equals(e.origin()) && e.state() != null && e.state().startsWith("Efectuado"));
        incidents(t, "RELEVO:" + assignment, true, several, steps);
        // Con más de un agente cada paso dice de quién es: la evaluación y la decisión de las fotos son del que envió el relevo.
        if (several) { String name = agentName(t, employee); out.replaceAll(e -> e.of(name)); }
        // El incidente que nació de los dos motivos ya está por el lado de VISINT: mismo momento y misma acción, con su código.
        Set<String> told = new HashSet<>();
        for (Event e : out) told.add(e.at() + "|" + e.state() + "|" + e.action());
        for (Event e : steps) if (!told.contains(e.at() + "|" + e.state() + "|" + e.action())) out.add(e);
        List<String> ids = new ArrayList<>(caseIds);
        ids.addAll(reliefCaseIds(assignment));
        messages(t, ids, "noncompliance:RELEVO:" + assignment + ":%", several, out);
        return true;
    }

    /** Casos de relevo: el incumplimiento y las ejecuciones (preventivo, en curso, registrado) llevan el id de la asignación. */
    static final Pattern RELIEF_CASE = Pattern.compile("^(?:noncompliance:RELEVO|execution:(?:PRE|RIN|REL)):([0-9a-fA-F-]{36})(:[0-9a-fA-F-]{36})?$");
    static UUID reliefAssignment(String caseId) {
        Matcher m = RELIEF_CASE.matcher(caseId);
        return m.matches() ? uuid(m.group(1)) : null;
    }
    /** Ids con los que la Consola pudo guardar mensajes de ese relevo, según el estado en que estaba al enviarlos. */
    static List<String> reliefCaseIds(UUID assignmentId) {
        return List.of("noncompliance:RELEVO:" + assignmentId, "execution:PRE:" + assignmentId,
            "execution:RIN:" + assignmentId, "execution:REL:" + assignmentId);
    }

    /** Minutos antes del inicio del turno en que se abre el relevo («Pendiente» desde T−59). */
    public static final int RELIEF_OPENS_MINUTES = 59;

    // ---- Relevo: cada tramo de la línea de tiempo que ya llegó, y lo que hizo el agente ----
    /** Devuelve si en el turno hubo más de un agente con pasos propios (el anterior, ya gestionado, y el que lo tiene hoy). */
    private boolean relief(UUID t, String caseId, UUID assignmentId, List<Event> out) {
        List<Object[]> r = reliefRows(em, t, List.of(assignmentId));
        if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
        Object[] row = r.getFirst();
        UUID current = nullableUuid(row[8]), executor = row[10] == null ? current : nullableUuid(row[10]);
        Instant now = Instant.now(), start = instant(row[1]), since = instant(row[3]);
        int grace = NonComplianceResource.lateCoverageGraceMinutes(em, t);
        List<Move> moves = AssignmentHistory.moves(em, t, assignmentId);
        Set<Move> told = new HashSet<>();
        // El caso del incumplimiento reúne a los agentes anteriores cuya falta ya se gestionó. La ejecución (Consignas) es solo de quien la hizo.
        boolean execution = !caseId.startsWith("noncompliance:");
        List<UUID> previous = execution || since == null || !since.isAfter(start) ? List.of() : previousAgents(t, assignmentId, current);
        Set<Event> earlier = new LinkedHashSet<>();
        for (UUID agent : previous) {
            String name = agentName(t, agent);
            List<Tenure> tenures = tenures(moves, agent, start, since);
            for (Tenure x : tenures) {
                Object[] seen = forAgent(row, agent, name);
                if (x.arrival() != null) seen[3] = x.arrival().at();
                AssignedBy by = x.arrival() == null || x.arrival().by() == null ? null : new AssignedBy(x.arrival().by(), false, x.arrival().replaced() ? x.arrival() : null);
                if (by != null && by.arrival() != null) told.add(x.arrival());
                stagesOf(seen, by, now, grace, countryZone.zone()).stream()
                    .filter(e -> AGENT.equals(e.origin()) ? tenures.size() == 1 || x.includes(e.at()) : e.at().isBefore(x.left()))
                    .map(e -> e.of(name)).forEach(earlier::add);
            }
        }
        out.addAll(earlier);
        // La ejecución es de quien envió el relevo; el incumplimiento, de quien tiene el turno.
        UUID agent = execution ? null : current;
        if (current != null || previous.isEmpty()) {
            AssignedBy by = assignedBy(t, assignmentId, arrivalOf(moves, current));
            List<Event> stages = stagesOf(forAgent(row, agent, null), by, now, grace, countryZone.zone());
            for (Event e : stages) {
                // El inicio y el envío son de quien los hizo, aunque después el turno haya pasado a otro.
                UUID author = !AGENT.equals(e.origin()) ? null : nullableUuid("En curso".equals(e.state()) ? row[9] : row[10]);
                Event step = author == null || author.equals(current) ? e
                    : new Event(e.at(), e.state(), agentName(t, author), e.actorRole(), e.action(), e.detail(), e.origin());
                out.add(previous.isEmpty() ? step : step.of(blankToNull(str(row[6]))));
            }
            // La llegada del agente vigente ya la cuenta su tramo «Asignó a …», si le tocó con el relevo abierto.
            if (by != null && by.arrival() != null && stages.stream().anyMatch(e -> MANUAL.equals(e.origin()) && e.at().equals(since))) told.add(by.arrival());
        }
        Set<UUID> subjects = new HashSet<>(previous);
        subjects.add(agent == null ? executor : agent);
        // El inicio o el envío de alguien que ya no tiene el turno ni un incidente también es parte del caso.
        if (!execution) for (UUID other : new LinkedHashSet<>(Arrays.asList(nullableUuid(row[9]), nullableUuid(row[10])))) {
            if (other == null || current == null || !subjects.add(other)) continue;
            String name = agentName(t, other);
            stagesOf(forAgent(row, other, name), null, now, grace, countryZone.zone()).stream().filter(e -> AGENT.equals(e.origin()))
                .map(e -> previous.isEmpty() ? e : e.of(name)).forEach(out::add);
        }
        out.addAll(changeEvents(moves, subjects, told));
        return !previous.isEmpty();
    }

    /** Tiempo que un agente tuvo el turno ya empezado: desde {@code arrival} (null: ya lo tenía al empezar) hasta {@code left}. */
    private record Tenure(Move arrival, Instant left) {
        boolean includes(Instant at) { return at.isBefore(left) && (arrival == null || !at.isBefore(arrival.at())); }
    }
    /** {@code until}: la hora en que quedó asignado el que lo tiene hoy, por si el cambio no dejó registro. */
    private static List<Tenure> tenures(List<Move> moves, UUID agent, Instant start, Instant until) {
        List<Move> during = moves.stream().filter(m -> m.at().isAfter(start) && (agent.equals(m.from()) || agent.equals(m.to()))).toList();
        List<Tenure> out = new ArrayList<>();
        Move arrival = null;
        boolean has = during.isEmpty() || !agent.equals(during.getFirst().to()) || agent.equals(during.getFirst().from());
        for (Move m : during) {
            if (has && agent.equals(m.from())) { out.add(new Tenure(arrival, m.at())); has = false; }
            if (agent.equals(m.to())) { arrival = m; has = true; }
        }
        if (has) out.add(new Tenure(arrival, until));
        return out;
    }

    private String agentName(UUID t, UUID employeeId) {
        List<?> names = em.createNativeQuery("select coalesce(e.full_name,'') from employee_operational_snapshot e where e.instance_country_id=:t and e.employee_id=:e")
            .setParameter("t", t).setParameter("e", employeeId).getResultList();
        return names.isEmpty() ? null : blankToNull(str(names.getFirst()));
    }

    /**
     * La persona que dejó al agente en el turno: la que lo asignó o, si la programación se publicó después de esa asignación, la que
     * la publicó ({@code published}). {@code arrival}: el cambio de agente que hizo con esa asignación, o null si no reemplazó a nadie.
     */
    public record AssignedBy(String user, boolean published, Move arrival) {}

    /** Con la misma hora que {@link NonComplianceResource#ASSIGNED_SINCE}: la última entre la asignación y la primera publicación. */
    private AssignedBy assignedBy(UUID t, UUID assignmentId, Move arrival) {
        List<?> rows = em.createNativeQuery("select " + AssignmentHistory.personName("x.username") + ", x.published from (" + """
              select case when p.published_at>g.at then p.published_by when a.actual_assigned_at is not null then a.actual_assigned_by_username
                          else a.assigned_by_username end username, coalesce(p.published_at>g.at, false) published
                from operational_assignment a
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                cross join lateral (select coalesce(a.actual_assigned_at, a.assigned_at, sh.starts_at) at) g
                left join lateral (select pub.published_at, pub.published_by from assignment_publication pub
                                    where pub.instance_country_id=a.instance_country_id and pub.assignment_plan_id=a.assignment_plan_id
                                    order by pub.published_at limit 1) p on true
               where a.instance_country_id=:t and a.id=:a) x""")
            .setParameter("t", t).setParameter("a", assignmentId).getResultList();
        Object[] r = rows.isEmpty() ? new Object[2] : (Object[]) rows.getFirst();
        String user = blankToNull(str(r[0]));
        boolean published = Boolean.TRUE.equals(r[1]);
        return user == null ? null : new AssignedBy(user, published, published ? null : arrival);
    }

    /** El cambio con el que llegó el agente vigente; null si su última asignación no fue un cambio (p. ej. se le volvió a asignar el mismo turno). */
    static Move arrivalOf(List<Move> moves, UUID current) {
        Move last = moves.isEmpty() ? null : moves.getLast();
        return last != null && last.replaced() && last.to().equals(current) ? last : null;
    }

    static List<Event> changeEvents(List<Move> moves, UUID subject, Move told) {
        return changeEvents(moves, subject == null ? Set.of() : Set.of(subject), told == null ? Set.of() : Set.of(told));
    }
    /** Pasos «Cambio de agente» del caso de {@code subjects}: hasta el último en que uno recibió o dejó el turno, sin los que ya se contaron ({@code told}). */
    static List<Event> changeEvents(List<Move> moves, Set<UUID> subjects, Set<Move> told) {
        List<Move> changes = moves.stream().filter(Move::replaced).toList();
        int last = -1;
        for (int i = 0; i < changes.size(); i++) if (subjects.contains(changes.get(i).from()) || subjects.contains(changes.get(i).to())) last = i;
        return changes.subList(0, last + 1).stream().filter(c -> !told.contains(c))
            .map(c -> new Event(c.at(), "Cambio de agente", c.by() == null ? "SGI" : c.by(), null, "Asignó " + toAgent(c.toName()),
                before(c) + ".", c.by() == null ? AUTOMATIC : MANUAL)).toList();
    }

    /** «Antes el turno estaba asignado a X» y, si fue otra persona, quién lo retiró del turno y quién publicó el cambio. */
    private static String before(Move c) {
        return "Antes el turno estaba asignado " + toAgent(c.fromName()) + (c.releasedBy() == null || c.releasedBy().equals(c.by()) ? "" : " · Lo retiró del turno " + c.releasedBy())
            + (c.publishedBy() == null ? "" : " · Cambio publicado por " + c.publishedBy());
    }

    private static String toAgent(String name) { return name == null ? "a un agente sin nombre registrado" : "a " + name; }

    /** Agentes notificados en los incidentes ya emitidos del turno, en orden, sin el que lo tiene hoy: su falta ya está gestionada. */
    @SuppressWarnings("unchecked")
    private List<UUID> previousAgents(UUID t, UUID assignmentId, UUID current) {
        String first = "RELEVO:" + assignmentId;
        List<Object[]> rows = em.createNativeQuery("select cast(i.payload_json as jsonb)->>'nonComplianceId', cast(" + NonComplianceResource.INCIDENT_AGENTS + " as text)"
                + " from incident_notification i where i.instance_country_id=:t and i.status<>'DRAFT' and i.payload_json like '%\"nonComplianceId\"%'"
                + " and (cast(i.payload_json as jsonb)->>'nonComplianceId'=:nc or cast(i.payload_json as jsonb)->>'nonComplianceId' like :nc||':%') order by i.created_at, 1")
            .setParameter("t", t).setParameter("nc", first).getResultList();
        Set<UUID> out = new LinkedHashSet<>();
        for (Object[] r : rows) {
            List<UUID> agents = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}").matcher(str(r[1])).results().map(m -> UUID.fromString(m.group())).toList();
            // El del agente actual, o su propio caso aunque en el formulario pusieran a otro (como NonComplianceResource.CASE_OF_CURRENT_AGENT).
            if (agents.isEmpty() || agents.contains(current) || str(r[0]).equals(first + ":" + current)) continue;
            out.add(str(r[0]).equals(first) ? agents.getFirst() : UUID.fromString(str(r[0]).substring(first.length() + 1)));
        }
        return List.copyOf(out);
    }

    /**
     * El relevo visto desde un agente: si ya no tiene el turno, sin la hora de asignación del nuevo; y nunca con el inicio o el
     * envío que hizo otro. Sin agente ({@code null}) queda igual.
     */
    static Object[] forAgent(Object[] row, UUID agent, String name) {
        if (agent == null) return row;
        Object[] a = row.clone();
        if (!agent.equals(nullableUuid(a[8]))) { a[3] = null; a[6] = name; }
        if (!agent.equals(nullableUuid(a[9]))) a[4] = null;
        if (!agent.equals(nullableUuid(a[10]))) { a[5] = null; a[7] = null; }
        return a;
    }
    private static UUID nullableUuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }

    /** Por asignación: id, inicio y fin del turno, hora de asignación, inicio y envío del relevo, nombre del agente y activos dañados o no encontrados. */
    @SuppressWarnings("unchecked")
    private static List<Object[]> reliefRows(EntityManager em, UUID t, Collection<UUID> ids) {
        return em.createNativeQuery("""
            select a.id, sh.starts_at, sh.ends_at, %s,
                   (select min(st.started_at) from operator_relief_start st
                     where st.instance_country_id=a.instance_country_id and st.assignment_id=a.id),
                   (select min(coalesce(rv.executed_at, s.received_at)) from operator_relief_submission s
                      left join relief_event rv on rv.id=s.id and rv.instance_country_id=s.instance_country_id
                     where s.instance_country_id=a.instance_country_id and s.assignment_id=a.id),
                   e.full_name,
                   (select %s from operator_relief_submission s
                     where s.instance_country_id=a.instance_country_id and s.assignment_id=a.id order by s.received_at limit 1),
                   coalesce(a.actual_employee_id, a.employee_id),
                   (select st.employee_id from operator_relief_start st
                     where st.instance_country_id=a.instance_country_id and st.assignment_id=a.id order by st.started_at limit 1),
                   (select s.employee_id from operator_relief_submission s
                     where s.instance_country_id=a.instance_country_id and s.assignment_id=a.id order by s.received_at limit 1)
              from operational_assignment a
              join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
              left join employee_operational_snapshot e on e.employee_id=coalesce(a.actual_employee_id, a.employee_id)
                                                       and e.instance_country_id=a.instance_country_id
             where a.instance_country_id=:t and a.id in (:ids)""".formatted(NonComplianceResource.ASSIGNED_SINCE, ConsoleStateFilter.inventoryNote("s.instance_country_id", "s.id")))
            .setParameter("t", t).setParameter("ids", ids).getResultList();
    }

    private static List<Event> stagesOf(Object[] a, AssignedBy by, Instant now, int grace, ZoneId zone) {
        return withInventory(reliefStages(instant(a[1]), instant(a[2]), instant(a[3]), by, instant(a[4]), instant(a[5]), blankToNull(str(a[6])), now, grace, zone),
            instant(a[5]), blankToNull(str(a[7])));
    }

    /**
     * El envío del relevo con activos dañados o no encontrados ({@code inventory}, null si no los hay) queda «Efectuado (con obs)»
     * y dice cuáles, después del aviso de envío tardío si también llegó tarde.
     */
    static List<Event> withInventory(List<Event> stages, Instant sentAt, String inventory) {
        if (inventory == null || sentAt == null) return stages;
        return stages.stream().map(e -> !AGENT.equals(e.origin()) || !sentAt.equals(e.at()) || "En curso".equals(e.state()) ? e
            : new Event(e.at(), ConsoleStateFilter.EFFECTED_WITH_OBS, e.actor(), e.actorRole(), e.action(),
                e.detail() == null ? inventory : e.detail() + " · " + inventory, e.origin())).toList();
    }

    /**
     * Inicio del caso de relevo (su primer paso del Historial, sin contar «Cambio de agente»), su último cambio que ya ocurrió y el
     * motivo de «(con obs)» de su envío (el detalle de ese paso), o null si no la lleva.
     */
    public record ReliefTimes(Instant openedAt, Instant changedAt, String observationReason) {}

    /**
     * «Creado» y «Actualizado» de cada relevo en la bandeja, con las mismas reglas que su Historial: así la fila y el detalle
     * no se contradicen, esté el relevo pendiente, en curso, como incumplimiento o ya registrado.
     */
    public static Map<UUID, ReliefTimes> reliefTimes(EntityManager em, UUID t, Collection<UUID> assignmentIds, Instant now, ZoneId zone) {
        if (assignmentIds.isEmpty()) return Map.of();
        int grace = NonComplianceResource.lateCoverageGraceMinutes(em, t);
        Map<UUID, ReliefTimes> out = new HashMap<>();
        for (Object[] a : reliefRows(em, t, assignmentIds)) {
            ReliefTimes x = timesOf(a, null, now, grace, zone);
            if (x != null) out.put(nullableUuid(a[0]), x);
        }
        return out;
    }

    /** Igual, para cada incumplimiento de relevo (por su id) y desde su agente: un turno reasignado puede tener un caso por agente. */
    public static Map<String, ReliefTimes> reliefTimesByAgent(EntityManager em, UUID t, List<NonComplianceResource.Row> cases, Instant now, ZoneId zone) {
        if (cases.isEmpty()) return Map.of();
        int grace = NonComplianceResource.lateCoverageGraceMinutes(em, t);
        Map<UUID, Object[]> reliefs = new HashMap<>();
        for (Object[] a : reliefRows(em, t, cases.stream().map(NonComplianceResource.Row::assignmentId).distinct().toList())) reliefs.put(nullableUuid(a[0]), a);
        Map<String, ReliefTimes> out = new HashMap<>();
        for (NonComplianceResource.Row c : cases) {
            Object[] a = reliefs.get(c.assignmentId());
            if (a == null) continue;
            Object[] seen = forAgent(a, c.employeeId(), c.employeeName());
            Instant left = leftAt(a, c.employeeId());
            // El que llegó con el turno empezado y ya lo dejó: sus tramos corren desde que llegó, como en el Historial.
            if (left != null) AssignmentHistory.moves(em, t, c.assignmentId()).stream().filter(m -> c.employeeId().equals(m.to()) && m.at().isAfter(instant(a[1])))
                .reduce((p, q) -> q).ifPresent(m -> seen[3] = m.at());
            ReliefTimes x = timesOf(seen, left, now, grace, zone);
            if (x == null) continue;
            // La fila es del turno: si antes hubo otro agente ya gestionado, el caso empezó con él.
            if (!c.previous().isEmpty() && c.employeeId() != null) {
                Object[] whole = forAgent(a, c.employeeId(), null);
                whole[3] = null;
                ReliefTimes opened = timesOf(whole, null, now, grace, zone);
                if (opened != null && opened.openedAt().isBefore(x.openedAt())) x = new ReliefTimes(opened.openedAt(), x.changedAt(), x.observationReason());
            }
            out.put(c.id(), x);
        }
        return out;
    }

    /** Hora en que el agente dejó el turno porque pasó a otro ya empezado; null si aún lo tiene. Desde ahí sus tramos no corren, como en el Historial. */
    private static Instant leftAt(Object[] a, UUID agent) {
        Instant since = instant(a[3]);
        return agent == null || agent.equals(nullableUuid(a[8])) || since == null || !since.isAfter(instant(a[1])) ? null : since;
    }
    private static ReliefTimes timesOf(Object[] a, Instant left, Instant now, int grace, ZoneId zone) {
        List<Event> stages = new ArrayList<>(stagesOf(a, null, now, grace, zone));
        if (left != null) stages.removeIf(e -> !AGENT.equals(e.origin()) && !e.at().isBefore(left));
        if (stages.isEmpty()) return null;
        stages.sort(Comparator.comparing(Event::at));
        return new ReliefTimes(stages.getFirst().at(), stages.getLast().at(),
            stages.stream().filter(e -> ConsoleStateFilter.EFFECTED_WITH_OBS.equals(e.state())).map(Event::detail).findFirst().orElse(null));
    }

    /**
     * Línea de tiempo del relevo (T = inicio del turno), con las mismas reglas que la bandeja: «Pendiente» desde T−59,
     * «Tardío» desde T−10, incumplimiento desde T («Relevo no registrado»), «No efectuado» desde T+120 («Puesto sin cobertura»)
     * y al cerrar el turno («Cerró sin relevo»). Con cobertura tardía (asignado después de T) solo cuenta tras la tolerancia y
     * queda «Asignación tardía». Solo aparecen los tramos que ya llegaron ({@code now}) y que ocurrieron antes de que el agente
     * enviara el relevo; el envío queda «Efectuado», o «Efectuado (con obs)» con «Relevo Ejecutado Tardío (+Xm)» si pasó de T−10
     * (con asignación tardía, X se cuenta desde el fin de su tolerancia). Un envío exactamente en T+120 todavía es tardío.
     * El tramo en que el agente quedó asignado es de la persona que lo hizo ({@code by}); sin ella, del sistema.
     */
    public static List<Event> reliefStages(Instant start, Instant end, Instant assignedSince, AssignedBy by, Instant startedAt, Instant sentAt, String agent,
                                    Instant now, int graceMinutes, ZoneId zone) {
        List<Event> out = new ArrayList<>();
        Instant opens = start.minus(RELIEF_OPENS_MINUTES, ChronoUnit.MINUTES);
        Instant onTimeUntil = start.minus(NonComplianceResource.RELIEF_LATE_FROM_MINUTES, ChronoUnit.MINUTES);
        boolean lateCoverage = assignedSince != null && assignedSince.isAfter(start);
        Instant graceEnd = lateCoverage ? assignedSince.plus(graceMinutes, ChronoUnit.MINUTES) : null;
        String deadline = "El relevo debía registrarse hasta las " + clock(onTimeUntil, zone) + ", "
            + NonComplianceResource.RELIEF_LATE_FROM_MINUTES + " minutos antes del inicio del turno.";
        if (!lateCoverage) {
            // Asignado justo a la hora de inicio es lo que da ASSIGNED_SINCE cuando no conoce la hora (plan sin publicación
            // registrada): no corre los tramos previos. Solo una asignación antes del inicio los corre.
            Instant assigned = assignedSince != null && assignedSince.isBefore(start) ? assignedSince : null;
            Instant open = later(opens, assigned);
            if (open.isBefore(onTimeUntil)) {
                String must = "Debe registrarlo en la app del Operador hasta las " + clock(onTimeUntil, zone) + ", "
                    + NonComplianceResource.RELIEF_LATE_FROM_MINUTES + " minutos antes del inicio del turno.";
                if (open.equals(opens)) stage(out, open, now, sentAt, "Pendiente", "Se abrió el relevo del turno", must);
                else assigned(out, open, now, sentAt, "Pendiente", "al turno", must, agent, by);
            }
            Instant tardy = later(onTimeUntil, assigned);
            if (tardy.equals(onTimeUntil)) stage(out, tardy, now, sentAt, "Tardío", "Pasó la hora límite sin relevo registrado", deadline);
            else assigned(out, tardy, now, sentAt, "Tardío", "después de la hora límite del relevo", deadline, agent, by);
            stage(out, start, now, sentAt, "Tardío", "Empezó el turno sin relevo registrado",
                "Pasó a Incumplimientos: Relevo no registrado · Sigue sin registro.");
            Instant expired = start.plus(NonComplianceResource.RELIEF_LATE_UNTIL_MINUTES, ChronoUnit.MINUTES);
            if (expired.isBefore(end))
                stage(out, expired, now, sentAt, "No efectuado",
                    "Pasaron " + NonComplianceResource.RELIEF_LATE_UNTIL_MINUTES / 60 + " horas del inicio del turno sin relevo registrado",
                    "Relevo no realizado · Puesto sin cobertura.");
            stage(out, end, now, sentAt, "No efectuado", "Terminó el turno sin relevo registrado", "Relevo no realizado · Cerró sin relevo.");
        } else if (assignedSince.isBefore(end)) {
            assigned(out, assignedSince, now, sentAt, "Tardío", "a las " + clock(assignedSince, zone) + " con el turno en curso",
                "Tiene " + graceMinutes + " minutos de tolerancia para registrar el relevo.", agent, by);
            stage(out, graceEnd, now, sentAt, "Tardío", "Venció la tolerancia sin relevo registrado",
                "Pasó a Incumplimientos: Asignación tardía · Sigue sin registro.");
            if (end.isAfter(graceEnd))
                stage(out, end, now, sentAt, "Tardío", "Terminó el turno sin relevo registrado", "Cerró sin relevo.");
        }
        if (startedAt != null && !startedAt.isAfter(now) && (sentAt == null || !startedAt.isAfter(sentAt)))
            out.add(new Event(startedAt, "En curso", agent, "Agente", "Inició el relevo en la app del Operador", null, AGENT));
        if (sentAt != null) {
            boolean late = sentAt.isAfter(onTimeUntil) && (!lateCoverage || sentAt.isAfter(graceEnd));
            out.add(new Event(sentAt, late ? ConsoleStateFilter.EFFECTED_WITH_OBS : "Efectuado", agent, "Agente", "Registró el relevo en la app del Operador",
                // Con asignación tardía el retraso se cuenta desde el fin de su tolerancia, no desde T−10 (antes no podía estar tarde).
                late ? ConsoleStateFilter.LATE_RELIEF_NOTE_PREFIX + Duration.between(lateCoverage ? graceEnd : onTimeUntil, sentAt).toMinutes() + "m)" : null, AGENT));
        }
        return out;
    }

    /** Tramo en que el agente quedó asignado ({@code when}: cuándo): de la persona que lo hizo o, si no se conoce ({@code by} null), del sistema. */
    private static void assigned(List<Event> out, Instant at, Instant now, Instant sentAt, String state, String when, String detail, String agent, AssignedBy by) {
        if (by == null) { stage(out, at, now, sentAt, state, "Quedó asignado " + when, detail); return; }
        String who = agent == null ? "al agente" : "a " + agent;
        // El plazo va primero: es del agente nuevo, no del que tenía el turno antes.
        String told = by.arrival() == null ? detail : detail.replaceFirst("\\.$", "") + " · " + before(by.arrival()) + ".";
        stage(out, at, now, sentAt, state, by.user(), (by.published() ? "Publicó la programación que asigna " : "Asignó ") + who + " " + when, told, MANUAL);
    }

    /** Tramo automático: solo si ya llegó y si el agente aún no había enviado el relevo a esa hora. */
    private static void stage(List<Event> out, Instant at, Instant now, Instant sentAt, String state, String action, String detail) {
        stage(out, at, now, sentAt, state, "SGI", action, detail, AUTOMATIC);
    }
    private static void stage(List<Event> out, Instant at, Instant now, Instant sentAt, String state, String actor, String action, String detail, String origin) {
        if (at.isAfter(now) || sentAt != null && !at.isBefore(sentAt)) return;
        out.add(new Event(at, state, actor, null, action, detail, origin));
    }

    /** Hora como la muestran las fechas del Historial en pantalla (es-EC, 12 horas): «07:50 p. m.», sin cortes de línea. */
    static String clock(Instant at, ZoneId zone) {
        java.time.LocalTime t = java.time.LocalTime.ofInstant(at, zone);
        int h = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        // Espacios que no se cortan: la hora no se parte en dos líneas («07:50» / «p. m.»).
        return String.format("%02d:%02d\u00a0%s", h, t.getMinute(), t.getHour() < 12 ? "a.\u00a0m." : "p.\u00a0m.");
    }

    private static Instant later(Instant a, Instant b) { return b != null && b.isAfter(a) ? b : a; }

    // ---- Alarma de pánico o coacción: activación, tiempo sin atender, reconocimiento y cierre ----
    /** Minutos sin reconocer en que la alarma deja constancia de que nadie la atiende. */
    static final int[] PANIC_UNATTENDED_MINUTES = {5, 15, 30};

    @SuppressWarnings("unchecked")
    private void panic(UUID t, UUID id, List<Event> out) {
        List<Object[]> r = em.createNativeQuery("""
            select a.company_id, a.triggered_at, a.source_type, a.duress_outcome, coalesce(nullif(e.full_name,''), a.username),
                   a.acknowledged_at, %s, a.resolved_at, %s, a.resolution_note
              from operator_panic_alarm a
              left join employee_operational_snapshot e on e.employee_id=a.employee_id and e.instance_country_id=a.instance_country_id
             where a.instance_country_id=:t and a.id=:id""".formatted(userName("a.acknowledged_by"), userName("a.resolved_by")))
            .setParameter("t", t).setParameter("id", id).getResultList();
        if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
        Object[] a = r.getFirst();
        scope.requireCompanyForCompanyRoles((UUID) a[0]);
        out.addAll(panicStages(instant(a[1]), "DURESS".equals(a[2]), str(a[3]), str(a[4]), instant(a[5]), str(a[6]),
            instant(a[7]), str(a[8]), str(a[9]), Instant.now()));
    }

    /**
     * Línea de tiempo de la alarma: la activación del agente (y el resultado del desafío si es coacción), «Sin atender» a los
     * {@link #PANIC_UNATTENDED_MINUTES} minutos mientras nadie la reconoce, «En atención» al reconocerla y «Resuelta» al cerrarla,
     * con cuánto tardó cada paso desde la activación. Los avisos de espera solo aparecen si ya llegaron ({@code now}).
     */
    public static List<Event> panicStages(Instant triggered, boolean duress, String duressOutcome, String agent,
                                          Instant acknowledgedAt, String acknowledgedBy, Instant resolvedAt, String resolvedBy,
                                          String note, Instant now) {
        List<Event> out = new ArrayList<>();
        out.add(new Event(triggered, duress ? "Código de coacción activado" : "Botón de pánico activado", agent, "Agente",
            "Activó la alarma en la app del Operador",
            duress ? ("TIMEOUT".equals(duressOutcome) ? "No respondió el desafío dentro de 60 segundos." : "Respondió mal el desafío.") : null, AGENT));
        for (int m : PANIC_UNATTENDED_MINUTES) {
            Instant at = triggered.plus(m, ChronoUnit.MINUTES);
            if (at.isAfter(now) || acknowledgedAt != null && !at.isBefore(acknowledgedAt)) continue;
            out.add(new Event(at, "Sin atender", "SGI", null, "Pasaron " + m + " minutos sin que nadie reconozca la alarma",
                "Reconozca la alarma y contacte al agente o al puesto.", AUTOMATIC));
        }
        if (acknowledgedAt != null)
            out.add(new Event(acknowledgedAt, "En atención", acknowledgedBy, null, "Reconoció la alarma y comenzó la atención",
                "A los " + elapsed(triggered, acknowledgedAt) + " de activada.", MANUAL));
        if (resolvedAt != null)
            out.add(new Event(resolvedAt, "Resuelta", resolvedBy, null, "Cerró la alarma",
                (note == null || note.isBlank() ? "" : note.strip() + " · ") + "Atendida en " + elapsed(triggered, resolvedAt) + ".", MANUAL));
        return out;
    }

    /** «menos de 1 minuto», «12 min» o «1 h 5 min». */
    static String elapsed(Instant from, Instant to) {
        long minutes = Math.max(0, Duration.between(from, to).toMinutes());
        if (minutes < 1) return "menos de 1 minuto";
        return minutes < 60 ? minutes + " min" : minutes / 60 + " h" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " min");
    }

    /** Hito de una patrulla: cuándo lo marcó el agente, su nombre y si lo cumplió (false = lo reportó como no cumplido). */
    public record Checkpoint(Instant at, String name, boolean done) {}

    /** Nombres de hitos que se muestran como faltantes antes de resumir «y N más». */
    static final int MISSING_SHOWN = 6;

    /**
     * Patrulla incompleta: el inicio, cada hito marcado (o reportado como no cumplido) y el cierre con cuántos hitos marcó de
     * los esperados y cuáles faltaron.
     */
    public static List<Event> patrolStages(Instant started, Instant finished, Instant shiftEnd, String agent,
                                           List<Checkpoint> marks, int expected, List<String> missing) {
        List<Event> out = new ArrayList<>();
        out.add(new Event(started, "En curso", agent, "Agente", "Inició la patrulla en la app del Operador", null, AGENT));
        for (Checkpoint c : marks) {
            if (c.at() == null) continue;
            out.add(new Event(c.at(), "En curso", agent, "Agente", (c.done() ? "Marcó el " : "Reportó como no cumplido el ") + c.name(), null, AGENT));
        }
        String detail = null;
        if (expected > 0) {
            int done = Math.max(0, expected - missing.size());
            detail = "Marcó " + done + " de " + expected + " hitos";
            if (!missing.isEmpty()) {
                List<String> shown = missing.subList(0, Math.min(MISSING_SHOWN, missing.size()));
                detail += " · Faltaron: " + String.join(", ", shown)
                    + (missing.size() > shown.size() ? " y " + (missing.size() - shown.size()) + " más" : "");
            }
            detail += ".";
        }
        out.add(new Event(finished != null ? finished : shiftEnd, "Efectuado parcialmente", "SGI", null,
            finished != null ? "La ronda se cerró sin todos los hitos" : "Terminó el turno sin cerrar la ronda", detail, AUTOMATIC));
        return out;
    }

    /** Incidentes emitidos (o en borrador) desde el incumplimiento, con su sanción si la tiene. */
    @SuppressWarnings("unchecked")
    /** {@code all}: también los de los demás agentes del mismo turno («…:agente»); {@code named}: dice de quién es la falta. */
    private void incidents(UUID t, String nonComplianceId, boolean all, boolean named, List<Event> out) {
        List<Object[]> rows = em.createNativeQuery("""
            select i.id, i.code, i.created_at, %s, i.status,
                   (select e.full_name from employee_operational_snapshot e where e.instance_country_id=i.instance_country_id
                       and cast(e.employee_id as text)=coalesce(nullif(split_part(cast(i.payload_json as jsonb)->>'nonComplianceId',':',3),''),(%s)->>0)) from incident_notification i
             where i.instance_country_id=:t and i.payload_json like '%%"nonComplianceId"%%'
               and (cast(i.payload_json as jsonb)->>'nonComplianceId'=:nc or :all and cast(i.payload_json as jsonb)->>'nonComplianceId' like :nc||':%%')
             order by i.created_at""".formatted(userName("i.created_by"), NonComplianceResource.INCIDENT_AGENTS))
            .setParameter("t", t).setParameter("nc", nonComplianceId).setParameter("all", all).getResultList();
        for (Object[] i : rows) {
            boolean draft = "DRAFT".equals(i[4]);
            List<Event> steps = new ArrayList<>();
            steps.add(new Event(instant(i[2]), draft ? "Incidente en borrador" : "Incidente emitido", str(i[3]), null,
                (draft ? "Guardó el borrador del incidente " : "Emitió el incidente ") + nz(str(i[1])),
                named && blankToNull(str(i[5])) != null ? "Por la falta de " + i[5] + "." : null, MANUAL));
            sanctions(t, "INCIDENT", (UUID) i[0], steps);
            out.addAll(named ? steps.stream().map(e -> e.of(blankToNull(str(i[5])))).toList() : steps);
        }
    }

    /** Motivo de «(con obs)» de un relevo; null si no lo tiene o si {@code groupId} no es de un relevo (ronda, ingreso de Bitácora). */
    private String reliefReason(UUID t, UUID groupId) {
        if (groupId == null) return null;
        return str(em.createNativeQuery("select " + ConsoleStateFilter.reliefReason("cast(:t as uuid)", "cast(:g as uuid)"))
            .setParameter("t", t.toString()).setParameter("g", groupId.toString())
            .setParameter("lateCoverageGrace", NonComplianceResource.lateCoverageGraceMinutes(em, t)).getSingleResult());
    }

    // ---- VISINT: ejecución del agente → resultado de VISINT → decisión de Monitoreo → incidente → sanción ----
    @SuppressWarnings("unchecked")
    private List<String> visint(UUID t, UUID reviewId, List<Event> out) {
        List<Object[]> main = em.createNativeQuery("""
            select x.patrol_execution_id, x.group_id, r.standard_target_type, x.id, x.execution_type from visual_review r
              join task_execution x on x.id=r.task_execution_id and x.instance_country_id=r.instance_country_id
             where r.instance_country_id=:t and r.id=:r""").setParameter("t", t).setParameter("r", reviewId).getResultList();
        if (main.isEmpty()) throw new NotFoundException("Caso no encontrado");
        Object[] m = main.getFirst();
        // Revisiones que forman la excepción: los hitos de la ronda, los documentos del mismo ingreso de Bitácora, las fotos del mismo relevo o la propia.
        boolean relief = m[0] == null && m[1] != null && str(m[4]) != null && str(m[4]).startsWith("RELIEF_");
        String scopeSql = m[0] != null ? "x.patrol_execution_id=:g"
            : "LOGBOOK_FIELD".equals(m[2]) && m[1] != null ? "x.group_id=:g and r.standard_target_type='LOGBOOK_FIELD'"
            : relief ? "x.group_id=:g and x.execution_type like 'RELIEF%'" : "r.id=:g";
        Object group = m[0] != null ? m[0] : relief || "LOGBOOK_FIELD".equals(m[2]) && m[1] != null ? m[1] : reviewId;
        List<Object[]> rows = em.createNativeQuery("""
            select r.id, x.executed_at, coalesce(e.full_name, x.username), r.reviewed_at, r.status, r.findings,
                   r.monitor_decision, %s, r.monitor_role, r.monitor_at, r.monitor_comment, x.observation, r.reason_code, r.validation_type
              from visual_review r
              join task_execution x on x.id=r.task_execution_id and x.instance_country_id=r.instance_country_id
              left join employee_operational_snapshot e on e.employee_id=x.employee_id and e.instance_country_id=x.instance_country_id
             where r.instance_country_id=:t and %s and (r.validation_type is distinct from 'UNIFORM' or r.id=:main)
             order by x.executed_at""".formatted(userName("r.monitor_by"), scopeSql)).setParameter("t", t).setParameter("g", group).setParameter("main", reviewId).getResultList();
        boolean round = m[0] != null;
        Object[] first = rows.getFirst();
        String observation = rows.stream().map(r -> str(r[11])).filter(s -> s != null && !s.isBlank()).findFirst().orElse(null);
        // «(con obs)» si alguna foto no alcanzó el umbral de VISINT o, en un relevo, por su envío tardío o su inventario. Lo que
        // escribió el Agente se muestra sin cambiar el estado.
        String reason = reliefReason(t, (UUID) m[1]);
        boolean visintFailed = rows.stream().anyMatch(r -> "FAILED".equals(r[4]));
        out.add(new Event(instant(first[1]), reason == null && !visintFailed ? "Efectuado" : "Efectuado (con obs)", str(first[2]), "Agente",
            round ? "Registró la ronda en la app del Operador" : "Registró la ejecución en la app del Operador",
            reason == null ? observation : observation == null ? reason : reason + " · " + observation, AGENT));
        // VISINT: un evento con el último resultado (en una ronda, cuántos hitos no cumplen).
        Object[] lastReview = rows.stream().filter(r -> r[3] != null).max(Comparator.comparing(r -> instant(r[3]))).orElse(null);
        if (lastReview != null) {
            long failed = rows.stream().filter(r -> "FAILED".equals(r[4])).count();
            String state = failed > 0 ? "VISINT: Rechazado" : "PASSED".equals(lastReview[4]) ? "VISINT: Aprobado" : "VISINT: Sin resultado";
            boolean several = relief && failed > 1;
            Object[] reasoned = rows.stream().filter(r -> "FAILED".equals(r[4]) && r[12] != null).findFirst().orElse(lastReview);
            String detail = round ? failed + " de " + rows.size() + " hitos no cumplen el umbral."
                : several ? "Observó " + failed + " de " + rows.size() + " fotos del relevo: " + rows.stream().filter(r -> "FAILED".equals(r[4]))
                    .map(r -> reliefPhoto(str(r[13]))).distinct().collect(java.util.stream.Collectors.joining(", ")) + "."
                : str(relief && failed > 0 ? reasoned[5] : lastReview[5]);
            out.add(new Event(instant(lastReview[3]), state, "VISINT", null, "Evaluó la evidencia", detail, AUTOMATIC,
                !several && (failed > 0 || !"PASSED".equals(lastReview[4])) ? str(reasoned[12]) : null, several ? null : str(reasoned[13])));
        }
        // Monitoreo: la decisión (en una ronda, la última de sus hitos, con el conteo).
        Object[] decided = rows.stream().filter(r -> r[9] != null).max(Comparator.comparing(r -> instant(r[9]))).orElse(null);
        if (relief) {
            // Cada decisión con su autor: si una foto llegó después de la primera, se decidió aparte.
            Set<String> told = new HashSet<>();
            for (Object[] r : rows) if (r[9] != null && told.add(r[6] + "|" + instant(r[9]))) {
                boolean fails = "CONFIRMED".equals(r[6]);
                out.add(new Event(instant(r[9]), fails ? "Comando: Rechazado" : "Comando: Aprobado", str(r[7]), str(r[8]),
                    fails ? "Marcó «no cumple»" : "Marcó «sí cumple»", blankToNull(str(r[10])), MANUAL));
            }
        } else if (decided != null) {
            boolean anyConfirmed = rows.stream().anyMatch(r -> "CONFIRMED".equals(r[6]));
            String detail = round ? rows.stream().filter(r -> "CONFIRMED".equals(r[6])).count() + " hitos no cumplen. " + nz(str(decided[10]))
                : str(decided[10]);
            out.add(new Event(instant(decided[9]), anyConfirmed ? "Comando: Rechazado" : "Comando: Aprobado", str(decided[7]), str(decided[8]),
                anyConfirmed ? "Marcó «no cumple»" : "Marcó «sí cumple»", blankToNull(detail), MANUAL));
        }
        List<String> ids = rows.stream().map(r -> r[0].toString()).toList();
        List<Object[]> incidents = em.createNativeQuery("""
            select i.id, i.code, i.created_at, %s, i.status from incident_notification i
             where i.instance_country_id=:t and i.payload_json like '%%"visintReviewId"%%'
               and cast(i.payload_json as jsonb)->>'visintReviewId' in (:ids) order by i.created_at""".formatted(userName("i.created_by")))
            .setParameter("t", t).setParameter("ids", ids).getResultList();
        for (Object[] i : incidents) {
            boolean draft = "DRAFT".equals(i[4]);
            out.add(new Event(instant(i[2]), draft ? "Incidente en borrador" : "Incidente emitido", str(i[3]), null,
                (draft ? "Guardó el borrador del incidente " : "Emitió el incidente ") + nz(str(i[1])), null, MANUAL));
            sanctions(t, "INCIDENT", (UUID) i[0], out);
        }
        return ids;
    }

    private static String reliefPhoto(String validationType) {
        return "FACE".equals(validationType) ? "rostro" : "UNIFORM".equals(validationType) ? "porte" : "puesto";
    }

    // ---- Incumplimientos del turno: lo que se esperaba, cuándo venció y la sanción automática ----
    @SuppressWarnings("unchecked")
    private void nonCompliance(UUID t, String key, List<Event> out) {
        int colon = key.indexOf(':');
        if (colon < 0) throw new BadRequestException("Caso no válido");
        String kind = key.substring(0, colon);
        UUID id = uuid(key.substring(colon + 1));
        switch (kind) {
            case "PATRULLA" -> {
                List<Object[]> r = em.createNativeQuery("""
                    select o.window_start, o.window_end, pd.name from operator_shift_patrol_omission o
                      left join patrol_definition pd on pd.id=o.patrol_definition_id and pd.instance_country_id=o.instance_country_id
                     where o.instance_country_id=:t and o.id=:id""").setParameter("t", t).setParameter("id", id).getResultList();
                if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
                Object[] o = r.getFirst();
                out.add(new Event(instant(o[0]), "Pendiente", "SGI", null, "Abrió la ventana de la patrulla " + quoted(o[2]), null, AUTOMATIC));
                out.add(new Event(instant(o[1]), "No efectuado", "SGI", null, "Cerró la ventana sin registro de la patrulla", null, AUTOMATIC));
                sanctions(t, "SYSTEM", id, out);
            }
            case "PATRULLA_INCOMPLETA" -> {
                List<Object[]> r = em.createNativeQuery("""
                    select pe.started_at, pe.finished_at, coalesce(e.full_name, pe.username), sh.ends_at,
                           coalesce(pe.patrol_definition_id, pp.patrol_definition_id) from patrol_execution pe
                      left join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
                      left join operational_assignment a on a.id=pe.assignment_id and a.instance_country_id=pe.instance_country_id
                      left join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                      left join employee_operational_snapshot e on e.employee_id=pe.employee_id and e.instance_country_id=pe.instance_country_id
                     where pe.instance_country_id=:t and pe.id=:id""").setParameter("t", t).setParameter("id", id).getResultList();
                if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
                Object[] p = r.getFirst();
                // Hitos marcados al cerrar la ronda y, si no la cerró, los que llegaron sueltos mientras patrullaba.
                List<Object[]> marked = em.createNativeQuery("""
                    select at, name, done from (
                      select pce.validated_at at, coalesce('hito '||c.sequence_no||' · '||c.name, 'hito de campo «'||pce.dynamic_name||'»', 'hito') name,
                             pce.result='CUMPLIDO' done, c.sequence_no seq
                        from patrol_checkpoint_execution pce
                        left join patrol_checkpoint c on c.id=pce.checkpoint_id and c.instance_country_id=pce.instance_country_id
                       where pce.instance_country_id=:t and pce.patrol_execution_id=:id
                      union all
                      select min(te.executed_at), 'hito '||c.sequence_no||' · '||c.name, true, c.sequence_no
                        from task_execution te
                        join patrol_checkpoint c on c.id=te.target_id and c.instance_country_id=te.instance_country_id
                       where te.instance_country_id=:t and te.patrol_execution_id=:id and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED'
                         and not exists(select 1 from patrol_checkpoint_execution x where x.instance_country_id=te.instance_country_id
                                          and x.patrol_execution_id=te.patrol_execution_id and x.checkpoint_id=te.target_id)
                       group by c.sequence_no, c.name) m
                     order by at nulls last, seq""").setParameter("t", t).setParameter("id", id).getResultList();
                List<Object[]> expected = p[4] == null ? List.of() : em.createNativeQuery("""
                    select 'Hito '||c.sequence_no||' · '||c.name,
                           exists(select 1 from patrol_checkpoint_execution x where x.instance_country_id=c.instance_country_id
                                    and x.patrol_execution_id=:id and x.checkpoint_id=c.id and x.result='CUMPLIDO')
                           or exists(select 1 from task_execution te where te.instance_country_id=c.instance_country_id
                                    and te.patrol_execution_id=:id and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED' and te.target_id=c.id)
                      from patrol_checkpoint c where c.instance_country_id=:t and c.patrol_definition_id=:def order by c.sequence_no""")
                    .setParameter("t", t).setParameter("id", id).setParameter("def", p[4]).getResultList();
                List<Checkpoint> marks = marked.stream().map(m -> new Checkpoint(instant(m[0]), str(m[1]), Boolean.TRUE.equals(m[2]))).toList();
                List<String> missing = expected.stream().filter(c -> !Boolean.TRUE.equals(c[1])).map(c -> str(c[0])).toList();
                out.addAll(patrolStages(instant(p[0]), instant(p[1]), instant(p[3]), str(p[2]), marks, expected.size(), missing));
            }
            case "CONSIGNA" -> {
                List<Object[]> r = em.createNativeQuery("""
                    select coalesce(cc.occurred_at, cc.created_at), c.code, c.title, cc.comment,
                           case when cc.payload_json like '%"SHIFT_SYNC_COMPLETION"%' then null else coalesce(e.full_name, cc.username) end from consignment_compliance cc
                      join consignment c on c.id=cc.consignment_id and c.instance_country_id=cc.instance_country_id
                      left join employee_operational_snapshot e on e.employee_id=cc.employee_id and e.instance_country_id=cc.instance_country_id
                     where cc.instance_country_id=:t and cc.id=:id""").setParameter("t", t).setParameter("id", id).getResultList();
                if (r.isEmpty()) throw new NotFoundException("Caso no encontrado");
                Object[] c = r.getFirst();
                // Lo reportó el agente, salvo la que el sistema cerró al conciliar el turno porque no la registró. El origen es siempre
                // del sistema: con este paso el caso llega a Comando (Estado de resolución).
                String agent = blankToNull(str(c[4]));
                out.add(new Event(instant(c[0]), "No efectuado", agent == null ? "SGI" : agent, agent == null ? null : "Agente",
                    "Registró la consigna " + nz(str(c[1])) + " " + quoted(c[2]) + " como no cumplida", str(c[3]), AUTOMATIC));
                sanctions(t, "SYSTEM", id, out);
            }
            // RELEVO no llega aquí: lo arma relief() con la línea de tiempo completa.
            default -> throw new BadRequestException("Caso no válido");
        }
    }

    /** La sanción del origen y cada paso de su historial (registro, aprobación, impugnación o firmeza, avisos de DHO). */
    @SuppressWarnings("unchecked")
    private void sanctions(UUID t, String originType, UUID originId, List<Event> out) {
        List<Object[]> rows = em.createNativeQuery("""
            select h.created_at, h.action, h.resulting_status, %s, h.actor_role, h.comment from sanction s
              join sanction_history h on h.sanction_id=s.id and h.instance_country_id=s.instance_country_id
             where s.instance_country_id=:t and s.origin_type=:o and s.origin_id=:id order by h.created_at""".formatted(userName("h.actor")))
            .setParameter("t", t).setParameter("o", originType).setParameter("id", originId).getResultList();
        for (Object[] h : rows) {
            String action = str(h[1]);
            boolean automatic = "SISTEMA".equals(h[4]) || "SYSTEM_DETECT".equals(action) || "AUTO_FIRM".equals(action) || "DHO_STATUS".equals(action);
            out.add(new Event(instant(h[0]), "Sanción " + SANCTION_STATUS.getOrDefault(str(h[2]), nz(str(h[2])).toLowerCase(Locale.ROOT)),
                str(h[3]), str(h[4]), SANCTION_ACTION.getOrDefault(action, action), str(h[5]), automatic ? AUTOMATIC : MANUAL));
        }
    }

    /** Mensajes al agente: quién lo envió con su nombre (el mismo que ve el agente en Comunicación; sin nombre, su usuario). */
    @SuppressWarnings("unchecked")
    private void messages(UUID t, List<String> caseIds, List<Event> out) { messages(t, caseIds, "", false, out); }
    /** {@code others}: patrón de los ids de los demás agentes del mismo turno, o vacío; {@code named}: dice a quién se escribió. */
    private void messages(UUID t, List<String> caseIds, String others, boolean named, List<Event> out) {
        List<Object[]> rows = em.createNativeQuery("""
            select cm.sent_at, coalesce(nullif(btrim(m.sender_name),''), cm.sent_by), cm.sent_by_role, cm.text, m.delivery_status,
                   (select e.full_name from employee_operational_snapshot e where e.instance_country_id=cm.instance_country_id and e.employee_id=cm.employee_id)
              from console_case_message cm
              left join communication_message m on m.id=cm.communication_message_id
             where cm.instance_country_id=:t and (cm.case_id in (:c) or cm.case_id like :others) order by cm.sent_at""")
            .setParameter("t", t).setParameter("c", caseIds).setParameter("others", others).getResultList();
        for (Object[] r : rows)
            out.add(new Event(instant(r[0]), "Mensaje al agente", str(r[1]), str(r[2]),
                "Envió un mensaje pregrabado " + (named && blankToNull(str(r[5])) != null ? "a " + r[5] + " " : "") + "por Comunicación" + delivery(str(r[4])), str(r[3]), MANUAL));
    }

    static final Map<String, String> SANCTION_STATUS = Map.of("PENDING_APPROVAL", "pendiente de aprobación", "APPROVED", "aprobada",
        "REJECTED", "rechazada", "REGISTERED", "registrada", "IMPUGNED", "impugnada", "FIRM", "firme", "ANNULLED", "anulada");
    static final Map<String, String> SANCTION_ACTION = Map.of("SYSTEM_DETECT", "Generó la sanción automática", "REGISTER", "Registró la sanción",
        "APPROVE", "Aprobó la sanción", "REJECT", "Rechazó la sanción", "AUTO_FIRM", "Venció el plazo de impugnación",
        "DHO_STATUS", "DHO actualizó la sanción", "SIMULATE", "Simuló la sanción");

    private static String delivery(String status) {
        return switch (status == null ? "" : status) {
            case "READ" -> " (leído)";
            case "DELIVERED" -> " (entregado)";
            case "SENT" -> " (enviado)";
            case "FAILED" -> " (no entregado)";
            default -> "";
        };
    }

    /** El historial también se pide para alarmas de pánico o coacción (los mensajes al agente, no). */
    static String timelineCaseId(String raw) {
        String id = raw == null ? "" : raw.trim();
        return id.startsWith("panic:") && id.length() <= 160 ? id : caseId(id);
    }

    /** Solo casos de consignas: VISINT, incumplimientos y ejecuciones. */
    static String caseId(String raw) {
        String id = raw == null ? "" : raw.trim();
        if (id.length() > 160 || !(id.startsWith("visint:") || id.startsWith("noncompliance:") || id.startsWith("execution:")))
            throw new BadRequestException("Caso no válido");
        return id;
    }

    private MessageResult result(Object[] r) { return new MessageResult((UUID) r[0], instant(r[1]), str(r[2])); }
    private static UUID uuid(String s) {
        try { return UUID.fromString(s); } catch (IllegalArgumentException e) { throw new BadRequestException("Caso no válido"); }
    }
    private static Instant instant(Object o) {
        if (o == null) return null;
        if (o instanceof Instant i) return i;
        if (o instanceof java.time.OffsetDateTime d) return d.toInstant();
        if (o instanceof java.sql.Timestamp ts) return ts.toInstant();
        return Instant.parse(o.toString());
    }
    /**
     * Nombre de la persona detrás de un usuario guardado (quien decidió o gestionó), con el criterio de CommunicationSender:
     * su empleado (operator_employee_binding o correo corporativo), si no app_user.display_name, y si no el usuario mismo.
     * La consulta debe tener el parámetro :t (Instancia-País).
     */
    public static String userName(String column) {
        return """
            coalesce(
              (select es.full_name from operator_employee_binding ub join employee_operational_snapshot es
                  on es.employee_id=ub.employee_id and es.instance_country_id=ub.instance_country_id
                where ub.instance_country_id=:t and ub.username=%1$s and ub.active limit 1),
              (select es.full_name from employee_operational_snapshot es
                where es.instance_country_id=:t and lower(es.corporate_email)=lower(%1$s) order by es.updated_from_source_at desc limit 1),
              (select au.display_name from app_user au where au.instance_country_id=:t and au.username=%1$s limit 1),
              %1$s)""".formatted(column);
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }
    private static String nz(String s) { return s == null ? "" : s; }
    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }
    private static String quoted(Object o) { return o == null ? "" : "«" + o + "»"; }
}
