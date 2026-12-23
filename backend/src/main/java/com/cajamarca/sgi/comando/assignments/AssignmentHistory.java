package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.console.ConsoleCaseResource;
import jakarta.persistence.EntityManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Quién ocupó un turno desde que se publicó la programación: a quién se asignó, quién lo tenía antes y qué persona hizo el cambio.
 * Lo comparten el «Historial / Trazabilidad» del relevo en la Consola y el «Historial de esta asignación» de Asignaciones.
 */
public final class AssignmentHistory {
    private AssignmentHistory() {}

    /**
     * Un agente quedó en el turno. {@code from}: quien lo tenía antes (si primero se liberó el turno, el liberado), null si nadie;
     * {@code by}: la persona que lo hizo, null si fue el sistema o no se conoce; {@code publishedBy}: quien publicó ese cambio, solo
     * si fue otra persona; {@code vacant}: el turno estaba vacío en ese momento; {@code releasedBy}: quien lo había liberado.
     */
    public record Move(Instant at, UUID from, String fromName, UUID to, String toName, String by, String publishedBy, String reason, boolean vacant, String releasedBy) {
        /** El turno pasó de un agente a otro. */
        public boolean replaced() { return from != null && !from.equals(to); }
    }

    /**
     * Paso del historial de una asignación. {@code kind}: INITIAL (la programación), LATER (se cubrió un turno vacío ya publicado),
     * REASSIGNMENT, RELEASED (se retiró al agente y el turno quedó vacío) o DRAFT (cambio propuesto en el Borrador, sin publicar).
     * {@code previousAgentName}: null si nadie tenía el turno;
     * {@code sameAgent}: se volvió a asignar al agente que ya lo tenía.
     */
    public record Step(String kind, Instant at, String actor, String agentName, String previousAgentName, boolean sameAgent, String publishedBy, String reason) {}

    /** Los cambios de agente del turno, en orden, desde que se publicó; sin los del sorteo de puestos, que no son un reemplazo. */
    public static List<Move> moves(EntityManager em, UUID tenant, UUID assignmentId) { return moves(events(em, tenant, assignmentId, false)); }

    /**
     * Quién ocupó o dejó el turno desde que se publicó, en orden: hora, agente anterior y su nombre, agente nuevo y su nombre, quién,
     * quién publicó y motivo. No cuentan los cambios del borrador ni, salvo que se pidan ({@code draws}), los del sorteo de puestos.
     * Un cambio hecho en una revisión lleva la hora en que se hizo, no la de su publicación.
     */
    @SuppressWarnings("unchecked")
    private static List<Object[]> events(EntityManager em, UUID tenant, UUID assignmentId, boolean draws) {
        return em.createNativeQuery("select coalesce(r.modified_at, x.occurred_at), x.original_employee_id, o.full_name, x.new_employee_id, n.full_name, "
                + personName("x.actor_username") + ", case when r.published_by<>x.actor_username then " + personName("r.published_by") + " end, x.reason" + """

              from operational_assignment a
              join assignment_event x on x.instance_country_id=a.instance_country_id and x.assignment_plan_id=a.assignment_plan_id
                                     and x.shift_occurrence_id=a.shift_occurrence_id
              cross join lateral (select case when x.event_type='ASSIGNMENT_REVISION_APPLIED' then cast(cast(x.payload_json as jsonb)->>'modifiedAt' as timestamptz) end modified_at,
                                         case when x.event_type='ASSIGNMENT_REVISION_APPLIED' then cast(x.payload_json as jsonb)->>'publishedBy' end published_by) r
              left join employee_operational_snapshot o on o.instance_country_id=x.instance_country_id and o.employee_id=x.original_employee_id
              left join employee_operational_snapshot n on n.instance_country_id=x.instance_country_id and n.employee_id=x.new_employee_id
             where a.instance_country_id=:t and a.id=:a
               and (x.event_type in ('REASSIGNMENT_CREATED','ASSIGNMENT_REVISION_APPLIED','POST_PUBLICATION_ASSIGNMENT','ADELANTO_RELEASED')
                    or :draws and x.event_type='POSITION_DRAW_APPLIED'
                    or x.event_type in ('ASSIGNMENT_RELEASED_FOR_COMPANY_TRANSFER','ASSIGNMENT_RELEASED_FOR_EMPLOYEE_INACTIVATION')
                       and exists(select 1 from assignment_publication p where p.instance_country_id=x.instance_country_id
                                     and p.assignment_plan_id=x.assignment_plan_id and p.published_at<=x.occurred_at))
             order by x.occurred_at""").setParameter("t", tenant).setParameter("a", assignmentId).setParameter("draws", draws).getResultList();
    }

    /** De los registros de {@link #events}: si primero se liberó el turno, el anterior es el liberado. */
    public static List<Move> moves(List<Object[]> events) {
        List<Move> out = new ArrayList<>();
        UUID released = null;
        String releasedName = null, releasedBy = null;
        for (Object[] x : events) {
            UUID from = uuid(x[1]), to = uuid(x[3]);
            String fromName = text(x[2]);
            if (to == null) {
                if (from != null) { released = from; releasedName = fromName; releasedBy = text(x[5]); }
                continue;
            }
            boolean vacant = from == null;
            if (vacant) { from = released; fromName = releasedName; }
            out.add(new Move(instant(x[0]), from, fromName, to, text(x[4]), text(x[5]), text(x[6]), text(x[7]), vacant, vacant ? releasedBy : null));
            released = null;
            releasedName = releasedBy = null;
        }
        return out;
    }

