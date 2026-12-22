package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.inventory.InventoryService;
import com.cajamarca.sgi.comando.operation.ConsoleStateFilter;
import com.cajamarca.sgi.comando.operation.NonComplianceResource;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;

/** Lightweight read model for the Consignas inbox; full payloads are loaded only by detail. */
@Path("/api/consignments/executions/reliefs")
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
@Produces(MediaType.APPLICATION_JSON)
public class ConsignmentReliefResource {
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject InventoryService inventory;
    @Inject CountryZone countryZone;

    private static final String COLUMNS="""
        select r.id,coalesce(po.name,cp.name),coalesce(pt.name,'Coordinación'),s.employee_id,s.received_at,coalesce(employee.full_name,s.username),
               case when cp.id is not null then 'NOT_REQUIRED' else r.inventory_result end,coalesce(pt.client_name,'—'),coalesce(pt.city,'—'),c.code,c.name,
               s.context_json::jsonb ->> 'incomingEmployeeName',
               r.executed_at,r.unilateral,r.relief_mode,
               (select count(*) from operator_relief_evidence evidence
                 where evidence.instance_country_id=s.instance_country_id and evidence.event_id=s.id),
               st.started_at
        """;
    private static final String FROM="""
         from operator_relief_submission s
         join relief_event r on r.id=s.id and r.instance_country_id=s.instance_country_id
         left join post po on po.id=r.post_id and po.instance_country_id=s.instance_country_id
         left join point pt on pt.id=po.point_id and pt.instance_country_id=s.instance_country_id
         left join coordination_post cp on cp.id=r.coordination_post_id and cp.instance_country_id=s.instance_country_id
         left join company c on c.id=coalesce(pt.company_id,cp.company_id) and c.instance_country_id=s.instance_country_id
         left join employee_operational_snapshot employee
           on employee.employee_id=s.employee_id and employee.instance_country_id=s.instance_country_id
         left join operator_relief_start st on st.instance_country_id=s.instance_country_id and st.assignment_id=s.assignment_id
         where s.instance_country_id=:tenant and coalesce(pt.company_id,cp.company_id) in (:companies)
        """;
    /**
     * Relevo solo iniciado (RELIEF_STARTED sin RELIEF_SUBMITTED de la misma asignación): sin fotos, inventario ni evento.
     * Estado "En curso" o "Vencido" con la misma regla que el listado ({@link ConsignmentExecutionResource#RELIEF_STARTED_STATUS}).
     */
    private static final String STARTED_ONLY="""
        select st.id,coalesce(po.name,cp.name),coalesce(pt.name,'Coordinación'),st.employee_id,st.started_at,coalesce(employee.full_name,st.username),
               coalesce(pt.client_name,'—'),coalesce(pt.city,'—'),c.code,c.name,employee.full_name,
        """+ConsignmentExecutionResource.RELIEF_STARTED_STATUS+"""
          from operator_relief_start st
          left join shift_occurrence sh on sh.id=st.shift_occurrence_id and sh.instance_country_id=st.instance_country_id
          left join post po on po.id=st.post_id and po.instance_country_id=st.instance_country_id
          left join point pt on pt.id=po.point_id and pt.instance_country_id=st.instance_country_id
          left join coordination_post cp on cp.id=st.coordination_post_id and cp.instance_country_id=st.instance_country_id
          left join company c on c.id=coalesce(pt.company_id,cp.company_id) and c.instance_country_id=st.instance_country_id
          left join employee_operational_snapshot employee
            on employee.employee_id=st.employee_id and employee.instance_country_id=st.instance_country_id
         where st.instance_country_id=:tenant and coalesce(pt.company_id,cp.company_id) in (:companies) and st.id=:id
           and not exists (select 1 from operator_relief_submission s
                            where s.instance_country_id=st.instance_country_id and s.assignment_id=st.assignment_id)
        """;

    /** Sin fechas, los últimos relevos (máx. 100); con dateFrom/dateTo, los del rango en días del país (máx. 1000). */
    @GET
    public ArrayNode list(@QueryParam("limit") @DefaultValue("100") int limit,
                          @QueryParam("dateFrom") String dateFrom,@QueryParam("dateTo") String dateTo) {
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        ArrayNode result=mapper.createArrayNode();
        if(companies.isEmpty()) return result;
        CountryDayRange range=CountryDayRange.parse(dateFrom,dateTo,()->countryZone.zone());
        for(Object[] row:rows(companies,null,range==null?Math.max(1,Math.min(limit,100)):1000,range)) result.add(summary(row));
        return result;
    }

