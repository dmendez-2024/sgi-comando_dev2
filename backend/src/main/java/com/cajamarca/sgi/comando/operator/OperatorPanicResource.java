package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operation.ConsolePage;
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
    @Inject CountryZone countryZone;
    @Inject jakarta.persistence.EntityManager em;
    @Inject MonitorAlarmPush monitorPush;

    public record MonitorCoverage(boolean onShift, boolean nationwide) {}

    /** Expone al monitor si su asignación publicada de Monitoreo está vigente ahora. */
    @GET @Path("/monitor-coverage") @RolesAllowed("MONITOR")
    public MonitorCoverage monitorCoverage() {
        boolean onShift = scope.monitorWide();
        return new MonitorCoverage(onShift, onShift);
    }

    public record Create(UUID panicEventId,UUID assignmentId,Instant triggeredAt) {}
    public record Resolve(String note) {}
    public record Alarm(UUID id,UUID assignmentId,UUID companyId,String companyName,String clientName,String city,
                        UUID pointId,String pointName,UUID postId,String postName,String username,String employeeName,Instant triggeredAt,
                        String status,Instant acknowledgedAt,String acknowledgedBy,Instant resolvedAt,String resolvedBy,String resolutionNote,
                        String sourceType,String duressOutcome,
                        /** Cargo de quien reconoció y de quien resolvió según su ficha actual o, sin ella, su perfil: la alarma solo guarda el usuario. null si no se conoce. */
                        String acknowledgedRole,String resolvedRole) {}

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
        alarm.triggeredAt=request.triggeredAt(); alarm.status="NEW"; alarm.persist();
        em.flush();
        monitorPush.enqueue(alarm.id);
        return dto(alarm);
    }

    /** Valores tal como los muestra la Consola (panicToConsoleItem en ConsolaMonitor.tsx). */
    static final String RESPONSIBLE = "coalesce(nullif(e.full_name,''),'Agente de seguridad')";
    static final ConsolePage.Filters.Columns FILTER_COLUMNS = new ConsolePage.Filters.Columns(
        "coalesce(c.name,'Sin compañía')", "coalesce(p.client_name,'Sin cliente')", "p.city", "p.name", "po.name", RESPONSIBLE,
        // Estado de gestión: Nueva → Pendiente; Reconocida y Resuelta → Confirmada (el estado técnico queda en la alarma).
        "case a.status when 'NEW' then 'PENDING' else 'CONFIRMED' end",
        "concat_ws(' ',case when a.source_type='DURESS' then 'COA-' else 'PAN-' end||upper(left(a.id::text,8)),case when a.source_type='DURESS' then 'Código de coacción Posible coacción' else 'Botón de Pánico activado' end,p.client_name,p.name,po.name," + RESPONSIBLE
            + "," + RESPONSIBLE + "||' activó el botón de Pánico desde '||coalesce(p.name,'')||' · '||coalesce(po.name,'')||'.')");
    /** Como la pantalla: las alarmas resueltas van al final; dentro de cada grupo, por la hora de la alarma. */
    public static final String CLOSED_LAST = "case when a.status='RESOLVED' then 1 else 0 end";
    /** Fecha del hecho de la alarma: cuándo se activó. La Consola filtra y ordena por ella; gestionarla después no la mueve de turno. */
    static final String SHOWN_AT = "a.triggered_at";

    /**
     * Página de alarmas de Pánico de la Consola con el total real (sin el tope de 500 del listado), con sus filtros y la
     * fecha en días del país. El listado sin paginar se mantiene para el panel de alarmas activas.
     */
    @GET @Path("/page") @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public ConsolePage<Alarm> page(@QueryParam("from") String from, @QueryParam("to") String to,
                                   @QueryParam("offset") @DefaultValue("0") int offset, @QueryParam("limit") @DefaultValue("20") int limit,
                                   @QueryParam("query") String query, @QueryParam("company") String company, @QueryParam("client") String client,
                                   @QueryParam("city") String city, @QueryParam("point") String point, @QueryParam("post") String post,
                                   @QueryParam("responsible") String responsible, @QueryParam("status") String status,
                                   @QueryParam("technicalStatus") String technicalStatus,
                                   @QueryParam("sourceType") String sourceType) {
        ConsolePage.checkWindow(offset, limit);
        CountryDayRange range = CountryDayRange.parse(from, to, () -> countryZone.zone());
        Set<UUID> companies = scope.allowedCompanyIdsForCompanyRoles();
        if (companies.isEmpty()) return new ConsolePage<>(List.of(), 0);
        Map<String, Object> params = new LinkedHashMap<>();
        String where = ConsolePage.Filters.of(query, company, client, city, point, post, responsible, status).where(FILTER_COLUMNS, params);
        params.put("tenant", tenant.instanceCountryId()); params.put("companies", companies);
        if (range != null) { params.put("from", range.start()); params.put("to", range.end()); }
        // Estado técnico (NEW, ACKNOWLEDGED, RESOLVED): la tarjeta "Alarmas activas" cuenta nuevas y reconocidas.
        List<String> technical = technicalStatus == null ? List.of() : Arrays.stream(technicalStatus.split(",")).map(String::trim)
            .filter(x -> !x.isEmpty()).toList();
        if (!technical.isEmpty()) { where += " and a.status in (:technical)"; params.put("technical", technical); }
        if (sourceType != null && !sourceType.isBlank()) {
            if (!"PANIC".equals(sourceType) && !"DURESS".equals(sourceType)) throw new BadRequestException("Tipo de alarma no válido");
            // Los registros históricos sin source_type corresponden al botón de Pánico.
            where += " and coalesce(a.source_type,'PANIC')=:sourceType";
            params.put("sourceType", sourceType);
        }
        String body = " from operator_panic_alarm a"
            + " left join point p on p.id=a.point_id and p.instance_country_id=a.instance_country_id"
            + " left join post po on po.id=a.post_id and po.instance_country_id=a.instance_country_id"
            + " left join company c on c.id=a.company_id and c.instance_country_id=a.instance_country_id"
            + " left join employee_operational_snapshot e on e.instance_country_id=a.instance_country_id and e.employee_id=a.employee_id"
            + " where a.instance_country_id=:tenant and a.company_id in (:companies)"
            + (range == null ? "" : " and " + SHOWN_AT + ">=:from and " + SHOWN_AT + "<:to") + where;
        var count = em.createNativeQuery("select count(*)" + body);
        params.forEach(count::setParameter);
        long total = ((Number) count.getSingleResult()).longValue();
        if (limit == 0 || offset >= total) return new ConsolePage<>(List.of(), total);
        var ids = em.createNativeQuery("select a.id" + body + " order by " + CLOSED_LAST + ", " + SHOWN_AT + " desc, a.id limit :limit offset :offset");
        params.forEach(ids::setParameter);
        ids.setParameter("limit", limit).setParameter("offset", offset);
        @SuppressWarnings("unchecked") List<Object> found = ids.getResultList();
        List<Alarm> items = new ArrayList<>(found.size());
        Map<String,String> names = new HashMap<>();
        for (Object id : found) {
            OperatorPanicAlarm alarm = OperatorPanicAlarm.findById(id instanceof UUID u ? u : UUID.fromString(id.toString()));
            if (alarm != null) items.add(dto(alarm, names));
        }
        return new ConsolePage<>(items, total);
    }

    @GET @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","MONITOR"})
    public List<Alarm> list(@QueryParam("since") Instant since) {
        Set<UUID> companies=scope.allowedCompanyIdsForCompanyRoles();
        if(companies.isEmpty()) return List.of();
        Instant from=since==null?Instant.now().minusSeconds(30L*86400):since;
        if(from.isBefore(Instant.now().minusSeconds(366L*86400))) throw new BadRequestException("Rango máximo: un año");
        List<OperatorPanicAlarm> rows=OperatorPanicAlarm.<OperatorPanicAlarm>find("instanceCountryId=?1 and companyId in ?2 and triggeredAt>=?3 order by triggeredAt desc",tenant.instanceCountryId(),companies,from).range(0,499).list();
        Map<String,String> names=new HashMap<>();
        return rows.stream().map(a->dto(a,names)).toList();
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
    /** Nombre de quien atendió la alarma, como en la trazabilidad del caso; si no se conoce, el usuario. {@code names}: los ya consultados. */
    String personName(String username,Map<String,String> names){
        if(username==null||username.isBlank())return username;
        return names.computeIfAbsent(username,u->{
            Object name=em.createNativeQuery("select "+com.cajamarca.sgi.comando.console.ConsoleCaseResource.userName(":u"))
                .setParameter("t",tenant.instanceCountryId()).setParameter("u",u).getSingleResult();
            return name==null||name.toString().isBlank()?u:name.toString();
        });
    }
    /** Cargo actual de la ficha del empleado detrás del usuario o, sin ella, el Rol de su perfil; null si no se conoce. */
    String personRole(String username,Map<String,String> names){
        if(username==null||username.isBlank())return null;
        String role=names.computeIfAbsent("cargo:"+username,k->{
            Object value=em.createNativeQuery("""
                select coalesce(
                  (select es.role_code from operator_employee_binding ub join employee_operational_snapshot es
                      on es.employee_id=ub.employee_id and es.instance_country_id=ub.instance_country_id
                    where ub.instance_country_id=:t and ub.username=:u and ub.active limit 1),
                  (select es.role_code from employee_operational_snapshot es
                    where es.instance_country_id=:t and lower(es.corporate_email)=lower(:u) order by es.updated_from_source_at desc limit 1),
                  (select split_part(au.roles,',',1) from app_user au where au.instance_country_id=:t and au.username=:u limit 1))""")
                .setParameter("t",tenant.instanceCountryId()).setParameter("u",username).getSingleResult();
            return value==null?"":value.toString().strip();
        });
        return role.isEmpty()?null:role;
    }
    private Alarm dto(OperatorPanicAlarm a){return dto(a,new HashMap<>());}
    private Alarm dto(OperatorPanicAlarm a,Map<String,String> names){
        var point=com.cajamarca.sgi.comando.operations.PointEntity.<com.cajamarca.sgi.comando.operations.PointEntity>findById(a.pointId);
        var post=com.cajamarca.sgi.comando.operations.PostEntity.<com.cajamarca.sgi.comando.operations.PostEntity>findById(a.postId);
        Company company=a.companyId==null?null:Company.findById(a.companyId);
        EmployeeOperationalSnapshot employee=EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2",tenant.instanceCountryId(),a.employeeId).firstResult();
        String employeeName=employee!=null&&employee.fullName!=null&&!employee.fullName.isBlank()?employee.fullName:"Agente de seguridad";
        return new Alarm(a.id,a.assignmentId,a.companyId,company==null?"Sin compañía":company.name,
            point==null?"Sin cliente":point.clientName,point==null?"":point.city,a.pointId,point==null?"":point.name,
            a.postId,post==null?"":post.name,a.username,employeeName,a.triggeredAt,a.status,a.acknowledgedAt,personName(a.acknowledgedBy,names),
            a.resolvedAt,personName(a.resolvedBy,names),a.resolutionNote,a.sourceType,a.duressOutcome,
            personRole(a.acknowledgedBy,names),personRole(a.resolvedBy,names));
    }
}
