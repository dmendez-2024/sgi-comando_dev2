package com.cajamarca.sgi.comando.operation;

import jakarta.ws.rs.BadRequestException;

import java.util.Set;

/**
 * Filtro por los tres estados del caso de la Consola (pizarra de Operaciones): Gestión, Cumplimiento VISINT y Cumplimiento
 * Monitoreo. Cada fuente lo traduce a su SQL con el mismo criterio con que la pantalla deriva el estado de cada fila
 * (trayStates.ts); las que no tienen ese estado no devuelven filas cuando se pide.
 */
public final class ConsoleStateFilter {
    private ConsoleStateFilter() {}

    /** Estados de ejecución de la pizarra; Consignas filtra con los mismos. */
    public static final Set<String> MANAGEMENT = Set.of("Pendiente", "En curso", "Efectuado", "Efectuado (con obs)", "Tardío", "No efectuado",
        "Efectuado parcialmente", "Efectuado parcialmente (con obs)");
    static final Set<String> REVIEW = Set.of("Pendiente", "Rechazado", "Aprobado");
    /**
     * Estado de resolución de Comando (pizarra): el rechazo se separa según haya o no sanción vigente, como rejectedState en la
     * pantalla. «Rechazado» sigue aceptándose y abarca los dos. «No aplica»: el caso no lleva resolución de Comando (Control de
     * accesos · Bitácora sin excepción de VISINT), como NOT_APPLICABLE en la pantalla.
     */
    static final Set<String> MONITORING = Set.of("Pendiente", "Rechazado", "Rechazado sin sanción", "Rechazado con sanción", "Aprobado", "No aplica");
    /** Estado de resolución de los casos sin decisión de Comando. */
    static final String NOT_APPLICABLE = "No aplica";
    /** Sanción que ya no cuenta: el caso queda «Rechazado sin sanción». */
    static final String DEAD_SANCTION = "('ANNULLED','REJECTED')";

    /**
     * Sufijo «(con obs)» de la ejecución terminada. Solo lo ponen tres causas (plan de la semana 52, CMD-01): el relevo recibido con
     * un activo dañado o no encontrado, el relevo enviado tarde y una foto que VISINT rechazó. El texto libre del Agente
     * («Todo en completo orden») se conserva y se muestra, pero no cambia el estado.
     */
    static final String WITH_OBSERVATION = " (con obs)";
    /** Estados que se separan en «sin» y «con» observación. */
    private static final Set<String> OBSERVABLE = Set.of("Efectuado", "Efectuado parcialmente");

    /** Estado base, sin el sufijo de observación. */
    private static String base(String management) {
        return management.endsWith(WITH_OBSERVATION) ? management.substring(0, management.length() - WITH_OBSERVATION.length()) : management;
    }

    /**
     * Gestión pedida con la marca de observación de la fuente: «Efectuado» exige que no la haya y «Efectuado (con obs)» que sí.
     * {@code observed} y {@code notObserved} son las condiciones SQL de la fila con y sin observación.
     */
    private static String management(String m, String observed, String notObserved) {
        String b = base(m);
        String sql = " and x.management='" + b + "'";
        if (!OBSERVABLE.contains(b)) return sql;
        return sql + " and " + (m.endsWith(WITH_OBSERVATION) ? observed : notObserved);
    }

    /** Estado de gestión de un incumplimiento (columnas del UNION de Incumplimientos), igual que nonComplianceTaxonomy en la pantalla. */
    static final String NC_MANAGEMENT = "case x.kind when 'RELEVO' then case "
        // Con incidente emitido, pero el agente sí lo registró a tiempo: se ejecutó, sin observación.
        + "when x.title='" + NonComplianceResource.MANAGED_ON_TIME_TITLE + "' then 'Efectuado' "
        // Relevo enviado tarde: ya se ejecutó, así que queda «Efectuado (con obs)» como la ejecución (lateReliefNote) y Consignas.
        + "when lower(coalesce(x.title,'')||' '||coalesce(x.label,'')) ~ 'registrado fuera de hora|registrado tarde' then 'Efectuado" + WITH_OBSERVATION + "' "
        // Asignado después del inicio (cobertura tardía): Tardío aunque el turno cierre, como en la línea de tiempo del detalle.
        + "when lower(coalesce(x.title,'')||' '||coalesce(x.label,'')) ~ 'asignado fuera de hora|asignación tardía' then 'Tardío' "
        // Sin relevo desde T+120 («Puesto sin cobertura») o con el turno cerrado: No efectuado.
        + "when coalesce(x.shift_closed,false) or lower(coalesce(x.title,'')||' '||coalesce(x.label,'')) ~ 'no realizado|cerró sin relevo|sin cobertura' then 'No efectuado' "
        + "else 'Tardío' end "
        + "when 'PATRULLA_INCOMPLETA' then case when lower(coalesce(x.title,'')||' '||coalesce(x.label,'')||' '||coalesce(x.detail,'')) ~ 'omitida|no ejecutada|ningún hito' "
        + "then 'No efectuado' else 'Efectuado parcialmente' end "
        + "else 'No efectuado' end";

