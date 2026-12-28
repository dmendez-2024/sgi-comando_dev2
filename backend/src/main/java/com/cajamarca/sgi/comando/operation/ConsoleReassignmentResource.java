package com.cajamarca.sgi.comando.operation;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

/**
 * Consola · Reasignaciones activas: procesos de reemplazo iniciados en Asignaciones (el turno tiene un agente efectivo distinto del
 * planificado) cuyo relevo aún no se confirma en Operador. Sale del conteo al confirmarse el relevo del reemplazo, al retirarse la
 * asignación (cancelación) o al terminar el turno. Un reemplazo sin cobertura verificada sigue además en Coberturas pendientes.
 * Las reasignaciones masivas del sistema (sorteo de puestos, regreso a Coordinación, cambio comercial) no son procesos de reemplazo.
 */
@Path("/api/console/reassignments")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL",
    "DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
public class ConsoleReassignmentResource {
    @Inject ConsoleCoverageResource coverage;

    static final String SELECT_FROM = """
        select 'rea-'||a.id::text id, sh.id shift_id, coalesce(p.id,cp.id) post_id, coalesce(nullif(p.code,''),nullif(cp.code,''),'—') post_code,
          coalesce(nullif(p.name,''),nullif(cp.name,''),'—') post,
          case when cp.id is not null then 'Puestos de Coordinación' else coalesce(nullif(pt.name,''),'—') end point,
          case when cp.id is not null then 'Coordinación' else coalesce(nullif(pt.client_name,''),'—') end client, coalesce(nullif(co.name,''),'—') company,
          coalesce(nullif(pt.city,''),'—') city, coalesce(nullif(sh.shift_code,''),nullif(sh.shift_name,''),'—') shift_code, sh.starts_at, sh.ends_at,
          coalesce(nullif(btrim(e.full_name),''),'Reemplazo sin ficha') responsible,
          case when cp.post_type='MONITORING' then 'REEMPLAZO_MONITOREO' else 'REEMPLAZO' end state,
          case when cp.post_type='MONITORING' then 'Reemplazo'||coalesce(' de '||nullif(btrim(o.full_name),''),'')||' en Monitoreo: se muestra hasta que termine el turno.'
            else 'Reemplazo de '||coalesce(nullif(btrim(o.full_name),''),'agente sin ficha')||' sin cobertura confirmada: falta el relevo del reemplazo.' end detail
        from operational_assignment a
        join shift_occurrence sh on sh.id=a.shift_occurrence_id and sh.instance_country_id=a.instance_country_id
        left join post p on p.id=sh.post_id and p.instance_country_id=sh.instance_country_id
        left join point pt on pt.id=p.point_id and pt.instance_country_id=p.instance_country_id
        left join coordination_post cp on cp.id=sh.coordination_post_id and cp.instance_country_id=sh.instance_country_id
        left join company co on co.id=coalesce(pt.company_id,cp.company_id) and co.instance_country_id=a.instance_country_id
        join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id and ap.status in ('PUBLISHED','CLOSED')
        left join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id and e.employee_id=a.actual_employee_id
        left join employee_operational_snapshot o on o.instance_country_id=a.instance_country_id and o.employee_id=a.employee_id
        where a.instance_country_id=:tenant and a.status<>'REMOVED' and sh.required and sh.ends_at>:now
          and (pt.id is not null or (cp.id is not null and a.status='REASSIGNED'))
          and a.actual_employee_id is not null and a.actual_employee_id is distinct from a.employee_id
          and coalesce(a.reassignment_reason,'') not in ('Sorteo automático de puestos','SERVICE_RETURN_TO_COORDINATION')
          and coalesce(a.reassignment_reason,'') not like 'Cambio comercial%'
          and not exists(""" + NonComplianceResource.RELIEF_BY_EFFECTIVE_AGENT + ")\n";

    @GET @Path("/page")
    public ConsolePage<ConsoleCoverageResource.Row> page(@QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                                 @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
                                 @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
                                 @QueryParam("responsible") String responsible, @QueryParam("when") String when) {
        return coverage.query(SELECT_FROM + when(when), "coalesce(pt.company_id,cp.company_id)", offset, limit, query, company, client, city, point, post, responsible);
    }

    /**
     * Momento del turno del reemplazo: «current» = turno en curso (ya empezó), «future» = turno que aún no empieza (reemplazo ya
     * gestionado para un turno futuro). Vacío = todos. Los turnos terminados no están: salen del conteo al cerrar el turno.
     */
    static String when(String when) {
        if (when == null || when.isBlank()) return "";
        return switch (when.trim()) {
            case "current" -> " and sh.starts_at<=:now";
            case "future" -> " and sh.starts_at>:now";
            default -> throw new BadRequestException("Valor no válido para el momento del turno.");
        };
    }
}
