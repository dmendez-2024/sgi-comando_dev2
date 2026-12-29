package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.CountryDayRange;
import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.security.AppUser;
import com.cajamarca.sgi.comando.assignments.*;
import com.cajamarca.sgi.comando.coordination.CoordinationPost;
import com.cajamarca.sgi.comando.coordination.SupervisionRoute;
import com.cajamarca.sgi.comando.operations.*;
import com.cajamarca.sgi.comando.postconfig.PostOperationalConfig;
import com.cajamarca.sgi.comando.ats.AtsPointPackage;
import com.cajamarca.sgi.comando.inventory.InventoryService;
import com.cajamarca.sgi.comando.context.CoreInstanceCountrySnapshot;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.reporting.ReportingCoverageEvidenceService;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import static com.cajamarca.sgi.comando.operator.ReliefContract.*;

@Path("/api/v1/operator") @Authenticated @Produces(MediaType.APPLICATION_JSON)
public class OperatorResource {
    private static final ZoneId OPERATING_ZONE = ZoneId.of("America/Guayaquil");
    private static final Map<String,List<String>> INCIDENT_SUBCATEGORIES=Map.of(
        "Servicio",List.of("Asistencia y Puntualidad","Presentación Personal","Disciplina","Cumplimiento Operativo","Competencia Profesional","Atención al Cliente"),
        "Seguridad",List.of("Delitos","Accesos No Autorizados","Emergencias Médicas","Incendios y Riesgos","Seguridad Física","Desastres Naturales","Riesgos Operacionales","Infraestructura"),
        "Administrativo",List.of("Talento Humano","Logística MARE","Logística Vehículos","Tecnología","Documentacion","Comercial")
    );
    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject OperatorContext ctx;
    @Inject OperatorEmployeeLookup employees;
    @Inject OperationalScopeService scope;
    @Inject CountryZone countryZone;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject com.cajamarca.sgi.comando.smc.SkillProfiles skillProfiles;
    @ConfigProperty(name="sgi.operator.relief-uat-enabled",defaultValue="false") boolean enabled;
    @ConfigProperty(name="sgi.operator.post-closure-grace-minutes",defaultValue="30") int postClosureGraceMinutes;
    @Inject OperatorPatrols patrols;
    @Inject PatrolExecutionService patrolExecutions;
    @Inject com.cajamarca.sgi.comando.patrols.PatrolDistanceService patrolDistance;
    @Inject TaskEvidenceService taskEvidences;
    @Inject ShiftSyncService shiftSync;
    @Inject OperatorTasks tasks;
    @Inject ReliefStationReviews stationReviews;
    @Inject DuressNumbers duressNumbers;
    @Inject MonitorAlarmPush monitorPush;
    @Inject ReliefFaceReviews faceReviews;
    @Inject com.cajamarca.sgi.comando.visint.FaceReferenceSource faceReferences;
    @Inject jakarta.enterprise.event.Event<ReliefFaceReviews.ReliefReceived> reliefReceived;
    @Inject ReliefUniformReviews uniformReviews;
    @Inject ReliefEvidencePhotos reliefPhotos;
    @Inject InventoryService inventory;
    @Inject com.cajamarca.sgi.comando.integration.ExternalPorts.SicRrmmPort rrmm;
    @Inject com.cajamarca.sgi.comando.impulses.ImpulseLedger impulses;
    @Inject ReportingCoverageEvidenceService coverageEvidence;

    @org.jboss.resteasy.reactive.server.ServerExceptionMapper
    public Response mapError(WebApplicationException e) { return OperatorErrors.withMessage(e); }
    record AssignmentContext(OperationalAssignmentEntity assignment,ShiftOccurrenceEntity shift,PostEntity post,PointEntity point,CoordinationPost coordinationPost) {
        boolean coordination(){ return coordinationPost!=null; }
        UUID targetId(){ return coordination()?coordinationPost.id:post.id; }
        String targetName(){ return coordination()?coordinationPost.name:post.name; }
        String targetCode(){ return coordination()?coordinationPost.code:post.code; }
    }
    private record NextAction(String type,UUID targetId,String title,Instant scheduledAt,Instant endsAt) {}