    /**
     * Relevo enviado tarde: el envío (hora del evento en el teléfono o, si no la trae, la de recepción) llegó después de la hora
     * de inicio del turno. Con cobertura tardía (agente asignado después del inicio) cuenta igual que el «Relevo tardío» de
     * Incumplimientos: solo si llegó después de la asignación más la tolerancia (:lateCoverageGrace).
     * {@code submissionId} es la expresión SQL con el id del envío (operator_relief_submission.id = task_execution.group_id).
     */
    public static String lateRelief(String submissionId) {
        return "exists(select 1" + lateReliefFrom(submissionId) + ")";
    }

    /** Hora del envío del relevo (la del evento en el teléfono o, si no la trae, la de recepción). */
    private static final String RELIEF_SENT = "coalesce(lrv.executed_at,ls.received_at)";
    /** Límite del relevo a tiempo: T−10. */
    private static final String RELIEF_ON_TIME_UNTIL = "sh.starts_at-make_interval(mins=>" + NonComplianceResource.RELIEF_LATE_FROM_MINUTES + ")";

    private static String lateReliefFrom(String submissionId) {
        return " from operator_relief_submission ls"
            + " left join relief_event lrv on lrv.id=ls.id and lrv.instance_country_id=ls.instance_country_id"
            + " join operational_assignment a on a.id=ls.assignment_id and a.instance_country_id=ls.instance_country_id"
            + " join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id"
            + " where ls.id=" + submissionId + " and " + RELIEF_SENT + ">" + RELIEF_ON_TIME_UNTIL + " and "
            + NonComplianceResource.reachable(NonComplianceResource.ASSIGNED_SINCE, "sh.starts_at", RELIEF_SENT);
    }

    /**
     * Desde cuándo se cuentan los minutos de retraso: T−10; con asignación tardía (agente asignado después de T), la hora de
     * asignación más la tolerancia (:lateCoverageGrace), porque antes de esa hora no podía estar tarde.
     */
    static final String RELIEF_LATE_SINCE = "case when " + NonComplianceResource.ASSIGNED_SINCE + ">sh.starts_at then "
        + NonComplianceResource.ASSIGNED_SINCE + "+make_interval(mins=>:lateCoverageGrace) else " + RELIEF_ON_TIME_UNTIL + " end";

    /**
     * Observación automática del relevo ejecutado tarde (mismo criterio que {@link #lateRelief}): «Relevo Ejecutado Tardío (+Xm)»,
     * con X los minutos pasados de {@link #RELIEF_LATE_SINCE}. null si el relevo se envió a tiempo. Con ella el relevo queda
     * «Efectuado (con obs)». El relevo enviado exactamente en T+120 todavía es tardío (ejecutado), no «No efectuado».
     */
    public static String lateReliefNote(String submissionId) {
        return "(select '" + LATE_RELIEF_NOTE_PREFIX + "'||floor(extract(epoch from " + RELIEF_SENT + "-(" + RELIEF_LATE_SINCE + "))/60)::int||'m)'"
            + lateReliefFrom(submissionId) + " limit 1)";
    }
    public static final String LATE_RELIEF_NOTE_PREFIX = "Relevo Ejecutado Tardío (+";
    /** Paso del relevo ejecutado con observación en la línea de tiempo: el mismo nombre que en la bandeja, el filtro y Consignas. */
    public static final String EFFECTED_WITH_OBS = "Efectuado" + WITH_OBSERVATION;

