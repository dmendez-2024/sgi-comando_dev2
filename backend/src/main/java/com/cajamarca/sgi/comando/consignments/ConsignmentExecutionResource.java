package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.console.ConsoleCaseResource;
import com.cajamarca.sgi.comando.operation.ConsoleStateFilter;
import com.cajamarca.sgi.comando.operation.ConsoleWindowResource;
import com.cajamarca.sgi.comando.operation.NonComplianceResource;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Coordinated, tenant-scoped inbox. The view never limits an individual source. */
@Path("/api/consignments/executions")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsignmentExecutionResource {
    @Inject CountryZone countryZone;
    @Inject ConsoleWindowResource consoleWindow;
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject ObjectMapper mapper;

    public static class Filters {
        @QueryParam("dateFrom") public String dateFrom;
        @QueryParam("dateTo") public String dateTo;
        @QueryParam("query") public String query;
        @QueryParam("company") public String company;
        @QueryParam("client") public String client;
        @QueryParam("city") public String city;
        @QueryParam("point") public String point;
        @QueryParam("post") public String post;
        @QueryParam("responsible") public String responsible;
        @QueryParam("type") @DefaultValue("ALL") public String type="ALL";
        @QueryParam("status") @DefaultValue("ALL") public String status="ALL";
        /** Estado de ejecución de la pizarra (columna management del índice), como el filtro de la Consola. Vacío = todos. */
        @QueryParam("management") public String management;
        /** Vista operativa: el turno actual y el anterior, la misma ventana de la Consola ({@link ConsoleWindowResource}). Reemplaza a las fechas. */
        @QueryParam("operative") @DefaultValue("false") public boolean operative;
        /** Detalle de una tarjeta: el conjunto exacto que suma (RELIEF_RUNNING, PATROL_RUNNING, ADHOC_ACTIVE); se suma al tipo y al estado de la búsqueda, como el resumen. */
        @QueryParam("card") public String card;
    }

    /** Estados de una consigna ad-hoc que sigue activa (la tarjeta y su detalle usan el mismo criterio). */
    static final String ADHOC_ACTIVE_STATUSES="'IN_PROGRESS','PENDING'";

    record Predicate(String sql,Map<String,Object> parameters) {}

    /** Predicado del listado, las tarjetas y la exportación. La ventana operativa se calcula una vez por petición. */
    private Predicate predicate(Filters f) {
        return f.operative?predicate(f,consoleWindow.window()):predicate(f,countryZone.zone());
    }

    /** Los días del filtro son días de calendario del país ({@link CountryZone}). */
    static Predicate predicate(Filters f,ZoneId zone) {
        LocalDate from,to;
        try { from=LocalDate.parse(f.dateFrom);to=LocalDate.parse(f.dateTo); }
        catch(DateTimeParseException|NullPointerException e){throw new BadRequestException("Debe indicar fechas válidas de inicio y fin.");}
        if(from.isAfter(to)||from.plusYears(1).isBefore(to))throw new BadRequestException("El rango no puede ser invertido ni superar un año.");
        Map<String,Object> range=new LinkedHashMap<>();
        range.put("from",from.atStartOfDay(zone).toInstant());
        range.put("to",to.plusDays(1).atStartOfDay(zone).toInstant());
        return predicate(f," and started_at>=:from and started_at<:to",range);
    }

    /**
     * Vista operativa: desde el inicio del turno anterior, sin límite superior. Lo único con hora futura en la bandeja es el
     * relevo programado que ya se abrió (T−59); con el fin de la ventana como límite, los relevos del turno siguiente se
     * perderían justo en la hora previa al cambio de turno.
     */
    static Predicate predicate(Filters f,ConsoleWindowResource.Window window) {
        return predicate(f," and (started_at>=:from or (type='RELIEF' and id in ("+EARLY_STARTED_RELIEFS+")))",Map.of("from",window.start()));
    }

    /**
     * La bandeja fecha el relevo con la hora en que el agente lo inició (desde T−59), y la ventana empieza justo a la hora T del
     * turno anterior: el relevo de ese turno iniciado minutos antes quedaría fuera. Entra si sigue sin enviarse (lo cuentan
     * Relevos vencidos y la Consola por la hora del turno) o si se envió ya dentro de la ventana (la Consola lo fecha por el envío).
     */
    static final String EARLY_STARTED_RELIEFS="""
        select 'relief-'||es.id::text from operator_relief_start es
          join shift_occurrence esh on esh.id=es.shift_occurrence_id and esh.instance_country_id=es.instance_country_id
          where es.instance_country_id=:tenant and es.started_at<:from and esh.starts_at>=:from
            and not exists(select 1 from operator_relief_submission ess where ess.instance_country_id=es.instance_country_id and ess.assignment_id=es.assignment_id)
        union all
        select 'relief-'||ess.id::text from operator_relief_submission ess
          join relief_event er on er.id=ess.id and er.instance_country_id=ess.instance_country_id
          join operator_relief_start es on es.instance_country_id=ess.instance_country_id and es.assignment_id=ess.assignment_id
          where ess.instance_country_id=:tenant and es.started_at<:from and coalesce(er.executed_at,ess.received_at)>=:from
        """;

    private static Predicate predicate(Filters f,String rangeSql,Map<String,Object> range) {
        String type=f.type,status=f.status,cardSql="";
        if(f.card!=null&&!f.card.isBlank()){
            switch(f.card){
                case "RELIEF_RUNNING"->cardSql=" and type='RELIEF' and status='IN_PROGRESS'";
                case "PATROL_RUNNING"->cardSql=" and type='PATROL' and status='IN_PROGRESS'";
                case "ADHOC_ACTIVE"->cardSql=" and type='ADHOC' and status in ("+ADHOC_ACTIVE_STATUSES+")";
                default->throw new BadRequestException("Tarjeta inválida.");
            }
        }
        if(type==null||!Set.of("ALL","RELIEF","PATROL","ADHOC").contains(type)
            ||status==null||!Set.of("ALL","IN_PROGRESS","COMPLETED","OVERDUE","PENDING","CRITICAL","MISSING").contains(status))
            throw new BadRequestException("Tipo o estado de ejecución inválido.");
        String management=management(f);
        if(management!=null&&!ConsoleStateFilter.MANAGEMENT.contains(management))throw new BadRequestException("Estado de ejecución inválido.");
        Map<String,Object> params=new LinkedHashMap<>(range);
        StringBuilder sql=new StringBuilder(rangeSql);
        Map<String,String> values=new LinkedHashMap<>();
        sql.append(cardSql);
        values.put("type",type);values.put("status",status);values.put("company",f.company);
        values.put("client",f.client);values.put("city",f.city);values.put("point",f.point);
        values.put("post",f.post);values.put("responsible",f.responsible);
        values.forEach((key,value)->{
            if(value!=null&&!value.isEmpty()&&!value.equals("ALL")){sql.append(" and ").append(key).append("=:").append(key);params.put(key,value);}
        });
        if(f.query!=null&&!f.query.isBlank()){
            // strpos treats %, _ and backslashes literally, just like the previous includes search.
            sql.append(" and strpos(lower(concat_ws(' ',code,name,client,point,post,responsible,company,city)),lower(:search))>0");
            params.put("search",f.query.trim());
        }
        if(management!=null){sql.append(" and management=:management");params.put("management",management);}
        return new Predicate(sql.toString(),params);
    }

    /** Estado de ejecución pedido (pizarra) o null. */
    static String management(Filters f){
        return f==null||f.management==null||f.management.isBlank()?null:f.management.trim();
    }

    /**
     * Estado de un relevo iniciado y sin finalizar (alias {@code st} = operator_relief_start, {@code sh} = su turno):
     * "Vencido" (OVERDUE) desde la hora de inicio del turno; antes, "En curso". Es la regla de Gerencia (Ajustes de tarjetas
     * operativas, CS02/CS03): el relevo vence a la hora T, sin tolerancia; la alerta previa (T−10) es de la Consola y no vence.
     * Sin turno asociado no hay hora T y sigue "En curso". Se calcula al consultar con now(): no se guarda ningún estado.
     */
    static final String RELIEF_STARTED_STATUS="""
        CASE WHEN sh.starts_at < now() THEN 'OVERDUE' ELSE 'IN_PROGRESS' END
        """;

    /*
     * Estado de ejecución con los nombres de la pizarra (columna management del índice), con las mismas reglas que la Consola
     * (ConsoleExecutionResource, NonComplianceResource y ConsoleStateFilter), para que las dos pantallas digan lo mismo del mismo
     * hecho. «(con obs)» = el relevo se recibió con un activo dañado o no encontrado, se envió tarde, o alguna foto no alcanzó el umbral de
     * VISINT; el texto libre del Agente no lo cambia (CMD-01, semana 52). El estado interno (status) no cambia: lo siguen usando las tarjetas y el portal de clientes.
     */

    /** Tolerancia de cobertura tardía leída en la propia consulta (como NonComplianceResource.lateCoverageGraceMinutes): el índice no lleva parámetros. */
    static final String LATE_COVERAGE_GRACE_SQL="coalesce((select case when trim(o.setting_value)~'^[0-9]{1,4}$' and trim(o.setting_value)::int<="
        +NonComplianceResource.MAX_LATE_COVERAGE_GRACE_MINUTES+" then trim(o.setting_value)::int end from operational_setting o"
        +" where o.instance_country_id=ls.instance_country_id and o.setting_key='"+NonComplianceResource.LATE_COVERAGE_GRACE_SETTING+"'),"
        +NonComplianceResource.DEFAULT_LATE_COVERAGE_GRACE_MINUTES+")";

    /** Relevo (alias s = operator_relief_submission) con alguna foto rechazada por VISINT. */
    static final String RELIEF_VISINT_FAILED="""
        EXISTS(SELECT 1 FROM task_execution tv JOIN visual_review vv ON vv.task_execution_id=tv.id AND vv.instance_country_id=tv.instance_country_id
                WHERE tv.instance_country_id=s.instance_country_id AND tv.group_id=s.id AND vv.status='FAILED' AND vv.validation_type IS DISTINCT FROM 'UNIFORM')""";

    /**
     * Relevo enviado (alias s = operator_relief_submission): «Efectuado (con obs)» si se envió tarde, si se recibió con un
     * activo dañado o no encontrado (los dos motivos de ConsoleStateFilter.reliefReason) o si VISINT rechazó alguna de sus fotos.
     */
    static final String RELIEF_SUBMITTED_MANAGEMENT="CASE WHEN "+ConsoleStateFilter.lateRelief("s.id").replace(":lateCoverageGrace",LATE_COVERAGE_GRACE_SQL)
        +" OR "+ConsoleStateFilter.inventoryObserved("s.instance_country_id","s.id")+" OR "+RELIEF_VISINT_FAILED+"""
         THEN 'Efectuado (con obs)' ELSE 'Efectuado' END""";

    /**
     * Asignación tardía (alias a, sh): el Agente quedó asignado después del inicio del turno. Como la Consola («Asignación tardía»
     * en NonComplianceResource.SQL y NC_MANAGEMENT), su relevo sin enviar queda «Tardío» aunque pasen T+120 o el turno cierre.
     */
    static final String LATE_ASSIGNMENT=NonComplianceResource.ASSIGNED_SINCE+">sh.starts_at";

    /**
     * Relevo iniciado y sin enviar (alias st, sh = su turno): «En curso» antes de la hora de inicio; desde ahí es la falta de la
     * Consola, «Tardío» hasta T+120 y «No efectuado» después (mismo tramo que el detalle de Relevos vencidos), salvo la asignación
     * tardía, que sigue «Tardío».
     */
    static final String RELIEF_STARTED_MANAGEMENT="CASE WHEN sh.starts_at IS NULL OR sh.starts_at>=now() THEN 'En curso'"
        +" WHEN EXISTS(SELECT 1 FROM operational_assignment a WHERE a.id=st.assignment_id AND a.instance_country_id=st.instance_country_id AND "
        +LATE_ASSIGNMENT+") THEN 'Tardío' WHEN "
        +NonComplianceResource.reliefLateExpired("now()")+" THEN 'No efectuado' ELSE 'Tardío' END";

    /**
     * Patrulla (alias pe, d = su definición): «En curso» sin cerrar; «No efectuado» si quedó no ejecutada o se cerró sin ningún hito
     * (la «Patrulla omitida» de Incumplimientos); «Efectuado parcialmente» si no completó los hitos; si no, «Efectuado».
     */
    static final String PATROL_MANAGEMENT="""
        CASE WHEN pe.finished_at IS NULL THEN 'En curso'
             WHEN pe.result='NO_EJECUTADA' OR (%s) THEN 'No efectuado'
             ELSE CASE WHEN pe.result='INCOMPLETA' THEN 'Efectuado parcialmente' ELSE 'Efectuado' END
               ||CASE WHEN EXISTS(SELECT 1 FROM task_execution tx WHERE tx.instance_country_id=pe.instance_country_id
                                    AND tx.patrol_execution_id=pe.id
                                    AND EXISTS(SELECT 1 FROM visual_review vx WHERE vx.task_execution_id=tx.id
                                                 AND vx.instance_country_id=tx.instance_country_id AND vx.status='FAILED'))
                      THEN ' (con obs)' ELSE '' END END""".formatted(NonComplianceResource.OMITTED_PATROL_EXECUTION.replace("pd.","d."));

    /*
     * Relevo programado (alias de NonComplianceResource.BASE: a, sh, ap, p, pt, co, e): turno con Agente y plan publicado cuyo
     * relevo ya se abrió (T−59) y que el Agente todavía no inició ni envió. Es la misma fila que, al iniciarse o enviarse, pasa a
     * ser el relevo iniciado o el registrado, así que cada relevo tiene una sola fila que cambia de estado, como en la Consola.
     */
    static final String SCHEDULED_RELIEF_PREFIX="scheduled-relief-";
    /** «Puestos con registros» cuenta lo que el puesto registró: el relevo programado todavía no es un registro. */
    static final String NOT_SCHEDULED=" id not like '"+SCHEDULED_RELIEF_PREFIX+"%' ";
    static final String SCHEDULED_RELIEF_WHERE=
        " a.status<>'REMOVED' and coalesce(a.actual_employee_id,a.employee_id) is not null"
        +" and sh.starts_at-make_interval(mins=>"+ConsoleCaseResource.RELIEF_OPENS_MINUTES+")<=now()"
        +" and sh.ends_at>("+NonComplianceResource.ASSIGNED_SINCE+")"
        +" and not exists(select 1 from operator_relief_start rs where rs.instance_country_id=a.instance_country_id and rs.assignment_id=a.id)"
        +" and not exists(select 1 from operator_relief_submission rv where rv.instance_country_id=a.instance_country_id and rv.assignment_id=a.id)\n";
    /** Estado interno: PENDING antes de T; OVERDUE (vencido) de T a T+120; MISSING (faltante) después. */
    static final String SCHEDULED_RELIEF_STATUS="CASE WHEN sh.starts_at>now() THEN 'PENDING' WHEN "
        +NonComplianceResource.reliefLateExpired("now()")+" THEN 'MISSING' ELSE 'OVERDUE' END";
    /**
     * Pizarra: «Pendiente» de T−59 a T−10; «Tardío» desde T−10 (la alerta de la Consola) hasta T+120; después «No efectuado».
     * Con asignación tardía queda «Tardío», como en la Consola.
     */
    static final String SCHEDULED_RELIEF_MANAGEMENT="CASE WHEN now()<sh.starts_at-make_interval(mins=>"+NonComplianceResource.RELIEF_LATE_FROM_MINUTES
        +") THEN 'Pendiente' WHEN "+LATE_ASSIGNMENT+" THEN 'Tardío' WHEN "+NonComplianceResource.reliefLateExpired("now()")+" THEN 'No efectuado' ELSE 'Tardío' END";
    /** Detalle (source SCHEDULED) del relevo programado: no está en la vista consignment_execution_inbox. */
    static final String SCHEDULED_RELIEF_DATA="select a.id::text,jsonb_build_object('source','SCHEDULED','data',jsonb_build_object("
        +"'assignmentId',a.id,'postName',p.name,'pointName',pt.name,'clientName',pt.client_name,'city',pt.city,'companyName',co.name,"
        +"'companyCode',co.code,'employeeName',e.full_name,'scheduledAt',sh.starts_at,'shiftEndsAt',sh.ends_at,"
        +"'shiftCode',coalesce(nullif(sh.shift_code,''),nullif(sh.shift_name,'')),'status',"+SCHEDULED_RELIEF_STATUS+"))::text\n"
        +NonComplianceResource.BASE+" where a.instance_country_id=:tenant and pt.company_id in (:companies) and a.id in (:keys) and"
        +SCHEDULED_RELIEF_WHERE;

    /*
     * «No efectuado» que la Consola lista en Incumplimientos y que no están en la vista: la consigna ad hoc que el Agente marcó
     * NO_CUMPLIDA y la patrulla programada que omitió. Mismas condiciones que la Consola (NonComplianceResource.SQL): el turno tuvo
     * relevo registrado (sin relevo solo cuenta el relevo) y la falta vence después de la cobertura tardía del Agente, o ya tiene
     * un incidente emitido.
     * Alias del turno: a, sh, ap, p, pt, co, e (el Agente que cometió la falta, como la Consola).
     */
    static final String MISSED_CONSIGNMENT_PREFIX="missed-consignment-",OMITTED_PATROL_PREFIX="omitted-patrol-";
    private static String reachable(String dueAt){
        return NonComplianceResource.reachable(NonComplianceResource.ASSIGNED_SINCE,"sh.starts_at",dueAt)
            .replace(":lateCoverageGrace",LATE_COVERAGE_GRACE_SQL.replace("ls.instance_country_id","a.instance_country_id"));
    }
    private static final String SHIFT_RELIEVED=" and exists(select 1 from operator_relief_submission rs where rs.instance_country_id=a.instance_country_id and rs.assignment_id=a.id)";
    static final String MISSED_CONSIGNMENT_FROM="""
         FROM consignment_compliance cc
         JOIN consignment cs ON cs.id=cc.consignment_id AND cs.instance_country_id=cc.instance_country_id
         LEFT JOIN consignment_protocol cp ON cp.id=cc.protocol_id AND cp.instance_country_id=cc.instance_country_id
         JOIN operational_assignment a ON a.id=cc.assignment_id AND a.instance_country_id=cc.instance_country_id
        """+NonComplianceResource.faultBase("cc")+" WHERE cc.result='NO_CUMPLIDA' and ("+reachable("sh.ends_at")+" or "+NonComplianceResource.hasIncident("CONSIGNA","cc.id")+")"+SHIFT_RELIEVED+"\n";
    static final String OMITTED_PATROL_FROM="""
         FROM operator_shift_patrol_omission om
         JOIN patrol_definition pd ON pd.id=om.patrol_definition_id AND pd.instance_country_id=om.instance_country_id
         JOIN operational_assignment a ON a.id=om.assignment_id AND a.instance_country_id=om.instance_country_id
        """+NonComplianceResource.faultBase("om")+" WHERE ("+reachable("om.window_end")+" or "+NonComplianceResource.hasIncident("PATRULLA","om.id")+")"+SHIFT_RELIEVED+"\n";
    private static final String PLACE_DATA="'clientName',pt.client_name,'companyName',co.name,'companyCode',co.code,'city',pt.city,'pointName',pt.name,'postName',p.name,"
        +"'status','MISSING',";
    static final String MISSED_CONSIGNMENT_DATA="select cc.id::text,jsonb_build_object('source','MISSED_CONSIGNMENT','data',jsonb_build_object("
        +"'id',cc.id,'code',cs.code,'title',cs.title,'instruction',cs.instruction,'priority',cs.priority,'protocolCode',cp.code,'protocolName',cp.name,"
        +"'responsible',coalesce(nullif(btrim(e.full_name),''),cc.username),'occurredAt',coalesce(cc.occurred_at,cc.created_at),"
        +"'comment',cc.comment,'photoCount',cc.photo_count,"+PLACE_DATA+"'shiftEndsAt',sh.ends_at))::text"+MISSED_CONSIGNMENT_FROM
        +" and cc.instance_country_id=:tenant and pt.company_id in (:companies) and cc.id in (:keys)";
    static final String OMITTED_PATROL_DATA="select om.id::text,jsonb_build_object('source','OMITTED_PATROL','data',jsonb_build_object("
        +"'id',om.id,'code',pd.code,'name',pd.name,'responsible',coalesce(nullif(btrim(e.full_name),''),'Agente sin ficha'),"
        +"'windowStart',om.window_start,'windowEnd',om.window_end,"+PLACE_DATA+"'shiftEndsAt',sh.ends_at))::text"+OMITTED_PATROL_FROM
        +" and om.instance_country_id=:tenant and pt.company_id in (:companies) and om.id in (:keys)";
    /** Filas que solo tiene la bandeja de Comando (no la vista ni la API de clientes): prefijo de su id → consulta de su detalle. */
    static final Map<String,String> TRAY_ONLY_DATA=Map.of(SCHEDULED_RELIEF_PREFIX,SCHEDULED_RELIEF_DATA,
        MISSED_CONSIGNMENT_PREFIX,MISSED_CONSIGNMENT_DATA,OMITTED_PATROL_PREFIX,OMITTED_PATROL_DATA);
    static String trayOnlyPrefix(String id){
        for(String prefix:TRAY_ONLY_DATA.keySet())if(id.startsWith(prefix))return prefix;
        return null;
    }

    /** «(con obs)» solo cuando visintFailed: alguna foto de la ejecución no alcanzó el umbral de VISINT. El comentario del Agente no cuenta. */
    static String effected(String visintFailed){
        return "'Efectuado'||CASE WHEN "+visintFailed+" THEN ' (con obs)' ELSE '' END";
    }

    /** Consigna ad-hoc (alias cc) con alguna evidencia rechazada por VISINT. */
    static final String ADHOC_VISINT_FAILED="""
        EXISTS(SELECT 1 FROM consignment_evidence ce
                 JOIN task_execution te ON te.instance_country_id=cc.instance_country_id AND te.target_type='CONSIGNMENT_EVIDENCE'
                  AND te.target_id=ce.id AND te.group_id=cc.assignment_id
                 JOIN visual_review vr ON vr.task_execution_id=te.id AND vr.instance_country_id=te.instance_country_id
                WHERE ce.consignment_id=cc.consignment_id AND ce.instance_country_id=cc.instance_country_id AND vr.status='FAILED')""";

    /**
     * Índice liviano de la bandeja: mismas fuentes, filas y columnas de filtro que la vista
     * consignment_execution_inbox (V187, redefinida en V191 con el relevo iniciado "En curso"), pero sin la columna {@code data} ni sus subconsultas por fila (fotos, hitos,
     * línea de tiempo). Postgres no descarta columnas que no se usan en un UNION ALL, así que filtrar, contar y paginar
     * sobre la vista completa armaba el detalle de todo el rango. Aquí solo se filtra y ordena; el detalle se pide a la
     * vista por id y únicamente para las filas de la página.
     * <p>Diferencia deliberada con V187: el responsable del relevo sale de employee_operational_snapshot y no de
     * context_json (texto de ~38 KB por relevo que había que interpretar en cada consulta). El detalle ({@code data})
     * sigue mostrando el nombre guardado en el relevo.
     * <p>Una patrulla cerrada tiene estado de ejecución COMPLETED aunque su resultado operativo sea INCOMPLETA.
     * El resultado de cumplimiento se presenta por separado y no altera el estado de ejecución.
     * <p>Tercera: el relevo solo iniciado pasa a OVERDUE ("Vencido") según {@link #RELIEF_STARTED_STATUS}; la vista
     * lo deja IN_PROGRESS y {@link #items} corrige {@code data.status} con el estado del índice.
     * <p>Si se agrega o cambia una fuente en la vista, hay que replicarlo aquí: el test de equivalencia lo detecta.
     */
    public static final String INDEX_SQL=indexSql(false,false);
    /**
     * Bandeja de Comando: el índice más las filas que no están en la vista ni en la API de clientes ({@link #TRAY_ONLY_DATA}):
     * el relevo programado todavía sin iniciar, la consigna ad hoc no cumplida y la patrulla omitida. {@link #INDEX_SQL} sigue igual a la vista.
     */
    static final String TRAY_SQL=indexSql(false,true);
    /**
     * La bandeja con la columna {@code management} (estado de la pizarra). Va aparte porque Postgres no descarta las columnas
     * que no se usan en este UNION ALL: sin ella calcularía el relevo tardío y las observaciones de todo el rango.
     * Se usa al filtrar por ese estado y para leerlo de las filas pedidas (el filtro por id se aplica antes de calcularlo).
     */
    static final String MANAGED_INDEX_SQL=indexSql(true,true);
    /** Bandeja que necesita el filtro: con management solo si se filtra por él. */
    static String index(Filters f){return management(f)!=null?MANAGED_INDEX_SQL:TRAY_SQL;}
    private static String management(boolean on,String expression){return on?",\n         "+expression:"";}

    private static String scheduledReliefs(boolean m){return "UNION ALL\n        SELECT '"+SCHEDULED_RELIEF_PREFIX+"'||a.id::text, a.instance_country_id, pt.company_id, p.id,"+"""

         'RELIEF', 'REL-'||upper(left(a.id::text,8)), 'Relevo de puesto', sh.starts_at,
         """+SCHEDULED_RELIEF_STATUS+"""
         , coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(co.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(p.name,''),'—'), coalesce(nullif(btrim(e.full_name),''),'Agente sin ficha')"""+management(m,SCHEDULED_RELIEF_MANAGEMENT)+"""

        """+NonComplianceResource.BASE+"""
         WHERE """+SCHEDULED_RELIEF_WHERE
        +"UNION ALL\n        SELECT '"+MISSED_CONSIGNMENT_PREFIX+"'||cc.id::text, cc.instance_country_id, pt.company_id, p.id,\n"+"""
         'ADHOC', cs.code, cs.title, coalesce(cc.occurred_at,cc.created_at), 'MISSING',
         coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(co.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(p.name,''),'—'), coalesce(nullif(btrim(e.full_name),''),cc.username,'Agente sin ficha')"""
        +management(m,"'No efectuado'::text")+"\n"+MISSED_CONSIGNMENT_FROM
        +"UNION ALL\n        SELECT '"+OMITTED_PATROL_PREFIX+"'||om.id::text, om.instance_country_id, pt.company_id, p.id,\n"+"""
         'PATROL', pd.code, pd.name, om.window_start, 'MISSING',
         coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(co.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(p.name,''),'—'), coalesce(nullif(btrim(e.full_name),''),'Agente sin ficha')"""
        +management(m,"'No efectuado'::text")+"\n"+OMITTED_PATROL_FROM;
    }

    private static String indexSql(boolean m,boolean scheduled){return """
        (
        SELECT 'opr-review-'||r.id::text AS id, r.instance_country_id, pt.company_id, po.id AS post_id,
         'ADHOC'::text AS type, 'OPR-'||upper(left(r.id::text,8)) AS code, r.title AS name, r.submitted_at AS started_at,
         'PENDING'::text AS status, coalesce(nullif(pt.client_name,''),'—') AS client, coalesce(nullif(c.name,''),'—') AS company,
         coalesce(nullif(pt.city,''),'—') AS city, coalesce(nullif(pt.name,''),'—') AS point,
         coalesce(nullif(po.name,''),'—') AS post,
         coalesce(nullif(btrim(e.full_name),''),nullif(btrim(r.username),''),'Operador') AS responsible"""+management(m,"'Pendiente'::text AS management")+"""

         FROM operator_consignment_review_request r
         JOIN post po ON po.id=r.post_id AND po.instance_country_id=r.instance_country_id
         JOIN point pt ON pt.id=r.point_id AND pt.instance_country_id=r.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=r.employee_id AND e.instance_country_id=r.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=r.instance_country_id
         WHERE r.status='PENDING'
        UNION ALL
        SELECT 'protocol-compliance-'||cc.id::text, cc.instance_country_id, pt.company_id, po.id,
         'ADHOC', cs.code, cs.title, coalesce(cc.executed_at,cc.confirmed_at),
         'COMPLETED', coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,cc.username,'Operador')"""+management(m,effected(ADHOC_VISINT_FAILED))+"""

         FROM consignment_compliance cc
         JOIN consignment cs ON cs.id=cc.consignment_id AND cs.instance_country_id=cc.instance_country_id
         JOIN consignment_protocol cp ON cp.id=cc.protocol_id AND cp.instance_country_id=cc.instance_country_id
         JOIN operational_assignment a ON a.id=cc.assignment_id AND a.instance_country_id=cc.instance_country_id
         JOIN shift_occurrence sh ON sh.id=a.shift_occurrence_id AND sh.instance_country_id=a.instance_country_id
         JOIN post po ON po.id=sh.post_id AND po.instance_country_id=sh.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=po.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=cc.employee_id AND e.instance_country_id=cc.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=cc.instance_country_id
         WHERE cc.result='CUMPLIDA'
        UNION ALL
        SELECT 'relief-'||s.id::text, s.instance_country_id, pt.company_id, po.id,
         'RELIEF', 'REL-'||upper(left(s.id::text,8)), 'Relevo de puesto', coalesce(st.started_at,r.executed_at,s.received_at),
         'COMPLETED', coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,s.username,'Operador')"""+management(m,RELIEF_SUBMITTED_MANAGEMENT)+"""

         FROM operator_relief_submission s
         JOIN relief_event r ON r.id=s.id AND r.instance_country_id=s.instance_country_id
         JOIN post po ON po.id=r.post_id AND po.instance_country_id=s.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=s.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=s.employee_id AND e.instance_country_id=s.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=s.instance_country_id
         LEFT JOIN operator_relief_start st ON st.instance_country_id=s.instance_country_id AND st.assignment_id=s.assignment_id
        UNION ALL
        SELECT 'relief-'||s.id::text, s.instance_country_id, cp.company_id, cp.id,
         'RELIEF', 'REL-'||upper(left(s.id::text,8)), 'Relevo de coordinación', coalesce(st.started_at,r.executed_at,s.received_at),
         'COMPLETED', '—', coalesce(nullif(c.name,''),'—'), '—', 'Coordinación',
         coalesce(nullif(cp.name,''),'—'), coalesce(e.full_name,s.username,'Operador')"""+management(m,RELIEF_SUBMITTED_MANAGEMENT)+"""

         FROM operator_relief_submission s
         JOIN relief_event r ON r.id=s.id AND r.instance_country_id=s.instance_country_id
         JOIN coordination_post cp ON cp.id=r.coordination_post_id AND cp.instance_country_id=s.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=s.employee_id AND e.instance_country_id=s.instance_country_id
         LEFT JOIN company c ON c.id=cp.company_id AND c.instance_country_id=s.instance_country_id
         LEFT JOIN operator_relief_start st ON st.instance_country_id=s.instance_country_id AND st.assignment_id=s.assignment_id
         WHERE cp.post_type IN ('MONITORING','SUPERVISION')
        UNION ALL
        SELECT 'relief-'||st.id::text, st.instance_country_id, pt.company_id, po.id,
         'RELIEF', 'REL-'||upper(left(st.id::text,8)), 'Relevo de puesto', st.started_at,
         """+RELIEF_STARTED_STATUS+"""
         , coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,st.username,'Operador')"""+management(m,RELIEF_STARTED_MANAGEMENT)+"""

         FROM operator_relief_start st
         LEFT JOIN shift_occurrence sh ON sh.id=st.shift_occurrence_id AND sh.instance_country_id=st.instance_country_id
         JOIN post po ON po.id=st.post_id AND po.instance_country_id=st.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=st.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=st.employee_id AND e.instance_country_id=st.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=st.instance_country_id
         WHERE NOT EXISTS (SELECT 1 FROM operator_relief_submission s WHERE s.instance_country_id=st.instance_country_id AND s.assignment_id=st.assignment_id)
        UNION ALL
        SELECT 'relief-'||st.id::text, st.instance_country_id, cp.company_id, cp.id,
         'RELIEF', 'REL-'||upper(left(st.id::text,8)), 'Relevo de coordinación', st.started_at,
         """+RELIEF_STARTED_STATUS+"""
         , '—', coalesce(nullif(c.name,''),'—'), '—', 'Coordinación',
         coalesce(nullif(cp.name,''),'—'), coalesce(e.full_name,st.username,'Operador')"""+management(m,RELIEF_STARTED_MANAGEMENT)+"""

         FROM operator_relief_start st
         LEFT JOIN shift_occurrence sh ON sh.id=st.shift_occurrence_id AND sh.instance_country_id=st.instance_country_id
         JOIN coordination_post cp ON cp.id=st.coordination_post_id AND cp.instance_country_id=st.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=st.employee_id AND e.instance_country_id=st.instance_country_id
         LEFT JOIN company c ON c.id=cp.company_id AND c.instance_country_id=st.instance_country_id
         WHERE cp.post_type IN ('MONITORING','SUPERVISION')
           AND NOT EXISTS (SELECT 1 FROM operator_relief_submission s WHERE s.instance_country_id=st.instance_country_id AND s.assignment_id=st.assignment_id)
        UNION ALL
        SELECT 'post-closure-'||cl.id::text, cl.instance_country_id, pt.company_id, po.id,
         'RELIEF', 'REL-'||upper(left(cl.id::text,8)), 'Cierre de puesto', cl.confirmed_at,
         'COMPLETED', coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,'Agente de seguridad')"""+management(m,"'Efectuado'::text")+"""

         FROM operator_post_closure cl
         JOIN post po ON po.id=cl.post_id AND po.instance_country_id=cl.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=cl.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=cl.employee_id AND e.instance_country_id=cl.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=cl.instance_country_id
        UNION ALL
        SELECT 'patrol-execution-'||pe.id::text, pe.instance_country_id, pt.company_id, po.id,
         'PATROL', d.code, d.name, pe.started_at,
         CASE WHEN pe.finished_at IS NOT NULL THEN 'COMPLETED' ELSE 'IN_PROGRESS' END,
         coalesce(nullif(pt.client_name,''),'—'), coalesce(nullif(c.name,''),'—'),
         coalesce(nullif(pt.city,''),'—'), coalesce(nullif(pt.name,''),'—'),
         coalesce(nullif(po.name,''),'—'), coalesce(e.full_name,'Operador')"""+management(m,PATROL_MANAGEMENT)+"""

         FROM patrol_execution pe
         JOIN patrol_plan pl ON pl.id=pe.patrol_plan_id AND pl.instance_country_id=pe.instance_country_id
         JOIN patrol_definition d ON d.id=pl.patrol_definition_id AND d.instance_country_id=pe.instance_country_id
         JOIN patrol_protocol pr ON pr.id=d.protocol_id AND pr.instance_country_id=pe.instance_country_id
         JOIN post po ON po.id=pl.post_id AND po.instance_country_id=pe.instance_country_id
         JOIN point pt ON pt.id=po.point_id AND pt.instance_country_id=pe.instance_country_id
         LEFT JOIN employee_operational_snapshot e ON e.employee_id=pe.employee_id AND e.instance_country_id=pe.instance_country_id
         LEFT JOIN company c ON c.id=pt.company_id AND c.instance_country_id=pe.instance_country_id
        """+(scheduled?scheduledReliefs(m):"")+"""
        ) inbox_index
        """;}

    /** Ids por consulta de detalle: una lista corta de literales se lleva a cada fuente y se busca solo esas filas. */
    static final int DETAIL_CHUNK=500;

    @GET
    public ObjectNode list(@BeanParam Filters filters,@QueryParam("page") @DefaultValue("0") int page,
                           @QueryParam("size") @DefaultValue("20") int size) {
        if(page<0||size<1||size>100)throw new BadRequestException("Página o tamaño inválido.");
        Predicate predicate=predicate(filters);
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        ObjectNode result=mapper.createObjectNode().put("total",0).put("page",page).put("size",size);
        result.putArray("items");
        if(companies.isEmpty())return result;
        // Paso 1: total e ids de la página sobre el índice liviano (count y página comparten el mismo snapshot).
        String sql="""
            with filtered as materialized (
              select id,started_at,status from """+index(filters)+"""
              where instance_country_id=:tenant and company_id in (:companies)
            """+predicate.sql()+"""
            )
            select (select count(*) from filtered),coalesce((
              select jsonb_agg(jsonb_build_array(p.id,p.status) order by p.started_at desc,p.id) from (
                select id,started_at,status from filtered order by started_at desc,id limit :size offset :offset) p
            ),'[]'::jsonb)::text
            """;
        Query q=scopedQuery(sql,companies,predicate.parameters()).setParameter("size",size).setParameter("offset",(long)page*size);
        Object[] row=(Object[])q.getSingleResult();
        result.put("total",((Number)row[0]).longValue());
        // Paso 2: detalle solo de esas filas.
        result.set("items",items(ids(row[1]),companies));
        return result;
    }

    /** Filas por petición al exportar: la pantalla pide los bloques siguientes con offset hasta completar el total. */
    static final int EXPORT_LIMIT=10_000;

    @GET @Path("/export")
    public JsonNode export(@BeanParam Filters filters,@QueryParam("offset") @DefaultValue("0") int offset,
                           @QueryParam("limit") @DefaultValue("10000") int limit) {
        if(offset<0||limit<1||limit>EXPORT_LIMIT)throw new BadRequestException("offset o limit inválido (limit entre 1 y "+EXPORT_LIMIT+").");
        Predicate predicate=predicate(filters);
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty())return mapper.createArrayNode();
        Object ids=scopedQuery("""
            select coalesce(jsonb_agg(jsonb_build_array(p.id,p.status) order by p.started_at desc,p.id),'[]'::jsonb)::text from (
              select id,started_at,status from """+index(filters)+"""
              where instance_country_id=:tenant and company_id in (:companies)
            """+predicate.sql()+"""
              order by started_at desc,id limit :exportLimit offset :exportOffset
            ) p
            """,companies,predicate.parameters()).setParameter("exportLimit",limit).setParameter("exportOffset",(long)offset).getSingleResult();
        return items(ids(ids),companies);
    }

    /** Ids de la página en orden y cuáles están vencidos según el índice ({@code [[id,status],...]}). */
    record Page(List<String> ids,Set<String> overdue) {}

    private Page ids(Object raw) {
        List<String> ids=new ArrayList<>();
        Set<String> overdue=new HashSet<>();
        json(raw).forEach(pair->{
            ids.add(pair.get(0).asText());
            if("OVERDUE".equals(pair.get(1).asText()))overdue.add(pair.get(0).asText());
        });
        return new Page(ids,overdue);
    }

    /**
     * Detalle ({@code source} + {@code data}) de la vista para los ids dados, en el mismo orden. El filtro por id se
     * aplica en cada fuente antes de armar {@code data}, así que el costo depende de las filas pedidas y no del rango.
     * La vista no sabe de vencimientos: a las filas vencidas del índice se les pone {@code data.status=OVERDUE}.
     */
    private ArrayNode items(Page page,Set<UUID> companies) {
        List<String> ids=page.ids();
        Map<String,JsonNode> found=new HashMap<>();
        List<String> fromView=ids.stream().filter(id->trayOnlyPrefix(id)==null).toList();
        for(int from=0;from<fromView.size();from+=DETAIL_CHUNK){
            List<String> chunk=fromView.subList(from,Math.min(fromView.size(),from+DETAIL_CHUNK));
            @SuppressWarnings("unchecked") List<Object[]> rows=scopedQuery("""
                select id,jsonb_build_object('source',source,'data',data)::text from consignment_execution_inbox
                where instance_country_id=:tenant and company_id in (:companies) and id in (:ids)
                """,companies,Map.of("ids",chunk)).getResultList();
            for(Object[] r:rows)found.put((String)r[0],json(r[1]));
        }
        found.putAll(trayOnlyData(ids,companies));
        Map<String,String> management=managementOf(ids,companies);
        Map<String,String> cases=consoleCaseOf(em,tenant.instanceCountryId(),ids);
        ArrayNode items=mapper.createArrayNode();
        // Una fila que desaparece entre el conteo y el detalle se omite en vez de fallar.
        for(String id:ids){
            JsonNode item=found.get(id);
            if(item==null)continue;
            if(item.get("data") instanceof ObjectNode data){
                if(page.overdue().contains(id))data.put("status","OVERDUE");
                data.put("management",management.get(id));
                if(cases.containsKey(id))data.put("caseId",cases.get(id));
            }
            items.add(item);
        }
        return items;
    }

    /** Detalle de las filas que solo tiene la bandeja ({@link #TRAY_ONLY_DATA}); el resto de los ids se ignora. */
    private Map<String,JsonNode> trayOnlyData(List<String> ids,Set<UUID> companies) {
        Map<String,List<UUID>> keys=new HashMap<>();
        for(String id:ids){
            String prefix=trayOnlyPrefix(id);
            if(prefix==null)continue;
            try{keys.computeIfAbsent(prefix,k->new ArrayList<>()).add(UUID.fromString(id.substring(prefix.length())));}
            catch(IllegalArgumentException ignored){/* id ajeno */}
        }
        Map<String,JsonNode> out=new HashMap<>();
        keys.forEach((prefix,list)->{
            for(int from=0;from<list.size();from+=DETAIL_CHUNK){
                @SuppressWarnings("unchecked") List<Object[]> rows=scopedQuery(TRAY_ONLY_DATA.get(prefix),companies,
                    Map.of("keys",list.subList(from,Math.min(list.size(),from+DETAIL_CHUNK)))).getResultList();
                for(Object[] r:rows)out.put(prefix+r[0],json(r[1]));
            }
        });
        return out;
    }

    /**
     * Estado de ejecución de la pizarra (columna management del índice) de las filas dadas. Se pide aparte y solo para esas
     * filas: calcularlo para todo el rango (relevo tardío, observaciones) encarecería el conteo y la página.
     */
    private Map<String,String> managementOf(List<String> ids,Set<UUID> companies) {
        return managementOf(em,tenant.instanceCountryId(),companies,ids);
    }

    /** Igual, para otros recursos de la bandeja (detalle del relevo). */
    static Map<String,String> managementOf(EntityManager em,UUID tenant,Set<UUID> companies,List<String> ids) {
        Map<String,String> out=new HashMap<>();
        for(int from=0;from<ids.size();from+=DETAIL_CHUNK){
            List<String> chunk=ids.subList(from,Math.min(ids.size(),from+DETAIL_CHUNK));
            @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("select id,management from "+MANAGED_INDEX_SQL
                +" where instance_country_id=:tenant and company_id in (:companies) and id in (:ids)")
                .setParameter("tenant",tenant).setParameter("companies",companies).setParameter("ids",chunk).getResultList();
            for(Object[] r:rows)out.put((String)r[0],(String)r[1]);
        }
        return out;
    }

    /**
     * Caso de la Consola de cada fila, para mostrar su mismo «Historial / Trazabilidad» (GET /api/console/cases/{caseId}/timeline):
     * el relevo (programado, iniciado o registrado) por su asignación, la consigna no cumplida y la patrulla omitida por su id.
     * Las demás filas no tienen caso en la Consola y conservan sus hitos.
     */
    static Map<String,String> consoleCaseOf(EntityManager em,UUID tenant,List<String> ids) {
        Map<String,String> out=new HashMap<>();
        Map<UUID,String> reliefs=new HashMap<>();
        for(String id:ids){
            String prefix=trayOnlyPrefix(id);
            String key=prefix!=null?id.substring(prefix.length()):id.startsWith("relief-")?id.substring("relief-".length()):null;
            UUID uuid;
            try{uuid=key==null?null:UUID.fromString(key);}catch(IllegalArgumentException e){uuid=null;}
            if(uuid==null)continue;
            if(SCHEDULED_RELIEF_PREFIX.equals(prefix))out.put(id,"execution:PRE:"+uuid);
            else if(MISSED_CONSIGNMENT_PREFIX.equals(prefix))out.put(id,"noncompliance:CONSIGNA:"+uuid);
            else if(OMITTED_PATROL_PREFIX.equals(prefix))out.put(id,"noncompliance:PATRULLA:"+uuid);
            else if(prefix==null)reliefs.put(uuid,id);
        }
        List<UUID> keys=new ArrayList<>(reliefs.keySet());
        for(int from=0;from<keys.size();from+=DETAIL_CHUNK){
            // Relevo registrado (por el envío) o solo iniciado (por el inicio): su asignación es el caso de la Consola. Solo con su
            // turno, que es lo que la Consola necesita para armar el historial (sin él, la fila conserva sus hitos).
            @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
                select x.id, x.assignment_id from (
                  select s.id, s.assignment_id from operator_relief_submission s where s.instance_country_id=:tenant and s.id in (:ids)
                  union all
                  select st.id, st.assignment_id from operator_relief_start st where st.instance_country_id=:tenant and st.id in (:ids)) x
                join operational_assignment a on a.id=x.assignment_id and a.instance_country_id=:tenant
                join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
                """).setParameter("tenant",tenant).setParameter("ids",keys.subList(from,Math.min(keys.size(),from+DETAIL_CHUNK))).getResultList();
            for(Object[] r:rows)out.put(reliefs.get(UUID.fromString(r[0].toString())),"execution:REL:"+r[1]);
        }
        return out;
    }

    @GET @Path("/item/{id}")
    public JsonNode detail(@PathParam("id") String id) {
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty())throw new NotFoundException("Ejecución no encontrada en tu alcance.");
        JsonNode item;
        if(trayOnlyPrefix(id)!=null){
            // El relevo programado se resuelve por su asignación; ya iniciado o enviado, el caso sigue en su otra fila.
            item=trayOnlyData(List.of(id),companies).get(id);
            if(item==null)throw new NotFoundException("Ejecución no encontrada en tu alcance.");
        }else{
            List<?> rows=scopedQuery("""
                select jsonb_build_object('source',source,'data',data)::text from consignment_execution_inbox
                where instance_country_id=:tenant and company_id in (:companies) and id=:id
                """,companies,Map.of("id",id)).getResultList();
            if(rows.isEmpty())throw new NotFoundException("Ejecución no encontrada en tu alcance.");
            item=json(rows.getFirst());
        }
        if(item.get("data") instanceof ObjectNode data){
            data.put("management",managementOf(List.of(id),companies).get(id));
            String caseId=consoleCaseOf(em,tenant.instanceCountryId(),List.of(id)).get(id);
            if(caseId!=null)data.put("caseId",caseId);
            if("PATROL".equals(item.path("source").asText())&&id.startsWith(PATROL_EXECUTION_PREFIX))
                data.set("checkpointReviews",patrolCheckpointReviews(UUID.fromString(id.substring(PATROL_EXECUTION_PREFIX.length()))));
        }
        return item;
    }

    static final String PATROL_EXECUTION_PREFIX="patrol-execution-";

    /**
     * Cada hito registrado de la patrulla (uno por hito, como «N/M hitos registrados») con sus capturas en orden: la observación
     * del Agente (la que la deja «Efectuado (con obs)») y su VISINT (resultado, coincidencia frente al umbral de su foto estándar,
     * motivo y la decisión del monitorista). El Agente solo repite la captura si la anterior no cumplió: la última es la que vale.
     * reviewId, executionId y referenceIds (las fotos estándar que se enviaron a VISINT) son para el detalle de la Consola, donde el
     * monitorista decide hito por hito.
     */
    private JsonNode patrolCheckpointReviews(UUID patrolExecutionId) {
        return json(em.createNativeQuery("""
            select coalesce(jsonb_agg(h.item order by h.seq nulls last,h.first_at),'[]'::jsonb)::text from (
              select min(pc.sequence_no) seq,min(x.executed_at) first_at,jsonb_build_object('name',min(pc.name),
                       'referenceId',(select s.id from standard_reference_image s
                                       where s.instance_country_id=:tenant and s.target_type='PATROL_CHECKPOINT' and s.target_id=x.target_id
                                       order by s.position limit 1),
                       'captures',jsonb_agg(jsonb_build_object(
                       'executedAt',x.executed_at,'observation',nullif(btrim(x.observation),''),'photoId',p.id,
                       'visintStatus',r.status,'matchScore',r.match_score,'matchThreshold',r.match_threshold,
                       'reasonCode',r.reason_code,'validationType',r.validation_type,'monitorDecision',r.monitor_decision,
                       'executionId',x.id,'reviewId',r.id,'referenceIds',r.reference_ids)
                     order by x.capture_no,x.executed_at)) item
                from task_execution x
                left join patrol_checkpoint pc on pc.id=x.target_id and pc.instance_country_id=x.instance_country_id
                left join lateral (select v.id,v.status,v.match_score,v.match_threshold,v.reason_code,v.validation_type,v.monitor_decision,
                                          (select jsonb_agg(s.standard_image_id order by s.position) from visual_review_standard s where s.review_id=v.id) reference_ids
                                     from visual_review v
                                    where v.instance_country_id=x.instance_country_id and v.task_execution_id=x.id
                                    order by v.created_at desc limit 1) r on true
                -- Foto que tomó el Agente en esta captura (la misma que sirve /operational-events/{patrulla}/evidences/{id}/content).
                left join lateral (select e.id from task_execution_evidence l
                                     join evidence_object e on e.id=l.evidence_id and e.instance_country_id=x.instance_country_id
                                    where l.task_execution_id=x.id and e.status in ('STORED','ATTACHED') and e.content_type like 'image/%'
                                    order by l.sort_order limit 1) p on true
               where x.instance_country_id=:tenant and x.patrol_execution_id=:execution and x.target_type='PATROL_CHECKPOINT'
               group by x.target_id) h
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("execution",patrolExecutionId).getSingleResult());
    }

    /**
     * Indicadores del período y de los filtros aplicados (los mismos que el listado: compañía, cliente, ciudad, punto, puesto,
     * responsable, búsqueda, tipo y estado). Las opciones de filtro ({@code catalog}) salen solo del período, para que no se
     * reduzcan a lo ya elegido. Sin fechas resume todo el historial sin filtros, que crece sin límite: la pantalla siempre las envía.
     */
    @GET @Path("/summary")
    public JsonNode summary(@BeanParam Filters filters) {
        filters.card=null; // el resumen no cambia al abrir el detalle de una tarjeta
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        boolean dated=filters.operative||(filters.dateFrom!=null&&!filters.dateFrom.isBlank())||(filters.dateTo!=null&&!filters.dateTo.isBlank());
        Map<String,Object> params=new LinkedHashMap<>();
        String rangeSql="",filterSql="";
        ObjectNode operative=null;
        if(dated){
            // Las opciones de filtro salen solo del período: el mismo rango, sin los demás filtros.
            Filters dates=new Filters();dates.dateFrom=filters.dateFrom;dates.dateTo=filters.dateTo;
            ConsoleWindowResource.Window window=filters.operative?consoleWindow.window():null;
            rangeSql=(window!=null?predicate(dates,window):predicate(dates,countryZone.zone())).sql();
            Predicate p=window!=null?predicate(filters,window):predicate(filters,countryZone.zone());
            filterSql=p.sql();params.putAll(p.parameters());
            if(window!=null)operative=mapper.createObjectNode().put("start",window.start().toString()).put("end",window.end().toString()).put("zone",window.zone());
        }
        if(companies.isEmpty()){
            JsonNode empty=json("{\"postsWithRecords\":0,\"metrics\":{\"reliefRunning\":0,\"reliefOverdue\":0,\"patrolRunning\":0,\"adhocActive\":0,\"critical\":0},\"catalog\":[]}");
            if(operative!=null)((ObjectNode)empty).set("operativeWindow",operative);
            return empty;
        }
        // Sobre el índice liviano: no arma data ni lee context_json. Post identity is a UUID, not its display name.
        JsonNode result=json(scopedQuery("""
            with scoped as materialized (
              select id,post_id,type,status,code,name,started_at,company,client,city,point,post,responsible"""
              // El estado de la pizarra solo se calcula si se filtra por él.
              +(management(filters)!=null?",management":"")+"""

              from """+index(filters)+"""
              where instance_country_id=:tenant and company_id in (:companies)
            """+rangeSql+"""
            ), filtered as (
              select * from scoped where true
            """+filterSql+"""
            )
            select jsonb_build_object('postsWithRecords',(select count(distinct post_id) from filtered where """+NOT_SCHEDULED+"""
            ), 'metrics',(select jsonb_build_object(
              'reliefRunning',count(*) filter(where type='RELIEF' and status='IN_PROGRESS'),
              'patrolRunning',count(*) filter(where type='PATROL' and status='IN_PROGRESS'),
              'adhocActive',count(*) filter(where type='ADHOC' and status in ("""+ADHOC_ACTIVE_STATUSES+"""
              )),
              'critical',0) from filtered),
              'catalog',coalesce((select jsonb_agg(to_jsonb(catalog)) from (
                select distinct company,client,city,point,post,responsible from scoped
                order by company,client,city,point,post,responsible
              ) catalog),'[]'::jsonb))::text
            """,companies,params).getSingleResult());
        ((ObjectNode)result.path("metrics")).put("reliefOverdue",cardCount("RELIEF_OVERDUE",dated?filters:null,params,companies));
        ((ObjectNode)result.path("metrics")).put("critical",cardCount("CRITICAL",dated?filters:null,params,companies));
        if(operative!=null)((ObjectNode)result).set("operativeWindow",operative);
        return result;
    }

    /** Resumen solo por período (sin otros filtros). */
    public JsonNode summary(String dateFrom,String dateTo) {
        Filters f=new Filters();f.dateFrom=dateFrom;f.dateTo=dateTo;
        return summary(f);
    }

    /** Consulta de una tarjeta que no sale del índice: filas uniformes (id, kind, post_id, post, post_code, company, client, city, point, responsible, happened_at, detail). */
    record CardQuery(String sql,Map<String,Object> params,List<String> extras) {
        CardQuery(String sql,Map<String,Object> params){this(sql,params,List.of());}
    }

    /**
     * Columnas propias del detalle de Relevos vencidos (respuesta de Gerencia del 16/12, consulta 9): agente programado y reemplazo
     * por separado, llegada real (inicio del relevo en la app del agente efectivo, si existe), estado y estado de cobertura.
     */
    static final List<String> RELIEF_OVERDUE_EXTRAS=List.of("scheduled","replacement","arrived_at","state","coverage");

    static final String CARD_COLUMNS="id,kind,post_id,post,post_code,company,client,city,point,responsible,happened_at,detail";

    /**
     * Fuente única de "Relevos vencidos" y "Alertas críticas": el total de la tarjeta y su detalle cuentan la misma consulta.
     * <ul>
     *   <li>RELIEF_OVERDUE = los "Relevo no realizado" de Consola · Incumplimientos ({@link NonComplianceResource#UNREGISTERED_RELIEF_WHERE}):
     *       turnos con Agente cuyo inicio ya pasó sin relevo registrado, se haya iniciado o no en el teléfono.</li>
     *   <li>CRITICAL = cinco reglas ({@link ConsignmentCardQueries#CRITICAL_SQL}); cada hecho cuenta una sola vez.</li>
     * </ul>
     * El período es por fecha del hecho; sin fechas, todo el historial hasta ahora. {@code f} null = sin filtros.
     * Con filtros aplica los mismos que el listado; devuelve null cuando el tipo o el estado elegidos excluyen la tarjeta.
     */
    private CardQuery cardQuery(String card,Filters f,Map<String,Object> range,Instant now) {
        Map<String,Object> params=new LinkedHashMap<>();
        String inner;
        String management=management(f);
        if("RELIEF_OVERDUE".equals(card)) {
            // Con estado de ejecución elegido: sus filas son «Tardío» o «No efectuado» (columna state), como en la Consola.
            if(f!=null&&(!Set.of("ALL","RELIEF").contains(f.type)||!Set.of("ALL","OVERDUE").contains(f.status)
                ||(management!=null&&!Set.of("Tardío","No efectuado").contains(management))))return null;
            // Vence a la hora de inicio del turno (T), igual que RELIEF_STARTED_STATUS. El detalle dice el tramo con los nombres de
            // Consola: «Tardío» de T a T+120 y «No efectuado» después (NonComplianceResource.RELIEF_LATE_UNTIL_MINUTES). Ambos suman.
            params.put("start",range.getOrDefault("from",Instant.EPOCH));
            params.put("end",range.getOrDefault("to",now));params.put("reliefDue",now);
            inner="""
                select 'rel-'||a.id::text id,'RELIEF' kind,p.id post_id,coalesce(nullif(p.name,''),'—') post,coalesce(nullif(p.code,''),'—') post_code,
                  coalesce(nullif(co.name,''),'—') company,coalesce(nullif(pt.client_name,''),'—') client,coalesce(nullif(pt.city,''),'—') city,
                  coalesce(nullif(pt.name,''),'—') point,coalesce(nullif(btrim(e.full_name),''),'Operador') responsible,sh.starts_at happened_at,
                  'Turno '||coalesce(nullif(sh.shift_code,''),nullif(sh.shift_name,''),'sin código')||': '||case when """
                +" "+LATE_ASSIGNMENT+" "+"""
                   then 'Tardío, asignado después de la hora de inicio y sin relevo registrado.' when """
                +" "+NonComplianceResource.reliefLateExpired(":reliefDue")+"""
                   then 'No efectuado, pasaron más de %1$d minutos desde la hora de inicio sin relevo registrado.'
                   else 'Tardío, sin relevo registrado desde la hora de inicio (hasta T+%1$d).' end detail,
                  coalesce(nullif(btrim((select x.full_name from employee_operational_snapshot x where x.instance_country_id=a.instance_country_id
                    and x.employee_id=a.employee_id)),''),'—') scheduled,
                  case when a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id
                    then coalesce(nullif(btrim(e.full_name),''),'Reemplazo sin nombre') end replacement,
                  (select min(st.started_at) from operator_relief_start st where st.instance_country_id=a.instance_country_id
                    and st.assignment_id=a.id and st.employee_id=coalesce(a.actual_employee_id,a.employee_id)) arrived_at,
                  case when """.formatted(NonComplianceResource.RELIEF_LATE_UNTIL_MINUTES)
                +" "+LATE_ASSIGNMENT+" then 'Tardío' when "+NonComplianceResource.reliefLateExpired(":reliefDue")+"""
                   then 'No efectuado' else 'Tardío' end state,
                  case when sh.ends_at<=:reliefDue then 'Sin cobertura: el turno terminó sin relevo'
                       when a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id
                         then 'Pendiente: reemplazo designado, falta su relevo'
                       else 'Pendiente: falta el relevo del agente' end coverage
                """
                +NonComplianceResource.BASE+NonComplianceResource.UNREGISTERED_RELIEF_WHERE;
        } else if("CRITICAL".equals(card)) {
            // Las alertas no son ejecuciones: no tienen estado de ejecución, así que no entran cuando se filtra por uno.
            if(f!=null&&(!Set.of("ALL","CRITICAL").contains(f.status)||management!=null))return null;
            List<String> kinds=new ArrayList<>();
            for(String[] k:ConsignmentCardQueries.CRITICAL_KINDS) {
                String type=ConsignmentCardQueries.typeOf(k[0]);
                if(f==null||"ALL".equals(f.type)||f.type.equals(type))kinds.add("'"+k[0]+"'");
            }
            if(kinds.isEmpty())return null;
            params.put("now",now);
            params.put("cFrom",range.getOrDefault("from",Instant.EPOCH));
            params.put("cTo",range.getOrDefault("to",now.plus(Duration.ofDays(1))));
            inner="select kind,id,post_id,post,post_code,company,client,city,point,responsible,happened_at,detail from "+ConsignmentCardQueries.CRITICAL_SQL
                +" where company_id in (:companies) and kind in ("+String.join(",",kinds)+") and happened_at<:cTo"
                // Pánico y novedad crítica siguen abiertos hasta resolverse: no salen por antigüedad (el inicio del período no los corta).
                // En la vista operativa tampoco sale la cobertura: solo trae turnos que siguen abiertos, como Coberturas pendientes de la Consola.
                +" and (kind in ('PANICO','NOVEDAD'"+(f!=null&&f.operative?",'COBERTURA'":"")+") or happened_at>=:cFrom)";
        } else throw new BadRequestException("Tarjeta inválida.");
        StringBuilder where=new StringBuilder();
        if(f!=null) {
            Map<String,String> values=new LinkedHashMap<>();
            values.put("company",f.company);values.put("client",f.client);values.put("city",f.city);
            values.put("point",f.point);values.put("post",f.post);values.put("responsible",f.responsible);
            values.forEach((key,value)->{
                if(value!=null&&!value.isEmpty()&&!value.equals("ALL")){where.append(" and ").append(key).append("=:f_").append(key);params.put("f_"+key,value);}
            });
            if(f.query!=null&&!f.query.isBlank()) {
                where.append(" and strpos(lower(concat_ws(' ',post_code,post,client,point,responsible,company,city,detail)),lower(:f_search))>0");
                params.put("f_search",f.query.trim());
            }
            if(management!=null&&"RELIEF_OVERDUE".equals(card)){where.append(" and state=:f_state");params.put("f_state",management);}
        }
        List<String> extras="RELIEF_OVERDUE".equals(card)?RELIEF_OVERDUE_EXTRAS:List.of();
        String columns=CARD_COLUMNS+extras.stream().map(c->","+c).collect(java.util.stream.Collectors.joining());
        return new CardQuery("select "+columns+" from ("+inner+") card_rows where true"+where,params,extras);
    }

    /**
     * Puestos con registros: una fila por puesto con lo que registró en el período (mismo conjunto que la tarjeta).
     * El índice trae también los puestos de coordinación (monitoreo y supervisión), con el id de coordination_post:
     * el resumen los cuenta, así que el detalle no puede exigir que existan en post.
     */
    private CardQuery postsQuery(Predicate predicate) {
        String sql="""
            select g.post_id::text id,'POST' kind,g.post_id,g.post,coalesce(nullif(po.code,''),nullif(cp.code,''),'—') post_code,g.company,g.client,g.city,g.point,
              '—' responsible,g.last_at happened_at,
              g.total||' registros: '||g.relevos||' relevos, '||g.patrullas||' patrullas, '||g.adhoc||' consignas ad-hoc' detail
            from (
              select post_id,max(post) post,max(company) company,max(client) client,max(city) city,max(point) point,max(started_at) last_at,
                     count(*) total,count(*) filter(where type='RELIEF') relevos,count(*) filter(where type='PATROL') patrullas,
                     count(*) filter(where type='ADHOC') adhoc
              from (
                select post_id,type,post,company,client,city,point,started_at,status,code,name,responsible from """
                // La misma bandeja que el número de la tarjeta (con la consigna no cumplida y la patrulla omitida).
                +(predicate.parameters().containsKey("management")?MANAGED_INDEX_SQL:TRAY_SQL)+"""
                where instance_country_id=:tenant and company_id in (:companies) and """+NOT_SCHEDULED+"""
                """+predicate.sql()+"""
              ) f group by post_id
            ) g left join post po on po.id=g.post_id and po.instance_country_id=:tenant
              left join coordination_post cp on cp.id=g.post_id and cp.instance_country_id=:tenant
            """;
        return new CardQuery(sql,predicate.parameters());
    }

    private long cardCount(String card,Filters f,Map<String,Object> range,Set<UUID> companies) {
        CardQuery q=cardQuery(card,f,range,Instant.now());
        if(q==null)return 0;
        return ((Number)scopedQuery("select count(*) from ("+q.sql()+") card_count",companies,q.params()).getSingleResult()).longValue();
    }

    /** Detalle paginado de las tarjetas Puestos con registros (POSTS), Relevos vencidos (RELIEF_OVERDUE) y Alertas críticas (CRITICAL). */
    @GET @Path("/card/{cardId}")
    public ObjectNode cardDetail(@PathParam("cardId") String cardId,@BeanParam Filters filters,
                                 @QueryParam("page") @DefaultValue("0") int page,@QueryParam("size") @DefaultValue("20") int size) {
        if(page<0||size<1||size>100)throw new BadRequestException("Página o tamaño inválido.");
        filters.card=null;
        Predicate predicate=predicate(filters);
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        ObjectNode result=mapper.createObjectNode().put("total",0).put("page",page).put("size",size);
        ArrayNode items=result.putArray("items");
        CardQuery q;
        if("POSTS".equals(cardId))q=postsQuery(predicate);
        else q=cardQuery(cardId,filters,predicate.parameters(),Instant.now());
        if(q==null||companies.isEmpty())return result;
        long total=((Number)scopedQuery("select count(*) from ("+q.sql()+") card_count",companies,q.params()).getSingleResult()).longValue();
        result.put("total",total);
        @SuppressWarnings("unchecked") List<Object[]> rows=scopedQuery(
            "select "+CARD_COLUMNS+q.extras().stream().map(c->","+c).collect(java.util.stream.Collectors.joining())
                +" from ("+q.sql()+") card_page order by happened_at desc,id limit :cardSize offset :cardOffset",
            companies,q.params()).setParameter("cardSize",size).setParameter("cardOffset",(long)page*size).getResultList();
        List<String> names=new ArrayList<>(List.of("id","kind","postId","post","postCode","company","client","city","point","responsible","at","detail"));
        q.extras().forEach(c->names.add(c.equals("arrived_at")?"arrivedAt":c));
        for(Object[] r:rows) {
            ObjectNode item=items.addObject();
            for(int i=0;i<names.size();i++) {
                Object v=r[i];
                if(v instanceof java.sql.Timestamp t)v=t.toInstant();
                else if(v instanceof java.time.OffsetDateTime o)v=o.toInstant();
                item.put(names.get(i),v==null?null:v.toString());
            }
        }
        return result;
    }

    private Query scopedQuery(String sql,Set<UUID> companies,Map<String,Object> parameters) {
        Query query=em.createNativeQuery(sql).setParameter("tenant",tenant.instanceCountryId()).setParameter("companies",companies);
        parameters.forEach(query::setParameter);
        return query;
    }

    private JsonNode json(Object raw) {
        try{return mapper.readTree(raw.toString());}
        catch(Exception e){throw new InternalServerErrorException("No fue posible leer la consulta de ejecuciones.",e);}
    }
}