    private AppUser actor() {
        if(!enabled) throw new NotFoundException("Integración de relevo UAT deshabilitada");
        if(com.cajamarca.sgi.comando.security.IdentIdentity.isIdent(identity)) return null; // IDENT ya autenticó; el Rol viene del token
        AppUser u=AppUser.find("username=?1 and instanceCountryId=?2",identity.getPrincipal().getName(),tenant.instanceCountryId()).firstResult();
        if(u==null || !u.active) throw new ForbiddenException("Usuario no habilitado en esta instancia");
        return u;
    }
    private UUID employee() {
        AppUser u=actor();
        if(!identity.hasRole("AGENTE_SEGURIDAD") && !identity.hasRole("SUPERVISOR_SEGURIDAD")) throw new ForbiddenException("Rol de operador requerido");
        if(com.cajamarca.sgi.comando.security.IdentIdentity.isIdent(identity)) {
            // Login con IDENT: el empleado se encuentra por el persona_id de DHO que envia IDENT (V29), no por app_user.
            Long personaId=com.cajamarca.sgi.comando.security.IdentIdentity.personaId(identity);
            if(personaId==null) throw new ForbiddenException("IDENT aún no envía el persona_id de DHO de esta persona");
            List<?> byPersona=em.createNativeQuery("select employee_id from employee_operational_snapshot where instance_country_id=:tenant and persona_id=:persona")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("persona",personaId).getResultList();
            if(byPersona.size()!=1) throw new ForbiddenException("Vínculo persona empleado pendiente de configuración");
            return UUID.fromString(byPersona.get(0).toString());
        }
        List<?> rows=em.createNativeQuery("select employee_id from operator_employee_binding where instance_country_id=:tenant and username=:user and active=true")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("user",u.username).getResultList();
        if(rows.size()!=1) throw new ForbiddenException("Vínculo usuario empleado pendiente de configuración");
        return UUID.fromString(rows.get(0).toString());
    }
    @GET @Path("/incident-taxonomy")
    public ObjectNode incidentTaxonomy(@QueryParam("category") String category) {
        actor();
        String selected=category==null?"":category.trim();
        List<String> subcategories=INCIDENT_SUBCATEGORIES.get(selected);
        if(subcategories==null) throw new BadRequestException("Categoría de incidente inválida");
        ObjectNode response=mapper.createObjectNode().put("category",selected).put("source","SGI_COMANDO");
        ArrayNode items=response.putArray("subcategories"); subcategories.forEach(items::add);
        return response;
    }
    private AssignmentContext assignment(UUID id,UUID employee) {
        OperationalAssignmentEntity a=OperationalAssignmentEntity.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();
        if(a==null || "REMOVED".equals(a.status) || !employee.equals(a.effectiveEmployeeId())) throw new ForbiddenException("Asignación no autorizada");
        AssignmentPlanEntity plan=AssignmentPlanEntity.find("id=?1 and instanceCountryId=?2",a.assignmentPlanId,tenant.instanceCountryId()).firstResult();
        if(plan==null || !("PUBLISHED".equals(plan.status) || "CLOSED".equals(plan.status))) throw new ForbiddenException("Tu asignación aún no ha sido publicada en SGI COMANDO. Comunícate con tu supervisor.");
        ShiftOccurrenceEntity s=ShiftOccurrenceEntity.find("id=?1 and instanceCountryId=?2",a.shiftOccurrenceId,tenant.instanceCountryId()).firstResult();
        if(s==null) throw new NotFoundException("Turno no disponible");
        if(s.coordinationPostId!=null) {
            CoordinationPost coordinationPost=CoordinationPost.find("id=?1 and instanceCountryId=?2",s.coordinationPostId,tenant.instanceCountryId()).firstResult();
            if(coordinationPost==null || !"ACTIVE".equals(coordinationPost.status) || !"SUPERVISION".equals(coordinationPost.postType))
                throw new NotFoundException("Puesto de Supervisión no disponible");
            return new AssignmentContext(a,s,null,null,coordinationPost);
        }
        PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",s.postId,tenant.instanceCountryId()).firstResult();
        PointEntity point=post==null?null:PointEntity.find("id=?1 and instanceCountryId=?2",post.pointId,tenant.instanceCountryId()).firstResult();
        if(point==null) throw new NotFoundException("Puesto o punto no disponible");
        return new AssignmentContext(a,s,post,point,null);
    }
    @SuppressWarnings("unchecked")
    private ArrayNode consignments(AssignmentContext c) {
        List<Object[]> rows=em.createNativeQuery("""
          select c.id,c.code,c.title,c.instruction,c.updated_at,p.version_no,p.code,p.name,
                 c.priority,c.application_type,c.application_days_json,c.application_time_from,c.application_time_to,
                 c.scope_type,c.acknowledgment_required,c.confirmation_required,c.evidence_required,c.gps_required,
                 c.observation_required,c.expected_location_mode,
                 (select cc.result from consignment_compliance cc where cc.instance_country_id=c.instance_country_id
                    and cc.assignment_id=:assignment and cc.consignment_id=c.id order by cc.confirmed_at desc limit 1),
                 (select cc.confirmed_at from consignment_compliance cc where cc.instance_country_id=c.instance_country_id
                    and cc.assignment_id=:assignment and cc.consignment_id=c.id order by cc.confirmed_at desc limit 1),
                 (select cc.username from consignment_compliance cc where cc.instance_country_id=c.instance_country_id
                    and cc.assignment_id=:assignment and cc.consignment_id=c.id order by cc.confirmed_at desc limit 1)
          from consignment c join consignment_protocol p on p.id=c.protocol_id and p.instance_country_id=c.instance_country_id
          where c.instance_country_id=:tenant and c.point_id=:point and c.status='VIGENTE' and p.status='ACTIVO'
          and (c.validity_from is null or c.validity_from<=current_timestamp)
          and (c.validity_until is null or c.validity_until>=current_timestamp)
          and (c.scope_type='POINT' or c.post_id=:post or exists
            (select 1 from consignment_post_scope x where x.consignment_id=c.id and x.post_id=:post and x.instance_country_id=c.instance_country_id))
          order by c.code
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("point",c.point.id).setParameter("post",c.post.id)
            .setParameter("assignment",c.assignment.id).getResultList();
        ArrayNode result=mapper.createArrayNode();
        for(Object[] r:rows) {
            ObjectNode item=result.addObject()
                .put("consignmentId",r[0].toString())
                .put("code",r[1].toString())
                .put("title",r[2].toString())
                .put("instruction",r[3].toString())
                .put("version",r[5].toString()+":"+r[4].toString())
                .put("protocolCode",r[6].toString())
                .put("protocolName",r[7].toString())
                .put("priority",r[8].toString())
                .put("applicationType",r[9].toString())
                .put("applicationDaysJson",r[10]==null?"[]":r[10].toString())
                .put("scopeType",r[13].toString())
                .put("acknowledgmentRequired",Boolean.TRUE.equals(r[14]))
                .put("confirmationRequired",Boolean.TRUE.equals(r[15]))
                .put("evidenceRequired",Boolean.TRUE.equals(r[16]))
                .put("gpsRequired",Boolean.TRUE.equals(r[17]))
                .put("observationRequired",Boolean.TRUE.equals(r[18]))
                .put("expectedLocationMode",r[19].toString());
            if(r[11]!=null) item.put("applicationTimeFrom",r[11].toString());
            if(r[12]!=null) item.put("applicationTimeTo",r[12].toString());
            if(r[20]!=null) item.put("lastComplianceResult",r[20].toString());
            if(r[21]!=null) item.put("lastComplianceAt",r[21].toString());
            if(r[22]!=null) item.put("lastComplianceUsername",r[22].toString());
        }
        return result;
    }
    @SuppressWarnings("unchecked")
    private ArrayNode bitacora(AssignmentContext c) {
        List<Object[]> protocols=em.createNativeQuery("""
          select p.id,p.code,p.name,p.object_type,p.application_type,p.version_no,p.last_published_at
          from logbook_protocol p
          join logbook_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
          where p.instance_country_id=:tenant and s.post_id=:post and p.status='ACTIVO'
          order by p.code
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).getResultList();
        ArrayNode result=mapper.createArrayNode();
        for(Object[] row:protocols) {
            UUID protocolId=UUID.fromString(row[0].toString());
            ObjectNode protocol=result.addObject()
                .put("protocolId",protocolId.toString())
                .put("code",row[1].toString())
                .put("name",row[2].toString())
                .put("objectType",row[3].toString())
                .put("applicationType",row[4].toString())
                .put("versionNo",((Number)row[5]).intValue())
                .put("status","ACTIVO");
            if(row[6]!=null) protocol.put("publishedAt",row[6].toString());
            ArrayNode accreditations=protocol.putArray("accreditations");
            List<Object[]> accreditationRows=em.createNativeQuery("""
              select id,code,name,description,identification_logic,verification_logic,
                     auth_preapproval,auth_client,auth_supervisor,capture_manual,capture_qr,
                     capture_barcode,capture_nfc,capture_automatic,white_list_enabled,black_list_enabled
              from logbook_accreditation
              where instance_country_id=:tenant and protocol_id=:protocol
              order by code
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("protocol",protocolId).getResultList();
            for(Object[] accreditationRow:accreditationRows) {
                UUID accreditationId=UUID.fromString(accreditationRow[0].toString());
                ObjectNode accreditation=accreditations.addObject()
                    .put("accreditationId",accreditationId.toString())
                    .put("code",accreditationRow[1].toString())
                    .put("name",accreditationRow[2].toString())
                    .put("description",accreditationRow[3].toString())
                    .put("identificationLogic",accreditationRow[4].toString())
                    .put("verificationLogic",accreditationRow[5].toString())
                    .put("authPreapproval",(Boolean)accreditationRow[6])
                    .put("authClient",(Boolean)accreditationRow[7])
                    .put("authSupervisor",(Boolean)accreditationRow[8])
                    .put("captureManual",(Boolean)accreditationRow[9])
                    .put("captureQr",(Boolean)accreditationRow[10])
                    .put("captureBarcode",(Boolean)accreditationRow[11])
                    .put("captureNfc",(Boolean)accreditationRow[12])
                    .put("captureAutomatic",(Boolean)accreditationRow[13])
                    .put("whiteListEnabled",(Boolean)accreditationRow[14])
                    .put("blackListEnabled",(Boolean)accreditationRow[15]);
                ArrayNode fields=accreditation.putArray("fields");
                List<Object[]> fieldRows=em.createNativeQuery("""
                  select id,section,sort_order,name,description,field_type,required,evidence_required,
                         capture_mode,standard_image_version,standard_image_notes,visint_enabled,options_json
                  from logbook_protocol_field
                  where instance_country_id=:tenant and accreditation_id=:accreditation
                  order by section,sort_order,name
                  """).setParameter("tenant",tenant.instanceCountryId()).setParameter("accreditation",accreditationId).getResultList();
                for(Object[] fieldRow:fieldRows) {
                    ObjectNode field=fields.addObject().put("fieldId",fieldRow[0].toString())
                    .put("section",fieldRow[1].toString())
                    .put("sortOrder",((Number)fieldRow[2]).intValue())
                    .put("name",fieldRow[3].toString())
                    .put("description",fieldRow[4].toString())
                    .put("fieldType",fieldRow[5].toString())
                    .put("required",(Boolean)fieldRow[6])
                    .put("evidenceRequired",(Boolean)fieldRow[7])
                    .put("captureMode",fieldRow[8].toString())
                    .put("standardImageVersion",((Number)fieldRow[9]).intValue())
                    .put("standardImageNotes",fieldRow[10]==null?"":fieldRow[10].toString())
                    .put("visintEnabled",(Boolean)fieldRow[11]);
                    try { field.set("options",mapper.readTree(fieldRow[12]==null?"[]":fieldRow[12].toString())); }
                    catch(Exception ignored) { field.putArray("options"); }
                }
            }
        }
        return result;
    }
    @SuppressWarnings("unchecked")
    private ArrayNode patrols(AssignmentContext c) {
        List<Object[]> protocols=em.createNativeQuery("""
          select p.id,p.code,p.name,p.description,p.version_no,p.last_published_at
          from patrol_protocol p
          join patrol_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
          where p.instance_country_id=:tenant and s.post_id=:post and p.status='ACTIVO'
          order by p.code
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).getResultList();
        ArrayNode result=mapper.createArrayNode();
        for(Object[] row:protocols) {
            UUID protocolId=UUID.fromString(row[0].toString());
            ObjectNode protocol=result.addObject().put("protocolId",protocolId.toString()).put("code",row[1].toString())
                .put("name",row[2].toString()).put("description",row[3].toString()).put("versionNo",((Number)row[4]).intValue()).put("status","ACTIVO");
            if(row[5]!=null) protocol.put("publishedAt",row[5].toString());
            ArrayNode definitions=protocol.putArray("patrols");
            List<Object[]> patrolRows=em.createNativeQuery("""
              select id,code,name,description,structure_type,schedule_type,sequence_type,window_start,window_end,repetitions
              from patrol_definition where instance_country_id=:tenant and protocol_id=:protocol and status='ACTIVO' order by code
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("protocol",protocolId).getResultList();
            for(Object[] patrolRow:patrolRows) {
                if(!withinAssignmentWindow(c,patrolRow[5],patrolRow[7],patrolRow[8])) continue;
                UUID patrolId=UUID.fromString(patrolRow[0].toString());
                ObjectNode patrol=definitions.addObject().put("patrolId",patrolId.toString()).put("code",patrolRow[1].toString())
                    .put("name",patrolRow[2].toString()).put("description",patrolRow[3].toString())
                    .put("structureType",patrolRow[4].toString()).put("scheduleType",patrolRow[5].toString())
                    .put("repetitions",((Number)patrolRow[9]).intValue()).put("status","ACTIVO");
                if(patrolRow[6]!=null) patrol.put("sequenceType",patrolRow[6].toString());
                if(patrolRow[7]!=null) patrol.put("windowStart",patrolRow[7].toString());
                if(patrolRow[8]!=null) patrol.put("windowEnd",patrolRow[8].toString());
                ArrayNode checkpoints=patrol.putArray("checkpoints");
                List<Object[]> checkpointRows=em.createNativeQuery("""
                  select c.id,c.sequence_no,c.code,c.name,c.description,c.origin_mode,c.control_type,%s,c.latitude,c.longitude,c.gps_accuracy_m,c.standard_image_version,c.standard_image_notes,c.visint_enabled,c.ats_x,c.ats_y,c.ats_package_id
                  from patrol_checkpoint c where c.instance_country_id=:tenant and c.patrol_definition_id=:patrol order by c.sequence_no
                  """.formatted(com.cajamarca.sgi.comando.patrols.PatrolCheckpoint.TAKES_PHOTO_SQL)).setParameter("tenant",tenant.instanceCountryId()).setParameter("patrol",patrolId).getResultList();
                for(Object[] cp:checkpointRows) {
                    ObjectNode checkpoint=checkpoints.addObject().put("checkpointId",cp[0].toString()).put("sortOrder",((Number)cp[1]).intValue())
                        .put("code",cp[2].toString()).put("name",cp[3].toString()).put("description",cp[4].toString())
                        .put("originMode",cp[5].toString()).put("controlType",cp[6].toString()).put("requiresEvidence",(Boolean)cp[7])
                        .put("standardImageVersion",((Number)cp[11]).intValue()).put("standardImageNotes",cp[12]==null?"":cp[12].toString()).put("visintEnabled",(Boolean)cp[13]);
                    if(cp[8]!=null) checkpoint.put("latitude",((Number)cp[8]).doubleValue());
                    if(cp[9]!=null) checkpoint.put("longitude",((Number)cp[9]).doubleValue());
                    if(cp[10]!=null) checkpoint.put("gpsAccuracyM",((Number)cp[10]).doubleValue());
                    if(cp[14]!=null) checkpoint.put("atsX",((Number)cp[14]).doubleValue());
                    if(cp[15]!=null) checkpoint.put("atsY",((Number)cp[15]).doubleValue());
                    if(cp[16]!=null) checkpoint.put("atsPackageId",cp[16].toString());
                    ArrayNode rules=checkpoint.putArray("rules");
                    List<Object[]> ruleRows=em.createNativeQuery("select sort_order,rule_type,required,evidence_required from patrol_checkpoint_rule where instance_country_id=:tenant and checkpoint_id=:checkpoint order by sort_order")
                        .setParameter("tenant",tenant.instanceCountryId()).setParameter("checkpoint",UUID.fromString(cp[0].toString())).getResultList();
                    for(Object[] rule:ruleRows) rules.addObject().put("sortOrder",((Number)rule[0]).intValue()).put("ruleType",rule[1].toString()).put("required",(Boolean)rule[2]).put("evidenceRequired",(Boolean)rule[3]);
                    var images=com.cajamarca.sgi.comando.storage.StandardReferenceImage.of(com.cajamarca.sgi.comando.storage.StandardReferenceImage.PATROL_CHECKPOINT,UUID.fromString(cp[0].toString()));
                    checkpoint.put("hasStandardImage",!images.isEmpty());
                    ArrayNode standardImages=checkpoint.putArray("standardImages");
                    images.forEach(i->standardImages.addObject().put("id",i.id.toString()).put("position",i.position));
                }
            }
        }
        return result;
    }
    private boolean withinAssignmentWindow(AssignmentContext c,Object scheduleType,Object windowStart,Object windowEnd) {
        if(!"PROGRAMMED".equals(String.valueOf(scheduleType))) return true;
        if(windowStart==null || windowEnd==null) return false;
        LocalTime start,end;
        try { start=LocalTime.parse(windowStart.toString()); end=LocalTime.parse(windowEnd.toString()); }
        catch(DateTimeException ignored) { return false; }
        LocalDate firstDate=c.shift.startsAt.atZone(OPERATING_ZONE).toLocalDate();
        LocalDate lastDate=c.shift.endsAt.minusNanos(1).atZone(OPERATING_ZONE).toLocalDate();
        for(LocalDate date=firstDate;!date.isAfter(lastDate);date=date.plusDays(1)) {
            ZonedDateTime patrolStart=ZonedDateTime.of(date,start,OPERATING_ZONE);
            ZonedDateTime patrolEnd=ZonedDateTime.of(date,end,OPERATING_ZONE);
            if(!patrolEnd.isAfter(patrolStart)) patrolEnd=patrolEnd.plusDays(1);
            if(!patrolStart.toInstant().isBefore(c.shift.startsAt) && !patrolEnd.toInstant().isAfter(c.shift.endsAt)) return true;
        }
        return false;
    }
    /** La sincronización puede llegar después; se valida la hora de la acción registrada, no la de recepción. */
    private void requirePatrolActionWithinWindow(AssignmentContext c,Object[] rules,Instant at,boolean finish) {
        if(!"PROGRAMMED".equals(String.valueOf(rules[2]))) return;
        LocalTime start,end;
        try { start=LocalTime.parse(String.valueOf(rules[4])); end=LocalTime.parse(String.valueOf(rules[5])); }
        catch(DateTimeException e) { throw new BadRequestException("Horario de patrulla programada inválido"); }
        LocalDate first=c.shift.startsAt.atZone(OPERATING_ZONE).toLocalDate();
        LocalDate last=c.shift.endsAt.minusNanos(1).atZone(OPERATING_ZONE).toLocalDate();
        for(LocalDate day=first;!day.isAfter(last);day=day.plusDays(1)) {
            Instant from=ZonedDateTime.of(day,start,OPERATING_ZONE).toInstant();
            ZonedDateTime until=ZonedDateTime.of(day,end,OPERATING_ZONE);
            if(!until.toInstant().isAfter(from)) until=until.plusDays(1);
            if(!at.isBefore(from) && (finish?!at.isAfter(until.toInstant()):at.isBefore(until.toInstant()))) return;
        }
        throw new ClientErrorException("La ventana de la patrulla programada ya terminó",409);
    }
    private ArrayNode nextActions(AssignmentContext c,ArrayNode consignments) {
        Instant now=Instant.now();
        List<NextAction> actions=new ArrayList<>();
        LocalDate firstDate=c.shift.startsAt.atZone(OPERATING_ZONE).toLocalDate();
        LocalDate lastDate=c.shift.endsAt.minusNanos(1).atZone(OPERATING_ZONE).toLocalDate();
        for(JsonNode consignment:consignments) {
            if(!"CALENDAR".equals(consignment.path("applicationType").asText())) continue;
            String from=consignment.path("applicationTimeFrom").asText(""),to=consignment.path("applicationTimeTo").asText("");
            if(from.isBlank()||to.isBlank()) continue;
            LocalTime startsAt,endsAt;
            try { startsAt=LocalTime.parse(from); endsAt=LocalTime.parse(to); } catch(DateTimeException ignored) { continue; }
            Set<String> days=calendarDays(consignment.path("applicationDaysJson").asText("[]"));
            for(LocalDate date=firstDate;!date.isAfter(lastDate);date=date.plusDays(1))
                if(days.contains(dayCode(date))) addAction(actions,"CONSIGNMENT",UUID.fromString(consignment.path("consignmentId").asText()),consignment.path("title").asText(),date,startsAt,endsAt,c,now);
        }
        @SuppressWarnings("unchecked") List<Object[]> scheduledPatrols=em.createNativeQuery("""
          select d.id,d.name,d.window_start,d.window_end from patrol_definition d
          join patrol_protocol p on p.id=d.protocol_id and p.instance_country_id=d.instance_country_id
          join patrol_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
          where d.instance_country_id=:tenant and s.post_id=:post and p.status='ACTIVO' and d.status='ACTIVO'
            and d.schedule_type='PROGRAMMED' and d.window_start is not null and d.window_end is not null order by d.code
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).getResultList();
        for(Object[] patrol:scheduledPatrols) {
            LocalTime startsAt,endsAt;
            try { startsAt=LocalTime.parse(patrol[2].toString()); endsAt=LocalTime.parse(patrol[3].toString()); } catch(DateTimeException ignored) { continue; }
            for(LocalDate date=firstDate;!date.isAfter(lastDate);date=date.plusDays(1))
                addAction(actions,"PATROL",UUID.fromString(patrol[0].toString()),patrol[1].toString(),date,startsAt,endsAt,c,now);
        }
        ArrayNode result=mapper.createArrayNode();
        actions.stream().sorted(Comparator.comparing(NextAction::scheduledAt).thenComparing(NextAction::type).thenComparing(NextAction::title)).limit(3)
            .forEach(action->result.addObject().put("type",action.type()).put("targetId",action.targetId().toString()).put("title",action.title())
                .put("scheduledAt",action.scheduledAt().toString()).put("activeNow",!now.isBefore(action.scheduledAt())&&now.isBefore(action.endsAt())));
        return result;
    }
    private void addAction(List<NextAction> actions,String type,UUID targetId,String title,LocalDate date,LocalTime start,LocalTime end,AssignmentContext c,Instant now) {
        ZonedDateTime startAt=ZonedDateTime.of(date,start,OPERATING_ZONE),endAt=ZonedDateTime.of(date,end,OPERATING_ZONE);
        if(!endAt.isAfter(startAt)) endAt=endAt.plusDays(1);
        Instant scheduledAt=startAt.toInstant(),endsAt=endAt.toInstant();
        if(scheduledAt.isBefore(c.shift.startsAt)||endsAt.isAfter(c.shift.endsAt)||!endsAt.isAfter(now)) return;
        actions.add(new NextAction(type,targetId,title,scheduledAt,endsAt));
    }
    private Set<String> calendarDays(String raw) {
        try {
            JsonNode value=mapper.readTree(raw); if(!value.isArray()) return Set.of();
            Set<String> days=new HashSet<>(); for(JsonNode item:value) if(item.isTextual()) days.add(item.asText().trim().toUpperCase(Locale.ROOT));
            return days;
        } catch(Exception ignored) { return Set.of(); }
    }
    private String dayCode(LocalDate date) { return date.getDayOfWeek().name().substring(0,3); }
    @SuppressWarnings("unchecked")
    private List<Object[]> employeeProfile(UUID employeeId) {
        return em.createNativeQuery("select full_name,persona_id,role_code from employee_operational_snapshot where instance_country_id=:tenant and employee_id=:employee and employment_status='ACTIVE' limit 1")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employeeId).getResultList();
    }
    record ReliefPredecessor(String mode,UUID outgoingEmployeeId,String outgoingEmployeeName,String openingCause) {}
    /**
     * Saliente del relevo: solo el agente de otro turno del mismo Puesto (o Puesto de Coordinación) que termina exactamente
     * cuando empieza el turno actual. Con intervalo, sin turno previo o con el turno previo del mismo agente, el agente
     * inicia el puesto sin saliente; los turnos consecutivos del mismo agente ya los bloquea AUTO_RELEVO al planificar.
     */
    ReliefPredecessor predecessor(AssignmentContext c,UUID incoming) {
        String target="s."+(c.coordination()?"coordination_post_id":"post_id");
        @SuppressWarnings("unchecked") List<Object[]> consecutive=em.createNativeQuery("select coalesce(a.actual_employee_id,a.employee_id),e.full_name from operational_assignment a join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id left join employee_operational_snapshot e on e.employee_id=coalesce(a.actual_employee_id,a.employee_id) and e.instance_country_id=a.instance_country_id where a.instance_country_id=:t and "+target+"=:p and a.status<>'REMOVED' and s.ends_at=:start order by case when coalesce(a.actual_employee_id,a.employee_id)=:me then 1 else 0 end,a.created_at,a.id")
            .setParameter("t",tenant.instanceCountryId()).setParameter("p",c.targetId()).setParameter("start",c.shift.startsAt).setParameter("me",incoming).getResultList();
        if(!consecutive.isEmpty() && consecutive.get(0)[0]!=null && !incoming.toString().equals(consecutive.get(0)[0].toString()))
            return new ReliefPredecessor(MODE_NORMAL,UUID.fromString(consecutive.get(0)[0].toString()),consecutive.get(0)[1]==null?null:consecutive.get(0)[1].toString(),null);
        if(!consecutive.isEmpty()) return new ReliefPredecessor(MODE_OPENING,null,null,CAUSE_SAME_AGENT);
        boolean earlier=!em.createNativeQuery("select 1 from operational_assignment a join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id where a.instance_country_id=:t and "+target+"=:p and a.status<>'REMOVED' and s.ends_at<:start")
            .setParameter("t",tenant.instanceCountryId()).setParameter("p",c.targetId()).setParameter("start",c.shift.startsAt).setMaxResults(1).getResultList().isEmpty();
        return new ReliefPredecessor(MODE_OPENING,null,null,earlier?CAUSE_GAP:CAUSE_NO_PREVIOUS_SHIFT);
    }
    private boolean hasImmediateNextShift(AssignmentContext c) {
        if(c.coordination()) return true;
        return !em.createNativeQuery("""
            select 1 from shift_occurrence s
            where s.instance_country_id=:tenant and s.post_id=:post
              and s.starts_at=:end and s.required=true
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id)
            .setParameter("end",c.shift.endsAt).setMaxResults(1).getResultList().isEmpty();
    }
    private java.time.Duration postClosureGrace() { return java.time.Duration.ofMinutes(Math.max(0,postClosureGraceMinutes)); }
    private boolean closureWindow(AssignmentContext c, Instant now) {
        if(!identity.hasRole("AGENTE_SEGURIDAD") || c.coordination() || now.isBefore(c.shift.endsAt) || !now.isBefore(c.shift.endsAt.plus(postClosureGrace())) || hasImmediateNextShift(c)) return false;
        return em.createNativeQuery("select 1 from operator_post_closure where instance_country_id=:tenant and assignment_id=:assignment")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",c.assignment.id).setMaxResults(1).getResultList().isEmpty();
    }
    private ObjectNode context(AssignmentContext c) {
        ObjectNode n=mapper.createObjectNode();
        ObjectNode inventoryContext;
        if(c.coordination()) {
            inventoryContext=mapper.createObjectNode().put("status","PENDING_SOURCE");
            inventoryContext.putArray("items");
        } else inventoryContext=inventory.runtime(c.post.id,c.post.code);
        CoreInstanceCountrySnapshot country=CoreInstanceCountrySnapshot.find("instanceCountryId=?1",tenant.instanceCountryId()).firstResult();
        n.put("assignmentId",c.assignment.id.toString()).put("shiftOccurrenceId",c.shift.id.toString()).put("postId",c.targetId().toString())
            .put("postName",c.targetName()).put("postCode",c.targetCode()).put("assignmentTargetType",c.coordination()?"COORDINATION_POST":"OPERATIONAL_POST")
            .put("incomingEmployeeId",c.assignment.effectiveEmployeeId().toString()).put("plannedAt",c.shift.startsAt.toString())
            .put("shiftStartsAt",c.shift.startsAt.toString()).put("shiftEndsAt",c.shift.endsAt.toString())
            .put("inventoryStatus",inventoryContext.path("status").asText("PENDING_SOURCE")).put("noveltiesStatus","PENDING_SOURCE").put("validationStatus","PENDING_REVIEW")
            .put("timezone",country==null||country.timezone==null||country.timezone.isBlank()?OPERATING_ZONE.getId():country.timezone);
        n.set("inventory",inventoryContext);
        if(!c.coordination()) n.put("pointId",c.point.id.toString()).put("pointName",c.point.name).put("clientName",c.point.clientName);
        else if(c.shift.supervisionRouteId!=null) {
            SupervisionRoute route=SupervisionRoute.find("id=?1 and instanceCountryId=?2 and coordinationPostId=?3",c.shift.supervisionRouteId,tenant.instanceCountryId(),c.coordinationPost.id).firstResult();
            if(route!=null) n.put("routeId",route.id.toString()).put("routeCode",route.code).put("routeName",route.name).put("routeVersion",route.versionNo);
        }
        UUID companyId=c.coordination()?c.coordinationPost.companyId:c.point.companyId;
        Company company=companyId==null?null:Company.find("id=?1 and instanceCountryId=?2",companyId,tenant.instanceCountryId()).firstResult();
        if(company!=null) n.put("companyId",company.id.toString()).put("companyCode",company.code).put("companyName",company.name);
        List<Object[]> employeeProfile=employeeProfile(c.assignment.effectiveEmployeeId());
        if(!employeeProfile.isEmpty()) {
            Object[] employee=employeeProfile.get(0);
            if(employee[0]!=null) n.put("incomingEmployeeName",employee[0].toString());
            if(employee[1]!=null) n.put("incomingEmployeePersonaId",employee[1].toString());
            if(employee[2]!=null) n.put("incomingEmployeeRole",employee[2].toString());
        }
        @SuppressWarnings("unchecked") List<Object[]> registeredReliefs=em.createNativeQuery("select s.id,s.received_at,r.executed_at,r.unilateral,r.relief_mode from operator_relief_submission s join relief_event r on r.id=s.id and r.instance_country_id=s.instance_country_id where s.instance_country_id=:tenant and s.assignment_id=:assignment and s.employee_id=:employee order by s.received_at desc limit 1")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",c.assignment.id)
            .setParameter("employee",c.assignment.effectiveEmployeeId()).getResultList();
        boolean reliefAlreadyRegistered=!registeredReliefs.isEmpty();
        n.put("reliefAlreadyRegistered",reliefAlreadyRegistered);
        if(reliefAlreadyRegistered) {
            Object[] relief=registeredReliefs.get(0);
            n.put("reliefId",relief[0].toString()).put("reliefReceivedAt",relief[1].toString()).put("reliefExecutedAt",relief[2].toString()).put("reliefUnilateral",Boolean.TRUE.equals(relief[3]))
                .put("reliefRegisteredMode",relief[4]==null?(Boolean.TRUE.equals(relief[3])?MODE_UNILATERAL:MODE_NORMAL):relief[4].toString());
        }
        ReliefPredecessor predecessor=predecessor(c,c.assignment.effectiveEmployeeId());
        n.put("reliefMode",predecessor.mode());
        if(!c.coordination()) {
            boolean closureEligible=!hasImmediateNextShift(c);
            n.put("postClosureEligible",closureEligible);
            if(closureEligible) n.put("postClosureDeadline",c.shift.endsAt.plus(postClosureGrace()).toString());
        }
        if(predecessor.outgoingEmployeeId()!=null) {
            n.put("expectedOutgoingEmployeeId",predecessor.outgoingEmployeeId().toString()).put("expectedOutgoingShiftEndsAt",c.shift.startsAt.toString());
            if(predecessor.outgoingEmployeeName()!=null) n.put("expectedOutgoingEmployeeName",predecessor.outgoingEmployeeName());
        } else n.put("openingCause",predecessor.openingCause());
        ArrayNode assignmentConsignments=c.coordination()?mapper.createArrayNode():consignments(c);
        n.set("consignments",assignmentConsignments);
        n.set("bitacoraProtocols",c.coordination()?mapper.createArrayNode():bitacora(c));
        ArrayNode patrolProtocols=c.coordination()?mapper.createArrayNode():patrols(c);
        n.set("patrolProtocols",patrolProtocols);
        if(!patrolProtocols.isEmpty()) {
            ObjectNode activeProtocol=(ObjectNode)patrolProtocols.get(0);
            ObjectNode protocolContext=activeProtocol.deepCopy(); protocolContext.remove("patrols");
            n.set("activePatrolProtocol",protocolContext);
            ArrayNode activePatrols=n.putArray("patrols");
            for(JsonNode patrolNode:activeProtocol.path("patrols")) {
                ObjectNode patrol=patrolNode.deepCopy();
                patrol.put("protocolId",activeProtocol.path("protocolId").asText());
                patrol.put("protocolCode",activeProtocol.path("code").asText());
                patrol.put("protocolName",activeProtocol.path("name").asText());
                activePatrols.add(patrol);
            }
        } else n.putArray("patrols");
        n.set("nextActions",c.coordination()?mapper.createArrayNode():nextActions(c,assignmentConsignments));
        // Fotos del puesto: las fotos estándar del Puesto (Servicios → Puestos) con su título y detalle; sin ellas, las 3 de siempre.
        // stationPhotos (solo nombres) se mantiene para apps anteriores; stationPhotoDetails trae el detalle y la foto de referencia.
        ArrayNode stationNames=n.putArray("stationPhotos"), stationDetails=n.putArray("stationPhotoDetails");
        for(ReliefStationReviews.Station s:ReliefStationReviews.stations(c.coordination()?null:c.post.id)) {
            stationNames.add(s.title());
            ObjectNode d=stationDetails.addObject().put("purpose",s.purpose()).put("title",s.title());
            if(s.detail()!=null) d.put("detail",s.detail()); else d.putNull("detail");
            if(s.standardImageId()!=null) d.put("standardImageId",s.standardImageId().toString()); else d.putNull("standardImageId");
        }
        // fetchedAt/warning/status cambian por disponibilidad de red y no deben invalidar una confirmación del mismo inventario.
        // El último estado reportado es informativo: otro relevo puede cambiarlo mientras el agente confirma.
        ObjectNode versionedContext=n.deepCopy();
        if(versionedContext.path("inventory").isObject()) {
            ObjectNode versionedInventory=(ObjectNode)versionedContext.path("inventory");
            versionedInventory.remove(List.of("fetchedAt","warning","status","message"));
            for(JsonNode item:versionedInventory.path("items")) ((ObjectNode)item).remove(List.of("lastCondition","lastObservation","lastReportedAt"));
        }
        versionedContext.remove("inventoryStatus");
        n.put("configurationVersion",hash(versionedContext.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        // Configuración operativa del Puesto: se expone al móvil sin invalidar un relevo iniciado.
        PostOperationalConfig duressPostConfig=c.coordination()?null:PostOperationalConfig.find("postId=?1 and instanceCountryId=?2",c.post.id,tenant.instanceCountryId()).firstResult();
        n.put("duressProtocolEnabled",duressPostConfig!=null&&duressPostConfig.duressProtocolEnabled);
        if (duressPostConfig!=null && duressPostConfig.duressProtocolEnabled && reliefAlreadyRegistered) {
            Integer duressNumber=duressNumbers.forAssignment(c.assignment.id);
            if (duressNumber!=null) n.put("duressNumber",duressNumber);
        }
        // Fuera de configurationVersion: activar VISINT en el Puesto no invalida un relevo en curso.
        // Porte: la app toma además la foto de perfil (entrant_side). Fuera de configurationVersion, como stationVisint.
        n.putObject("porteVisint").put("enabled",!c.coordination()&&uniformReviews.enabled(tenant.instanceCountryId()));
        ObjectNode visint=n.putObject("stationVisint").put("enabled",!c.coordination()&&stationReviews.enabled(tenant.instanceCountryId(),c.post.id));
        ArrayNode images=visint.putArray("standardImageIds");
        if(!c.coordination()) for(var i:com.cajamarca.sgi.comando.storage.StandardReferenceImage.of(com.cajamarca.sgi.comando.storage.StandardReferenceImage.POST_CONFIG,c.post.id)) images.add(i.id.toString());
        // Ubicación del Puesto: el relevo envía latitude/longitude/accuracyM y fuera del radio queda como aviso (nunca bloquea).
        double[] loc=c.coordination()?null:patrols.locationSettings().postReference(tenant.instanceCountryId(),c.post.id);
        if(loc!=null) n.putObject("postLocation").put("latitude",loc[0]).put("longitude",loc[1]).put("radiusM",(int)loc[2]);
        return n;
    }
    @POST @Path("/logbook-records") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public ObjectNode submitLogbookRecord(@HeaderParam("Idempotency-Key") String idempotencyKey, JsonNode event) {
        UUID recordId=uuid(event,"recordId"), assignmentId=uuid(event,"assignmentId"), employee=ctx.author(employee(),assignmentId,"LOGBOOK_RECORD",recordId);
        String key=idempotencyKey==null?"":idempotencyKey.trim();
        if(!recordId.toString().equals(key)) throw new BadRequestException("Idempotency-Key debe coincidir con recordId");
        AssignmentContext c=assignment(assignmentId,employee); lock(assignmentId);
        UUID protocolId=uuid(event,"protocolId"), accreditationId=uuid(event,"accreditationId"), correlationId=uuid(event,"correlationId");
        int protocolVersion=event.path("protocolVersion").asInt(0);
        if(protocolVersion<1) throw new BadRequestException("protocolVersion inválida");
        Instant capturedAt=time(event,"capturedAt");
        if(capturedAt.isAfter(Instant.now().plusSeconds(300)) || capturedAt.isBefore(c.shift.startsAt.minusSeconds(43200)) || capturedAt.isAfter(c.shift.endsAt.plusSeconds(43200)))
            throw new BadRequestException("Fecha del registro fuera de la ventana operativa");
        if(!c.point.id.equals(uuid(event,"pointId")) || !c.post.id.equals(uuid(event,"postId"))) throw new BadRequestException("Punto o Puesto no coincide con la asignación");
        @SuppressWarnings("unchecked") List<Object[]> configuration=em.createNativeQuery("""
          select p.version_no,a.id,a.white_list_enabled,p.object_type from logbook_protocol p
          join logbook_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
          join logbook_accreditation a on a.protocol_id=p.id and a.instance_country_id=p.instance_country_id
          where p.id=:protocol and a.id=:accreditation and p.instance_country_id=:tenant
            and p.status='ACTIVO' and p.application_type in ('INGRESO','AMBOS') and s.post_id=:post
          """).setParameter("protocol",protocolId).setParameter("accreditation",accreditationId)
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).getResultList();
        if(configuration.isEmpty() || ((Number)configuration.get(0)[0]).intValue()!=protocolVersion) throw new ClientErrorException("El Protocolo de Bitácora cambió; actualiza antes de registrar",409);
        boolean personEntry="PAX".equals(configuration.get(0)[3]);
        UUID whiteListEntryId=null;
        if(event.hasNonNull("whiteListEntryId") && !event.path("whiteListEntryId").asText("").isBlank()){
            whiteListEntryId=uuid(event,"whiteListEntryId");
            Number authorizationCount=(Number)em.createNativeQuery("""
              select count(*) from access_control_entry e
              join access_control_entry_point ep on ep.entry_id=e.id and ep.instance_country_id=e.instance_country_id
              where e.id=:entry and e.instance_country_id=:tenant and e.list_type='WHITE' and e.status='ACTIVE'
                and ep.point_id=:point and :operatingDate between e.valid_from and e.valid_until
                and not exists (
                  select 1 from access_control_entry b
                  join access_control_entry_point bp on bp.entry_id=b.id and bp.instance_country_id=b.instance_country_id
                  where b.instance_country_id=e.instance_country_id and b.person_id=e.person_id and b.client_id=e.client_id
                    and b.list_type='BLACK' and b.status='ACTIVE' and bp.point_id=:point
                    and :operatingDate between b.valid_from and b.valid_until)
              """).setParameter("entry",whiteListEntryId).setParameter("tenant",tenant.instanceCountryId()).setParameter("point",c.point.id)
                .setParameter("operatingDate",LocalDate.now(OPERATING_ZONE)).getSingleResult();
            if(authorizationCount.longValue()!=1)throw new ClientErrorException("La autorización de Lista Blanca ya no está vigente para este Punto.",409);
        }
        JsonNode values=event.path("fieldValues");
        if(!values.isObject()) throw new BadRequestException("fieldValues debe ser un objeto");
        @SuppressWarnings("unchecked") List<Object[]> fields=em.createNativeQuery("select id,required,evidence_required,field_type,options_json,capture_mode from logbook_protocol_field where instance_country_id=:tenant and accreditation_id=:accreditation")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("accreditation",accreditationId).getResultList();
        Set<String> allowedFields=new HashSet<>(), requiredEvidence=new HashSet<>(), manualCameraFields=new HashSet<>(), requiredManualCamera=new HashSet<>();Map<String,Set<String>> selectionOptions=new HashMap<>();
        for(Object[] field:fields) {
            String fieldId=field[0].toString(); allowedFields.add(fieldId);
            boolean manualCamera="MANUAL_CAMARA".equals(field[5]);
            if(manualCamera){if(!"SELECCION".equals(field[3]))throw new BadRequestException("Manual / Cámara requiere un campo de Selección");manualCameraFields.add(fieldId);if(Boolean.TRUE.equals(field[1]))requiredManualCamera.add(fieldId);}
            boolean evidenceField=Boolean.TRUE.equals(field[2]) || "IMAGEN".equals(field[3].toString()) || manualCamera;
            if(Boolean.TRUE.equals(field[1]) && !evidenceField && (!values.has(fieldId) || values.path(fieldId).asText("").isBlank())) throw new BadRequestException("Falta un campo obligatorio de la acreditación");
            if(Boolean.TRUE.equals(field[1]) && evidenceField) requiredEvidence.add(fieldId);
            if("SELECCION".equals(field[3].toString())){Set<String> codes=new HashSet<>();try{for(JsonNode option:mapper.readTree(field[4]==null?"[]":field[4].toString()))codes.add(option.path("code").asText());}catch(Exception ignored){}selectionOptions.put(fieldId,codes);}
        }
        Iterator<String> names=values.fieldNames(); while(names.hasNext()){String fieldId=names.next();if(!allowedFields.contains(fieldId))throw new BadRequestException("Campo no pertenece a la acreditación vigente");Set<String> options=selectionOptions.get(fieldId);String value=values.path(fieldId).asText("");if(manualCameraFields.contains(fieldId) && !value.isBlank()){int separator=value.indexOf('|');if(separator<1||separator==value.length()-1||value.length()>140)throw new BadRequestException("Seleccione el documento e ingrese su número");String code=value.substring(0,separator),number=value.substring(separator+1).trim();if(!options.contains(code)||number.isBlank()||number.contains("|"))throw new BadRequestException("Tipo o número de documento inválido");}else if(options!=null&&!value.isBlank()&&!options.contains(value))throw new BadRequestException("La opción seleccionada no pertenece a la configuración vigente");}
        for(String fieldId:requiredManualCamera)if(values.path(fieldId).asText("").isBlank())throw new BadRequestException("Seleccione el documento e ingrese su número");
        JsonNode evidence=event.path("evidenceFieldIds"); if(!evidence.isArray()) throw new BadRequestException("evidenceFieldIds debe ser un arreglo");
        Set<String> evidenceIds=new HashSet<>(); for(JsonNode item:evidence) { String id=item.asText(); if(!allowedFields.contains(id) || !evidenceIds.add(id)) throw new BadRequestException("Evidencia inválida o duplicada"); }
        for(String fieldId:manualCameraFields)if(!values.path(fieldId).asText("").isBlank()&&!evidenceIds.contains(fieldId))throw new BadRequestException("Falta la foto del documento seleccionado");
        if(!evidenceIds.containsAll(requiredEvidence)) throw new BadRequestException("Faltan evidencias obligatorias");
        String comments=event.path("comments").asText("").trim(); if(comments.length()>500) throw new BadRequestException("Comentarios superan 500 caracteres");
        String payloadHash=hash(canonical(event).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        @SuppressWarnings("unchecked") List<Object[]> old=em.createNativeQuery("select payload_hash,username,point_version,record_version,status from operator_logbook_record where instance_country_id=:tenant and id=:id")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("id",recordId).getResultList();
        if(!old.isEmpty()) {
            Object[] row=old.get(0); if(!ctx.username().equals(row[1].toString())) throw new ForbiddenException();
            if(!payloadHash.equals(row[0].toString())) throw new ClientErrorException("recordId reutilizado con contenido diferente",409);
            return mapper.createObjectNode().put("recordId",recordId.toString()).put("status",row[4].toString())
                .put("pointVersion",((Number)row[2]).longValue()).put("recordVersion",((Number)row[3]).longValue()).put("idempotentReplay",true);
        }
        // El contador del Punto serializa los ingresos concurrentes antes de comprobar la identidad.
        long pointVersion=nextLogbookPointVersion(c.point.id);
        String identification=null;
        if(whiteListEntryId!=null){
            @SuppressWarnings("unchecked") List<Object> identified=em.createNativeQuery("""
              select p.identification from access_control_entry e
              join access_control_person p on p.id=e.person_id and p.instance_country_id=e.instance_country_id
              where e.id=:entry and e.instance_country_id=:tenant
              """).setParameter("entry",whiteListEntryId).setParameter("tenant",tenant.instanceCountryId()).getResultList();
            if(!identified.isEmpty())identification=identified.get(0).toString();
        }
        if(identification==null){
            @SuppressWarnings("unchecked") List<Object[]> identifiers=em.createNativeQuery("""
              select id,name,field_type,capture_mode from logbook_protocol_field
              where instance_country_id=:tenant and accreditation_id=:accreditation
                and field_type in ('TEXTO','SELECCION','DOCUMENTO','CODIGO')
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("accreditation",accreditationId).getResultList();
            for(Object[] configured:identifiers){
                String name=configured[1].toString().toLowerCase(Locale.ROOT);
                if(name.contains("identific")||name.contains("cédula")||name.contains("cedula")||name.contains("credencial")||name.contains("documento")){
                    String candidate=values.path(configured[0].toString()).asText("").trim();
                    if("SELECCION".equals(configured[2])&&!"MANUAL_CAMARA".equals(configured[3]))continue;
                    if(candidate.contains("|"))candidate=candidate.substring(candidate.indexOf('|')+1).trim();
                    if(!candidate.isBlank()){identification=candidate;break;}
                }
            }
        }
        if(personEntry&&(identification==null||identification.replaceAll("[^A-Za-z0-9]","").isBlank()))
            throw new BadRequestException("La persona necesita una identificación verificable antes de registrar el ingreso.");
        if(personEntry&&identification!=null&&!identification.isBlank()){
            String normalized=identification.replaceAll("[^A-Za-z0-9]","").toUpperCase(Locale.ROOT);
            if(!normalized.isBlank()){
                @SuppressWarnings("unchecked") List<Object> open=em.createNativeQuery("""
                  select r.id from operator_logbook_record r
                  left join access_control_entry e on e.id=r.white_list_entry_id and e.instance_country_id=r.instance_country_id
                  left join access_control_person p on p.id=e.person_id and p.instance_country_id=r.instance_country_id
                  where r.instance_country_id=:tenant and r.point_id=:point and r.status='INSIDE'
                    and (upper(regexp_replace(coalesce(p.identification,''),'[^A-Za-z0-9]','','g'))=:identity
                      or exists (select 1 from jsonb_each_text(r.field_values_json::jsonb) value
                        join logbook_protocol_field field on field.id::text=value.key and field.instance_country_id=r.instance_country_id
                        where field.field_type in ('TEXTO','SELECCION','DOCUMENTO','CODIGO')
                          and (field.field_type<>'SELECCION' or field.capture_mode='MANUAL_CAMARA' and position('|' in value.value)>0)
                          and (lower(field.name) like '%identific%' or lower(field.name) like '%cédula%' or lower(field.name) like '%cedula%'
                            or lower(field.name) like '%credencial%' or lower(field.name) like '%documento%')
                          and upper(regexp_replace(case when position('|' in value.value)>0 then split_part(value.value,'|',2) else value.value end,'[^A-Za-z0-9]','','g'))=:identity))
                  order by r.captured_at limit 1
                  """).setParameter("tenant",tenant.instanceCountryId()).setParameter("point",c.point.id)
                    .setParameter("identity",normalized).getResultList();
                if(!open.isEmpty())throw openLogbookEntry("Esta persona ya se encuentra registrada dentro del Punto. Registra primero su salida.",(UUID)open.get(0));
            }
        }
        UUID vehicleId=null;
        if("VHL".equals(configuration.get(0)[3])){
            @SuppressWarnings("unchecked") List<Object[]> plateFields=em.createNativeQuery("select id,name from logbook_protocol_field where instance_country_id=:tenant and accreditation_id=:accreditation and lower(name) like '%placa%' order by sort_order")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("accreditation",accreditationId).getResultList();
            String plate=null;
            for(Object[] field:plateFields){String candidate=values.path(field[0].toString()).asText("").trim();if(!candidate.isBlank()){plate=candidate;break;}}
            if(plate==null)throw new BadRequestException("El vehículo necesita un campo Placa con valor antes de registrar el ingreso.");
            String normalizedPlate=plate.replaceAll("[^A-Za-z0-9]","").toUpperCase(Locale.ROOT);
            if(normalizedPlate.isBlank()||normalizedPlate.length()>30||plate.length()>30)throw new BadRequestException("La placa del vehículo no es válida.");
            vehicleId=(UUID)em.createNativeQuery("insert into logbook_vehicle(id,instance_country_id,plate,plate_normalized) values(:id,:tenant,:plate,:normalized) on conflict (instance_country_id,plate_normalized) do update set plate=excluded.plate returning id")
                .setParameter("id",UUID.randomUUID()).setParameter("tenant",tenant.instanceCountryId()).setParameter("plate",plate).setParameter("normalized",normalizedPlate).getSingleResult();
            @SuppressWarnings("unchecked") List<Object> open=em.createNativeQuery("select id from operator_logbook_record where instance_country_id=:tenant and point_id=:point and vehicle_id=:vehicle and status='INSIDE' order by captured_at limit 1")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("point",c.point.id).setParameter("vehicle",vehicleId).getResultList();
            if(!open.isEmpty())throw openLogbookEntry("El vehículo con placa "+plate+" ya se encuentra dentro del Punto. Registra primero su salida.",(UUID)open.get(0));
        }
        em.createNativeQuery("insert into operator_logbook_record(id,instance_country_id,assignment_id,point_id,post_id,employee_id,username,protocol_id,protocol_version,accreditation_id,white_list_entry_id,vehicle_id,captured_at,received_at,status,comments,field_values_json,evidence_refs_json,payload_hash,correlation_id,record_version,point_version) values(:id,:tenant,:assignment,:point,:post,:employee,:username,:protocol,:version,:accreditation,:whiteListEntry,:vehicle,:captured,current_timestamp,'INSIDE',:comments,:fields,:evidence,:hash,:correlation,1,:pointVersion)")
            .setParameter("id",recordId).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId)
            .setParameter("point",c.point.id).setParameter("post",c.post.id).setParameter("employee",employee).setParameter("username",ctx.username())
            .setParameter("protocol",protocolId).setParameter("version",protocolVersion).setParameter("accreditation",accreditationId).setParameter("captured",capturedAt)
            .setParameter("whiteListEntry",whiteListEntryId)
            .setParameter("vehicle",vehicleId)
            .setParameter("comments",comments.isBlank()?null:comments).setParameter("fields",values.toString()).setParameter("evidence",evidence.toString())
            .setParameter("hash",payloadHash).setParameter("correlation",correlationId).setParameter("pointVersion",pointVersion).executeUpdate();
        return mapper.createObjectNode().put("recordId",recordId.toString()).put("status","INSIDE").put("receivedAt",Instant.now().toString())
            .put("pointVersion",pointVersion).put("recordVersion",1).put("idempotentReplay",false);
    }

