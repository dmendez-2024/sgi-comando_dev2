package com.cajamarca.sgi.comando.smc;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.util.*;

@Path("/api/v1/integrations/smc/department-metrics")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL"})
public class SmcDepartmentResource {
    @Inject SmcDepartmentPublisher publisher;
    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject EntityManager em;

    @POST @Path("/publish")
    public SmcDepartmentPublisher.Publication publish() { activeTenant(); return publisher.publish(); }

    /** Solo después de registrar el nombre en SMC; las revisiones en conflicto requieren conciliación. */
    @POST @Path("/deliveries/{eventId}/retry")
    public Map<String,Object> retryMissingDepartment(@PathParam("eventId") UUID eventId) {
        UUID pe=activeTenant();String period=SmcDepartmentPublisher.period(java.time.Instant.now()).id().toString();
        int changed=QuarkusTransaction.requiringNew().call(()->em.createNativeQuery("""
            update smc_department_delivery set status='PENDING',next_attempt_at=current_timestamp
            where instance_country_id=:t and event_id=:event and period_id=:period and status='REJECTED'
              and last_error='HTTP_404:DEPARTMENT_NOT_FOUND'
            """).setParameter("t",pe).setParameter("event",eventId).setParameter("period",period).executeUpdate());
        if(changed!=1) throw new ClientErrorException("La entrega no es un rechazo por departamento desconocido del período abierto",409);
        return Map.of("eventId",eventId.toString(),"status","PENDING");
    }

    @GET @Path("/deliveries")
    public List<Map<String,Object>> deliveries(@QueryParam("status") String status) {
        if(status!=null && !Set.of("PENDING","SENT","REJECTED").contains(status)) throw new BadRequestException("Estado inválido");
        UUID pe=activeTenant();
        return QuarkusTransaction.requiringNew().call(()->{
            var q=em.createNativeQuery("""
              select department,period_id,revision,event_id,status,attempts,last_status_code,last_error,smc_metric_id,created_at,sent_at,next_attempt_at,payload_json
              from smc_department_delivery where instance_country_id=:t
              """+(status==null?"":" and status=:status")+" order by created_at desc limit 100").setParameter("t",pe);
            if(status!=null)q.setParameter("status",status);
            String[] keys={"department","periodId","revision","eventId","status","attempts","lastStatusCode","lastError","smcMetricId","createdAt","sentAt","nextAttemptAt","payloadJson"};
            List<Map<String,Object>> out=new ArrayList<>();
            for(Object raw:q.getResultList()) {Object[] r=(Object[])raw;Map<String,Object> item=new LinkedHashMap<>();
                for(int i=0;i<keys.length;i++) item.put(keys[i],r[i]==null?null:r[i] instanceof Number?r[i]:r[i].toString());out.add(item);}
            return out;
        });
    }
    UUID activeTenant() { UUID pe=tenant.instanceCountryId(), token=IdentIdentity.instanceCountryId(identity);
        if(token!=null&&!token.equals(pe))throw new ForbiddenException("Instancia fuera del alcance del token");return pe; }
}