    /** Condición con que el Agente recibió un activo que deja el relevo «Efectuado (con obs)». «Con novedad» (WITH_ISSUE) no cuenta. */
    private static final String OBSERVED_CONDITIONS = "('DAMAGED','MISSING')";
    /** Motivo de «(con obs)» cuando alguna foto de la ejecución no alcanzó el umbral de VISINT. */
    public static final String VISINT_REJECTED_REASON = "Foto rechazada por VISINT";

    /** Activos del inventario del relevo {@code submissionId} (relief_event.id = operator_relief_submission.id) con esas condiciones. */
    private static String inventoryItems(String tenant, String submissionId, String conditions) {
        return " from inventory_report ivr join inventory_report_item ivi on ivi.report_id=ivr.id and ivi.instance_country_id=ivr.instance_country_id"
            + " where ivr.instance_country_id=" + tenant + " and ivr.relief_event_id=" + submissionId + " and ivi.observed_condition in " + conditions;
    }

    /** El relevo se recibió con algún activo dañado o no encontrado. */
    public static String inventoryObserved(String tenant, String submissionId) {
        return "exists(select 1" + inventoryItems(tenant, submissionId, OBSERVED_CONDITIONS) + ")";
    }

    /** «Dañado: Camioneta (ACT-00000007) — Llanta rota» de cada activo con esas condiciones, o null si no hay. */
    private static String inventoryText(String tenant, String submissionId, String conditions) {
        return "(select string_agg(case ivi.observed_condition when 'DAMAGED' then 'Dañado' when 'MISSING' then 'No encontrado' else 'Con novedad' end"
            + "||': '||coalesce(nullif(trim(ivi.asset_description),''),'Activo')||coalesce(' ('||nullif(trim(ivi.asset_code),'')||')','')"
            + "||coalesce(' — '||nullif(trim(ivi.observation),''),''), ' · ' order by ivi.asset_code, ivi.id)"
            + inventoryItems(tenant, submissionId, conditions) + ")";
    }

    /** Activos dañados o no encontrados del relevo, con lo que escribió el Agente; null si no hay. */
    public static String inventoryNote(String tenant, String submissionId) {
        return inventoryText(tenant, submissionId, OBSERVED_CONDITIONS);
    }

    /** Lo que el Agente escribió de los activos «Con novedad»: se muestra como su observación, sin cambiar el estado. */
    public static String inventoryRemarks(String tenant, String submissionId) {
        return inventoryText(tenant, submissionId, "('WITH_ISSUE')");
    }

    /**
     * Motivo de «(con obs)» de un relevo enviado, sin contar VISINT: el envío tardío ({@link #lateReliefNote}) y los activos dañados
     * o no encontrados. null si no hay ninguno, y entonces el relevo queda «Efectuado».
     */
    public static String reliefReason(String tenant, String submissionId) {
        return "nullif(concat_ws(' · ', " + lateReliefNote(submissionId) + ", " + inventoryNote(tenant, submissionId) + "),'')";
    }