    @GET @Path("/logbook-records/active")
    public ObjectNode activeLogbookRecords(@QueryParam("assignmentId") UUID assignmentId,@QueryParam("afterVersion") Long afterVersion) {
        UUID employee=employee(); AssignmentContext c=assignment(assignmentId,employee); long currentVersion=logbookPointVersion(c.point.id);
        StringBuilder sql=new StringBuilder("""
          select r.id,r.point_id,r.post_id,r.captured_at,r.status,r.field_values_json,
                 r.record_version,r.point_version,r.exited_at,r.exited_by_username,p.name,a.name,
                 person.identification,person.first_names,person.last_names,r.white_list_entry_id,p.object_type
          from operator_logbook_record r
          join logbook_protocol p on p.id=r.protocol_id and p.instance_country_id=r.instance_country_id
          join logbook_accreditation a on a.id=r.accreditation_id and a.instance_country_id=r.instance_country_id
          left join access_control_entry white_entry on white_entry.id=r.white_list_entry_id and white_entry.instance_country_id=r.instance_country_id
          left join access_control_person person on person.id=white_entry.person_id and person.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant and r.point_id=:point
          """);
        if(afterVersion!=null&&afterVersion>0) sql.append(" and r.point_version>:afterVersion");
        else sql.append(" and r.status='INSIDE' and r.captured_at>=:since");
        sql.append(" order by r.point_version asc limit 500");
        var query=em.createNativeQuery(sql.toString()).setParameter("tenant",tenant.instanceCountryId()).setParameter("point",c.point.id);
        if(afterVersion!=null&&afterVersion>0)query.setParameter("afterVersion",afterVersion);
        else query.setParameter("since",Instant.now().minusSeconds(ACTIVE_LOGBOOK_HOURS*60L*60L));
        @SuppressWarnings("unchecked") List<Object[]> rows=query.getResultList();
        ObjectNode response=mapper.createObjectNode().put("pointId",c.point.id.toString()).put("pointVersion",currentVersion)
            .put("fullSnapshot",afterVersion==null||afterVersion<=0);
        ArrayNode records=response.putArray("records"); for(Object[] row:rows)records.add(logbookSyncDto(row)); return response;
    }

