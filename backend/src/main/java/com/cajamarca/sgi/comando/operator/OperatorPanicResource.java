package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.security.Authenticated;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.time.Instant;
import java.util.*;

/** Pánico del operador: alarma electrónica persistente y visible según alcance de compañía. */
@Path("/api/v1/operator/panics") @Authenticated @Produces(MediaType.APPLICATION_JSON)
public class OperatorPanicResource {
    @Inject OperatorContext operator;
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;

    public record Create(UUID panicEventId,UUID assignmentId,Instant triggeredAt) {}
    public record Resolve(String note) {}
    public record Alarm(UUID id,UUID assignmentId,UUID companyId,String companyName,String clientName,String city,
                        UUID pointId,String pointName,UUID postId,String postName,String username,String employeeName,Instant triggeredAt,
                        String status,Instant acknowledgedAt,String acknowledgedBy,Instant resolvedAt,String resolvedBy,String resolutionNote) {}

    @POST @Transactional @Consumes(MediaType.APPLICATION_JSON)
    public Alarm create(Create request,@HeaderParam("Idempotency-Key") String key) {
        if(request==null || request.panicEventId()==null || request.assignmentId()==null || request.triggeredAt()==null)
            throw new BadRequestException("Identificador, asignación y hora del pánico son obligatorios");
        if(!request.panicEventId().toString().equals(key)) throw new BadRequestException("Idempotency-Key debe coincidir con panicEventId");
        UUID employee=operator.author(operator.employee(),request.assignmentId(),"PANIC",request.panicEventId());
        OperatorContext.Assignment assignment=operator.assignment(request.assignmentId(),employee);
        Instant now=Instant.now();
        if(request.triggeredAt().isAfter(now.plusSeconds(300)) || request.triggeredAt().isBefore(now.minusSeconds(7*86400)))
            throw new BadRequestException("Hora del pánico fuera de rango");
        if(request.triggeredAt().isBefore(assignment.shift().startsAt.minusSeconds(59*60)) || request.triggeredAt().isAfter(assignment.shift().endsAt.plusSeconds(30*60)))
            throw new ForbiddenException("El pánico no corresponde a la ventana de la asignación");
        OperatorPanicAlarm existing=OperatorPanicAlarm.find("id=?1 and instanceCountryId=?2",request.panicEventId(),tenant.instanceCountryId()).firstResult();
        if(existing!=null) {
            if(!existing.assignmentId.equals(request.assignmentId()) || !existing.employeeId.equals(employee) || !existing.triggeredAt.equals(request.triggeredAt()))
                throw new ClientErrorException("El identificador del pánico ya pertenece a otro evento",409);
            return dto(existing);
        }
        OperatorPanicAlarm alarm=new OperatorPanicAlarm(); alarm.id=request.panicEventId(); alarm.instanceCountryId=tenant.instanceCountryId();
        alarm.assignmentId=request.assignmentId(); alarm.employeeId=employee; alarm.companyId=assignment.point().companyId;
        alarm.pointId=assignment.point().id; alarm.postId=assignment.post().id; alarm.username=operator.username();
        alarm.triggeredAt=request.triggeredAt(); alarm.status="NEW"; alarm.persist(); return dto(alarm);
    }

    @GET @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public List<Alarm> list(@QueryParam("since") Instant since) {
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty()) return List.of();
        Instant from=since==null?Instant.now().minusSeconds(30L*86400):since;
        if(from.isBefore(Instant.now().minusSeconds(366L*86400))) throw new BadRequestException("Rango máximo: un año");
        List<OperatorPanicAlarm> rows=OperatorPanicAlarm.<OperatorPanicAlarm>find("instanceCountryId=?1 and companyId in ?2 and triggeredAt>=?3 order by triggeredAt desc",tenant.instanceCountryId(),companies,from).range(0,499).list();
        return rows.stream().map(this::dto).toList();
    }

    @POST @Path("/{id}/acknowledge") @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"}) @Transactional
    public Alarm acknowledge(@PathParam("id") UUID id) {
        OperatorPanicAlarm alarm=visible(id);
        if("NEW".equals(alarm.status)){alarm.status="ACKNOWLEDGED";alarm.acknowledgedAt=Instant.now();alarm.acknowledgedBy=scope.username();}
        return dto(alarm);
    }

    @POST @Path("/{id}/resolve") @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"}) @Transactional @Consumes(MediaType.APPLICATION_JSON)
    public Alarm resolve(@PathParam("id") UUID id,Resolve request) {
        OperatorPanicAlarm alarm=visible(id);
        if("NEW".equals(alarm.status)) throw new ClientErrorException("Reconozca el pánico antes de resolverlo",409);
        String note=request==null||request.note()==null?"":request.note().trim();
        if(note.isBlank() || note.length()>1000) throw new BadRequestException("Indique cómo se atendió el pánico (máximo 1000 caracteres)");
        if(!"RESOLVED".equals(alarm.status)){alarm.status="RESOLVED";alarm.resolvedAt=Instant.now();alarm.resolvedBy=scope.username();alarm.resolutionNote=note;}
        return dto(alarm);
    }

    private OperatorPanicAlarm visible(UUID id){
        OperatorPanicAlarm alarm=OperatorPanicAlarm.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();
        if(alarm==null) throw new NotFoundException();
        scope.requireCompanyForCompanyRoles(alarm.companyId); return alarm;
    }
    private Alarm dto(OperatorPanicAlarm a){
        var point=com.cajamarca.sgi.comando.operations.PointEntity.<com.cajamarca.sgi.comando.operations.PointEntity>findById(a.pointId);
        var post=com.cajamarca.sgi.comando.operations.PostEntity.<com.cajamarca.sgi.comando.operations.PostEntity>findById(a.postId);
        Company company=a.companyId==null?null:Company.findById(a.companyId);
        EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),a.employeeId).firstResult();
        String employeeName=employee!=null&&employee.fullName!=null&&!employee.fullName.isBlank()?employee.fullName:"Agente de seguridad";
        return new Alarm(a.id,a.assignmentId,a.companyId,company==null?"Sin compañía":company.name,
            point==null?"Sin cliente":point.clientName,point==null?"":point.city,a.pointId,point==null?"":point.name,
            a.postId,post==null?"":post.name,a.username,employeeName,a.triggeredAt,a.status,a.acknowledgedAt,a.acknowledgedBy,
            a.resolvedAt,a.resolvedBy,a.resolutionNote);
    }
}