    private static String check(String value, Set<String> allowed, String name) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        if (!allowed.contains(v)) throw new BadRequestException("Valor no válido para " + name + ".");
        return v;
    }

    /** Comando ya resolvió el incumplimiento: el sistema generó la sanción automática o el incidente más reciente dejó de ser borrador. */
    private static final String NC_RESOLVED = "(x.sanction_status is not null or coalesce(lk.last_status,'DRAFT')<>'DRAFT')";
    /** Sanción vigente: la automática del sistema o, si no la hay, la del incidente emitido desde el incumplimiento. */
    private static final String NC_LIVE_SANCTION = "(case when x.sanction_status is not null then x.sanction_status not in " + DEAD_SANCTION
        + " else coalesce(lk.live_sanction,false) end)";

    /**
     * Condición para Incumplimientos (alias x; las columnas lk llegan con NonComplianceResource.LINKS): sin VISINT. Estado de
     * resolución (Cumplimiento Monitoreo de la pizarra), igual que trayStates.ts: Rechazado si hay sanción automática o un
     * incidente emitido, con o sin sanción vigente; si no, Pendiente. Un incumplimiento nunca queda Aprobado. Vacía si no hay filtro.
     */
    public static String forNonCompliance(String management, String visint, String monitoring) {
        String m = check(management, MANAGEMENT, "Gestión"), v = check(visint, REVIEW, "Cumplimiento VISINT"), o = check(monitoring, MONITORING, "Estado de resolución");
        if (m == null && v == null && o == null) return "";
        if (v != null) return " and false";
        StringBuilder sql = new StringBuilder();
        if (m != null) sql.append(" and (").append(NC_MANAGEMENT).append(")='").append(m).append("'");
        if (o != null) sql.append(switch (o) {
            case "Pendiente" -> " and not " + NC_RESOLVED;
            case "Rechazado" -> " and " + NC_RESOLVED;
            case "Rechazado con sanción" -> " and " + NC_RESOLVED + " and " + NC_LIVE_SANCTION;
            case "Rechazado sin sanción" -> " and " + NC_RESOLVED + " and not " + NC_LIVE_SANCTION;
            default -> " and false";
        });
        return sql.toString();
    }

    /**
     * Condición para las excepciones de VISINT (subconsulta x con console_status). Toda excepción es una ejecución terminada
     * (Efectuado) rechazada por VISINT; el Monitoreo sale del estado de la excepción completa. x.has_observation marca
     * «(con obs)», que toda excepción lleva por su foto rechazada; x.has_sanction, una sanción vigente de un
     * incidente emitido desde la excepción.
     */
    public static String forVisint(String management, String visint, String monitoring) {
        String m = check(management, MANAGEMENT, "Gestión"), v = check(visint, REVIEW, "Cumplimiento VISINT"), o = check(monitoring, MONITORING, "Estado de resolución");
        StringBuilder sql = new StringBuilder();
        if (m != null) sql.append("Efectuado".equals(base(m)) || "Tardío".equals(m)
            ? management(m, "x.has_observation", "not x.has_observation") : " and false");
        if (v != null && !"Rechazado".equals(v)) sql.append(" and false");
        if (o != null) sql.append(switch (o) {
            case "Pendiente" -> " and x.console_status='PENDING'";
            case "Rechazado" -> " and x.console_status in ('APPROVED','CONFIRMED')";
            case "Rechazado con sanción" -> " and x.console_status in ('APPROVED','CONFIRMED') and x.has_sanction";
            case "Rechazado sin sanción" -> " and x.console_status in ('APPROVED','CONFIRMED') and not x.has_sanction";
            // Toda excepción de VISINT espera o ya tiene la decisión de Comando.
            case NOT_APPLICABLE -> " and false";
            default -> " and x.console_status='DISCARDED'";
        });
        return sql.toString();
    }

    /** Ejecución terminada con la evidencia aprobada por VISINT: su Estado de resolución es Aprobado. */
    private static final String EXECUTION_APPROVED = "(coalesce(x.visint,'')='Aprobado' and x.management<>'En curso')";

    /**
     * Condición para las ejecuciones de la Consola (ConsoleExecutionResource, columnas type, management y visint de x). Ninguna
     * tiene decisión del monitorista: su Estado de resolución es Aprobado o Pendiente (ver abajo). x.observation_reason es el motivo de «(con obs)».
     */
    public static String forExecutions(String management, String visint, String monitoring) {
        String m = check(management, MANAGEMENT, "Gestión"), v = check(visint, REVIEW, "Cumplimiento VISINT"), o = check(monitoring, MONITORING, "Estado de resolución");
        // Sin decisión de Comando: Aprobado si VISINT aprobó la evidencia de una ejecución terminada (no llega al monitorista) y
        // Pendiente en lo demás, como trayStates.ts. Control de accesos (Bitácora) no tiene Monitoreo en la pizarra. Ninguna
        // ejecución queda Rechazada (eso es una excepción de VISINT). «No aplica» es justamente Control de accesos (Bitácora).
        if (o != null && !"Pendiente".equals(o) && !"Aprobado".equals(o) && !NOT_APPLICABLE.equals(o)) return " and false";
        StringBuilder sql = new StringBuilder();
        if (NOT_APPLICABLE.equals(o)) sql.append(" and x.type='Bitácora'");
        else if (o != null) sql.append(" and x.type<>'Bitácora' and ").append("Aprobado".equals(o) ? "" : "not ").append(EXECUTION_APPROVED);
        if (m != null) sql.append(management(m, "x.observation_reason is not null", "x.observation_reason is null"));
        if (v != null) sql.append(" and x.visint='").append(v).append("'");
        return sql.toString();
    }
}