    /** Sugiere datos del último ingreso del vehículo; nunca atribuye ese conductor al nuevo movimiento. */
    @POST @Path("/logbook/vehicles/lookup") @Consumes(MediaType.APPLICATION_JSON)
    public ObjectNode lookupLogbookVehicle(JsonNode request) {
        UUID employee=employee(), assignmentId=uuid(request,"assignmentId");
        AssignmentContext c=assignment(assignmentId,employee);
        if(!c.point.id.equals(uuid(request,"pointId")))throw new ForbiddenException("El punto no corresponde a la asignación.");
        UUID accreditationId=uuid(request,"accreditationId"), fieldId=uuid(request,"fieldId");
        String plate=request.path("plate").asText("").trim();
        String normalized=plate.replaceAll("[^A-Za-z0-9]","").toUpperCase(Locale.ROOT);
        if(normalized.isBlank()||normalized.length()>30)throw new BadRequestException("Ingrese una placa válida para buscar.");
        @SuppressWarnings("unchecked") List<String> enabledFields=em.createNativeQuery("""
            select distinct p.object_type from logbook_protocol_field f
            join logbook_accreditation a on a.id=f.accreditation_id and a.instance_country_id=f.instance_country_id
            join logbook_protocol p on p.id=a.protocol_id and p.instance_country_id=a.instance_country_id
            join logbook_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
            where f.instance_country_id=:tenant and f.id=:field and a.id=:accreditation
              and p.object_type in ('VHL','CONT') and p.application_type in ('INGRESO','AMBOS') and p.status='ACTIVO'
              and s.post_id=:post and f.section='IDENTIFICACION' and f.field_type='TEXTO'
              and f.capture_mode='BUSQUEDA_MANUAL' and lower(f.name) like '%placa%'
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("field",fieldId)
            .setParameter("accreditation",accreditationId).setParameter("post",c.post.id).getResultList();
        if(enabledFields.isEmpty())throw new ForbiddenException("La búsqueda por placa no está configurada para esta acreditación.");
        boolean vehicleProtocol="VHL".equals(enabledFields.get(0));
        @SuppressWarnings("unchecked") List<Object[]> previous=em.createNativeQuery("""
            select v.id,r.id,r.captured_at from logbook_vehicle v
            join operator_logbook_record r on r.vehicle_id=v.id and r.instance_country_id=v.instance_country_id
            join point pt on pt.id=r.point_id and pt.instance_country_id=r.instance_country_id
            where v.instance_country_id=:tenant and v.plate_normalized=:plate
              and pt.client_name=:clientName and pt.company_id is not distinct from :company
            order by r.captured_at desc,r.id desc limit 1
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("plate",normalized)
            .setParameter("clientName",c.point.clientName).setParameter("company",c.point.companyId).getResultList();
        if(previous.isEmpty())return mapper.createObjectNode().put("decision","NOT_FOUND").put("message","No se encontró el vehículo en los ingresos anteriores de este cliente. Continúa manualmente.");
        UUID vehicleId=(UUID)previous.get(0)[0], previousRecordId=(UUID)previous.get(0)[1];
        if(vehicleProtocol){
            @SuppressWarnings("unchecked") List<Object> open=em.createNativeQuery("select id from operator_logbook_record where instance_country_id=:tenant and point_id=:point and vehicle_id=:vehicle and status='INSIDE' order by captured_at limit 1")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("point",c.point.id).setParameter("vehicle",vehicleId).getResultList();
            if(!open.isEmpty())return openLogbookBody("Este vehículo ya se encuentra dentro del Punto. Registra primero su salida.",(UUID)open.get(0)).put("decision","ALREADY_INSIDE");
        }
        @SuppressWarnings("unchecked") List<Object[]> values=em.createNativeQuery("""
            select f.name,v.value from operator_logbook_record r
            join lateral jsonb_each_text(r.field_values_json::jsonb) v on true
            join logbook_protocol_field f on f.id::text=v.key and f.instance_country_id=r.instance_country_id
            where r.instance_country_id=:tenant and r.id=:record and f.field_type in ('TEXTO','DOCUMENTO','CODIGO')
            """).setParameter("tenant",tenant.instanceCountryId()).setParameter("record",previousRecordId).getResultList();
        ObjectNode suggestion=mapper.createObjectNode();
        for(Object[] value:values){
            String name=java.text.Normalizer.normalize(value[0].toString(),java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
            String text=value[1]==null?"":value[1].toString().trim();
            if(text.isBlank())continue;
            if(name.contains("placa"))suggestion.put("plate",text);
            else if(name.contains("marca"))suggestion.put("brand",text);
            else if(name.contains("modelo"))suggestion.put("model",text);
            else if(name.contains("color"))suggestion.put("color",text);
            else if(vehicleProtocol&&name.contains("identific")&&name.contains("conductor"))suggestion.put("driverIdentification",text);
            else if(vehicleProtocol&&(name.contains("cedula")||name.contains("documento"))&&name.contains("conductor"))suggestion.put("driverIdentification",text);
            else if(vehicleProtocol&&name.contains("apellido"))suggestion.put("driverLastNames",text);
            else if(vehicleProtocol&&name.contains("nombre")&&!name.contains("placa"))suggestion.put("driverFirstNames",text);
        }
        return mapper.createObjectNode().put("decision","FOUND").put("vehicleId",vehicleId.toString())
            .put("source","LAST_ENTRY").put("capturedAt",previous.get(0)[2].toString()).set("suggestion",suggestion);
    }

    /** Horas que Registros del Punto lista los ingresos abiertos ({@code /logbook-records/active}). */
    static final long ACTIVE_LOGBOOK_HOURS=48;

    /**
     * 409 de «ya está dentro» con el ingreso abierto que lo impide, para que la app ofrezca registrar esa salida
     * pendiente aunque ya no aparezca en Registros del Punto (más de {@link #ACTIVE_LOGBOOK_HOURS} h). Solo datos del
     * registro (sin nombres ni identificación de la persona). El texto va primero en {@code message}: las versiones
     * anteriores de la app solo buscan «dentro del Punto» en el cuerpo.
     */
    private WebApplicationException openLogbookEntry(String message,UUID openRecordId){
        return new WebApplicationException(message,Response.status(409).entity(openLogbookBody(message,openRecordId).toString()).type(MediaType.APPLICATION_JSON_TYPE).build());
    }
    private ObjectNode openLogbookBody(String message,UUID openRecordId){
        ObjectNode body=mapper.createObjectNode().put("message",message).put("code","LOGBOOK_ALREADY_INSIDE");
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
          select r.id,r.record_version,cast(extract(epoch from r.captured_at)*1000 as bigint),a.name,p.object_type,coalesce(e.full_name,r.username)
          from operator_logbook_record r
          join logbook_protocol p on p.id=r.protocol_id and p.instance_country_id=r.instance_country_id
          join logbook_accreditation a on a.id=r.accreditation_id and a.instance_country_id=r.instance_country_id
          left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant and r.id=:id and r.status='INSIDE'
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("id",openRecordId).getResultList();
        if(!rows.isEmpty()){
            Object[] r=rows.get(0); Instant capturedAt=Instant.ofEpochMilli(((Number)r[2]).longValue());
            long hours=java.time.Duration.between(capturedAt,Instant.now()).toHours();
            body.putObject("openEntry").put("recordId",r[0].toString()).put("recordVersion",((Number)r[1]).longValue())
                .put("capturedAt",capturedAt.toString()).put("accreditation",r[3].toString()).put("objectType",r[4].toString())
                .put("registeredBy",r[5]==null?"":r[5].toString()).put("hoursOpen",hours).put("outsideActiveList",hours>=ACTIVE_LOGBOOK_HOURS);
        }
        return body;
    }

    @POST @Path("/logbook-records/{recordId}/exit") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public ObjectNode exitLogbookRecord(@PathParam("recordId") UUID recordId,@HeaderParam("Idempotency-Key") String idempotencyKey,JsonNode request) {
        UUID assignmentId=uuid(request,"assignmentId"), exitOperationId=uuid(request,"exitOperationId"), employee=ctx.author(employee(),assignmentId,"LOGBOOK_EXIT",exitOperationId);
        if(idempotencyKey==null||!exitOperationId.toString().equals(idempotencyKey.trim())) throw new BadRequestException("Idempotency-Key debe coincidir con exitOperationId");
        AssignmentContext c=assignment(assignmentId,employee); lock(assignmentId);
        @SuppressWarnings("unchecked") List<Object[]> replay=em.createNativeQuery("select id,point_version,record_version,exited_at,exited_by_username from operator_logbook_record where instance_country_id=:tenant and exit_operation_id=:operation")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("operation",exitOperationId).getResultList();
        if(!replay.isEmpty()){Object[] r=replay.get(0);return mapper.createObjectNode().put("recordId",r[0].toString()).put("status","EXITED")
            .put("pointVersion",((Number)r[1]).longValue()).put("recordVersion",((Number)r[2]).longValue()).put("exitedAt",r[3].toString())
            .put("exitedBy",r[4].toString()).put("idempotentReplay",true);}
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("select r.point_id,r.status,r.record_version,r.exited_at,r.exited_by_username,r.white_list_entry_id,r.field_values_json,p.object_type,cast(extract(epoch from r.captured_at)*1000 as bigint) from operator_logbook_record r join logbook_protocol p on p.id=r.protocol_id and p.instance_country_id=r.instance_country_id where r.instance_country_id=:tenant and r.id=:id for update of r")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("id",recordId).getResultList();
        if(rows.isEmpty())throw new NotFoundException("No encontramos el ingreso activo solicitado.");
        Object[] row=rows.get(0); if(!c.point.id.toString().equals(row[0].toString()))throw new ForbiddenException("El acceso pertenece a otro punto.");
        if("EXITED".equals(row[1].toString())) return mapper.createObjectNode().put("recordId",recordId.toString()).put("status","EXITED")
            .put("recordVersion",((Number)row[2]).longValue()).put("exitedAt",row[3].toString()).put("exitedBy",row[4].toString())
            .put("alreadyExited",true).put("idempotentReplay",false);
        if(!"INSIDE".equals(row[1].toString()))throw new ClientErrorException("El acceso no se encuentra disponible para registrar la salida.",409);
        String objectType=row[7].toString();
        long expected=request.path("expectedVersion").asLong(0), current=((Number)row[2]).longValue();
        if(expected>0&&expected!=current)throw new ClientErrorException("El acceso cambió. Actualiza la información antes de registrar la salida.",409);
        // Más de 48 h abierto: se cierra como salida tardía, con su Observación. Se compara con la hora en que el agente registró la
        // salida, para no rechazar una que se hizo a tiempo sin conexión y se envía después.
        if(!request.path("lateExit").asBoolean(false)&&time(request,"exitedAt").isAfter(Instant.ofEpochMilli(((Number)row[8]).longValue()).plusSeconds(ACTIVE_LOGBOOK_HOURS*3600)))
            throw openLogbookEntry("Este ingreso lleva más de "+ACTIVE_LOGBOOK_HOURS+" horas abierto. Regístralo como salida tardía y escribe la observación.",recordId);
        UUID exitProtocolId=request.hasNonNull("exitProtocolId")?uuid(request,"exitProtocolId"):null;
        UUID exitAccreditationId=exitProtocolId==null?null:uuid(request,"exitAccreditationId");
        int exitProtocolVersion=exitProtocolId==null?0:request.path("exitProtocolVersion").asInt(0);
        JsonNode exitValues=request.path("exitFieldValues");
        JsonNode exitEvidence=request.has("exitEvidenceFieldIds")?request.path("exitEvidenceFieldIds"):mapper.createArrayNode();
        JsonNode exitOrigins=request.path("exitEvidenceOrigins"), exitQrValues=request.path("exitQrValues");
        Set<String> evidenceIds=new HashSet<>();
        if(exitProtocolId==null){
            // La regla gira en torno a la acreditación del ingreso: solo un protocolo de Egreso con esa misma acreditación exige
            // su formulario. Con Ambos, solo Ingreso o un Egreso para otras acreditaciones, basta la salida con su Observación.
            if(request.hasNonNull("exitAccreditationId")||(exitValues.isObject()&&exitValues.size()>0)||(exitEvidence.isArray()&&exitEvidence.size()>0))
                throw new BadRequestException("Los campos de egreso requieren un protocolo activo.");
            @SuppressWarnings("unchecked") List<Object[]> exitAccreditations=em.createNativeQuery("""
              select exit_acc.name,entry_acc.name from logbook_protocol p
              join logbook_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
              join logbook_accreditation exit_acc on exit_acc.protocol_id=p.id and exit_acc.instance_country_id=p.instance_country_id
              join operator_logbook_record r on r.id=:record and r.instance_country_id=p.instance_country_id
              join logbook_accreditation entry_acc on entry_acc.id=r.accreditation_id and entry_acc.instance_country_id=r.instance_country_id
              where p.instance_country_id=:tenant and p.status='ACTIVO' and s.post_id=:post
                and p.object_type=:objectType and p.application_type='EGRESO'
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).setParameter("objectType",objectType).setParameter("record",recordId).getResultList();
            boolean activeExitProtocol=exitAccreditations.stream().anyMatch(names->LogbookRecordViews.sameAccreditation((String)names[0],(String)names[1]));
            if(activeExitProtocol)throw new ClientErrorException("Existe un protocolo de egreso activo. Actualiza la información antes de registrar la salida.",409);
            exitValues=mapper.createObjectNode();
        }else{
        if(exitProtocolVersion<1)throw new BadRequestException("exitProtocolVersion inválida");
        @SuppressWarnings("unchecked") List<Object[]> exitConfiguration=em.createNativeQuery("""
          select p.version_no,p.application_type from logbook_protocol p
          join logbook_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
          join logbook_accreditation a on a.protocol_id=p.id and a.instance_country_id=p.instance_country_id
          where p.id=:protocol and a.id=:accreditation and p.instance_country_id=:tenant
            and p.status='ACTIVO' and s.post_id=:post and p.object_type=:objectType and p.application_type in ('EGRESO','AMBOS')
          """).setParameter("protocol",exitProtocolId).setParameter("accreditation",exitAccreditationId)
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).setParameter("objectType",objectType).getResultList();
        if(exitConfiguration.isEmpty()||((Number)exitConfiguration.get(0)[0]).intValue()!=exitProtocolVersion)
            throw new ClientErrorException("El protocolo de egreso cambió; actualiza antes de registrar la salida.",409);
        if(!exitValues.isObject())throw new BadRequestException("exitFieldValues debe ser un objeto");
        @SuppressWarnings("unchecked") List<Object[]> exitFields=em.createNativeQuery("select id,required,evidence_required,field_type,options_json,capture_mode from logbook_protocol_field where instance_country_id=:tenant and accreditation_id=:accreditation")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("accreditation",exitAccreditationId).getResultList();
        Set<String> allowedExitFields=new HashSet<>(), requiredExitEvidence=new HashSet<>(), qrFields=new HashSet<>();Map<String,Set<String>> exitSelectionOptions=new HashMap<>();
        for(Object[] field:exitFields){String fieldId=field[0].toString();allowedExitFields.add(fieldId);boolean qrField="QR".equals(field[5]);boolean evidenceField=Boolean.TRUE.equals(field[2])||"IMAGEN".equals(field[3].toString())||qrField;
            if(Boolean.TRUE.equals(field[1])&&!evidenceField&&(!exitValues.has(fieldId)||exitValues.path(fieldId).asText("").isBlank()))throw new BadRequestException("Falta un campo obligatorio del protocolo de egreso");
            if(Boolean.TRUE.equals(field[1])&&evidenceField)requiredExitEvidence.add(fieldId);
            if(qrField)qrFields.add(fieldId);
            if("SELECCION".equals(field[3].toString())){Set<String> codes=new HashSet<>();try{for(JsonNode option:mapper.readTree(field[4]==null?"[]":field[4].toString()))codes.add(option.path("code").asText());}catch(Exception ignored){}exitSelectionOptions.put(fieldId,codes);}}
        Iterator<String> exitNames=exitValues.fieldNames();while(exitNames.hasNext()){String fieldId=exitNames.next();if(!allowedExitFields.contains(fieldId))throw new BadRequestException("Campo no pertenece al protocolo de egreso vigente");Set<String> options=exitSelectionOptions.get(fieldId);String value=exitValues.path(fieldId).asText("");if(options!=null&&!value.isBlank()&&!options.contains(value))throw new BadRequestException("La opción seleccionada no pertenece al protocolo de egreso vigente");}
        if(!exitEvidence.isArray())throw new BadRequestException("exitEvidenceFieldIds debe ser un arreglo");
        for(JsonNode item:exitEvidence){String fieldId=item.asText();if(!allowedExitFields.contains(fieldId)||!evidenceIds.add(fieldId))throw new BadRequestException("Evidencia de egreso inválida o duplicada");}
        if(!evidenceIds.containsAll(requiredExitEvidence))throw new BadRequestException("Faltan evidencias obligatorias del egreso");
        if(!exitQrValues.isMissingNode()&&!exitQrValues.isObject())throw new BadRequestException("QR de egreso inválido");
        for(String fieldId:qrFields){
            String qr=exitQrValues.path(fieldId).asText("").trim();
            if(qr.isBlank()){if(evidenceIds.contains(fieldId))throw new BadRequestException("Falta validar el QR de egreso");continue;}
            if(!evidenceIds.contains(fieldId))throw new BadRequestException("El QR de egreso no fue verificado");
            String identification=exitQrIdentification(qr);
            if(!identification.equalsIgnoreCase(exitValues.path(fieldId).asText("")))throw new BadRequestException("La credencial de egreso no coincide con la persona verificada");
            if(!exitQrMatchesEntry(identification,row[5],row[6]))throw new ClientErrorException("El QR no corresponde al ingreso abierto seleccionado en este Punto.",409);
        }
        if(!exitOrigins.isMissingNode()&&!exitOrigins.isObject())throw new BadRequestException("Origen de evidencia de egreso inválido");
        if(exitOrigins.isObject()){Iterator<String> originNames=exitOrigins.fieldNames();while(originNames.hasNext()){String fieldId=originNames.next();if(!evidenceIds.contains(fieldId)||qrFields.contains(fieldId)||!Set.of("CAMARA","LISTA_BLANCA").contains(exitOrigins.path(fieldId).asText()))throw new BadRequestException("Origen de fotografía de egreso inválido");}}
        }
        String exitComments=request.path("exitComments").asText("").trim();if(exitComments.length()>500)throw new BadRequestException("Las observaciones de salida superan 500 caracteres");
        Instant exitedAt=time(request,"exitedAt"); if(exitedAt.isAfter(Instant.now().plusSeconds(300)))throw new BadRequestException("La fecha de salida no puede estar en el futuro");
        // Salida tardía: no se registró a tiempo. Queda con la hora real del cierre (no una hora pasada) y su motivo.
        boolean lateExit=request.path("lateExit").asBoolean(false);
        String lateExitReason=lateExit?request.path("lateExitReason").asText("").trim().replaceAll("\\s+"," "):null;
        if(lateExit){
            if(lateExitReason.length()<5)throw new BadRequestException("Indica el motivo de la salida tardía.");
            if(lateExitReason.length()>300)throw new BadRequestException("El motivo de la salida tardía supera 300 caracteres");
            exitedAt=Instant.now();
        }
        long pointVersion=nextLogbookPointVersion(c.point.id), recordVersion=current+1;
        em.createNativeQuery("update operator_logbook_record set status='EXITED',exited_at=:exitedAt,exited_by_employee_id=:employee,exited_by_username=:username,exit_operation_id=:operation,exit_protocol_id=:exitProtocol,exit_protocol_version=:exitVersion,exit_accreditation_id=:exitAccreditation,exit_field_values_json=:exitFields,exit_evidence_refs_json=:exitEvidence,exit_evidence_origins_json=:exitOrigins,exit_comments=:exitComments,late_exit=:lateExit,late_exit_reason=:lateExitReason,record_version=:recordVersion,point_version=:pointVersion where instance_country_id=:tenant and id=:id")
            .setParameter("exitedAt",exitedAt).setParameter("lateExit",lateExit).setParameter("lateExitReason",lateExitReason).setParameter("employee",employee).setParameter("username",ctx.username())
            .setParameter("exitProtocol",exitProtocolId).setParameter("exitVersion",exitProtocolId==null?null:exitProtocolVersion).setParameter("exitAccreditation",exitAccreditationId)
            .setParameter("exitFields",exitValues.toString()).setParameter("exitEvidence",mapper.valueToTree(evidenceIds).toString())
            .setParameter("exitOrigins",exitOrigins.isObject()?exitOrigins.toString():"{}").setParameter("exitComments",exitComments.isBlank()?null:exitComments)
            .setParameter("operation",exitOperationId).setParameter("recordVersion",recordVersion).setParameter("pointVersion",pointVersion)
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("id",recordId).executeUpdate();
        return mapper.createObjectNode().put("recordId",recordId.toString()).put("status","EXITED").put("pointVersion",pointVersion)
            .put("recordVersion",recordVersion).put("exitedAt",exitedAt.toString()).put("exitedBy",ctx.username()).put("lateExit",lateExit).put("idempotentReplay",false);
    }
    /** Registros de Bitácora; con dateFrom/dateTo filtra por días del país. El alcance va en la consulta, antes del límite. */
    @GET @Path("/logbook-records")
    public ArrayNode listLogbookRecords(@QueryParam("dateFrom") String dateFrom,@QueryParam("dateTo") String dateTo) {
        actor(); boolean operator=identity.hasRole("AGENTE_SEGURIDAD"); UUID operatorEmployee=operator?employee():null;
        Set<UUID> visibleCompanies=operator?Set.of():scope.allowedCompanyIdsForCompanyRoles();
        if(!operator&&visibleCompanies.isEmpty()) return mapper.createArrayNode();
        CountryDayRange range=CountryDayRange.parse(dateFrom,dateTo,()->countryZone.zone());
        var logbookQuery=em.createNativeQuery(LogbookRecordViews.SELECT+LogbookRecordViews.FROM
          +(operator?" and r.employee_id=:employee":" and pt.company_id in (:companies)")
          +(range==null?"":" and r.captured_at>=:from and r.captured_at<:to")
          +" order by r.captured_at desc limit "+(range==null?500:2000)).setParameter("tenant",tenant.instanceCountryId());
        if(operator) logbookQuery.setParameter("employee",operatorEmployee); else logbookQuery.setParameter("companies",visibleCompanies);
        if(range!=null) logbookQuery.setParameter("from",range.start()).setParameter("to",range.end());
        @SuppressWarnings("unchecked") List<Object[]> rows=logbookQuery.getResultList();
        Set<UUID> accreditations=new HashSet<>(); for(Object[] row:rows){accreditations.add(UUID.fromString(row[22].toString()));accreditations.add(UUID.fromString(row[27].toString()));}
        return LogbookRecordViews.toItems(mapper,rows,LogbookRecordViews.labels(em,mapper,tenant.instanceCountryId(),accreditations));
    }
    @POST @Path("/patrol-executions") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public ObjectNode submitPatrol(JsonNode event) {
        UUID assignmentId=uuid(event,"assignmentId"), executionId=uuid(event,"executionId"), patrolId=uuid(event,"patrolId");
        UUID employee=ctx.author(employee(),assignmentId,"PATROL_EXECUTION",executionId+"/"+event.path("action").asText("").trim().toUpperCase(Locale.ROOT));
        AssignmentContext c=assignment(assignmentId,employee); lock(assignmentId);
        shiftSync.ensureOpen(tenant.instanceCountryId(),assignmentId);
        String action=event.path("action").asText("").trim().toUpperCase(Locale.ROOT);
        List<?> old=em.createNativeQuery("select id,started_at,finished_at,result,assignment_id,employee_id from patrol_execution where id=:id and instance_country_id=:tenant")
            .setParameter("id",executionId).setParameter("tenant",tenant.instanceCountryId()).getResultList();
        // El FINISH de una ejecución ya iniciada se valida con la versión del protocolo con que se inició: si el protocolo
        // se volvió a publicar durante la patrulla, la versión anterior ya no está activa y la app puede enviar el patrolId
        // de cualquiera de las dos versiones (mismo código y serie).
        Object[] execution="FINISH".equals(action)&&!old.isEmpty()?executionDefinition(executionId):null;
        Object[] patrolRules;
        UUID definitionId, planId;
        if(execution!=null) {
            definitionId=(UUID)execution[0]; planId=(UUID)execution[1];
            if(!definitionId.equals(patrolId)&&!samePatrolSeries(patrolId,definitionId)) throw new BadRequestException("La ejecución no corresponde a la patrulla indicada");
            patrolRules=new Object[]{execution[0],execution[2],execution[3],execution[4],execution[5],execution[6]};
        } else {
            List<?> allowed=em.createNativeQuery("""
              select d.id,d.structure_type,d.schedule_type,d.sequence_type,d.window_start,d.window_end from patrol_definition d join patrol_protocol p on p.id=d.protocol_id and p.instance_country_id=d.instance_country_id
              join patrol_protocol_post_scope s on s.protocol_id=p.id and s.instance_country_id=p.instance_country_id
              where d.id=:patrol and d.instance_country_id=:tenant and d.status='ACTIVO' and p.status='ACTIVO' and s.post_id=:post
              """).setParameter("patrol",patrolId).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).getResultList();
            if(allowed.isEmpty()) throw new BadRequestException("Patrulla no activa para el puesto asignado");
            patrolRules=(Object[])allowed.get(0);
            definitionId=patrolId;
            List<?> plans=em.createNativeQuery("select id from patrol_plan where instance_country_id=:tenant and patrol_definition_id=:patrol and post_id=:post and active=true limit 1")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("patrol",patrolId).setParameter("post",c.post.id).getResultList();
            if(plans.isEmpty()) {
                planId=UUID.randomUUID();
                em.createNativeQuery("insert into patrol_plan(id,instance_country_id,patrol_definition_id,post_id,schedule_type,schedule_json,active,created_at,updated_at) select :id,:tenant,id,:post,schedule_type,'{\"source\":\"SGI_OPR_UAT\"}',true,current_timestamp,current_timestamp from patrol_definition where id=:patrol")
                    .setParameter("id",planId).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",c.post.id).setParameter("patrol",patrolId).executeUpdate();
            } else planId=UUID.fromString(plans.get(0).toString());
        }
        if(!withinAssignmentWindow(c,patrolRules[2],patrolRules[4],patrolRules[5]))
            throw new BadRequestException("La patrulla no corresponde al horario de la asignación");
        boolean fieldCheckpointsAllowed="OPEN".equals(patrolRules[1]);
        if("START".equals(action)) {
            if(!old.isEmpty()) return executionState((Object[])old.get(0));
            if("PROGRAMMED".equals(patrolRules[2])) {
                List<?> completed=completedScheduledPatrol(assignmentId,employee,patrolId,c.post.id);
                if(!completed.isEmpty()) return executionState((Object[])completed.get(0));
                if(hasActiveScheduledPatrol(assignmentId,employee,patrolId,c.post.id,true))
                    throw new ClientErrorException("Ya existe una patrulla en curso de otra versión del protocolo",409);
            }
            List<?> active=em.createNativeQuery("""
              select pe.id,pe.started_at,pe.finished_at,pe.result from patrol_execution pe
              join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
              where pe.instance_country_id=:tenant and pe.employee_id=:employee and pe.assignment_id=:assignment and pp.patrol_definition_id=:patrol
                and pp.post_id=:post and pe.finished_at is null order by pe.started_at desc limit 1
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employee).setParameter("assignment",assignmentId)
                .setParameter("patrol",patrolId).setParameter("post",c.post.id).getResultList();
            if(!active.isEmpty()) return executionState((Object[])active.get(0));
            Instant started=parsePatrolExecutedAt(event);
            requirePatrolActionWithinWindow(c,patrolRules,started,false);
            if(fieldCheckpointsAllowed && (started.isBefore(c.shift.startsAt) || started.isAfter(c.shift.endsAt))) throw new BadRequestException("La patrulla no programada solo puede iniciarse dentro del turno asignado");
            if(!fieldCheckpointsAllowed && (started.isBefore(c.shift.startsAt.minusSeconds(43200)) || started.isAfter(c.shift.endsAt.plusSeconds(43200)))) throw new BadRequestException("Inicio de patrulla fuera de la ventana UAT del turno");
            em.createNativeQuery("insert into patrol_execution(id,instance_country_id,patrol_plan_id,assignment_id,employee_id,started_at,finished_at,result,created_at,updated_at) values(:id,:tenant,:plan,:assignment,:employee,:started,null,null,current_timestamp,current_timestamp)")
                .setParameter("id",executionId).setParameter("tenant",tenant.instanceCountryId()).setParameter("plan",planId).setParameter("assignment",assignmentId).setParameter("employee",employee).setParameter("started",started).executeUpdate();
            return mapper.createObjectNode().put("executionId",executionId.toString()).put("status","IN_PROGRESS").put("startedAt",started.toString()).put("completedCheckpoints",0);
        }
        boolean finishing="FINISH".equals(action);
        if(!finishing && !old.isEmpty()) return executionState((Object[])old.get(0));
        // El formato anterior registra la ronda completa en una sola solicitud.
        // Debe respetar el mismo límite que el flujo START/FINISH.
        if(!finishing && "PROGRAMMED".equals(patrolRules[2])) {
            List<?> completed=completedScheduledPatrol(assignmentId,employee,patrolId,c.post.id);
            if(!completed.isEmpty()) return executionState((Object[])completed.get(0));
            if(hasActiveScheduledPatrol(assignmentId,employee,patrolId,c.post.id,false))
                throw new ClientErrorException("Ya existe una patrulla en curso para esta asignación",409);
        }
        if(finishing && old.isEmpty()) throw new NotFoundException("La ejecución de patrulla no fue iniciada");
        if(finishing) {
            Object[] current=(Object[])old.get(0);
            if(!assignmentId.toString().equals(String.valueOf(current[4])) || !employee.toString().equals(String.valueOf(current[5]))) throw new ForbiddenException();
            // Reintento de la cola sin conexión: la patrulla ya quedó finalizada, se devuelve su estado en vez de un error.
            if(current[2]!=null) return executionState(current);
        }
        Instant started=finishing?Instant.parse(((Object[])old.get(0))[1].toString()):time(event,"startedAt"), finished=finishing?parsePatrolExecutedAt(event):Instant.now();
        if(!finishing) finished=time(event,"finishedAt");
        if(!finishing) requirePatrolActionWithinWindow(c,patrolRules,started,false);
        requirePatrolActionWithinWindow(c,patrolRules,finished,true);
        if(finished.isBefore(started)) throw new BadRequestException("Fechas de patrulla inválidas");
        if(fieldCheckpointsAllowed && (started.isBefore(c.shift.startsAt) || finished.isAfter(c.shift.endsAt))) throw new BadRequestException("La patrulla no programada debe ejecutarse dentro del turno asignado");
        if(!fieldCheckpointsAllowed && (started.isBefore(c.shift.startsAt.minusSeconds(43200)) || finished.isAfter(c.shift.endsAt.plusSeconds(43200)))) throw new BadRequestException("Fechas de patrulla fuera de la ventana UAT del turno");
        JsonNode results=event.path("checkpointResults"); if(!results.isArray()) throw new BadRequestException("Resultados de hitos obligatorios");
        Set<UUID> seen=new HashSet<>(); Map<UUID,String> codeByCheckpoint=new HashMap<>(); Map<String,Boolean> fulfilledByCode=new HashMap<>();
        for(JsonNode item:results) {
            UUID checkpointId=uuid(item,"checkpointId"); if(!seen.add(checkpointId)) throw new BadRequestException("Hito duplicado");
            // Hitos de la patrulla o de otra versión del mismo protocolo (misma patrulla y serie): una patrulla iniciada
            // antes de volver a publicar el protocolo puede traer Hitos de ambas versiones.
            List<?> valid=em.createNativeQuery("""
              select c.code from patrol_checkpoint c
              join patrol_definition d on d.id=c.patrol_definition_id and d.instance_country_id=c.instance_country_id
              join patrol_protocol p on p.id=d.protocol_id and p.instance_country_id=d.instance_country_id
              join patrol_definition base on base.id=:patrol and base.instance_country_id=c.instance_country_id
              join patrol_protocol bp on bp.id=base.protocol_id and bp.instance_country_id=base.instance_country_id
              where c.id=:id and c.instance_country_id=:tenant and (d.id=base.id or (d.code=base.code and p.series_id=bp.series_id))
              """).setParameter("id",checkpointId).setParameter("tenant",tenant.instanceCountryId()).setParameter("patrol",definitionId).getResultList();
            if(valid.isEmpty()) throw new BadRequestException("Hito no pertenece a la patrulla");
            String code=String.valueOf(valid.get(0)); codeByCheckpoint.put(checkpointId,code);
            String result=text(item,"result"); if(!Set.of("CUMPLIDO","NO_CUMPLIDO").contains(result)) throw new BadRequestException("Resultado de hito inválido");
            fulfilledByCode.merge(code,"CUMPLIDO".equals(result),Boolean::logicalAnd);
        }
        // Hitos cuya foto ya llegó a Comando (task_execution) y que el FINISH no trae como cumplidos: la app perdió su avance.
        List<Object[]> recovered=finishing?recoveredCheckpoints(executionId,definitionId,fulfilledByCode):List.of();
        Set<String> recoveredCodes=new HashSet<>();
        for(Object[] row:recovered) { recoveredCodes.add(row[2].toString()); fulfilledByCode.put(row[2].toString(),true); }
        Number required=(Number)em.createNativeQuery("select count(*) from patrol_checkpoint where instance_country_id=:tenant and patrol_definition_id=:patrol")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("patrol",definitionId).getSingleResult();
        boolean complete=required.intValue()==fulfilledByCode.size() && !fulfilledByCode.containsValue(false);
        JsonNode suppliedFieldCheckpoints=event.get("fieldCheckpoints");
        JsonNode fieldCheckpoints=suppliedFieldCheckpoints==null?mapper.createArrayNode():suppliedFieldCheckpoints;
        if(!fieldCheckpoints.isArray()) throw new BadRequestException("Listado de hitos de campo inválido");
        if(!fieldCheckpointsAllowed && !fieldCheckpoints.isEmpty()) throw new BadRequestException("Esta patrulla no permite hitos creados en campo");
        if(fieldCheckpointsAllowed && fieldCheckpoints.isEmpty()) throw new BadRequestException("Registra al menos un hito de campo antes de finalizar la patrulla");
        if(fieldCheckpoints.size()>30) throw new BadRequestException("Máximo 30 hitos de campo por patrulla");
        for(JsonNode item:fieldCheckpoints) {
            String description=text(item,"description").trim(),observation=text(item,"observation").trim(),photo=text(item,"photoBase64").trim();
            if(description.length()>500 || observation.length()>2000) throw new BadRequestException("Descripción u observación de hito demasiado extensa");
            byte[] jpeg;
            try { jpeg=Base64.getDecoder().decode(photo); } catch(IllegalArgumentException e) { throw new BadRequestException("Fotografía de hito inválida"); }
            if(jpeg.length<4 || jpeg.length>1_500_000 || (jpeg[0]&0xff)!=0xff || (jpeg[1]&0xff)!=0xd8) throw new BadRequestException("La evidencia debe ser una fotografía JPEG de máximo 1.5 MB");
            JsonNode coordinates=item.path("coordinates");
            if(!coordinates.isMissingNode() && !coordinates.isNull()) {
                if(!coordinates.path("latitude").isNumber() || !coordinates.path("longitude").isNumber()) throw new BadRequestException("Coordenadas de hito incompletas");
                double latitude=coordinates.path("latitude").asDouble(),longitude=coordinates.path("longitude").asDouble();
                if(latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) throw new BadRequestException("Coordenadas de hito inválidas");
            }
        }
        String finalResult=complete?"COMPLETA":"INCOMPLETA";
        if(finishing) {
            // Sin filtrar por plan: la ejecución conserva el plan de la versión con que se inició.
            int updated=em.createNativeQuery("update patrol_execution set finished_at=:finished,result=:result,updated_at=current_timestamp where id=:id and instance_country_id=:tenant and assignment_id=:assignment and employee_id=:employee and finished_at is null")
                .setParameter("finished",finished).setParameter("result",finalResult).setParameter("id",executionId).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId).setParameter("employee",employee).executeUpdate();
            if(updated!=1) throw new ClientErrorException("La patrulla ya fue finalizada o no corresponde al contexto activo",409);
        } else em.createNativeQuery("insert into patrol_execution(id,instance_country_id,patrol_plan_id,assignment_id,employee_id,started_at,finished_at,result,created_at,updated_at) values(:id,:tenant,:plan,:assignment,:employee,:started,:finished,:result,current_timestamp,current_timestamp)")
            .setParameter("id",executionId).setParameter("tenant",tenant.instanceCountryId()).setParameter("plan",planId).setParameter("assignment",assignmentId).setParameter("employee",employee).setParameter("started",started).setParameter("finished",finished).setParameter("result",finalResult).executeUpdate();
        for(JsonNode item:results) {
            // Un NO_CUMPLIDO cuyo Hito sí tiene foto en Comando se reemplaza por la fila recuperada (CUMPLIDO).
            if(!"CUMPLIDO".equals(text(item,"result")) && recoveredCodes.contains(codeByCheckpoint.get(uuid(item,"checkpointId")))) continue;
            em.createNativeQuery("insert into patrol_checkpoint_execution(id,instance_country_id,patrol_execution_id,checkpoint_id,result,validated_at,evidence_json,created_at) values(:id,:tenant,:execution,:checkpoint,:result,:validated,:evidence,current_timestamp)")
                .setParameter("id",UUID.randomUUID()).setParameter("tenant",tenant.instanceCountryId()).setParameter("execution",executionId).setParameter("checkpoint",uuid(item,"checkpointId"))
                .setParameter("result",text(item,"result")).setParameter("validated",time(item,"validatedAt")).setParameter("evidence",item.path("evidence").toString()).executeUpdate();
        }
        for(Object[] row:recovered) {
            ObjectNode evidence=mapper.createObjectNode().put("captured",true).put("origin","TASK_EXECUTION").put("taskExecutionId",row[0].toString());
            if(row[7]!=null) evidence.put("comment",row[7].toString());
            if(row[4]!=null && row[5]!=null) {
                ObjectNode coordinates=evidence.putObject("coordinates").put("latitude",((Number)row[4]).doubleValue()).put("longitude",((Number)row[5]).doubleValue());
                if(row[6]!=null) coordinates.put("accuracyM",((Number)row[6]).doubleValue());
            }
            em.createNativeQuery("insert into patrol_checkpoint_execution(id,instance_country_id,patrol_execution_id,checkpoint_id,result,validated_at,evidence_json,created_at) values(:id,:tenant,:execution,:checkpoint,'CUMPLIDO',:validated,:evidence,current_timestamp)")
                .setParameter("id",UUID.randomUUID()).setParameter("tenant",tenant.instanceCountryId()).setParameter("execution",executionId).setParameter("checkpoint",UUID.fromString(row[1].toString()))
                .setParameter("validated",row[3]).setParameter("evidence",evidence.toString()).executeUpdate();
        }
        for(JsonNode item:fieldCheckpoints) {
            Instant capturedAt=item.hasNonNull("capturedAt")?time(item,"capturedAt"):finished;
            ObjectNode evidence=mapper.createObjectNode().put("originMode","FIELD_CREATED").put("observation",text(item,"observation").trim()).put("photoBase64",text(item,"photoBase64").trim());
            if(item.has("coordinates")) evidence.set("coordinates",item.path("coordinates"));
            em.createNativeQuery("insert into patrol_checkpoint_execution(id,instance_country_id,patrol_execution_id,checkpoint_id,dynamic_name,result,validated_at,evidence_json,created_at) values(:id,:tenant,:execution,null,:name,'CUMPLIDO',:validated,:evidence,current_timestamp)")
                .setParameter("id",UUID.randomUUID()).setParameter("tenant",tenant.instanceCountryId()).setParameter("execution",executionId).setParameter("name",text(item,"description").trim()).setParameter("validated",capturedAt).setParameter("evidence",evidence.toString()).executeUpdate();
            JsonNode coordinates=item.path("coordinates");
            if(coordinates.isObject()) em.createNativeQuery("insert into patrol_gps_sample(instance_country_id,patrol_execution_id,captured_at,latitude,longitude,accuracy_m) values(:tenant,:execution,:captured,:latitude,:longitude,:accuracy)")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("execution",executionId).setParameter("captured",capturedAt).setParameter("latitude",coordinates.path("latitude").asDouble()).setParameter("longitude",coordinates.path("longitude").asDouble()).setParameter("accuracy",coordinates.has("accuracyMeters")?coordinates.path("accuracyMeters").asDouble():null).executeUpdate();
        }
        patrolDistance.complete(tenant.instanceCountryId(),executionId,event.get("gpsSamples"),started,finished);
        ObjectNode response=mapper.createObjectNode().put("executionId",executionId.toString()).put("status","RECEIVED").put("result",finalResult);
        response.put("persistedCheckpointCount",seen.size()).put("persistedFieldCheckpointCount",fieldCheckpoints.size()).put("recoveredCheckpointCount",recovered.size());
        if(!recovered.isEmpty()) org.jboss.logging.Logger.getLogger(OperatorResource.class).infof("Patrulla %s: %d hito(s) recuperados de task_execution al finalizar", executionId, recovered.size());
        return response;
    }

    /**
     * Hitos de la ejecución registrados con su foto (task_execution) que el FINISH no trae como cumplidos: la app los
     * confirmó pero perdió su avance (otro equipo, reinstalación). Uno por código de Hito, el primero que se registró.
     * Columnas: task_execution.id, checkpoint_id, código, executed_at, latitud, longitud, precisión, observación.
     */
    @SuppressWarnings("unchecked")
    private List<Object[]> recoveredCheckpoints(UUID executionId, UUID definitionId, Map<String,Boolean> fulfilledByCode) {
        List<Object[]> rows=em.createNativeQuery("""
          select te.id,te.target_id,c.code,te.executed_at,te.latitude,te.longitude,te.accuracy_m,te.observation
          from task_execution te
          join patrol_checkpoint c on c.id=te.target_id and c.instance_country_id=te.instance_country_id
          join patrol_definition d on d.id=c.patrol_definition_id and d.instance_country_id=c.instance_country_id
          join patrol_protocol p on p.id=d.protocol_id and p.instance_country_id=d.instance_country_id
          join patrol_definition base on base.id=:patrol and base.instance_country_id=c.instance_country_id
          join patrol_protocol bp on bp.id=base.protocol_id and bp.instance_country_id=base.instance_country_id
          where te.instance_country_id=:tenant and te.patrol_execution_id=:execution
            and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED'
            and (d.id=base.id or (d.code=base.code and p.series_id=bp.series_id))
          order by te.executed_at,te.capture_no,te.id
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("execution",executionId).setParameter("patrol",definitionId).getResultList();
        Set<String> taken=new HashSet<>();
        List<Object[]> recovered=new ArrayList<>();
        for(Object[] row:rows) {
            String code=row[2].toString();
            if(Boolean.TRUE.equals(fulfilledByCode.get(code)) || !taken.add(code)) continue;
            recovered.add(row);
        }
        return recovered;
    }
    /** Hora real del START o FINISH en el teléfono. Sin executedAt (versiones anteriores de la app) se usa la hora de recepción. */
    private Instant parsePatrolExecutedAt(JsonNode event) {
        String value=event.path("executedAt").asText("").trim();
        if(value.isEmpty()) return Instant.now();
        Instant executedAt;
        try { executedAt=Instant.parse(value); } catch(DateTimeException e) { throw new BadRequestException("La fecha de ejecución de la patrulla es inválida"); }
        if(executedAt.isAfter(Instant.now().plusSeconds(300))) throw new BadRequestException("La fecha de ejecución de la patrulla está en el futuro");
        return executedAt;
    }
    private ObjectNode executionState(Object[] row) {
        ObjectNode state=mapper.createObjectNode().put("executionId",row[0].toString()).put("startedAt",row[1].toString());
        if(row[2]==null) return state.put("status","IN_PROGRESS");
        return state.put("status","COMPLETED").put("finishedAt",row[2].toString()).put("result",row[3]==null?"INCOMPLETA":row[3].toString());
    }
    @POST @Path("/consignment-compliances") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public ObjectNode submitConsignmentCompliance(JsonNode event) {
        UUID assignmentId=uuid(event,"assignmentId"), executionId=uuid(event,"executionId"), consignmentId=uuid(event,"consignmentId");
        UUID employee=ctx.author(employee(),assignmentId,"CONSIGNMENT_COMPLIANCE",executionId);
        AssignmentContext c=assignment(assignmentId,employee); lock(assignmentId);
        String username=ctx.username();
        String result=text(event,"result").trim().toUpperCase(Locale.ROOT);
        if(!Set.of("CUMPLIDA","NO_CUMPLIDA","CON_NOVEDAD","NO_APLICA").contains(result)) throw new BadRequestException("Resultado de Consigna inválido");
        String comment=event.path("comment").asText("").trim();
        if(comment.length()>2000) throw new BadRequestException("La observación supera 2000 caracteres");
        int photoCount=event.path("photoCount").asInt(0);
        if(photoCount<0 || photoCount>5) throw new BadRequestException("Cantidad de fotografías inválida");
        Instant executedAt=parseConsignmentExecutedAt(event);
        String payloadHash=hash(canonical(event).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        List<?> existing=em.createNativeQuery("select assignment_id,employee_id,consignment_id,payload_hash,result,confirmed_at from consignment_compliance where id=:id and instance_country_id=:tenant")
            .setParameter("id",executionId).setParameter("tenant",tenant.instanceCountryId()).getResultList();
        if(!existing.isEmpty()) {
            Object[] old=(Object[])existing.get(0);
            if(!assignmentId.toString().equals(old[0].toString()) || !employee.toString().equals(old[1].toString()) || !consignmentId.toString().equals(old[2].toString())) throw new ForbiddenException();
            if(!payloadHash.equals(old[3].toString())) throw new ClientErrorException("Identificador reutilizado con contenido diferente",409);
            return mapper.createObjectNode().put("executionId",executionId.toString()).put("status","RECEIVED").put("result",old[4].toString()).put("confirmedAt",old[5].toString());
        }
        @SuppressWarnings("unchecked") List<Object[]> allowed=em.createNativeQuery("""
          select c.protocol_id,c.evidence_required,c.gps_required,c.observation_required,
                 c.application_type,c.application_days_json,c.application_time_from,c.application_time_to
          from consignment c join consignment_protocol p on p.id=c.protocol_id and p.instance_country_id=c.instance_country_id
          where c.id=:consignment and c.instance_country_id=:tenant and c.point_id=:point and c.status='VIGENTE' and p.status='ACTIVO'
            and (c.validity_from is null or c.validity_from<=:executed)
            and (c.validity_until is null or c.validity_until>=:executed)
            and (c.scope_type='POINT' or c.post_id=:post or exists
              (select 1 from consignment_post_scope x where x.consignment_id=c.id and x.post_id=:post and x.instance_country_id=c.instance_country_id))
          """).setParameter("consignment",consignmentId).setParameter("tenant",tenant.instanceCountryId()).setParameter("point",c.point.id).setParameter("post",c.post.id).setParameter("executed",executedAt).getResultList();
        if(allowed.isEmpty()) throw new BadRequestException("La Consigna no está vigente o no aplica al puesto asignado");
        Object[] rules=allowed.get(0);
        if(!consignmentAppliesAt(rules,executedAt)) throw new BadRequestException("La Consigna estaba fuera de sus días u horario de aplicación");
        if("CUMPLIDA".equals(result) && Boolean.TRUE.equals(rules[1]) && photoCount==0) throw new BadRequestException("La Consigna requiere evidencia fotográfica");
        if("CUMPLIDA".equals(result) && Boolean.TRUE.equals(rules[2])) validateConsignmentCoordinates(event.path("coordinates"));
        if("CUMPLIDA".equals(result) && Boolean.TRUE.equals(rules[3]) && comment.isBlank()) throw new BadRequestException("La Consigna requiere una observación");
        List<?> alreadyConfirmed=em.createNativeQuery("select id,result,confirmed_at from consignment_compliance where instance_country_id=:tenant and assignment_id=:assignment and consignment_id=:consignment")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId).setParameter("consignment",consignmentId).getResultList();
        if(!alreadyConfirmed.isEmpty()) {
            Object[] old=(Object[])alreadyConfirmed.get(0);
            return mapper.createObjectNode().put("executionId",old[0].toString()).put("status","RECEIVED").put("result",old[1].toString()).put("confirmedAt",old[2].toString());
        }
        shiftSync.ensureOpen(tenant.instanceCountryId(),assignmentId);
        if(executedAt.isBefore(c.shift.startsAt) || !executedAt.isBefore(c.shift.endsAt) || executedAt.isAfter(Instant.now().plusSeconds(300)))
            throw new BadRequestException("La ejecución de la consigna debe corresponder al turno");
        Instant confirmedAt=Instant.now();
        em.createNativeQuery("insert into consignment_compliance(id,instance_country_id,protocol_id,consignment_id,assignment_id,employee_id,username,result,comment,photo_count,gps_required,payload_hash,payload_json,confirmed_at,created_at,executed_at) values(:id,:tenant,:protocol,:consignment,:assignment,:employee,:username,:result,:comment,:photos,:gps,:hash,:payload,:confirmed,current_timestamp,:executed)")
            .setParameter("id",executionId).setParameter("tenant",tenant.instanceCountryId()).setParameter("protocol",UUID.fromString(rules[0].toString()))
            .setParameter("consignment",consignmentId).setParameter("assignment",assignmentId).setParameter("employee",employee).setParameter("username",username)
            .setParameter("result",result).setParameter("comment",comment).setParameter("photos",photoCount).setParameter("gps",Boolean.TRUE.equals(rules[2]))
            .setParameter("hash",payloadHash).setParameter("payload",event.toString()).setParameter("confirmed",confirmedAt).setParameter("executed",executedAt).executeUpdate();
        return mapper.createObjectNode().put("executionId",executionId.toString()).put("status","RECEIVED").put("result",result).put("confirmedAt",confirmedAt.toString());
    }
    private Instant parseConsignmentExecutedAt(JsonNode event) {
        String value=event.path("executedAt").asText("").trim();
        if(value.isEmpty()) return Instant.now(); // compatibilidad con eventos de la versión anterior
        try { return Instant.parse(value); } catch(DateTimeException e) { throw new BadRequestException("La fecha de ejecución de la Consigna es inválida"); }
    }
    private boolean consignmentAppliesAt(Object[] rules,Instant executedAt) {
        if(!"CALENDAR".equals(rules[4].toString())) return true;
        if(rules[5]==null||rules[6]==null||rules[7]==null) return false;
        Set<String> days=calendarDays(rules[5].toString());
        LocalTime from=LocalTime.parse(rules[6].toString()),to=LocalTime.parse(rules[7].toString());
        CoreInstanceCountrySnapshot country=CoreInstanceCountrySnapshot.find("instanceCountryId=?1",tenant.instanceCountryId()).firstResult();
        ZoneId zone=OPERATING_ZONE;
        if(country!=null&&country.timezone!=null&&!country.timezone.isBlank()) try { zone=ZoneId.of(country.timezone); } catch(DateTimeException ignored) {}
        ZonedDateTime now=executedAt.atZone(zone); LocalTime time=now.toLocalTime();
        if(!from.isAfter(to)) return days.contains(dayCode(now.toLocalDate()))&&!time.isBefore(from)&&time.isBefore(to);
        return (days.contains(dayCode(now.toLocalDate()))&&!time.isBefore(from)) ||
            (days.contains(dayCode(now.toLocalDate().minusDays(1)))&&time.isBefore(to));
    }
    private void validateConsignmentCoordinates(JsonNode coordinates) {
        if(!coordinates.isObject()||!coordinates.has("latitude")||!coordinates.has("longitude")||!coordinates.has("accuracyM"))
            throw new BadRequestException("La Consigna requiere una ubicación GPS válida");
        double latitude=coordinates.path("latitude").asDouble(Double.NaN),longitude=coordinates.path("longitude").asDouble(Double.NaN),accuracy=coordinates.path("accuracyM").asDouble(Double.NaN);
        if(!Double.isFinite(latitude)||latitude < -90||latitude > 90||!Double.isFinite(longitude)||longitude < -180||longitude > 180||!Double.isFinite(accuracy)||accuracy < 0||accuracy > 500)
            throw new BadRequestException("Las coordenadas GPS de la Consigna son inválidas");
    }
    @GET @Path("/patrol-executions/current")
    public ObjectNode currentPatrol(@QueryParam("assignmentId") UUID assignmentId,@QueryParam("patrolId") UUID patrolId) {
        UUID employee=employee(); AssignmentContext c=assignment(assignmentId,employee);
        if(patrolId==null) throw new BadRequestException("patrolId obligatorio");
        List<?> completed=completedScheduledPatrol(assignmentId,employee,patrolId,c.post.id);
        if(!completed.isEmpty()) {
            Object[] row=(Object[])completed.get(0);
            return executionState(row).put("completedCheckpoints",((Number)row[4]).intValue());
        }
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
          select pe.id,pe.started_at,pe.finished_at,pe.result,
                 (select count(*) from (
                    select pce.checkpoint_id from patrol_checkpoint_execution pce
                    where pce.instance_country_id=pe.instance_country_id and pce.patrol_execution_id=pe.id
                    union
                    select te.target_id from task_execution te
                    where te.instance_country_id=pe.instance_country_id and te.patrol_execution_id=pe.id
                      and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED'
                 ) recorded)
          from patrol_execution pe join patrol_plan pp on pp.id=pe.patrol_plan_id and pp.instance_country_id=pe.instance_country_id
          where pe.instance_country_id=:tenant and pe.assignment_id=:assignment and pe.employee_id=:employee and pp.patrol_definition_id=:patrol and pp.post_id=:post
          order by pe.started_at desc limit 1
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId).setParameter("employee",employee).setParameter("patrol",patrolId)
            .setParameter("post",c.post.id).getResultList();
        // Sin ejecución de esta versión: la que sigue en curso de otra versión del protocolo (se volvió a publicar
        // durante la patrulla). START la rechaza con 409, así que la app debe verla para continuarla y finalizarla.
        if(rows.isEmpty()) rows=activeOtherVersionPatrol(assignmentId,employee,patrolId,c.post.id);
        if(rows.isEmpty()) return mapper.createObjectNode().put("status","NOT_STARTED").put("completedCheckpoints",0);
        Object[] row=rows.get(0); return executionState(row).put("completedCheckpoints",((Number)row[4]).intValue());
    }

    /** Ejecución en curso de la misma patrulla programada (mismo código y serie) en otra versión del protocolo. */
    @SuppressWarnings("unchecked")
    private List<Object[]> activeOtherVersionPatrol(UUID assignmentId, UUID employee, UUID patrolId, UUID postId) {
        return em.createNativeQuery("""
          select pe.id,pe.started_at,pe.finished_at,pe.result,
                 (select count(*) from (
                    select pce.checkpoint_id from patrol_checkpoint_execution pce
                    where pce.instance_country_id=pe.instance_country_id and pce.patrol_execution_id=pe.id
                    union
                    select te.target_id from task_execution te
                    where te.instance_country_id=pe.instance_country_id and te.patrol_execution_id=pe.id
                      and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED'
                 ) recorded)
          from patrol_execution pe
          left join patrol_plan plan on plan.id=pe.patrol_plan_id and plan.instance_country_id=pe.instance_country_id
          join patrol_definition previous on previous.id=coalesce(pe.patrol_definition_id,plan.patrol_definition_id) and previous.instance_country_id=pe.instance_country_id
          join patrol_protocol previous_protocol on previous_protocol.id=previous.protocol_id and previous_protocol.instance_country_id=previous.instance_country_id
          join patrol_definition requested on requested.id=:patrol and requested.instance_country_id=pe.instance_country_id
          join patrol_protocol requested_protocol on requested_protocol.id=requested.protocol_id and requested_protocol.instance_country_id=requested.instance_country_id
          where pe.instance_country_id=:tenant and pe.assignment_id=:assignment and pe.employee_id=:employee
            and requested.schedule_type='PROGRAMMED' and previous.code=requested.code and previous.id<>requested.id
            and previous_protocol.series_id=requested_protocol.series_id
            and (plan.post_id=:post or plan.id is null) and pe.finished_at is null
          order by pe.started_at desc limit 1
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId)
            .setParameter("employee",employee).setParameter("patrol",patrolId).setParameter("post",postId).getResultList();
    }

    /** Definición, plan y reglas con que se inició la ejecución: id, plan, estructura, horario, secuencia, inicio y fin de ventana. */
    private Object[] executionDefinition(UUID executionId) {
        List<?> rows=em.createNativeQuery("""
          select d.id,pe.patrol_plan_id,d.structure_type,d.schedule_type,d.sequence_type,d.window_start,d.window_end
          from patrol_execution pe
          left join patrol_plan plan on plan.id=pe.patrol_plan_id and plan.instance_country_id=pe.instance_country_id
          join patrol_definition d on d.id=coalesce(pe.patrol_definition_id,plan.patrol_definition_id) and d.instance_country_id=pe.instance_country_id
          where pe.id=:id and pe.instance_country_id=:tenant
          """).setParameter("id",executionId).setParameter("tenant",tenant.instanceCountryId()).getResultList();
        return rows.isEmpty()?null:(Object[])rows.get(0);
    }

    /** Misma patrulla en otra versión del protocolo: mismo código de patrulla y misma serie de protocolo. */
    private boolean samePatrolSeries(UUID patrolId, UUID otherPatrolId) {
        return !em.createNativeQuery("""
          select 1 from patrol_definition a join patrol_protocol ap on ap.id=a.protocol_id and ap.instance_country_id=a.instance_country_id
          join patrol_definition b on b.id=:other and b.instance_country_id=a.instance_country_id
          join patrol_protocol bp on bp.id=b.protocol_id and bp.instance_country_id=b.instance_country_id
          where a.id=:patrol and a.instance_country_id=:tenant and a.code=b.code and ap.series_id=bp.series_id
          """).setParameter("patrol",patrolId).setParameter("other",otherPatrolId).setParameter("tenant",tenant.instanceCountryId()).getResultList().isEmpty();
    }

    /** Una versión nueva conserva el código y la serie del protocolo; una patrulla duplicada tiene otro código. */
    private List<?> completedScheduledPatrol(UUID assignmentId, UUID employee, UUID patrolId, UUID postId) {
        return em.createNativeQuery("""
          select pe.id,pe.started_at,pe.finished_at,pe.result,
                 (select count(*) from (
                    select pce.checkpoint_id from patrol_checkpoint_execution pce
                    where pce.instance_country_id=pe.instance_country_id and pce.patrol_execution_id=pe.id
                    union
                    select te.target_id from task_execution te
                    where te.instance_country_id=pe.instance_country_id and te.patrol_execution_id=pe.id
                      and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED'
                 ) recorded)
          from patrol_execution pe
          left join patrol_plan plan on plan.id=pe.patrol_plan_id and plan.instance_country_id=pe.instance_country_id
          join patrol_definition previous on previous.id=coalesce(pe.patrol_definition_id,plan.patrol_definition_id) and previous.instance_country_id=pe.instance_country_id
          join patrol_protocol previous_protocol on previous_protocol.id=previous.protocol_id and previous_protocol.instance_country_id=previous.instance_country_id
          join patrol_definition requested on requested.id=:patrol and requested.instance_country_id=pe.instance_country_id
          join patrol_protocol requested_protocol on requested_protocol.id=requested.protocol_id and requested_protocol.instance_country_id=requested.instance_country_id
          where pe.instance_country_id=:tenant and pe.assignment_id=:assignment and pe.employee_id=:employee
            and requested.schedule_type='PROGRAMMED' and previous.code=requested.code
            and previous_protocol.series_id=requested_protocol.series_id
            and (plan.post_id=:post or plan.id is null)
            and pe.finished_at is not null
          order by pe.started_at desc limit 1
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId)
            .setParameter("employee",employee).setParameter("patrol",patrolId).setParameter("post",postId).getResultList();
    }

    private boolean hasActiveScheduledPatrol(UUID assignmentId, UUID employee, UUID patrolId, UUID postId, boolean otherVersionOnly) {
        return !em.createNativeQuery("""
          select pe.id from patrol_execution pe
          left join patrol_plan plan on plan.id=pe.patrol_plan_id and plan.instance_country_id=pe.instance_country_id
          join patrol_definition previous on previous.id=coalesce(pe.patrol_definition_id,plan.patrol_definition_id) and previous.instance_country_id=pe.instance_country_id
          join patrol_protocol previous_protocol on previous_protocol.id=previous.protocol_id and previous_protocol.instance_country_id=previous.instance_country_id
          join patrol_definition requested on requested.id=:patrol and requested.instance_country_id=pe.instance_country_id
          join patrol_protocol requested_protocol on requested_protocol.id=requested.protocol_id and requested_protocol.instance_country_id=requested.instance_country_id
          where pe.instance_country_id=:tenant and pe.assignment_id=:assignment and pe.employee_id=:employee
            and requested.schedule_type='PROGRAMMED' and previous.code=requested.code
            and (:otherVersionOnly=false or previous.id<>requested.id)
            and previous_protocol.series_id=requested_protocol.series_id
            and (plan.post_id=:post or plan.id is null) and pe.finished_at is null limit 1
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId)
            .setParameter("employee",employee).setParameter("patrol",patrolId).setParameter("post",postId)
            .setParameter("otherVersionOnly",otherVersionOnly).getResultList().isEmpty();
    }
    @GET @Path("/patrol-executions")
    public ArrayNode listPatrolExecutions() {
        actor();
        boolean operator=identity.hasRole("AGENTE_SEGURIDAD"); UUID employee=operator?employee():null;
        Set<UUID> visibleCompanies=operator?Set.of():scope.allowedCompanyIdsForCompanyRoles();
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
          select pe.id,d.code,d.name,pr.code,pr.name,pe.employee_id,pe.started_at,pe.finished_at,pe.result,
                 e.full_name,pt.client_name,pt.city,pt.name,po.name,c.code,c.name,pt.company_id,
                 (select count(*) from (
                    select pce.checkpoint_id from patrol_checkpoint_execution pce
                    where pce.instance_country_id=pe.instance_country_id and pce.patrol_execution_id=pe.id
                    union
                    select te.target_id from task_execution te
                    where te.instance_country_id=pe.instance_country_id and te.patrol_execution_id=pe.id
                      and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED'
                 ) recorded),
                 (select count(*) from patrol_checkpoint pc where pc.instance_country_id=pe.instance_country_id and pc.patrol_definition_id=d.id)
          from patrol_execution pe
          join patrol_plan pl on pl.id=pe.patrol_plan_id and pl.instance_country_id=pe.instance_country_id
          join patrol_definition d on d.id=pl.patrol_definition_id and d.instance_country_id=pe.instance_country_id
          join patrol_protocol pr on pr.id=d.protocol_id and pr.instance_country_id=pe.instance_country_id
          join post po on po.id=pl.post_id and po.instance_country_id=pe.instance_country_id
          join point pt on pt.id=po.point_id and pt.instance_country_id=pe.instance_country_id
          left join company c on c.id=pt.company_id and c.instance_country_id=pe.instance_country_id
          left join employee_operational_snapshot e on e.employee_id=pe.employee_id and e.instance_country_id=pe.instance_country_id
          where pe.instance_country_id=:tenant
          order by pe.started_at desc
          """).setParameter("tenant",tenant.instanceCountryId()).setMaxResults(200).getResultList();
        ArrayNode result=mapper.createArrayNode();
        for(Object[] row:rows) {
            if(operator && !employee.toString().equals(row[5].toString())) continue;
            UUID companyId=row[16]==null?null:UUID.fromString(row[16].toString());
            if(!operator && !visibleCompanies.contains(companyId)) continue;
            UUID executionId=UUID.fromString(row[0].toString());
            ObjectNode item=result.addObject().put("id",executionId.toString()).put("patrolCode",row[1].toString()).put("patrolName",row[2].toString())
                .put("protocolCode",row[3].toString()).put("protocolName",row[4].toString()).put("employeeId",row[5].toString())
                .put("startedAt",row[6].toString()).put("finishedAt",row[7]==null?"":row[7].toString()).put("result",row[8]==null?"EN_CURSO":row[8].toString())
                .put("submittedBy",row[9]==null?"Operador":row[9].toString()).put("clientName",row[10].toString()).put("city",row[11].toString())
                .put("pointName",row[12].toString()).put("postName",row[13].toString()).put("companyCode",row[14]==null?"":row[14].toString())
                .put("companyName",row[15]==null?"—":row[15].toString()).put("completedCheckpoints",((Number)row[17]).intValue()).put("totalCheckpoints",((Number)row[18]).intValue());
            ArrayNode events=item.putArray("checkpointEvents");
            @SuppressWarnings("unchecked") List<Object[]> checkpoints=em.createNativeQuery("""
              select pc.name,events.result,events.executed_at
              from (
                select pce.checkpoint_id,pce.result,pce.validated_at as executed_at
                from patrol_checkpoint_execution pce
                where pce.instance_country_id=:tenant and pce.patrol_execution_id=:execution
                union all
                select te.target_id,'RECEIVED',te.executed_at
                from task_execution te
                where te.instance_country_id=:tenant and te.patrol_execution_id=:execution
                  and te.target_type='PATROL_CHECKPOINT' and te.status='RECEIVED'
              ) events
              join patrol_checkpoint pc on pc.id=events.checkpoint_id and pc.instance_country_id=:tenant
              order by pc.sequence_no,events.executed_at
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("execution",executionId).getResultList();
            for(Object[] checkpoint:checkpoints) events.addObject().put("name",checkpoint[0].toString()).put("result",checkpoint[1].toString()).put("validatedAt",checkpoint[2].toString());
        }
        return result;
    }
    @GET @Path("/runtime")
    public ObjectNode runtime(@QueryParam("assignmentId") UUID assignmentId,@QueryParam("employeeId") UUID requestedEmployee) {
        UUID employee=employee();
        if(requestedEmployee!=null && !requestedEmployee.equals(employee)) throw new ForbiddenException("Empleado incorrecto");
        return runtimeOf(employee,assignmentId);
    }