    @GET @Path("/{id}")
    public ObjectNode detail(@PathParam("id") UUID id) throws JsonProcessingException {
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty()) throw new NotFoundException("Relevo no encontrado en tu alcance.");
        List<Object[]> records=rows(companies,id,1,null);
        ObjectNode result;
        if(records.isEmpty()) result=startedOnly(companies,id);
        else {
            Object[] row=records.getFirst();
            result=summary(row);
            result.set("context",mapper.readTree(row[17].toString()));
            result.set("event",mapper.readTree(row[18].toString()));
            boolean coordination="NOT_REQUIRED".equals(result.path("inventoryStatus").asText());
            result.put("inventoryDeliveryStatus",coordination?"NOT_REQUIRED":inventory.reportStatus(id));
            result.putObject("inventoryReport").set("items",coordination?mapper.createArrayNode():inventory.reportItems(id));
        }
        // Estado de ejecución de la pizarra, el mismo de la fila del listado.
        String key="relief-"+id;
        result.put("management",ConsignmentExecutionResource.managementOf(em,tenant.instanceCountryId(),companies,List.of(key)).get(key));
        // Motivo de «(con obs)»: envío tardío, activos dañados o no encontrados y foto rechazada por VISINT. null si no la lleva.
        result.put("observationReason",records.isEmpty()?null:observationReason(id));
        // Caso de la Consola, para mostrar su mismo «Historial / Trazabilidad».
        result.put("caseId",ConsignmentExecutionResource.consoleCaseOf(em,tenant.instanceCountryId(),List.of(key)).get(key));
        return result;
    }

    private String observationReason(UUID id) {
        List<?> reason=em.createNativeQuery("select nullif(concat_ws(' · ',"+ConsoleStateFilter.reliefReason("s.instance_country_id","s.id")
                +",case when "+ConsignmentExecutionResource.RELIEF_VISINT_FAILED+" then '"+ConsoleStateFilter.VISINT_REJECTED_REASON+"' end),'')"
                +" from operator_relief_submission s where s.instance_country_id=:tenant and s.id=:id")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("id",id)
            .setParameter("lateCoverageGrace",NonComplianceResource.lateCoverageGraceMinutes(em,tenant.instanceCountryId())).getResultList();
        return reason.isEmpty()||reason.getFirst()==null?null:reason.getFirst().toString();
    }

    @SuppressWarnings("unchecked")
    private ObjectNode startedOnly(Set<UUID> companies,UUID id) {
        List<Object[]> rows=em.createNativeQuery(STARTED_ONLY).setParameter("tenant",tenant.instanceCountryId())
            .setParameter("companies",companies).setParameter("id",id).getResultList();
        if(rows.isEmpty()) throw new NotFoundException("Relevo no encontrado en tu alcance.");
        Object[] r=rows.getFirst();
        ObjectNode item=mapper.createObjectNode().put("reliefId",text(r[0])).put("postName",text(r[1])).put("pointName",text(r[2]))
            .put("employeeId",text(r[3])).putNull("receivedAt").put("startedAt",time(r[4])).put("status",text(r[11]))
            .put("submittedBy",text(r[5])).putNull("inventoryStatus").put("clientName",text(r[6])).put("city",text(r[7]))
            .put("companyCode",text(r[8])).put("companyName",r[9]==null?"—":text(r[9])).put("photoCount",0);
        if(r[10]!=null) item.put("incomingEmployeeName",text(r[10]));
        item.putObject("inventoryReport").putArray("items");
        return item;
    }

    @SuppressWarnings("unchecked")
    private List<Object[]> rows(Set<UUID> companies,UUID id,int limit,CountryDayRange range) {
        // La fecha del relevo en pantalla es la de ejecución (o la de recepción si no la tiene): se filtra por esa misma.
        String sql=COLUMNS+(id==null?"":",s.context_json,s.payload_json")+FROM
            +(id==null?"":" and s.id=:id")
            +(range==null?"":" and coalesce(r.executed_at,s.received_at)>=:from and coalesce(r.executed_at,s.received_at)<:to")
            +" order by s.received_at desc,s.id";
        var query=em.createNativeQuery(sql).setParameter("tenant",tenant.instanceCountryId())
            .setParameter("companies",companies).setMaxResults(limit);
        if(id!=null) query.setParameter("id",id);
        if(range!=null) query.setParameter("from",range.start()).setParameter("to",range.end());
        return query.getResultList();
    }

    private ObjectNode summary(Object[] r) {
        ObjectNode item=mapper.createObjectNode().put("reliefId",text(r[0])).put("postName",text(r[1]))
            .put("pointName",text(r[2])).put("employeeId",text(r[3])).put("receivedAt",time(r[4]))
            .put("submittedBy",text(r[5])).put("inventoryStatus",r[6]==null?"PENDING_SOURCE":text(r[6]))
            .put("clientName",text(r[7])).put("city",text(r[8])).put("companyCode",text(r[9]))
            .put("companyName",r[10]==null?"—":text(r[10])).put("photoCount",((Number)r[15]).intValue());
        if(r[11]!=null) item.put("incomingEmployeeName",text(r[11]));
        if(r[16]!=null) item.put("startedAt",time(r[16])); else item.putNull("startedAt");
        ObjectNode event=item.putObject("event");
        event.put("executedAt",time(r[12]==null?r[4]:r[12])).put("unilateral",Boolean.TRUE.equals(r[13]));
        if(r[14]!=null) event.put("reliefMode",text(r[14]));
        return item;
    }

    private static String text(Object value){return value==null?"":value.toString();}
    private static String time(Object value){
        if(value instanceof Timestamp timestamp)return timestamp.toInstant().toString();
        if(value instanceof OffsetDateTime offset)return offset.toInstant().toString();
        if(value instanceof Instant instant)return instant.toString();
        return value.toString();
    }
}
