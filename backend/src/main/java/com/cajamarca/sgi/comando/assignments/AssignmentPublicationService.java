package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.outbox.OutboxEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import static com.cajamarca.sgi.comando.assignments.PublicationEntities.*;

/** Draft entries never live in operational_assignment. All methods run in their caller's transaction. */
@ApplicationScoped
public class AssignmentPublicationService {
    public static final ZoneId ZONE = ZoneId.of("America/Guayaquil");
    @Inject TenantContext tenant;
    @Inject ObjectMapper mapper;
    @Inject EntityManager em;
    @Inject com.cajamarca.sgi.comando.settings.AssignmentEditSettings editSettings;
    Clock clock = Clock.systemUTC();
    public Instant now() { return clock.instant(); }

    /** Primer inicio de turno que todavía se puede cambiar: ahora más el margen de la base (assignments.edit_margin_minutes). */
    public static Instant cutoff(Instant now, Duration margin) { return now.plus(margin); }
    public static boolean editable(Instant startsAt, Instant now, Duration margin) { return !startsAt.isBefore(cutoff(now,margin)); }
    public Duration margin() { return editSettings.margin(tenant.instanceCountryId()); }
    public Instant cutoff(Instant now) { return cutoff(now,margin()); }
    public boolean editable(Instant startsAt, Instant now) { return editable(startsAt,now,margin()); }
    public boolean editable(Instant startsAt) { return editable(startsAt,now()); }
    /** Un turno vacío se cubre mientras no termine; uno ocupado solo se cambia antes del margen previo a su inicio. */
    public static boolean fillable(Instant startsAt, Instant endsAt, boolean empty, Instant now, Duration margin) {
        return empty ? endsAt.isAfter(now) : editable(startsAt,now,margin);
    }
    public boolean fillable(ShiftOccurrenceEntity shift, boolean empty) { return fillable(shift.startsAt,shift.endsAt,empty,now(),margin()); }
    public LocalDate editableFrom() { return cutoff(now()).atZone(ZONE).toLocalDate(); }
    public static WebApplicationException conflict(String message) {
        return new WebApplicationException(Response.status(409).entity(Map.of("message",message)).build());
    }
    public Revision openRevision(UUID planId) {
        return Revision.find("instanceCountryId=?1 and planId=?2 and status='OPEN'",tenant.instanceCountryId(),planId).firstResult();
    }
    public List<Entry> entries(Revision revision) {
        return Entry.list("instanceCountryId=?1 and revisionId=?2 order by shiftId",tenant.instanceCountryId(),revision.id);
    }
    public List<OperationalAssignmentEntity> active(AssignmentPlanEntity plan) {
        return OperationalAssignmentEntity.list("instanceCountryId=?1 and assignmentPlanId=?2 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id);
    }
    /** Asignación vigente de un turno del plan. La base admite una sola por turno (ux_assignment_one_active_per_shift). */
    private OperationalAssignmentEntity active(AssignmentPlanEntity plan,UUID shiftId) {
        return OperationalAssignmentEntity.find("instanceCountryId=?1 and assignmentPlanId=?2 and shiftOccurrenceId=?3 and status<>'REMOVED'",tenant.instanceCountryId(),plan.id,shiftId).firstResult();
    }
    /** Turnos de los cambios del Borrador, leídos de una vez: uno por uno era una consulta por cada cambio. */
    private Map<UUID,ShiftOccurrenceEntity> entryShifts(Revision revision) {
        return ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
            "select s from ShiftOccurrenceEntity s, AssignmentRevisionEntry e where e.instanceCountryId=?1 and e.revisionId=?2 and s.id=e.shiftId",
            tenant.instanceCountryId(),revision.id).stream().collect(Collectors.toMap(s->s.id,s->s));
    }
    public String fingerprint(AssignmentPlanEntity plan) {
        List<String> parts = active(plan).stream().map(a -> a.id+"|"+a.shiftOccurrenceId+"|"+a.effectiveEmployeeId()+"|"+a.status+"|"+a.actualAssignedAt)
            .sorted().collect(Collectors.toCollection(ArrayList::new));
        List<ShiftOccurrenceEntity> shifts=planShifts(plan);
        shifts.stream().map(s->s.id+"|"+s.startsAt+"|"+s.endsAt+"|"+s.required+"|"+s.commercialVersion).sorted().forEach(parts::add);
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.join("\n",parts).getBytes(StandardCharsets.UTF_8))); }
        catch(Exception e) { throw new IllegalStateException(e); }
    }
    private List<ShiftOccurrenceEntity> planShifts(AssignmentPlanEntity plan) {
        Instant from=plan.weekStart.atStartOfDay(ZONE).toInstant(),to=plan.weekStart.plusDays(7).atStartOfDay(ZONE).toInstant();
        List<ShiftOccurrenceEntity> shifts=ShiftOccurrenceEntity.list("instanceCountryId=?1 and startsAt>=?2 and startsAt<?3",tenant.instanceCountryId(),from,to);
        // Commercial changes also invalidate a draft even when they replace an unassigned slot.
        Set<UUID> posts=com.cajamarca.sgi.comando.operations.PostEntity.<com.cajamarca.sgi.comando.operations.PostEntity>list(
            "select p from PostEntity p, PointEntity pt where p.instanceCountryId=?1 and pt.instanceCountryId=?1 and p.pointId=pt.id and pt.companyId=?2",
            tenant.instanceCountryId(),plan.companyId).stream().map(p->p.id).collect(Collectors.toSet());
        Set<UUID> coordination=com.cajamarca.sgi.comando.coordination.CoordinationPost.<com.cajamarca.sgi.comando.coordination.CoordinationPost>list(
            "instanceCountryId=?1 and companyId=?2",tenant.instanceCountryId(),plan.companyId).stream().map(p->p.id).collect(Collectors.toSet());
        return shifts.stream().filter(s->posts.contains(s.postId)||coordination.contains(s.coordinationPostId)).toList();
    }
    /** Marca de un Borrador antiguo (sin estado base por turno) que quedó obsoleto por cualquier cambio de la semana. */
    public static final UUID WHOLE_WEEK = new UUID(0L,0L);

    public boolean stale(AssignmentPlanEntity plan, Revision revision) { return !conflicts(plan,revision,null).isEmpty(); }

    /**
     * Turnos del Borrador que otro cambió después de guardarse su cambio: otro agente, otro horario o retirados del plan.
     * Los cambios en otros turnos de la semana (coberturas, sorteo, adelantos, liberaciones) no invalidan el Borrador.
     * Los turnos que ya no se pueden cambiar se ignoran: vencen al publicar. Un Borrador con cambios guardados antes de
     * esta regla conserva la verificación de la semana completa ({@link #WHOLE_WEEK}).
     */
    public List<UUID> conflicts(AssignmentPlanEntity plan, Revision revision, UUID ignoreShift) {
        List<Entry> entries=entries(revision);
        if(entries.stream().anyMatch(e->!e.baseCaptured))
            return revision.baseVersion!=plan.publicationVersion||!revision.baseFingerprint.equals(fingerprint(plan))?List.of(WHOLE_WEEK):List.of();
        if(entries.isEmpty())return List.of();
        Instant now=now();Duration margin=margin();
        Map<UUID,ShiftOccurrenceEntity> shifts=entryShifts(revision);
        Set<UUID> inPlan=planShifts(plan).stream().map(s->s.id).collect(Collectors.toSet());
        Map<UUID,UUID> current=currentEmployees(plan);
        List<UUID> out=new ArrayList<>();
        for(Entry e:entries){
            if(e.shiftId.equals(ignoreShift))continue;
            ShiftOccurrenceEntity s=shifts.get(e.shiftId);
            if(s!=null&&!editable(s.startsAt,now,margin))continue;
            if(s==null||!s.required||!inPlan.contains(s.id)||!s.startsAt.equals(e.baseStartsAt)||!s.endsAt.equals(e.baseEndsAt)
                ||!Objects.equals(current.get(s.id),e.baseEmployeeId))out.add(e.shiftId);
        }
        return out;
    }
    private Map<UUID,UUID> currentEmployees(AssignmentPlanEntity plan) {
        Map<UUID,UUID> map=new HashMap<>();
        for(OperationalAssignmentEntity a:active(plan))map.putIfAbsent(a.shiftOccurrenceId,a.effectiveEmployeeId());
        return map;
    }
    /** Mensaje del Borrador obsoleto: nombra los turnos que otro cambió. */
    public String staleMessage(List<UUID> shifts) {
        if(shifts.contains(WHOLE_WEEK))return "La operación cambió desde que abrió el Borrador. Consulte la vigente y descarte/reabra la revisión para no sobrescribir cambios.";
        java.time.format.DateTimeFormatter f=java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm");
        List<String> names=new ArrayList<>();
        for(UUID id:shifts){
            ShiftOccurrenceEntity s=ShiftOccurrenceEntity.findById(id);
            if(s==null){names.add("un turno retirado del plan");continue;}
            String code=null;
            if(s.postId!=null){com.cajamarca.sgi.comando.operations.PostEntity p=com.cajamarca.sgi.comando.operations.PostEntity.findById(s.postId);code=p==null?null:p.code;}
            else if(s.coordinationPostId!=null){com.cajamarca.sgi.comando.coordination.CoordinationPost c=com.cajamarca.sgi.comando.coordination.CoordinationPost.findById(s.coordinationPostId);code=c==null?null:c.code;}
            names.add((code==null?"Turno":code)+" "+s.startsAt.atZone(ZONE).format(f));
        }
        return "Otra persona cambió "+(names.size()==1?"un turno":names.size()+" turnos")+" de este Borrador después de que lo editó: "
            +String.join(", ",names)+". Vuelva a asignar "+(names.size()==1?"ese turno":"esos turnos")+" en el Borrador para confirmar su cambio, o descártelo.";
    }
    /** Semana publicada a la que todavía le queda algún turno que se pueda cambiar. */
    public boolean revisable(AssignmentPlanEntity plan) {
        return "PUBLISHED".equals(plan.status)&&plan.weekStart.plusDays(7).isAfter(editableFrom());
    }
    public Revision begin(AssignmentPlanEntity plan,String actor) {
        if(!"PUBLISHED".equals(plan.status)) throw conflict("Solo un plan publicado admite una revisión. Los planes cerrados conservan su historial.");
        if(!plan.weekStart.plusDays(7).isAfter(editableFrom())) throw conflict("La semana ya no tiene turnos que se puedan modificar.");
        Revision current=openRevision(plan.id); if(current!=null)return current;
        Revision r=new Revision();r.instanceCountryId=tenant.instanceCountryId();r.planId=plan.id;r.baseVersion=plan.publicationVersion;
        r.baseFingerprint=fingerprint(plan);r.status="OPEN";r.openedBy=actor;r.modifiedBy=actor;r.modifiedAt=now();r.persist();
        audit(plan,null,"ASSIGNMENT_REVISION_OPENED",null,null,actor,null,Map.of("revisionId",r.id,"baseVersion",r.baseVersion));return r;
    }
    public Entry save(AssignmentPlanEntity plan,ShiftOccurrenceEntity shift,UUID employee,BigDecimal ic,BigDecimal idScore,List<String> warnings,String actor,String reason) {
        if(!editable(shift.startsAt)) throw conflict(closedMessage());
        Revision r=openRevision(plan.id);if(r==null)throw conflict("Abra un Borrador de revisión antes de cambiar la publicación vigente.");
        Entry e=Entry.find("instanceCountryId=?1 and revisionId=?2 and shiftId=?3",tenant.instanceCountryId(),r.id,shift.id).firstResult();
        OperationalAssignmentEntity current=active(plan,shift.id);UUID published=current==null?null:current.effectiveEmployeeId();
        UUID before;
        if(e==null){before=published;
            e=new Entry();e.instanceCountryId=tenant.instanceCountryId();e.revisionId=r.id;e.shiftId=shift.id;
        } else before=e.employeeId;
        // Volver a guardar el turno confirma el cambio sobre lo que está publicado ahora.
        e.baseCaptured=true;e.baseEmployeeId=published;e.baseStartsAt=shift.startsAt;e.baseEndsAt=shift.endsAt;
        e.employeeId=employee;e.ic=ic;e.idScore=idScore;e.warningJson=json(warnings);e.modifiedBy=actor;e.modifiedAt=now();e.reason=reason;e.persist();
        r.modifiedBy=actor;r.modifiedAt=e.modifiedAt;
        audit(plan,shift.id,"ASSIGNMENT_REVISION_CHANGED",before,employee,actor,reason,Map.of("revisionId",r.id,"entryId",e.id));return e;
    }
    /** Borrador abierto sin cambios. Un turno vacío que se cubrió y luego se retiró del Borrador quedó como estaba: no cuenta. */
    public boolean untouched(Revision revision) {
        return Entry.count("instanceCountryId=?1 and revisionId=?2 and (employeeId is not null or baseEmployeeId is not null or baseCaptured=false)",
            tenant.instanceCountryId(),revision.id)==0;
    }
    public void discard(AssignmentPlanEntity plan,String actor) {
        Revision r=openRevision(plan.id);if(r==null)return;r.status="DISCARDED";
        audit(plan,null,"ASSIGNMENT_REVISION_DISCARDED",null,null,actor,null,Map.of("revisionId",r.id));
    }
    /** Stable IDs for active slots; proposal IDs for newly assigned slots. Never persist these detached views. */
    public List<OperationalAssignmentEntity> overlay(AssignmentPlanEntity plan,List<OperationalAssignmentEntity> current) {
        Revision r=openRevision(plan.id);if(r==null)return current;
        Map<UUID,OperationalAssignmentEntity> map=current.stream().collect(Collectors.toMap(a->a.shiftOccurrenceId,a->a,(a,b)->a,LinkedHashMap::new));
        Instant now=now();Duration margin=margin();
        List<Entry> entries=entries(r);
        Map<UUID,ShiftOccurrenceEntity> shifts=entryShifts(r);
        for(Entry e:entries) {
            ShiftOccurrenceEntity shift=shifts.get(e.shiftId);
            if(shift==null||!shift.required||!editable(shift.startsAt,now,margin))continue;
            if(e.employeeId==null){map.remove(e.shiftId);continue;}
            map.put(e.shiftId,view(plan,e,map.get(e.shiftId)));
        }
        return new ArrayList<>(map.values());
    }
    /** El cambio recién guardado de un turno, con la misma vista que arma overlay, sin releer el resto del Borrador. */
    public OperationalAssignmentEntity proposal(AssignmentPlanEntity plan,Entry e) { return view(plan,e,active(plan,e.shiftId)); }
    private static OperationalAssignmentEntity view(AssignmentPlanEntity plan,Entry e,OperationalAssignmentEntity before) {
        OperationalAssignmentEntity view=new OperationalAssignmentEntity();view.id=before==null?e.id:before.id;view.instanceCountryId=plan.instanceCountryId;
        view.assignmentPlanId=plan.id;view.shiftOccurrenceId=e.shiftId;view.employeeId=before==null?null:before.employeeId;view.actualEmployeeId=e.employeeId;
        view.status="DRAFT";view.compatibilityIndex=e.ic;view.idScore=e.idScore;view.warningJson=e.warningJson;
        view.assignedByUsername=e.modifiedBy;view.assignedAt=e.modifiedAt;view.reassignmentReason=e.reason;return view;
    }
    public void audit(AssignmentPlanEntity plan,UUID shift,String type,UUID before,UUID after,String actor,String reason,Object payload) {
        AssignmentEventEntity event=new AssignmentEventEntity();event.instanceCountryId=plan.instanceCountryId;event.assignmentPlanId=plan.id;
        event.shiftOccurrenceId=shift;event.eventType=type;event.originalEmployeeId=before;event.newEmployeeId=after;
        event.actorUsername=actor;event.reason=reason;event.payloadJson=json(payload);event.occurredAt=now();event.persist();
    }
    public record PublishedAssignment(UUID assignmentId,UUID shiftOccurrenceId,UUID originalEmployeeId,UUID employeeId,String employeeName,String status,
        BigDecimal ic,BigDecimal idScore,String warnings,String modifiedBy,Instant modifiedAt,String compatibilityEvidenceJson) {}
    public record PublicationDto(int version,boolean active,Instant publishedAt,String publishedBy,Instant modifiedAt,String modifiedBy,LocalDate effectiveFrom,String reason) {}
    public List<PublicationDto> history(UUID planId) {
        // Solo las columnas de la lista: cada versión guarda una foto completa del plan (~1-2 MB) que aquí no se usa.
        return em.createQuery("select p.version,p.active,p.publishedAt,p.publishedBy,p.modifiedAt,p.modifiedBy,p.effectiveFrom,p.reason "
            +"from AssignmentPublication p where p.instanceCountryId=:ic and p.planId=:plan order by p.version desc",Object[].class)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("plan",planId).getResultList().stream()
            .map(r->new PublicationDto((Integer)r[0],(Boolean)r[1],(Instant)r[2],(String)r[3],(Instant)r[4],(String)r[5],(LocalDate)r[6],(String)r[7])).toList();
    }
    /** Cada cuántas versiones se guarda la foto completa. Entre una y otra, cada versión guarda solo lo que cambió. */
    static final int FULL_EVERY = 20;
    /** Un cambio más grande que esto (p. ej. una revisión con miles de turnos) se guarda como foto completa. */
    static final int MAX_DELTA_CHARS = 256 * 1024;
    static final String FULL = "FULL", DELTA = "DELTA";

    /** Contenido de la semana tal como lo guarda una foto completa: asignaciones vigentes y turnos del plan. */
    record Content(ArrayNode assignments, ArrayNode shifts) {}
    /** Estado armado de una versión: asignaciones y turnos por id, y la versión FULL desde la que se armó. */
    private record State(int fullVersion, Map<String,JsonNode> assignments, Map<String,JsonNode> shifts) {}

    /**
     * Foto completa de la versión pedida. Las versiones FULL se devuelven tal como se guardaron; las DELTA se arman
     * desde la última FULL anterior aplicando los cambios en orden.
     */
    public String historicalSnapshot(UUID planId,int version) {
        List<Object[]> rows=em.createQuery("select p.snapshotKind,p.snapshotJson from AssignmentPublication p where p.instanceCountryId=:ic and p.planId=:plan and p.version=:v",Object[].class)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("plan",planId).setParameter("v",version).getResultList();
        if(rows.isEmpty())throw new jakarta.ws.rs.NotFoundException("Publicación no encontrada");
        if(!DELTA.equals(rows.getFirst()[0]))return (String)rows.getFirst()[1];
        State state=state(planId,version,true);
        ObjectNode out=(ObjectNode)tree((String)rows.getFirst()[1]);
        out.remove(List.of("kind","baseVersion","assignmentsUpsert","assignmentsRemove","shiftsUpsert","shiftsRemove"));
        out.set("assignments",array(state.assignments()));out.set("shifts",array(state.shifts()));
        return json(out);
    }
    /** Lo que guardaría hoy una foto completa del plan. Valores pasados por JSON para compararlos con lo guardado. */
    Content content(AssignmentPlanEntity plan) {
        List<OperationalAssignmentEntity> rows=active(plan);
        Set<UUID> employees=rows.stream().map(OperationalAssignmentEntity::effectiveEmployeeId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,String> names=employees.isEmpty()?Map.of():EmployeeOperationalSnapshot.<EmployeeOperationalSnapshot>list("instanceCountryId=?1 and employeeId in ?2",plan.instanceCountryId,employees)
            .stream().collect(Collectors.toMap(e->e.employeeId,e->e.fullName));
        List<PublishedAssignment> assignments=rows.stream().map(a->new PublishedAssignment(a.id,a.shiftOccurrenceId,a.employeeId,a.effectiveEmployeeId(),names.get(a.effectiveEmployeeId()),a.status,
            a.compatibilityIndex,a.idScore,a.warningJson,a.actualAssignedByUsername!=null?a.actualAssignedByUsername:a.assignedByUsername,
            a.actualAssignedAt!=null?a.actualAssignedAt:a.assignedAt,a.compatibilityEvidenceJson)).toList();
        return new Content((ArrayNode)tree(json(assignments)),(ArrayNode)tree(json(planShifts(plan))));
    }
    public void capture(AssignmentPlanEntity plan,String actor,String reason,Revision revision) {
        if(!"PUBLISHED".equals(plan.status))return;
        em.flush();
        Publication.<Publication>list("instanceCountryId=?1 and planId=?2 and active=true",tenant.instanceCountryId(),plan.id)
            .forEach(previous->previous.active=false);
        em.flush(); // Release the unique active-version slot before inserting its successor.
        int version=++plan.publicationVersion;
        Content content=content(plan);
        Publication p=new Publication();p.instanceCountryId=plan.instanceCountryId;p.planId=plan.id;p.version=version;p.active=true;
        p.publishedAt=now();p.publishedBy=actor;p.modifiedBy=revision==null?actor:revision.modifiedBy;
        p.modifiedAt=revision==null?p.publishedAt:revision.modifiedAt;p.effectiveFrom=revision==null?p.publishedAt.atZone(ZONE).toLocalDate():editableFrom();
        if(revision==null&&"Publicación inicial".equals(reason)) active(plan).stream().filter(a->a.assignedAt!=null&&a.assignedByUsername!=null)
            .max(Comparator.comparing(a->a.assignedAt)).ifPresent(a->{p.modifiedBy=a.assignedByUsername;p.modifiedAt=a.assignedAt;});
        Map<String,Object> header=new LinkedHashMap<>();
        header.put("planId",plan.id);header.put("companyId",plan.companyId);header.put("weekStart",plan.weekStart);header.put("version",version);
        header.put("publishedBy",actor);header.put("publishedAt",p.publishedAt);header.put("effectiveFrom",p.effectiveFrom);
        p.reason=reason;p.snapshotKind=FULL;p.snapshotJson=null;
        // Base: la versión anterior armada. Sin ella (primera versión, historial dañado) o cada FULL_EVERY versiones, foto completa.
        State base=version>1?state(plan.id,version-1,false):null;
        if(base!=null&&version-base.fullVersion()<FULL_EVERY){
            ObjectNode delta=mapper.valueToTree(header);delta.put("kind",DELTA);delta.put("baseVersion",version-1);
            Map<String,JsonNode> assignments=byKey(content.assignments()),shifts=byKey(content.shifts());
            if(assignments!=null&&shifts!=null){
                diff(base.assignments(),assignments,delta,"assignments");diff(base.shifts(),shifts,delta,"shifts");
                String body=json(delta);
                if(body.length()<=MAX_DELTA_CHARS){p.snapshotKind=DELTA;p.snapshotJson=body;}
            }
        }
        if(p.snapshotJson==null){
            ObjectNode full=mapper.valueToTree(header);full.set("assignments",content.assignments());full.set("shifts",content.shifts());
            p.snapshotJson=json(full);
        }
        p.persist();
        plan.publishedAt=p.publishedAt;plan.publishedByUsername=actor;
        audit(plan,null,"ASSIGNMENT_PUBLICATION_ACTIVATED",null,null,actor,reason,Map.of("version",version,"publicationId",p.id));
        OutboxEvent.of(plan.instanceCountryId,"ASSIGNMENT_PLAN",plan.id,"ASSIGNMENT_PUBLICATION_ACTIVATED",
            json(Map.of("planId",plan.id,"version",version,"publishedAt",p.publishedAt))).persist();
    }
    /** Mensaje cuando el turno ya empezó o está dentro del margen previo a su inicio. */
    public String closedMessage() {
        long m=margin().toMinutes();
        return m==0?"El turno ya empezó: no se puede modificar desde Asignaciones. Use la cobertura de incidentes de Consola."
            :"El turno empieza en menos de "+(m%60==0?(m/60)+(m==60?" hora":" horas"):m+" minutos")+": no se puede modificar desde Asignaciones. Use la cobertura de incidentes de Consola.";
    }
    public String json(Object value) { try{return mapper.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("No se pudo serializar la publicación",e);} }
    private JsonNode tree(String value) { try{return mapper.readTree(value);}catch(Exception e){throw new IllegalStateException("No se pudo leer la publicación",e);} }

    /**
     * Arma la versión {@code version}: la última FULL hasta ella más los cambios siguientes, en orden.
     * Con {@code strict} un historial incompleto es un error; sin él devuelve null para que capture guarde una FULL.
     */
    private State state(UUID planId,int version,boolean strict) {
        Integer full=em.createQuery("select max(p.version) from AssignmentPublication p where p.instanceCountryId=:ic and p.planId=:plan and p.version<=:v and p.snapshotKind='FULL'",Integer.class)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("plan",planId).setParameter("v",version).getSingleResult();
        if(full==null)return broken(strict,version,"no hay una versión completa anterior");
        List<Object[]> chain=em.createQuery("select p.version,p.snapshotKind,p.snapshotJson from AssignmentPublication p where p.instanceCountryId=:ic and p.planId=:plan and p.version>=:from and p.version<=:to order by p.version",Object[].class)
            .setParameter("ic",tenant.instanceCountryId()).setParameter("plan",planId).setParameter("from",full).setParameter("to",version).getResultList();
        Map<String,JsonNode> assignments=null,shifts=null;int expected=full;
        for(Object[] row:chain){
            if((Integer)row[0]!=expected)return broken(strict,version,"falta la versión V"+expected);
            JsonNode node=tree((String)row[2]);
            if(expected==full){
                assignments=byKey(node.path("assignments"));shifts=byKey(node.path("shifts"));
                if(assignments==null||shifts==null)return broken(strict,version,"la versión V"+full+" no tiene el formato esperado");
            } else {
                if(!DELTA.equals(row[1]))return broken(strict,version,"la versión V"+expected+" no es un cambio");
                apply(assignments,node,"assignments");apply(shifts,node,"shifts");
            }
            expected++;
        }
        if(expected!=version+1)return broken(strict,version,"falta la versión V"+expected);
        return new State(full,assignments,shifts);
    }
    private State broken(boolean strict,int version,String why) {
        if(strict)throw conflict("La publicación V"+version+" no se puede reconstruir: "+why+" del historial.");
        return null;
    }
    /** Elementos por id (asignaciones nuevas: assignmentId; fotos migradas y turnos: id). Null si alguno no tiene id. */
    private static Map<String,JsonNode> byKey(JsonNode array) {
        if(!array.isArray())return null;
        Map<String,JsonNode> out=new LinkedHashMap<>();
        for(JsonNode item:array){
            JsonNode id=item.hasNonNull("assignmentId")?item.get("assignmentId"):item.get("id");
            if(id==null||id.isNull())return null;
            out.put(id.asText(),item);
        }
        return out;
    }
    private static void diff(Map<String,JsonNode> before,Map<String,JsonNode> after,ObjectNode delta,String name) {
        ArrayNode upsert=delta.putArray(name+"Upsert"),remove=delta.putArray(name+"Remove");
        after.forEach((id,item)->{if(!item.equals(before.get(id)))upsert.add(item);});
        before.keySet().forEach(id->{if(!after.containsKey(id))remove.add(id);});
    }
    private static void apply(Map<String,JsonNode> state,JsonNode delta,String name) {
        delta.path(name+"Remove").forEach(id->state.remove(id.asText()));
        Map<String,JsonNode> upserts=byKey(delta.path(name+"Upsert"));
        if(upserts!=null)state.putAll(upserts);
    }
    private ArrayNode array(Map<String,JsonNode> items) { ArrayNode out=mapper.createArrayNode();items.values().forEach(out::add);return out; }
}