    /** Igual que /runtime, sin autenticacion: el empleado sale del persona_id de DHO recibido (el que devuelve IDENT), no de app_user. */
    @GET @Path("/runtime/by-persona") @PermitAll
    public ObjectNode runtimeByPersona(@QueryParam("personaId") Long personaId,@QueryParam("assignmentId") UUID assignmentId) {
        if(personaId==null) throw new BadRequestException("personaId es obligatorio");
        return runtimeOf(employees.employeeOfPersona(personaId),assignmentId).put("personaId",personaId.toString());
    }

    private ObjectNode runtimeOf(UUID employee,UUID assignmentId) {
        ObjectNode response=mapper.createObjectNode().put("instanceCountryId",tenant.instanceCountryId().toString()).put("employeeId",employee.toString());
        Instant now=Instant.now();
        if(assignmentId!=null) {
            AssignmentContext selected=assignment(assignmentId,employee);
            if(!selected.coordination() && (!"ACTIVE".equalsIgnoreCase(selected.point.status)
                || !"ACTIVE".equalsIgnoreCase(selected.post.commercialStatus)))
                throw new ForbiddenException("El puesto o punto de esta asignación está inactivo");
            var candidate=new OperatorAssignmentWindow.Candidate<>(selected,selected.shift.startsAt,selected.shift.endsAt);
            boolean closureOnly=closureWindow(selected,now);
            if(OperatorAssignmentWindow.select(List.of(candidate),now).isEmpty() && !closureOnly) throw new ForbiddenException("Asignación fuera de la ventana operativa");
            ObjectNode relief=context(selected);
            if(closureOnly) relief.put("accessMode","POST_CLOSURE_ONLY");
            response.set("relief",relief);
            response.set("inventory",relief.path("inventory").deepCopy());
            // Tareas con foto del Puesto: Hitos de patrulla, evidencias de Consigna y campos de Bitácora.
            response.set("patrols",selected.coordination()?mapper.createArrayNode():patrols.runtime(selected.post.id));
            response.set("consignmentTasks",selected.coordination()?mapper.createArrayNode():tasks.consignmentTasks(selected.post));
            response.set("logbookTasks",selected.coordination()?mapper.createArrayNode():tasks.logbookTasks(selected.post));
            // Saldo de Impulsos adjudicado por SGI: Comando (Mi Perfil); la app lo muestra sin recalcular.
            // Es complementario: si falla, el runtime responde igual sin el bloque y la app conserva su última copia.
            // (Este GET no es transaccional, así que el error no deja ninguna transacción marcada para rollback.)
            try {
                response.set("impulses",impulses.summary(tenant.instanceCountryId(),employee));
            } catch(RuntimeException e) {
                org.jboss.logging.Logger.getLogger(OperatorResource.class).warnf(e,"Impulsos no disponibles en runtime: empleado=%s asignacion=%s",employee,assignmentId);
            }
            return response;
        }
        ArrayNode choices=response.putArray("assignments");
        @SuppressWarnings("unchecked")
        List<Object> assignmentIds=em.createNativeQuery("""
          select a.id from operational_assignment a
          join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
          join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
          left join post op on op.id=s.post_id and op.instance_country_id=a.instance_country_id
          left join point pt on pt.id=op.point_id and pt.instance_country_id=a.instance_country_id
          where a.instance_country_id=:tenant and a.status<>'REMOVED'
          and p.status in ('PUBLISHED','CLOSED')
          and (s.coordination_post_id is not null or (upper(op.commercial_status)='ACTIVE' and upper(pt.status)='ACTIVE'))
          and coalesce(a.actual_employee_id,a.employee_id)=:employee
          and s.ends_at>:closureStart and s.starts_at<=:latestStart
          order by coalesce(a.actual_assigned_at,a.assigned_at) desc nulls last,s.starts_at,a.id
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employee)
            .setParameter("closureStart",now.minus(postClosureGrace())).setParameter("latestStart",now.plus(OperatorAssignmentWindow.EARLY_ENTRY)).getResultList();
        List<AssignmentContext> contexts=assignmentIds.stream().map(id->assignment(UUID.fromString(id.toString()),employee)).toList();
        List<OperatorAssignmentWindow.Candidate<AssignmentContext>> candidates=contexts.stream()
            .map(c->new OperatorAssignmentWindow.Candidate<>(c,c.shift.startsAt,c.shift.endsAt)).toList();
        for(var c:OperatorAssignmentWindow.select(candidates,now)) choices.addObject()
            .put("assignmentId",c.assignment.id.toString()).put("postName",c.targetName()).put("postCode",c.targetCode())
            .put("assignmentTargetType",c.coordination()?"COORDINATION_POST":"OPERATIONAL_POST")
            .put("startsAt",c.shift.startsAt.toString()).put("endsAt",c.shift.endsAt.toString())
            .put("accessMode",now.isBefore(c.shift.startsAt)?"EARLY_ENTRY":"CURRENT_SHIFT");
        if(choices.isEmpty()) for(AssignmentContext c:contexts) if(closureWindow(c,now)) choices.addObject()
            .put("assignmentId",c.assignment.id.toString()).put("postName",c.targetName()).put("postCode",c.targetCode())
            .put("assignmentTargetType","OPERATIONAL_POST")
            .put("startsAt",c.shift.startsAt.toString()).put("endsAt",c.shift.endsAt.toString())
            .put("accessMode","POST_CLOSURE_ONLY").put("postClosureDeadline",c.shift.endsAt.plus(postClosureGrace()).toString());
        if(choices.isEmpty()) {
            // Diagnosticar los turnos del empleado antes de aplicar los filtros de publicación y puesto.
            // Un turno nocturno vigente puede quedar oculto por alguno de esos estados; no es un fallo horario.
            @SuppressWarnings("unchecked")
            List<Object[]> excluded=em.createNativeQuery("""
              select a.status,p.status,op.commercial_status,pt.status
              from operational_assignment a
              join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
              join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
              left join post op on op.id=s.post_id and op.instance_country_id=a.instance_country_id
              left join point pt on pt.id=op.point_id and pt.instance_country_id=a.instance_country_id
              where a.instance_country_id=:tenant
              and coalesce(a.actual_employee_id,a.employee_id)=:employee
              and s.ends_at>:now and s.starts_at<=:latestStart
              order by s.starts_at desc limit 20
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employee)
                .setParameter("now",now).setParameter("latestStart",now.plus(OperatorAssignmentWindow.EARLY_ENTRY)).getResultList();
            for(Object[] row:excluded) {
                if("REMOVED".equals(row[0])) {
                    response.put("accessDeniedReason","ASSIGNMENT_REMOVED")
                        .put("accessMessage","Tu asignación cambió y ya no está disponible. Consulta con tu supervisor.");
                    break;
                }
                if(!"PUBLISHED".equals(row[1]) && !"CLOSED".equals(row[1])) {
                    response.put("accessDeniedReason","ASSIGNMENT_NOT_PUBLISHED")
                        .put("accessMessage","Tu asignación aún no está confirmada. Consulta con tu supervisor.");
                    break;
                }
                if(row[2]!=null && (!"ACTIVE".equalsIgnoreCase(String.valueOf(row[2]))
                    || !"ACTIVE".equalsIgnoreCase(String.valueOf(row[3])))) {
                    response.put("accessDeniedReason","POST_OR_POINT_INACTIVE")
                        .put("accessMessage","El puesto de tu asignación no está disponible. Consulta con tu supervisor.");
                    break;
                }
            }
            Number draftCount=(Number)em.createNativeQuery("""
              select count(*) from operational_assignment a
              join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
              join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
              where a.instance_country_id=:tenant and a.status<>'REMOVED' and p.status='DRAFT'
              and coalesce(a.actual_employee_id,a.employee_id)=:employee
              and s.ends_at>:now and s.starts_at<=:latestStart
              """).setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employee)
                .setParameter("now",now).setParameter("latestStart",now.plus(OperatorAssignmentWindow.EARLY_ENTRY)).getSingleResult();
            if(draftCount.longValue()>0 && !response.has("accessDeniedReason")) response
                .put("accessDeniedReason","ASSIGNMENT_NOT_PUBLISHED")
                .put("accessMessage","Tu asignación aún no está confirmada. Consulta con tu supervisor.");
        }
        return response;
    }

    @GET @Path("/patrol-map") @Produces({"image/png","image/jpeg","image/webp"})
    public Response patrolMap(@QueryParam("assignmentId") UUID assignmentId) {
        if(assignmentId==null) throw new BadRequestException("assignmentId obligatorio");
        UUID employee=employee();
        AssignmentContext c=assignment(assignmentId,employee);
        AtsPointPackage pkg=AtsPointPackage.find("instanceCountryId=?1 and pointId=?2 and current=true",tenant.instanceCountryId(),c.point.id).firstResult();
        if(pkg==null || pkg.planImage==null || pkg.planImage.length==0) throw new NotFoundException("El punto no tiene un plano ATS vigente");
        return Response.ok(pkg.planImage,pkg.planContentType)
            .header(HttpHeaders.CACHE_CONTROL,"no-store")
            // La app compara este id con checkpoint.atsPackageId del runtime para no dibujar hitos marcados sobre otra revisión del plano.
            .header("X-ATS-Package-Id",pkg.id.toString())
            .header("X-ATS-Revision",pkg.revisionNo)
            .header("X-ATS-Level",pkg.planLevelName==null?"":pkg.planLevelName)
            .build();
    }
    static String hash(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch(Exception e) { throw new IllegalStateException(e); } }
    private void lock(UUID assignmentId) {
        em.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(:key,0))").setParameter("key",tenant.instanceCountryId()+":"+assignmentId).getSingleResult();
    }
    @PUT @Path("/relief-evidence/{eventId}/{purpose}") @Consumes("image/jpeg") @Transactional
    public Map<String,Object> upload(@PathParam("eventId") UUID eventId,@PathParam("purpose") String purpose,@QueryParam("assignmentId") UUID assignmentId,byte[] bytes) {
        if(assignmentId==null) throw new BadRequestException("assignmentId obligatorio");
        UUID employee=ctx.author(employee(),assignmentId,"RELIEF_EVIDENCE",eventId+"/"+purpose); assignment(assignmentId,employee);
        if(!PURPOSES.contains(purpose) || bytes==null || bytes.length<4 || bytes.length>5242880 || (bytes[0]&255)!=255 || (bytes[1]&255)!=216 || (bytes[bytes.length-2]&255)!=255 || (bytes[bytes.length-1]&255)!=217) throw new BadRequestException("Fotografía JPEG inválida o superior a 5 MB");
        lock(assignmentId); String digest=hash(bytes); String user=ctx.username();
        List<?> existing=em.createNativeQuery("select id,sha256,username,assignment_id from operator_relief_evidence where instance_country_id=:t and event_id=:e and purpose=:p")
            .setParameter("t",tenant.instanceCountryId()).setParameter("e",eventId).setParameter("p",purpose).getResultList();
        if(!existing.isEmpty()) { Object[] row=(Object[])existing.get(0); if(!user.equals(row[2].toString()) || !assignmentId.toString().equals(row[3].toString())) throw new ForbiddenException("Este relevo lo inició otro agente. Vuelve a abrir el relevo para registrar el tuyo");
            if(!digest.equals(row[1].toString())) throw new ClientErrorException("La evidencia ya fue cargada con otro contenido",409);
            return Map.of("evidenceId",row[0].toString(),"sha256",digest); }
        if(!em.createNativeQuery("select id from relief_event where id=:id").setParameter("id",eventId).getResultList().isEmpty()) throw new ClientErrorException("El relevo ya fue recibido",409);
        UUID id=UUID.randomUUID();
        // La foto va a MinIO; la fila solo guarda dónde quedó. Si el insert o el commit fallan, ReliefEvidencePhotos borra el objeto.
        ReliefEvidencePhotos.Stored stored=reliefPhotos.store(eventId,purpose,id,bytes);
        em.createNativeQuery("insert into operator_relief_evidence(id,instance_country_id,event_id,assignment_id,username,purpose,sha256,content_type,bucket,object_key,size_bytes,created_at) values(:id,:t,:e,:a,:u,:p,:h,'image/jpeg',:bucket,:key,:size,current_timestamp)")
            .setParameter("id",id).setParameter("t",tenant.instanceCountryId()).setParameter("e",eventId).setParameter("a",assignmentId).setParameter("u",user).setParameter("p",purpose).setParameter("h",digest)
            .setParameter("bucket",stored.bucket()).setParameter("key",stored.objectKey()).setParameter("size",stored.size()).executeUpdate();
        return Map.of("evidenceId",id,"sha256",digest);
    }
    @GET @Path("/relief-evidence/{eventId}/{purpose}") @Produces("image/jpeg")
    public Response evidence(@PathParam("eventId") UUID eventId,@PathParam("purpose") String purpose,@QueryParam("assignmentId") UUID assignmentId) {
        UUID employee=employee();
        if(!PURPOSES.contains(purpose) || assignmentId==null) throw new BadRequestException("Evidencia o asignación inválida");
        assignment(assignmentId,employee);
        List<?> rows=em.createNativeQuery("select content_type,bucket,object_key,content from operator_relief_evidence where instance_country_id=:t and event_id=:e and assignment_id=:a and username=:u and purpose=:p")
            .setParameter("t",tenant.instanceCountryId()).setParameter("e",eventId).setParameter("a",assignmentId)
            .setParameter("u",ctx.username()).setParameter("p",purpose).getResultList();
        if(rows.size()!=1) throw new NotFoundException("Evidencia no disponible");
        Object[] row=(Object[])rows.get(0);
        return Response.ok(reliefPhotos.read(row[1],row[2],row[3])).type(row[0].toString()).header(HttpHeaders.CACHE_CONTROL,"no-store").build();
    }
    /**
     * Foto estándar del rostro para la selfie del relevo ("Selfie · rostro"): la foto del agente en DHO, la misma referencia que
     * usa VISINT FACE (GET /api/operation/executions/{id}/face-reference). agent=ENTRANT (por defecto) es el agente de la
     * asignación; agent=OUTGOING, el saliente esperado de ese relevo (turno anterior inmediato del mismo Puesto). No se guarda
     * en SGI Comando ni se cachea. 404 sin saliente o sin foto en DHO; 503 si DHO no responde.
     */
    @GET @Path("/face-reference") @Produces("image/*")
    public Response faceReference(@QueryParam("assignmentId") UUID assignmentId,@QueryParam("agent") @DefaultValue("ENTRANT") String agent) {
        if(assignmentId==null) throw new BadRequestException("assignmentId es obligatorio");
        String who=agent==null?"ENTRANT":agent.trim().toUpperCase(Locale.ROOT);
        if(!Set.of("ENTRANT","OUTGOING").contains(who)) throw new BadRequestException("agent debe ser ENTRANT u OUTGOING");
        AssignmentContext c=assignment(assignmentId,employee());
        UUID target=c.assignment.effectiveEmployeeId();
        if("OUTGOING".equals(who)) {
            target=predecessor(c,target).outgoingEmployeeId();
            if(target==null) throw new NotFoundException("El relevo no tiene agente saliente");
        }
        com.cajamarca.sgi.comando.visint.VisintPort.InlineRef ref;
        try { ref=faceReferences.reference(tenant.instanceCountryId(),target); }
        catch(com.cajamarca.sgi.comando.visint.FaceReferenceSource.MissingReferenceException e) { throw new NotFoundException(e.getMessage()); }
        catch(com.cajamarca.sgi.comando.visint.VisintUnavailableException e) { throw new ServiceUnavailableException(e.getMessage()); }
        return Response.ok(ref.content()).type(ref.contentType())
            .header(HttpHeaders.CACHE_CONTROL,"private, no-store").header("X-Content-Type-Options","nosniff").build();
    }
    @POST @Path("/executions") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public ObjectNode submit(JsonNode batch) {
        // Hito de patrulla y tarea con foto (Consigna/Bitácora) tienen su propio servicio; el resto es el relevo.
        if("POST_CLOSURE".equals(batch.path("events").path(0).path("type").asText())) return submitPostClosure(batch);
        if(PatrolExecutionContract.TYPE.equals(batch.path("events").path(0).path("type").asText())) return patrolExecutions.submit(batch);
        if(TaskEvidenceService.TYPE.equals(batch.path("events").path(0).path("type").asText())) return taskEvidences.submit(batch);
        if(ReliefContract.START_TYPE.equals(batch.path("events").path(0).path("type").asText())) return submitReliefStart(batch);
        JsonNode event=batch.path("events").path(0); UUID eventId=uuid(event,"eventId"), assignmentId=uuid(event,"assignmentId");
        UUID employee=ctx.author(employee(),assignmentId,"RELIEF",eventId); validate(batch,employee,tenant.instanceCountryId(),Instant.now());
        AssignmentContext c=assignment(assignmentId,employee); lock(assignmentId);
        if(!c.targetId().equals(uuid(event,"postId")) || !c.shift.id.equals(uuid(event,"shiftOccurrenceId"))) throw new BadRequestException("Puesto o turno no coincide");
        String digest=hash(canonical(event).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        List<?> old=em.createNativeQuery("select payload_hash,username from operator_relief_submission where id=:id and instance_country_id=:t")
            .setParameter("id",eventId).setParameter("t",tenant.instanceCountryId()).getResultList();
        if(!old.isEmpty()) { Object[] r=(Object[])old.get(0); if(!r[1].equals(ctx.username())) throw new ForbiddenException();
            if(!r[0].equals(digest)) throw new ClientErrorException("Identificador reutilizado con datos diferentes",409);
            boolean reviewed=!em.createNativeQuery("select 1 from visual_review v join task_execution t on t.id=v.task_execution_id where t.instance_country_id=:t and t.group_id=:e and t.execution_type=:x")
                .setParameter("t",tenant.instanceCountryId()).setParameter("e",eventId).setParameter("x",ReliefStationReviews.TYPE).setMaxResults(1).getResultList().isEmpty();
            String inventoryStatus=reliefInventoryStatus(eventId);
            return ack(eventId,reviewed?"QUEUED_FOR_VISINT":"NOT_REQUESTED",inventoryStatus,inventory.reportStatus(eventId)); }
        if(reliefRegistered(assignmentId)) throw new ClientErrorException("Este turno ya tiene un relevo registrado. Comunícate con tu supervisor",409);
        Instant execution=time(event,"executedAt");
        if(execution.isBefore(c.shift.startsAt.minusSeconds(43200)) || execution.isAfter(c.shift.endsAt.plusSeconds(43200))) throw new BadRequestException("Fecha fuera de ventana UAT del turno");
        // Misma regla que el contexto: el saliente solo existe si el turno anterior inmediato es de otro agente.
        String mode=ReliefContract.mode(event);
        ReliefPredecessor predecessor=predecessor(c,employee);
        if(MODE_NORMAL.equals(mode)) {
            if(!MODE_NORMAL.equals(predecessor.mode())) throw new ClientErrorException("No existe un turno anterior inmediato con agente saliente; actualiza el contexto del relevo",409);
            if(!predecessor.outgoingEmployeeId().equals(uuid(event,"outgoingEmployeeId"))) throw new BadRequestException("Saliente no coincide con el turno anterior inmediato");
        } else if(MODE_OPENING.equals(mode) && MODE_NORMAL.equals(predecessor.mode()))
            throw new ClientErrorException("Existe un turno anterior inmediato con agente saliente; actualiza el contexto del relevo",409);
        String openingCause=MODE_OPENING.equals(mode)?predecessor.openingCause():null;
        ObjectNode snapshot=context(c);
        if(!text(event,"configurationVersion").equals(snapshot.path("configurationVersion").asText())) throw new ClientErrorException("El contexto cambió; actualiza y vuelve a confirmar las lecturas",409);
        // Una foto por cada foto del puesto del contexto; las apps anteriores siempre envían 3 y se aceptan.
        if(ReliefContract.stationPhotos(event)<snapshot.path("stationPhotos").size()) throw new BadRequestException("Faltan fotografías obligatorias del puesto");
        Map<String,String> required=new TreeMap<>(), actual=new TreeMap<>();
        for(JsonNode item:snapshot.path("consignments")) required.put(item.path("consignmentId").asText(),item.path("version").asText());
        for(JsonNode item:event.path("consignmentReadings")) { String id=uuid(item,"consignmentId").toString(); if(actual.put(id,text(item,"version"))!=null) throw new BadRequestException("Lectura duplicada");
            if(time(item,"confirmedAt").isAfter(Instant.now().plusSeconds(300))) throw new BadRequestException("Lectura futura"); }
        if(!required.equals(actual)) throw new BadRequestException("Debes confirmar todas las consignas vigentes con su versión");
        for(JsonNode photo:event.path("evidence")) {
            List<?> rows=em.createNativeQuery("select id from operator_relief_evidence where id=:id and instance_country_id=:t and event_id=:e and assignment_id=:a and username=:u and purpose=:p")
                .setParameter("id",uuid(photo,"evidenceId")).setParameter("t",tenant.instanceCountryId()).setParameter("e",eventId).setParameter("a",assignmentId).setParameter("u",ctx.username()).setParameter("p",text(photo,"purpose")).getResultList();
            if(rows.isEmpty()) throw new BadRequestException("Evidencia no autorizada o no cargada");
        }
        String inventoryStatus=ReliefContract.inventoryStatus(event);
        String reliefTargetColumn=c.coordination()?"coordination_post_id":"post_id";
        List<?> idRows=em.createNativeQuery("select id_score from employee_operational_snapshot where instance_country_id=:t and employee_id=:employee")
            .setParameter("t",tenant.instanceCountryId()).setParameter("employee",employee).getResultList();
        java.math.BigDecimal incomingIdScore=!idRows.isEmpty()?(java.math.BigDecimal)idRows.get(0):c.assignment.idScore;
        // IC del agente que entra con sus habilidades y los requisitos del puesto vigentes al ejecutar el relevo.
        // Sin requisitos de puesto (relevo de coordinación incluido) el IC queda nulo, igual que en la asignación.
        java.math.BigDecimal incomingCompatibilityIndex=c.shift.postId==null?null:
            com.cajamarca.sgi.comando.smc.SkillProfiles.compatibility(skillProfiles.employee(employee),skillProfiles.requirement(c.shift.postId));
        em.createNativeQuery("insert into relief_event(id,instance_country_id,"+reliefTargetColumn+",shift_occurrence_id,outgoing_employee_id,incoming_employee_id,incoming_id_score,incoming_compatibility_index,status,planned_at,executed_at,unilateral,relief_mode,opening_cause,inventory_result,consignments_confirmed,created_at,updated_at) values(:id,:t,:target,:s,:o,:i,:idScore,:ic,'PENDIENTE',:planned,:executed,:unilateral,:mode,nullif(:cause,''),:inventory,true,current_timestamp,current_timestamp)")
            .setParameter("id",eventId).setParameter("t",tenant.instanceCountryId()).setParameter("target",c.targetId()).setParameter("s",c.shift.id)
            .setParameter("o",MODE_NORMAL.equals(mode)?uuid(event,"outgoingEmployeeId"):null).setParameter("i",employee).setParameter("idScore",incomingIdScore).setParameter("ic",incomingCompatibilityIndex).setParameter("planned",c.shift.startsAt)
            .setParameter("executed",execution).setParameter("unilateral",event.path("unilateral").asBoolean()).setParameter("mode",mode)
            .setParameter("cause",openingCause==null?"":openingCause).setParameter("inventory",inventoryStatus).executeUpdate();
        em.createNativeQuery("insert into operator_relief_submission(id,instance_country_id,assignment_id,employee_id,username,device_id,batch_id,correlation_id,payload_hash,payload_json,context_json,received_at) values(:id,:t,:a,:e,:u,:d,:b,:c,:h,:payload,:context,current_timestamp)")
            .setParameter("id",eventId).setParameter("t",tenant.instanceCountryId()).setParameter("a",assignmentId).setParameter("e",employee).setParameter("u",ctx.username())
            .setParameter("d",text(batch,"deviceId")).setParameter("b",uuid(batch,"batchId")).setParameter("c",uuid(batch,"correlationId"))
            .setParameter("h",digest).setParameter("payload",event.toString()).setParameter("context",snapshot.toString()).executeUpdate();
        if (!c.coordination() && snapshot.path("duressProtocolEnabled").asBoolean(false))
            duressNumbers.createAfterRelief(c.post.id,assignmentId,c.shift.startsAt);
        if(!c.coordination()) coverageEvidence.closeByRelief(c.shift.id,eventId,execution);
        String inventoryDelivery=c.coordination()?"NOT_REQUIRED":inventory.recordReport(event,snapshot.path("inventory"),eventId,assignmentId,c.post.id,c.point.id,employee,
            ctx.username(),uuid(batch,"correlationId"),c.post.code);
        // VISINT opcional: las fotos del puesto se comparan con las fotos estándar del Puesto; el resultado no bloquea el relevo.
        String stationVisint=c.coordination()?"NOT_REQUESTED":stationReviews.enqueue(tenant.instanceCountryId(),eventId,assignmentId,c.shift.id,c.point.id,c.post.id,employee,ctx.username(),execution,batch);
        // VISINT FACE opcional: el rostro del entrante contra su foto en DHO. Se registra después de confirmar el relevo y en otra
        // transacción, así una falla de VISINT/DHO/MinIO nunca impide guardar el relevo. La respuesta al Operador no cambia.
        if(!c.coordination() && (faceReviews.enabled(tenant.instanceCountryId()) || uniformReviews.enabled(tenant.instanceCountryId()))) reliefReceived.fire(new ReliefFaceReviews.ReliefReceived(tenant.instanceCountryId(),eventId,assignmentId,
            c.shift.id,c.point.id,c.post.id,employee,ctx.username(),execution,batch));
        return ack(eventId,stationVisint,inventoryStatus,inventoryDelivery);
    }
    /** Alerta silenciosa idempotente; la respuesta no revela al móvil el resultado de la verificación. */
    ObjectNode submitDuressAlert(JsonNode batch) {
        JsonNode event=batch.path("events").path(0);
        if(!"DURESS_ALERT".equals(event.path("type").asText()) || batch.path("events").size()!=1)
            throw new BadRequestException("Se espera una alerta de coacción por solicitud");
        UUID eventId=uuid(event,"eventId"), assignmentId=uuid(event,"assignmentId"), challengeId=uuid(event,"challengeId");
        UUID author=ctx.author(employee(),assignmentId,"DURESS_ALERT",eventId);
        UUID declared=uuid(batch,"employeeId");
        if(!tenant.instanceCountryId().equals(uuid(batch,"instanceCountryId")) || !declared.equals(ctx.batchEmployee(declared.toString())))
            throw new ForbiddenException("Identidad o instancia incorrecta");
        AssignmentContext c=assignment(assignmentId,author);
        if(c.coordination() || !c.post.id.equals(uuid(event,"postId"))) throw new BadRequestException("Puesto de la alerta inválido");
        if(duressNumbers.forAssignment(assignmentId)==null) throw new BadRequestException("No hay código de coacción para esta asignación");
        String outcome=text(event,"outcome");
        if(!Set.of("INCORRECT","TIMEOUT").contains(outcome)) throw new BadRequestException("Resultado de coacción inválido");
        Instant triggered=time(event,"triggeredAt"), now=Instant.now();
        if(triggered.isAfter(now.plusSeconds(300)) || triggered.isBefore(now.minusSeconds(7L*86400)))
            throw new BadRequestException("Hora de la alerta fuera de rango");
        List<?> existing=em.createNativeQuery("select assignment_id,challenge_id,outcome from operator_duress_alert where id=:id and instance_country_id=:tenant")
            .setParameter("id",eventId).setParameter("tenant",tenant.instanceCountryId()).getResultList();
        if(!existing.isEmpty()) {
            Object[] row=(Object[])existing.get(0);
            if(!assignmentId.toString().equals(row[0].toString()) || !challengeId.toString().equals(row[1].toString()) || !outcome.equals(row[2].toString()))
                throw new ClientErrorException("Identificador de alerta reutilizado",409);
        } else {
            em.createNativeQuery("insert into operator_duress_alert(id,instance_country_id,assignment_id,employee_id,point_id,post_id,challenge_id,outcome,triggered_at,username) values(:id,:tenant,:assignment,:employee,:point,:post,:challenge,:outcome,:triggered,:username)")
                .setParameter("id",eventId).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId)
                .setParameter("employee",author).setParameter("point",c.point.id).setParameter("post",c.post.id)
                .setParameter("challenge",challengeId).setParameter("outcome",outcome).setParameter("triggered",triggered)
                .setParameter("username",ctx.username()).executeUpdate();
            em.createNativeQuery("insert into operator_panic_alarm(id,instance_country_id,assignment_id,employee_id,company_id,point_id,post_id,username,triggered_at,status,created_at,updated_at,source_type,duress_outcome) values(:id,:tenant,:assignment,:employee,:company,:point,:post,:username,:triggered,'NEW',current_timestamp,current_timestamp,'DURESS',:outcome)")
                .setParameter("id",eventId).setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId)
                .setParameter("employee",author).setParameter("company",c.point.companyId).setParameter("point",c.point.id)
                .setParameter("post",c.post.id).setParameter("username",ctx.username()).setParameter("triggered",triggered)
                .setParameter("outcome",outcome).executeUpdate();
            monitorPush.enqueue(eventId);
        }
        ObjectNode response=mapper.createObjectNode().put("serverVersion","duress-alert-v1");
        response.putArray("acknowledgedEventIds").add(eventId.toString()); response.putArray("rejectedEvents");
        return response;
    }
    /**
     * Hito de inicio del relevo (RELIEF_STARTED). Un inicio por asignación y agente vigente: si ya existe (mismo u otro eventId) se
     * confirma el eventId recibido sin crear otro y nunca se responde 409, porque la app lo dejaría "requiere atención".
     * Se acepta también después del relevo completo (la app tolera envíos desordenados) y el relevo completo no lo exige.
     */
    private ObjectNode submitReliefStart(JsonNode batch) {
        JsonNode event=ReliefContract.validateStart(batch,tenant.instanceCountryId(),Instant.now());
        UUID eventId=uuid(event,"eventId"), assignmentId=uuid(event,"assignmentId");
        UUID employee=ctx.author(employee(),assignmentId,"RELIEF_START",eventId);
        UUID declared=uuid(batch,"employeeId");
        if(!declared.equals(ctx.batchEmployee(declared.toString()))) throw new ForbiddenException("Identidad o instancia incorrecta");
        if(!employee.equals(uuid(event,"incomingEmployeeId"))) throw new ForbiddenException("Agente entrante incorrecto");
        AssignmentContext c=assignment(assignmentId,employee); lock(assignmentId);
        if(!c.targetId().equals(uuid(event,"postId")) || !c.shift.id.equals(uuid(event,"shiftOccurrenceId"))) throw new BadRequestException("Puesto o turno no coincide");
        Instant startedAt=time(event,"startedAt");
        if(startedAt.isBefore(c.shift.startsAt.minusSeconds(43200)) || startedAt.isAfter(c.shift.endsAt.plusSeconds(43200))) throw new BadRequestException("Fecha fuera de ventana UAT del turno");
        @SuppressWarnings("unchecked") List<Object[]> existing=em.createNativeQuery("select id,started_at,employee_id from operator_relief_start where instance_country_id=:t and assignment_id=:a")
            .setParameter("t",tenant.instanceCountryId()).setParameter("a",assignmentId).getResultList();
        if(!existing.isEmpty()) {
            if(employee.toString().equals(existing.get(0)[2].toString())) return reliefStartAck(eventId,UUID.fromString(existing.get(0)[0].toString()),instant(existing.get(0)[1]));
            // Turno reasignado: el inicio guardado es del agente anterior. Si ese agente ya completó el relevo, su registro no se toca.
            if(reliefRegistered(assignmentId)) return reliefStartAck(eventId,eventId,startedAt);
            replaceReliefStart(assignmentId,employee);
        }
        em.createNativeQuery("""
            insert into operator_relief_start(id,instance_country_id,assignment_id,post_id,coordination_post_id,shift_occurrence_id,employee_id,username,
              device_id,batch_id,correlation_id,expected_outgoing_employee_id,started_at,received_at,latitude,longitude,accuracy_m,payload_json)
            values(:id,:t,:a,:post,:coordination,:s,:e,:u,:d,:b,:c,:outgoing,:started,current_timestamp,:lat,:lon,:accuracy,:payload)
            """).setParameter("id",eventId).setParameter("t",tenant.instanceCountryId()).setParameter("a",assignmentId)
            .setParameter("post",c.coordination()?null:c.post.id).setParameter("coordination",c.coordination()?c.coordinationPost.id:null)
            .setParameter("s",c.shift.id).setParameter("e",employee).setParameter("u",ctx.username())
            .setParameter("d",text(batch,"deviceId")).setParameter("b",uuid(batch,"batchId")).setParameter("c",uuid(batch,"correlationId"))
            .setParameter("outgoing",event.hasNonNull("expectedOutgoingEmployeeId")?uuid(event,"expectedOutgoingEmployeeId"):null)
            .setParameter("started",startedAt)
            .setParameter("lat",ReliefContract.optionalNumber(event,"latitude",-90,90)).setParameter("lon",ReliefContract.optionalNumber(event,"longitude",-180,180))
            .setParameter("accuracy",ReliefContract.optionalNumber(event,"accuracyM",0,100_000)).setParameter("payload",event.toString()).executeUpdate();
        return reliefStartAck(eventId,eventId,startedAt);
    }
    private boolean reliefRegistered(UUID assignmentId) {
        return !em.createNativeQuery("select 1 from operator_relief_submission where instance_country_id=:t and assignment_id=:a")
            .setParameter("t",tenant.instanceCountryId()).setParameter("a",assignmentId).getResultList().isEmpty();
    }
    /** Pasa a operator_relief_start_replaced el inicio del agente anterior: el agente vigente usa su propio reliefId y sus fotos. */
    private void replaceReliefStart(UUID assignmentId,UUID replacedBy) {
        String columns="id,instance_country_id,assignment_id,post_id,coordination_post_id,shift_occurrence_id,employee_id,username,device_id,batch_id,correlation_id,"
            +"expected_outgoing_employee_id,started_at,received_at,latitude,longitude,accuracy_m,payload_json";
        em.createNativeQuery("insert into operator_relief_start_replaced(replaced_by_employee_id,"+columns+") select :by,"+columns
                +" from operator_relief_start where instance_country_id=:t and assignment_id=:a")
            .setParameter("by",replacedBy).setParameter("t",tenant.instanceCountryId()).setParameter("a",assignmentId).executeUpdate();
        em.createNativeQuery("delete from operator_relief_start where instance_country_id=:t and assignment_id=:a")
            .setParameter("t",tenant.instanceCountryId()).setParameter("a",assignmentId).executeUpdate();
    }
    private ObjectNode reliefStartAck(UUID received,UUID storedId,Instant startedAt) {
        ObjectNode n=mapper.createObjectNode().put("serverVersion","relief-start-v1");
        n.putArray("acknowledgedEventIds").add(received.toString()); n.putArray("rejectedEvents");
        return n.put("reliefId",storedId.toString()).put("startedAt",startedAt.toString()).put("status","STARTED");
    }
    private static Instant instant(Object value) {
        if(value instanceof Instant i) return i;
        if(value instanceof java.time.OffsetDateTime o) return o.toInstant();
        if(value instanceof java.sql.Timestamp t) return t.toInstant();
        return Instant.parse(value.toString());
    }
    private ObjectNode submitPostClosure(JsonNode batch) {
        JsonNode event=batch.path("events").path(0);
        UUID eventId=uuid(event,"eventId"), assignmentId=uuid(event,"assignmentId");
        UUID currentEmployee=ctx.author(employee(),assignmentId,"RELIEF",eventId);
        AssignmentContext c=assignment(assignmentId,currentEmployee);
        if(c.coordination()) throw new BadRequestException("El cierre de puesto requiere un Puesto operativo");
        lock(assignmentId);
        if(!c.post.id.equals(uuid(event,"postId")) || !c.shift.id.equals(uuid(event,"shiftOccurrenceId")))
            throw new BadRequestException("Puesto o turno no coincide");
        List<?> existing=em.createNativeQuery("select id from operator_post_closure where instance_country_id=:tenant and assignment_id=:assignment")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId).getResultList();
        if(!existing.isEmpty()) {
            if(existing.get(0).toString().equals(eventId.toString())) return mapper.createObjectNode().put("status","REGISTERED").put("closureId",eventId.toString());
            throw new ClientErrorException("El puesto ya tiene un cierre registrado para este turno",409);
        }
        if(hasImmediateNextShift(c)) throw new ClientErrorException("Existe un turno posterior inmediato; corresponde realizar relevo",409);
        if(em.createNativeQuery("select 1 from operator_relief_submission where instance_country_id=:tenant and assignment_id=:assignment")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("assignment",assignmentId).setMaxResults(1).getResultList().isEmpty())
            throw new ClientErrorException("Primero debe registrarse el inicio del puesto",409);
        Instant confirmedAt=time(event,"confirmedAt");
        if(confirmedAt.isBefore(c.shift.startsAt) || !confirmedAt.isBefore(c.shift.endsAt.plus(postClosureGrace())) || confirmedAt.isAfter(Instant.now().plusSeconds(300)))
            throw new BadRequestException("El cierre debe confirmarse dentro del plazo posterior al fin programado del turno");
        String[] keys={"inventoryNotes","postCondition","consignmentsNotes","noveltiesNotes","observations"};
        String[] values=new String[keys.length];
        for(int i=0;i<keys.length;i++) {
            values[i]=event.path(keys[i]).asText("").trim();
            if(i<4 && values[i].isBlank()) throw new BadRequestException("Campo requerido: "+keys[i]);
            if(values[i].length()>2000) throw new BadRequestException("Texto demasiado largo: "+keys[i]);
        }
        em.createNativeQuery("""
            insert into operator_post_closure(id,instance_country_id,assignment_id,shift_occurrence_id,post_id,employee_id,username,
              confirmed_at,scheduled_end_at,inventory_notes,post_condition,consignments_notes,novelties_notes,observations)
            values(:id,:tenant,:assignment,:shift,:post,:employee,:username,:confirmed,:scheduled,:inventory,:condition,:consignments,:novelties,:observations)
            """).setParameter("id",eventId).setParameter("tenant",tenant.instanceCountryId())
            .setParameter("assignment",assignmentId).setParameter("shift",c.shift.id).setParameter("post",c.post.id)
            .setParameter("employee",currentEmployee).setParameter("username",ctx.username()).setParameter("confirmed",confirmedAt).setParameter("scheduled",c.shift.endsAt)
            .setParameter("inventory",values[0]).setParameter("condition",values[1]).setParameter("consignments",values[2])
            .setParameter("novelties",values[3]).setParameter("observations",values[4]).executeUpdate();
        return mapper.createObjectNode().put("status","REGISTERED").put("closureId",eventId.toString());
    }
    private long nextLogbookPointVersion(UUID pointId) {
        Number value=(Number)em.createNativeQuery("""
          insert into operator_logbook_point_version(instance_country_id,point_id,current_version,updated_at)
          values(:tenant,:point,1,current_timestamp)
          on conflict(instance_country_id,point_id) do update set current_version=operator_logbook_point_version.current_version+1,updated_at=current_timestamp
          returning current_version
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("point",pointId).getSingleResult();
        return value.longValue();
    }
    private long logbookPointVersion(UUID pointId) {
        List<?> rows=em.createNativeQuery("select current_version from operator_logbook_point_version where instance_country_id=:tenant and point_id=:point")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("point",pointId).getResultList();
        return rows.isEmpty()?0L:((Number)rows.get(0)).longValue();
    }
    private ObjectNode logbookSyncDto(Object[] row) {
        ObjectNode item=mapper.createObjectNode().put("recordId",row[0].toString()).put("pointId",row[1].toString()).put("postId",row[2].toString())
            .put("capturedAt",row[3].toString()).put("status",row[4].toString()).put("recordVersion",((Number)row[6]).longValue())
            .put("pointVersion",((Number)row[7]).longValue()).put("protocolName",row[10].toString()).put("accreditationName",row[11].toString());
        try{item.set("fieldValues",mapper.readTree(row[5].toString()));}catch(Exception ignored){item.set("fieldValues",mapper.createObjectNode());}
        if(row[12]!=null)item.put("identification",row[12].toString());
        if(row[13]!=null)item.put("firstNames",row[13].toString());
        if(row[14]!=null)item.put("lastNames",row[14].toString());
        if(row[15]!=null)item.put("whiteListEntryId",row[15].toString());
        item.put("objectType",row[16].toString());
        if(row[8]!=null)item.put("exitedAt",row[8].toString()); if(row[9]!=null)item.put("exitedBy",row[9].toString()); return item;
    }
    private String exitQrIdentification(String qr) {
        String predicate;
        String value;
        if(qr.matches("(?i)[0-9a-f]{32}")){
            predicate="lower(md5(p.identification))=:value";
            value=qr.toLowerCase(Locale.ROOT);
        }else{
            if(!qr.startsWith("SGI-WL1."))throw new BadRequestException("Formato de QR de egreso no reconocido");
            try{
                byte[] token=Base64.getUrlDecoder().decode(qr.substring("SGI-WL1.".length()));
                if(token.length!=32)throw new BadRequestException("QR de egreso inválido");
                value=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token));
            }catch(IllegalArgumentException ex){throw new BadRequestException("QR de egreso inválido");}
            catch(java.security.NoSuchAlgorithmException ex){throw new InternalServerErrorException("No se pudo validar el QR");}
            predicate="p.qr_token_hash=:value";
        }
        @SuppressWarnings("unchecked") List<Object> matches=em.createNativeQuery("select p.identification from access_control_person p where p.instance_country_id=:tenant and p.object_type='PAX' and p.qr_revoked_at is null and "+predicate+" limit 1")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("value",value).getResultList();
        if(matches.isEmpty())throw new ClientErrorException("El QR no corresponde a una persona identificada.",409);
        return matches.get(0).toString();
    }
    private boolean exitQrMatchesEntry(String identification,Object whiteListEntryId,Object entryValues) {
        if(whiteListEntryId!=null){
            Number count=(Number)em.createNativeQuery("select count(*) from access_control_entry e join access_control_person p on p.id=e.person_id and p.instance_country_id=e.instance_country_id where e.instance_country_id=:tenant and e.id=:entry and upper(p.identification)=:identification")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("entry",whiteListEntryId)
                .setParameter("identification",identification.toUpperCase(Locale.ROOT)).getSingleResult();
            return count.longValue()==1;
        }
        try{
            JsonNode values=mapper.readTree(entryValues.toString());
            Iterator<JsonNode> items=values.elements();
            while(items.hasNext()){
                String value=items.next().asText("").trim();
                if(value.equalsIgnoreCase(identification)||value.substring(value.indexOf('|')+1).equalsIgnoreCase(identification))return true;
            }
        }catch(Exception ignored){}
        return false;
    }
    private JsonNode canonical(JsonNode n) {
        if(n.isObject()) { ObjectNode out=mapper.createObjectNode(); TreeSet<String> names=new TreeSet<>(); n.fieldNames().forEachRemaining(names::add); for(String name:names) out.set(name,canonical(n.get(name))); return out; }
        if(n.isArray()) { ArrayNode out=mapper.createArrayNode(); for(JsonNode v:n) out.add(canonical(v)); return out; } return n;
    }
    /** stationVisintStatus: QUEUED_FOR_VISINT si las fotos del puesto se validan con VISINT, NOT_REQUESTED si el Puesto no lo tiene activado. */
    private ObjectNode ack(UUID id,String stationVisintStatus,String inventoryStatus,String inventoryDeliveryStatus) {
        ObjectNode n=mapper.createObjectNode().put("serverVersion","relief-uat-v1"); n.putArray("acknowledgedEventIds").add(id.toString()); n.putArray("rejectedEvents");
        ArrayNode pending=n.putArray("pendingMessages");
        if("PENDING_SOURCE".equals(inventoryStatus)) pending.add("Inventario pendiente de SIC:RRMM");
        else if(ReliefContract.INVENTORY_NOT_REPORTED.equals(inventoryStatus)) pending.add("Relevo recibido sin inventario");
        else if(Set.of("PENDING","FAILED").contains(inventoryDeliveryStatus)) pending.add("Reporte de inventario pendiente de entrega a SIC:RRMM");
        pending.add("Novedades pendientes de fuente; revisión visual pendiente");
        n.putArray("results").addObject().put("eventId",id.toString()).put("reliefId",id.toString()).put("status","PENDIENTE")
            .put("inventoryStatus",inventoryStatus).put("inventoryDeliveryStatus",inventoryDeliveryStatus)
            .put("validationStatus","PENDING_REVIEW").put("stationVisintStatus",stationVisintStatus); return n;
    }
    private String reliefInventoryStatus(UUID id) {
        List<?> rows=em.createNativeQuery("select inventory_result from relief_event where id=:id and instance_country_id=:t")
            .setParameter("id",id).setParameter("t",tenant.instanceCountryId()).getResultList();
        return rows.isEmpty()||rows.get(0)==null?"PENDING_SOURCE":rows.get(0).toString();
    }
    @POST @Path("/consignment-review-requests") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public ObjectNode submitConsignmentReviewRequest(@HeaderParam("Idempotency-Key") String idempotencyKey, JsonNode request) {
        UUID requestId=uuid(request,"requestId"), assignmentId=uuid(request,"assignmentId");
        UUID employee=ctx.author(employee(),assignmentId,"CONSIGNMENT_REVIEW_REQUEST",requestId);
        String key=idempotencyKey==null?"":idempotencyKey.trim();
        if(key.isEmpty() || key.length()>160) throw new BadRequestException("Idempotency-Key es obligatorio y debe tener máximo 160 caracteres");
        if(!key.equals(requestId.toString())) throw new BadRequestException("Idempotency-Key debe coincidir con requestId");
        String username=ctx.username();
        String payloadHash=hash(canonical(request).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        List<?> existing=em.createNativeQuery("select payload_hash,employee_id,username from operator_consignment_review_request where id=:id and instance_country_id=:t")
            .setParameter("id",requestId).setParameter("t",tenant.instanceCountryId()).getResultList();
        if(!existing.isEmpty()) {
            Object[] row=(Object[])existing.get(0);
            if(!employee.toString().equals(row[1].toString()) || !username.equals(row[2].toString())) throw new ForbiddenException();
            if(row[0]==null || !payloadHash.equals(row[0].toString())) {
                throw new WebApplicationException("Idempotency-Key ya fue recibido con contenido distinto", Response.status(422).build());
            }
            return consignmentReviewAck(requestId);
        }
        AssignmentContext c=assignment(assignmentId,employee);
        String title=requiredText(request,"title",200), instruction=requiredText(request,"instruction",4000);
        String scope=choice(request,"scope",Set.of("Punto","Puesto"));
        String character=choice(request,"character",Set.of("Permanente","Temporal"));
        String endDate=optionalText(request,"endDate",10);
        if("Temporal".equals(character) && endDate==null) throw new BadRequestException("La consigna temporal requiere fecha de fin");
        String schedule=choice(request,"schedule",Set.of("Todo el tiempo","Horario"));
        String days=optionalText(request,"scheduleDays",40), start=optionalText(request,"startTime",5), end=optionalText(request,"endTime",5);
        if("Horario".equals(schedule) && (days==null || start==null || end==null)) throw new BadRequestException("El horario requiere días y horas");
        String priority=choice(request,"priority",Set.of("Normal","Alta","Crítica"));
        int inserted=em.createNativeQuery("""
            insert into operator_consignment_review_request(id,instance_country_id,assignment_id,employee_id,username,point_id,post_id,title,instruction,scope,character_type,end_date,schedule,schedule_days,start_time,end_time,priority,has_coordinates,has_photo,payload_hash,status,submitted_at,created_at,updated_at)
            values(:id,:t,:a,:e,:u,:point,:post,:title,:instruction,:scope,:character,:endDate,:schedule,:days,:start,:end,:priority,:coordinates,:photo,:payloadHash,'PENDING',current_timestamp,current_timestamp,current_timestamp)
            on conflict (id) do nothing
            """)
            .setParameter("id",requestId).setParameter("t",tenant.instanceCountryId()).setParameter("a",assignmentId).setParameter("e",employee).setParameter("u",username)
            .setParameter("point",c.point.id).setParameter("post",c.post.id).setParameter("title",title).setParameter("instruction",instruction).setParameter("scope",scope).setParameter("character",character)
            .setParameter("endDate",endDate).setParameter("schedule",schedule).setParameter("days",days).setParameter("start",start).setParameter("end",end).setParameter("priority",priority)
            .setParameter("coordinates",request.path("hasCoordinates").asBoolean(false)).setParameter("photo",request.path("hasPhoto").asBoolean(false)).setParameter("payloadHash",payloadHash).executeUpdate();
        if(inserted==0) {
            Object[] row=(Object[])em.createNativeQuery("select payload_hash,employee_id,username from operator_consignment_review_request where id=:id and instance_country_id=:t")
                .setParameter("id",requestId).setParameter("t",tenant.instanceCountryId()).getSingleResult();
            if(!employee.toString().equals(row[1].toString()) || !username.equals(row[2].toString())) throw new ForbiddenException();
            if(!payloadHash.equals(row[0].toString())) throw new WebApplicationException("Idempotency-Key ya fue recibido con contenido distinto", Response.status(422).build());
        }
        return consignmentReviewAck(requestId);
    }
    @GET @Path("/consignment-review-requests")
    public ArrayNode listConsignmentReviewRequests(@QueryParam("status") @DefaultValue("PENDING") String status) {
        actor();
        if(!Set.of("PENDING","APPROVED","DISCARDED").contains(status)) throw new BadRequestException("Estado de revisión inválido");
        boolean operator=identity.hasRole("AGENTE_SEGURIDAD"); UUID employee=operator?employee():null;
        Set<UUID> visibleCompanies=operator?Set.of():scope.allowedCompanyIdsForCompanyRoles();
        if(!operator && !scope.countryWide() && scope.scopes().isEmpty()) {
            throw new ForbiddenException("Tu usuario no tiene un alcance operativo configurado. Solicita a Comando que parametrice tu persona y compañía.");
        }
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("""
            select r.id,r.point_id,r.post_id,r.employee_id,
                   coalesce(nullif(btrim(e.full_name),''),nullif(btrim(r.username),''),'Operador'),
                   r.title,r.instruction,r.priority,r.submitted_at,r.schedule,r.start_time,r.end_time,r.status,r.has_photo,r.scope
            from operator_consignment_review_request r
            left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id
            where r.instance_country_id=:t and r.status=:status order by r.submitted_at desc
            """).setParameter("t",tenant.instanceCountryId()).setParameter("status",status).setMaxResults(200).getResultList();
        ArrayNode result=mapper.createArrayNode();
        for(Object[] row:rows) {
            if(operator && !employee.toString().equals(row[3].toString())) continue;
            PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",row[2],tenant.instanceCountryId()).firstResult();
            PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2",row[1],tenant.instanceCountryId()).firstResult();
            if(post==null || point==null || (!operator && !visibleCompanies.contains(point.companyId))) continue;
            Company company=point.companyId==null?null:Company.find("id=?1 and instanceCountryId=?2",point.companyId,tenant.instanceCountryId()).firstResult();
            ObjectNode item=result.addObject().put("id",row[0].toString()).put("title",row[5].toString()).put("instruction",row[6].toString()).put("priority",row[7].toString())
                .put("submittedAt",row[8].toString()).put("schedule",row[9].toString()).put("status",row[12].toString()).put("pointName",point.name).put("postName",post.name)
                .put("clientName",point.clientName).put("city",point.city).put("submittedBy",row[4].toString())
                .put("hasPhoto",Boolean.TRUE.equals(row[13])).put("pointId",row[1].toString()).put("postId",row[2].toString()).put("scope",row[14].toString());
            if(row[10]!=null) item.put("startTime",row[10].toString());
            if(row[11]!=null) item.put("endTime",row[11].toString());
            if(company!=null) { item.put("companyName",company.name); item.put("companyCode",company.code); }
        }
        return result;
    }
    private ObjectNode consignmentReviewAck(UUID requestId) {
        return mapper.createObjectNode().put("requestId",requestId.toString()).put("status","PENDING").put("message","Consigna recibida para revisión");
    }
    private String requiredText(JsonNode node,String field,int max) {
        String value=optionalText(node,field,max); if(value==null) throw new BadRequestException("Campo obligatorio: "+field); return value;
    }
    private String optionalText(JsonNode node,String field,int max) {
        String value=node.path(field).asText("").trim(); if(value.isEmpty()) return null; if(value.length()>max) throw new BadRequestException("Campo excede el máximo permitido: "+field); return value;
    }
    private String choice(JsonNode node,String field,Set<String> allowed) {
        String value=requiredText(node,field,30); if(!allowed.contains(value)) throw new BadRequestException("Valor inválido para "+field); return value;
    }
    /** Cierres de puesto; con dateFrom/dateTo filtra por la fecha de confirmación en días del país (hasta 1000). */
    @GET @Path("/post-closures")
    public ArrayNode postClosures(@QueryParam("limit") @DefaultValue("100") int limit,
                                  @QueryParam("dateFrom") String dateFrom,@QueryParam("dateTo") String dateTo) {
        CountryDayRange range=CountryDayRange.parse(dateFrom,dateTo,()->countryZone.zone());
        actor(); boolean operator=identity.hasRole("AGENTE_SEGURIDAD");
        UUID currentEmployee=operator?employee():null;
        Set<UUID> visibleCompanies=operator?Set.of():scope.allowedCompanyIdsForCompanyRoles();
        var closureQuery=em.createNativeQuery("""
            select c.id,c.assignment_id,c.employee_id,c.confirmed_at,c.scheduled_end_at,c.inventory_notes,
              c.post_condition,c.consignments_notes,c.novelties_notes,c.observations,
              post.name,point.name,point.client_name,point.company_id,point.city,employee.full_name,company.name,company.code
            from operator_post_closure c
            join post on post.id=c.post_id and post.instance_country_id=c.instance_country_id
            join point on point.id=post.point_id and point.instance_country_id=c.instance_country_id
            left join company on company.id=point.company_id and company.instance_country_id=c.instance_country_id
            left join employee_operational_snapshot employee on employee.employee_id=c.employee_id and employee.instance_country_id=c.instance_country_id
            where c.instance_country_id=:tenant
            """+(range==null?"":" and c.confirmed_at>=:from and c.confirmed_at<:to")+" order by c.confirmed_at desc")
            .setParameter("tenant",tenant.instanceCountryId()).setMaxResults(range==null?500:5000);
        if(range!=null) closureQuery.setParameter("from",range.start()).setParameter("to",range.end());
        @SuppressWarnings("unchecked") List<Object[]> rows=closureQuery.getResultList();
        ArrayNode result=mapper.createArrayNode();
        for(Object[] row:rows) {
            UUID companyId=(UUID)row[13];
            if(operator?!currentEmployee.equals(row[2]):!visibleCompanies.contains(companyId)) continue;
            result.addObject().put("id",row[0].toString()).put("assignmentId",row[1].toString())
                .put("employeeId",row[2].toString()).put("confirmedAt",row[3].toString()).put("scheduledEndAt",row[4].toString())
                .put("inventoryNotes",row[5]==null?"":row[5].toString()).put("postCondition",row[6]==null?"":row[6].toString())
                .put("consignmentsNotes",row[7]==null?"":row[7].toString()).put("noveltiesNotes",row[8]==null?"":row[8].toString())
                .put("observations",row[9]==null?"":row[9].toString()).put("postName",row[10].toString()).put("pointName",row[11].toString())
                .put("clientName",row[12]==null?"":row[12].toString()).put("city",row[14]==null?"":row[14].toString())
                .put("employeeName",row[15]==null?"Agente de seguridad":row[15].toString())
                .put("companyName",row[16]==null?"":row[16].toString()).put("companyCode",row[17]==null?"":row[17].toString());
            if(result.size()>=(range==null?Math.max(1,Math.min(limit,100)):1000)) break;
        }
        return result;
    }
    @GET @Path("/reliefs")
    public ArrayNode list(@QueryParam("limit") @DefaultValue("50") int limit) {
        actor(); boolean operator=identity.hasRole("AGENTE_SEGURIDAD");
        UUID employee=operator?employee():null;
        Set<UUID> visibleCompanies=operator?Set.of():scope.allowedCompanyIdsForCompanyRoles();
        @SuppressWarnings("unchecked") List<Object[]> rows=em.createNativeQuery("select r.id,r.post_id,s.employee_id,s.received_at,s.context_json,s.payload_json,coalesce(employee.full_name,s.username),r.inventory_result from operator_relief_submission s join relief_event r on r.id=s.id left join employee_operational_snapshot employee on employee.employee_id=s.employee_id and employee.instance_country_id=s.instance_country_id where s.instance_country_id=:t order by s.received_at desc")
            .setParameter("t",tenant.instanceCountryId()).setMaxResults(500).getResultList();
        ArrayNode result=mapper.createArrayNode();
        for(Object[] row:rows) {
            PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",row[1],tenant.instanceCountryId()).firstResult();
            PointEntity point=post==null?null:PointEntity.find("id=?1 and instanceCountryId=?2",post.pointId,tenant.instanceCountryId()).firstResult();
            if(point==null || (operator?!employee.toString().equals(row[2].toString()):!visibleCompanies.contains(point.companyId))) continue;
            Company company=point.companyId==null?null:Company.find("id=?1 and instanceCountryId=?2",point.companyId,tenant.instanceCountryId()).firstResult();
            JsonNode context; try { context=mapper.readTree(row[4].toString()); } catch(Exception e) { throw new InternalServerErrorException(); }
            Number photoCount=(Number)em.createNativeQuery("select count(*) from operator_relief_evidence where instance_country_id=:t and event_id=:e")
                .setParameter("t",tenant.instanceCountryId()).setParameter("e",row[0]).getSingleResult();
            ObjectNode n=result.addObject().put("reliefId",row[0].toString()).put("postName",post.name).put("pointName",point.name).put("employeeId",row[2].toString())
                .put("receivedAt",row[3].toString()).put("status","PENDIENTE").put("inventoryStatus",row[7]==null?"PENDING_SOURCE":row[7].toString())
                .put("inventoryDeliveryStatus",inventory.reportStatus(UUID.fromString(row[0].toString()))).put("validationStatus","PENDING_REVIEW")
                .put("clientName",point.clientName).put("city",point.city).put("companyCode",company==null?"":company.code)
                .put("companyName",company==null?"—":company.name).put("submittedBy",LogbookRecordViews.auditActor(row[6])).put("photoCount",photoCount.intValue());
            n.putObject("inventoryReport").set("items",inventory.reportItems(UUID.fromString(row[0].toString())));
            n.set("context",context);
            if(context.hasNonNull("incomingEmployeeName")) n.put("incomingEmployeeName",context.path("incomingEmployeeName").asText());
            try { n.set("event",mapper.readTree(row[5].toString())); } catch(Exception e) { throw new InternalServerErrorException(); }
            if(result.size()>=Math.max(1,Math.min(limit,100))) break;
        } return result;
    }

    /**
     * Puente app movil -> SIC:RRMM: activos asignados a un Puesto (el operador indica el codigo del Puesto). La app llama
     * con su token del login movil (aud SGI_OPR); SGI consulta RRMM con SU token de servicio por la interconexion de CORE
     * SGI_COM_SIC_RRMM_0001 (GET /operations/movements/holdings?holderType=POSITION&holderReference=). El token del
     * operador nunca se reenvia a RRMM (SITC-NOM-001 §11).
     */
    @GET @Path("/posts/{postReference}/holdings")
    public ObjectNode postHoldings(@PathParam("postReference") String postReference) {
        UUID employee=employee();
        String reference=postReference==null?"":postReference.trim();
        if(reference.isEmpty()||reference.length()>120) throw new BadRequestException("Indique el código del Puesto");
        List<Map<String,Object>> items;
        try { items=rrmm.expectedAssets(tenant.instanceCountryId(),reference); }
        catch(com.cajamarca.sgi.comando.interconnections.InterconnectionException e) {
            org.jboss.logging.Logger.getLogger(OperatorResource.class).warnf("RRMM holdings no disponible: puesto=%s empleado=%s codigo=%s",reference,employee,e.code());
            throw new WebApplicationException("SIC:RRMM no disponible para consultar los activos del Puesto ("+e.code()+")",Response.Status.BAD_GATEWAY);
        }
        ObjectNode response=mapper.createObjectNode().put("postReference",reference).put("count",items.size());
        response.set("items",mapper.valueToTree(items));
        return response;
    }
}