    /**
     * Historial de una asignación, del más reciente al más antiguo. {@code row}: la guardada, null si el turno está vacío en lo publicado;
     * {@code proposal}: el cambio del Borrador que se está viendo en su lugar, o null.
     */
    static List<Step> steps(EntityManager em, UUID tenant, OperationalAssignmentEntity row, OperationalAssignmentEntity proposal) {
        List<Step> out = new ArrayList<>();
        UUID current = row == null ? null : row.effectiveEmployeeId();
        if (proposal != null)
            out.add(step(em, tenant, "DRAFT", proposal.assignedAt, proposal.assignedByUsername, proposal.effectiveEmployeeId(), current, proposal.reassignmentReason));
        // Turno vacío en lo publicado: sus registros se leen desde la fila que se retiró.
        boolean vacant = row == null;
        if (vacant && proposal != null) row = removed(tenant, proposal, null);
        if (row == null) return out;
        List<Object[]> events = events(em, tenant, row.id, true);
        List<Move> moves = moves(events);
        UUID last = moves.isEmpty() ? row.employeeId : moves.getLast().to();
        // Un cambio que solo quedó en la fila, sin su registro. La fila retirada no: los registros siguientes son de quien la reemplazó.
        if (row.actualAssignedAt != null && row.actualEmployeeId != null && !"REMOVED".equals(row.status) && (moves.isEmpty() || !last.equals(current)))
            out.add(step(em, tenant, last == null ? "LATER" : "REASSIGNMENT", row.actualAssignedAt, row.actualAssignedByUsername, current, last, row.reassignmentReason));
        int next = moves.size();
        for (Object[] x : events.reversed()) {
            if (x[3] == null) {
                if (x[1] != null)
                    out.add(new Step("RELEASED", instant(x[0]), x[5] == null ? "SGI" : text(x[5]), named(text(x[2])), null, false, text(x[6]), text(x[7])));
                continue;
            }
            Move m = moves.get(--next);
            out.add(new Step(m.vacant() ? "LATER" : "REASSIGNMENT", m.at(), m.by() == null ? "SGI" : m.by(), named(m.toName()),
                m.from() == null ? null : named(m.fromName()), m.to().equals(m.from()), m.publishedBy(), m.reason()));
        }
        // La programación está en la misma fila o, si a ese agente lo retiraron, en la fila retirada.
        UUID first = events.isEmpty() ? null : uuid(events.getFirst()[1]);
        OperationalAssignmentEntity initial = !vacant && row.employeeId != null ? row : first == null ? null : removed(tenant, row, first);
        if (initial != null) out.add(step(em, tenant, "INITIAL", initial.assignedAt, initial.assignedByUsername, initial.employeeId, null, null));
        return out;
    }

    /** La última fila retirada del mismo turno; con {@code agent}, la que lo tenía en la programación. */
    private static OperationalAssignmentEntity removed(UUID tenant, OperationalAssignmentEntity shift, UUID agent) {
        String where = "instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId=?3 and status='REMOVED'", newest = " order by assignedAt desc";
        return agent == null ? OperationalAssignmentEntity.find(where + newest, tenant, shift.assignmentPlanId, shift.shiftOccurrenceId).firstResult()
            : OperationalAssignmentEntity.find(where + " and employeeId=?4" + newest, tenant, shift.assignmentPlanId, shift.shiftOccurrenceId, agent).firstResult();
    }

    private static Step step(EntityManager em, UUID tenant, String kind, Instant at, String username, UUID agent, UUID previous, String reason) {
        return new Step(kind, at, actor(em, tenant, username), agentName(tenant, agent), previous == null ? null : agentName(tenant, previous),
            previous != null && previous.equals(agent), null, text(reason));
    }

    /** Nombre de quien lo hizo: «SGI» si fue un proceso del sistema, «—» si no quedó guardado. */
    private static String actor(EntityManager em, UUID tenant, String username) {
        if (username == null || username.isBlank()) return "—";
        String name = text(em.createNativeQuery("select " + personName(":u")).setParameter("t", tenant).setParameter("u", username).getSingleResult());
        return name == null ? "SGI" : name;
    }

    private static String agentName(UUID tenant, UUID employeeId) {
        EmployeeOperationalSnapshot e = employeeId == null ? null
            : EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2", tenant, employeeId).firstResult();
        return named(e == null ? null : text(e.fullName));
    }

    private static String named(String name) { return name == null ? "un agente sin nombre registrado" : name; }

    /** Nombre de la persona detrás de un usuario guardado; null si no se conoce o si es un proceso del sistema. La consulta debe tener el parámetro :t. */
    public static String personName(String column) {
        return "case when " + column + " is null or " + column + " in ('SYSTEM','SIC_COM','SIC_RRHH','CORE_SYNC') or " + column + " like 'SISTEMA%' then null else "
            + ConsoleCaseResource.userName(column) + " end";
    }

    private static UUID uuid(Object v) { return v == null ? null : v instanceof UUID u ? u : UUID.fromString(v.toString()); }
    private static String text(Object v) { return v == null || v.toString().isBlank() ? null : v.toString().strip(); }
    private static Instant instant(Object v) {
        return v == null ? null : v instanceof Instant i ? i : v instanceof java.time.OffsetDateTime d ? d.toInstant()
            : v instanceof java.sql.Timestamp s ? s.toInstant() : Instant.parse(v.toString());
    }
}
