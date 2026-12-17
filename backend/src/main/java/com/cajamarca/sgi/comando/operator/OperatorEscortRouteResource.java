package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.security.IdentIdentity;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.Duration;
import java.util.*;

/** Mi Ruta: el propietario y la Instancia PE se derivan siempre del token IDENT. */
@Path("/api/v1/operator/escort")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class OperatorEscortRouteResource {
    private static final int MAX_POINTS = 17;
    private static final int MAX_PHOTO_BYTES = 5 * 1024 * 1024;
    static final int OBSERVATION_MIN = 10, OBSERVATION_MAX = 500, SUSPEND_REASON_MAX = 200;

    @Inject OperatorContext context;
    @Inject TenantContext tenant;
    @Inject SecurityIdentity identity;
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    @Inject StorageService storage;

    @org.jboss.resteasy.reactive.server.ServerExceptionMapper
    public Response mapError(WebApplicationException error) { return OperatorErrors.withMessage(error); }

    private UUID employee() {
        if (!IdentIdentity.isEscortLeader(identity)) throw new ForbiddenException("Mi Ruta requiere el cargo Escolta Líder");
        return context.employee();
    }

    @GET @Path("/routes")
    public Map<String,Object> list(@QueryParam("cursor") String cursor, @DefaultValue("20") @QueryParam("limit") int limit) {
        UUID owner = employee();
        if (limit < 1 || limit > 50) throw new BadRequestException("limit debe estar entre 1 y 50");
        List<?> rows;
        String base = "select id,name,status,revision,updated_at,(select count(*) from escort_route_point p where p.route_id=r.id) from escort_route r where instance_country_id=:tenant and owner_employee_id=:owner and status<>'INACTIVE'";
        if (cursor == null || cursor.isBlank()) {
            rows = em.createNativeQuery(base + " order by updated_at desc,id desc limit :max")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner).setParameter("max",limit+1).getResultList();
        } else {
            Cursor c = decodeCursor(cursor);
            rows = em.createNativeQuery(base + " and (updated_at<:at or (updated_at=:at and id<:id)) order by updated_at desc,id desc limit :max")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner).setParameter("at",c.at).setParameter("id",c.id)
                .setParameter("max",limit+1).getResultList();
        }
        boolean more = rows.size() > limit;
        List<Map<String,Object>> items = new ArrayList<>();
        for (int i=0;i<Math.min(limit,rows.size());i++) {
            Object[] r=(Object[])rows.get(i);
            UUID id=uuid(r[0]);
            Map<String,Object> item=new LinkedHashMap<>();
            item.put("routeId",id); item.put("name",r[1]); item.put("status",r[2]); item.put("revision",r[3]);
            item.put("updatedAt",instant(r[4])); item.put("pointCount",((Number)r[5]).longValue()); item.put("activeRunId",activeRun(id));
            items.add(item);
        }
        String next = more && !items.isEmpty() ? encodeCursor(instant(((Object[])rows.get(limit-1))[4]),uuid(((Object[])rows.get(limit-1))[0])) : null;
        Map<String,Object> page=new LinkedHashMap<>();
        page.put("items",items); page.put("hasMore",more); page.put("nextCursor",next);
        return page;
    }

    @GET @Path("/routes/{routeId}")
    public Map<String,Object> detail(@PathParam("routeId") UUID routeId) {
        UUID owner=employee();
        Object[] r=route(routeId,owner,false);
        return detailOf(r);
    }

    @PUT @Path("/routes/{routeId}") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public Response upsert(@PathParam("routeId") UUID routeId, JsonNode body) {
        UUID owner=employee();
        em.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(:key,0))")
            .setParameter("key",tenant.instanceCountryId()+":escort-route:"+routeId).getSingleResult();
        if(body==null || !body.isObject()) throw new BadRequestException("Ruta inválida");
        int revision=requiredInt(body,"revision");
        String name=text(body,"name",120,true);
        List<Point> points=parsePoints(body.path("points"));
        String payloadHash=sha256((name+"\n"+canonicalPoints(points)).getBytes(StandardCharsets.UTF_8));
        Object[] existing=route(routeId,owner,true,false);
        boolean created=existing==null;
        if(created) {
            if(!em.createNativeQuery("select 1 from escort_route where id=:id").setParameter("id",routeId).setMaxResults(1).getResultList().isEmpty())
                throw new NotFoundException("Ruta no disponible");
            if(revision!=0) throw new ClientErrorException("La ruta cambió; actualiza el detalle",409);
            em.createNativeQuery("insert into escort_route(id,instance_country_id,owner_employee_id,name,status,revision,payload_hash) values(:id,:tenant,:owner,:name,:status,1,:hash)")
                .setParameter("id",routeId).setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner)
                .setParameter("name",name).setParameter("status",ready(points)?"READY":"DRAFT").setParameter("hash",payloadHash).executeUpdate();
        } else {
            int current=((Number)existing[4]).intValue();
            if(revision==current-1 && payloadHash.equals(existing[5])) return Response.ok(detailOf(existing)).build();
            if(revision!=current) throw new ClientErrorException("La ruta cambió; actualiza el detalle",409);
            if(activeRun(routeId)!=null) throw new ClientErrorException("Finaliza el recorrido antes de editar la ruta",409);
            em.createNativeQuery("update escort_route set name=:name,status=:status,revision=revision+1,payload_hash=:hash,updated_at=now() where id=:id and instance_country_id=:tenant and owner_employee_id=:owner")
                .setParameter("name",name).setParameter("status",ready(points)?"READY":"DRAFT").setParameter("hash",payloadHash)
                .setParameter("id",routeId).setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner).executeUpdate();
        }
        Map<UUID,Object[]> photos=new HashMap<>();
        List<?> prior=em.createNativeQuery("select id,photo_bucket,photo_key,photo_content_type,photo_sha256 from escort_route_point where route_id=:route")
            .setParameter("route",routeId).getResultList();
        for(Object row:prior) { Object[] p=(Object[])row; photos.put(uuid(p[0]),p); }
        em.createNativeQuery("delete from escort_route_point where route_id=:route").setParameter("route",routeId).executeUpdate();
        for(Point p:points) {
            Object[] photo=photos.get(p.id);
            em.createNativeQuery("insert into escort_route_point(route_id,id,kind,point_order,name,description,latitude,longitude,photo_bucket,photo_key,photo_content_type,photo_sha256) values(:route,:id,:kind,:ord,:name,:description,:lat,:lng,:bucket,:key,:type,:sha)")
                .setParameter("route",routeId).setParameter("id",p.id).setParameter("kind",p.kind).setParameter("ord",p.order)
                .setParameter("name",p.name).setParameter("description",p.description).setParameter("lat",p.latitude).setParameter("lng",p.longitude)
                .setParameter("bucket",photo==null?null:photo[1]).setParameter("key",photo==null?null:photo[2])
                .setParameter("type",photo==null?null:photo[3]).setParameter("sha",photo==null?null:photo[4]).executeUpdate();
        }
        return Response.status(created?201:200).entity(detailOf(route(routeId,owner,false))).build();
    }

    /**
     * CORE 0062: elimina la ruta (baja lógica). Pasa a INACTIVE y deja de listarse; no se borran puntos ni recorridos.
     * Idempotente: una ruta ya eliminada, o que no existe para el escolta, responde 204 para que la app no reintente.
     */
    @DELETE @Path("/routes/{routeId}") @Transactional
    public Response delete(@PathParam("routeId") UUID routeId) {
        UUID owner=employee();
        em.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(:key,0))")
            .setParameter("key",tenant.instanceCountryId()+":escort-route:"+routeId).getSingleResult();
        if(route(routeId,owner,true,false)==null) return Response.noContent().build();
        if(activeRun(routeId)!=null) throw new ClientErrorException("Finaliza el recorrido antes de eliminar la ruta",409);
        em.createNativeQuery("update escort_route set status='INACTIVE',inactivated_at=now(),updated_at=now() where id=:id and instance_country_id=:tenant and owner_employee_id=:owner")
            .setParameter("id",routeId).setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner).executeUpdate();
        return Response.noContent().build();
    }

    @PUT @Path("/routes/{routeId}/points/{pointId}/photo")
    @Consumes({"image/jpeg","image/webp"}) @Transactional
    public Map<String,Object> uploadPhoto(@PathParam("routeId") UUID routeId,@PathParam("pointId") UUID pointId,
          @HeaderParam("Content-Type") String contentType,@HeaderParam("X-Content-SHA256") String expected,byte[] bytes) {
        UUID owner=employee(); route(routeId,owner,true);
        if(activeRun(routeId)!=null) throw new ClientErrorException("La ruta está en ejecución",409);
        Object[] p=point(routeId,pointId);
        if(bytes==null || bytes.length==0 || bytes.length>MAX_PHOTO_BYTES) throw new BadRequestException("Foto inválida o demasiado grande");
        String type=contentType==null?"":contentType.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        if(!validImage(bytes,type)) throw new BadRequestException("Formato de foto no válido");
        String hash=sha256(bytes);
        if(expected==null || !hash.equalsIgnoreCase(expected.trim())) throw new BadRequestException("SHA-256 de foto no coincide");
        if(hash.equals(p[4])) return Map.of("pointId",pointId,"photoSha256",hash,"photoAvailable",true);
        String bucket=storage.evidenceBucket();
        String key="escort-routes/"+tenant.instanceCountryId()+"/"+routeId+"/"+pointId+"/"+hash+(type.equals("image/webp")?".webp":".jpg");
        storage.put(bucket,key,bytes,type);
        em.createNativeQuery("update escort_route_point set photo_bucket=:bucket,photo_key=:key,photo_content_type=:type,photo_sha256=:sha where route_id=:route and id=:point")
            .setParameter("bucket",bucket).setParameter("key",key).setParameter("type",type).setParameter("sha",hash)
            .setParameter("route",routeId).setParameter("point",pointId).executeUpdate();
        em.createNativeQuery("update escort_route set updated_at=now() where id=:route and instance_country_id=:tenant")
            .setParameter("route",routeId).setParameter("tenant",tenant.instanceCountryId()).executeUpdate();
        return Map.of("pointId",pointId,"photoSha256",hash,"photoAvailable",true);
    }

    @GET @Path("/routes/{routeId}/points/{pointId}/photo") @Produces("image/*")
    public Response photo(@PathParam("routeId") UUID routeId,@PathParam("pointId") UUID pointId) {
        route(routeId,employee(),false);
        Object[] p=point(routeId,pointId);
        if(p[1]==null || p[2]==null) throw new NotFoundException("Foto no disponible");
        return Response.ok(storage.read(p[1].toString(),p[2].toString())).type(p[3].toString())
            .header(HttpHeaders.ETAG,p[4]).header(HttpHeaders.CACHE_CONTROL,"private, no-store").build();
    }

    @POST @Path("/routes/{routeId}/runs") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public Response start(@PathParam("routeId") UUID routeId,JsonNode body) {
        UUID owner=employee();
        em.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(:key,0))")
            .setParameter("key",tenant.instanceCountryId()+":escort-run:"+owner).getSingleResult();
        Object[] r=route(routeId,owner,true);
        if(!"READY".equals(r[3])) throw new ClientErrorException("Completa la ruta antes de iniciarla",409);
        UUID runId=requiredUuid(body,"runId"), assignmentId=requiredUuid(body,"assignmentId");
        Instant startedAt=requiredTime(body,"startedAt");
        Object[] prior=run(runId,owner,false);
        if(prior!=null) {
            if(!routeId.equals(uuid(prior[2])) || !assignmentId.equals(uuid(prior[3])) || !startedAt.equals(instant(prior[5]))) throw new ClientErrorException("runId ya corresponde a otro recorrido",409);
            return Response.ok(runResponse(prior)).build();
        }
        if(!em.createNativeQuery("select 1 from escort_route_run where id=:id").setParameter("id",runId).setMaxResults(1).getResultList().isEmpty())
            throw new NotFoundException("Recorrido no disponible");
        context.assignment(assignmentId,owner);
        // La app guarda el recorrido sin señal y lo envía después: se acepta un inicio de hasta 30 días atrás (igual que
        // posiciones y cierre) y la asignación se valida a la hora en que empezó el recorrido, no a la hora del envío.
        if(startedAt.isAfter(Instant.now().plus(Duration.ofMinutes(5))) || startedAt.isBefore(Instant.now().minus(Duration.ofDays(30)))) throw new BadRequestException("Hora de inicio inválida");
        List<?> valid=em.createNativeQuery("select 1 from operational_assignment a join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id where a.id=:assignment and a.instance_country_id=:tenant and p.status in ('PUBLISHED','CLOSED') and s.starts_at<=cast(:startedAt as timestamptz)+interval '59 minutes' and s.ends_at>cast(:startedAt as timestamptz)")
            .setParameter("assignment",assignmentId).setParameter("tenant",tenant.instanceCountryId())
            .setParameter("startedAt",java.sql.Timestamp.from(startedAt)).setMaxResults(1).getResultList();
        if(valid.isEmpty()) throw new ForbiddenException("No tenías una asignación habilitada a la hora de inicio del recorrido");
        if(activeRunForEmployee(owner)!=null) throw new ClientErrorException("Ya tienes un recorrido abierto; reanúdalo o finalízalo",409);
        em.createNativeQuery("insert into escort_route_run(id,instance_country_id,route_id,employee_id,assignment_id,route_revision,status,started_at) values(:id,:tenant,:route,:owner,:assignment,:revision,'ACTIVE',:at)")
            .setParameter("id",runId).setParameter("tenant",tenant.instanceCountryId()).setParameter("route",routeId).setParameter("owner",owner)
            .setParameter("assignment",assignmentId).setParameter("revision",r[4]).setParameter("at",startedAt).executeUpdate();
        return Response.status(201).entity(runResponse(run(runId,owner,false))).build();
    }

    @POST @Path("/runs/{runId}/positions") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public Map<String,Object> positions(@PathParam("runId") UUID runId,JsonNode body) {
        Object[] run=run(runId,employee(),true);
        if(run==null) throw new NotFoundException("Recorrido no disponible");
        JsonNode samples=body==null?null:body.path("samples");
        if(samples==null || !samples.isArray() || samples.isEmpty() || samples.size()>100) throw new BadRequestException("Envía entre 1 y 100 posiciones");
        Set<UUID> seen=new HashSet<>(); List<UUID> accepted=new ArrayList<>(), duplicates=new ArrayList<>();
        Instant previous=null;
        for(JsonNode sample:samples) {
            UUID sampleId=requiredUuid(sample,"sampleId");
            if(!seen.add(sampleId)) throw new BadRequestException("sampleId duplicado en el lote");
            Instant at=requiredTime(sample,"capturedAt");
            double lat=coordinate(sample,"latitude",-90,90),lng=coordinate(sample,"longitude",-180,180);
            double accuracy=coordinate(sample,"accuracyMeters",0,10000);
            if(previous!=null && at.isBefore(previous)) throw new BadRequestException("Las posiciones deben venir ordenadas");
            previous=at;
            if(at.isBefore(instant(run[5]).minus(Duration.ofMinutes(2))) || at.isAfter(Instant.now().plus(Duration.ofMinutes(5))) || at.isBefore(Instant.now().minus(Duration.ofDays(30))) || (run[6]!=null && at.isAfter(instant(run[6]).plus(Duration.ofMinutes(2)))))
                throw new BadRequestException("Fecha de posición fuera del recorrido");
            if("SUSPENDED".equals(run[7]) && at.isAfter(instant(run[8]).plus(Duration.ofMinutes(2))))
                throw new BadRequestException("El recorrido está suspendido");
            List<?> existing=em.createNativeQuery("select latitude,longitude,accuracy_meters,captured_at from escort_route_position where run_id=:run and sample_id=:sample")
                .setParameter("run",runId).setParameter("sample",sampleId).getResultList();
            if(!existing.isEmpty()) {
                Object[] p=(Object[])existing.get(0);
                if(Math.abs(((Number)p[0]).doubleValue()-lat)>0.00000011 || Math.abs(((Number)p[1]).doubleValue()-lng)>0.00000011 || Math.abs(((Number)p[2]).doubleValue()-accuracy)>0.011 || !at.equals(instant(p[3])))
                    throw new ClientErrorException("sampleId ya existe con otra posición",409);
                duplicates.add(sampleId); continue;
            }
            em.createNativeQuery("insert into escort_route_position(run_id,sample_id,captured_at,latitude,longitude,accuracy_meters) values(:run,:sample,:at,:lat,:lng,:accuracy)")
                .setParameter("run",runId).setParameter("sample",sampleId).setParameter("at",at).setParameter("lat",lat).setParameter("lng",lng).setParameter("accuracy",accuracy).executeUpdate();
            accepted.add(sampleId);
        }
        return Map.of("acceptedSampleIds",accepted,"duplicateSampleIds",duplicates,"rejected",List.of());
    }

    @POST @Path("/runs/{runId}/finish") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public Map<String,Object> finish(@PathParam("runId") UUID runId,JsonNode body) {
        Object[] r=run(runId,employee(),true);
        if(r==null) throw new NotFoundException("Recorrido no disponible");
        Instant finishedAt=requiredTime(body,"finishedAt");
        Closure closure=closure(body);
        if(r[6]!=null) {
            if(!finishedAt.equals(instant(r[6]))) throw new ClientErrorException("El recorrido ya se cerró en otra hora",409);
            return runResponse(r);
        }
        if(finishedAt.isBefore(instant(r[5])) || finishedAt.isAfter(Instant.now().plus(Duration.ofMinutes(5))) || finishedAt.isBefore(Instant.now().minus(Duration.ofDays(30)))) throw new BadRequestException("Hora de fin inválida");
        long pausedSeconds=((Number)r[9]).longValue();
        if("SUSPENDED".equals(r[7])) {
            // Finalizar desde la pausa: la pausa abierta termina con el cierre.
            Instant suspendedAt=instant(r[8]);
            if(finishedAt.isBefore(suspendedAt)) throw new BadRequestException("Hora de fin anterior a la suspensión");
            closePause(runId,suspendedAt,finishedAt);
            pausedSeconds+=Duration.between(suspendedAt,finishedAt).getSeconds();
        }
        em.createNativeQuery("update escort_route_run set status='FINISHED',finished_at=:at,finished_received_at=now(),suspended_at=null,paused_seconds=:paused,completed=:completed,observation=:observation where id=:id and instance_country_id=:tenant")
            .setParameter("at",finishedAt).setParameter("paused",pausedSeconds).setParameter("completed",closure.completed())
            .setParameter("observation",closure.observation()).setParameter("id",runId).setParameter("tenant",tenant.instanceCountryId()).executeUpdate();
        return runResponse(run(runId,employee(),false));
    }

    /** CORE 0060: pausa reanudable. Idempotente por runId y suspendedAt. */
    @POST @Path("/runs/{runId}/suspend") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public Map<String,Object> suspend(@PathParam("runId") UUID runId,JsonNode body) {
        Object[] r=run(runId,employee(),true);
        if(r==null) throw new NotFoundException("Recorrido no disponible");
        Instant suspendedAt=requiredTime(body,"suspendedAt");
        String reason=text(body,"reason",SUSPEND_REASON_MAX,false);
        if("SUSPENDED".equals(r[7])) {
            if(!suspendedAt.equals(instant(r[8]))) throw new ClientErrorException("El recorrido ya está suspendido desde otra hora",409);
            return runResponse(r);
        }
        if(!"ACTIVE".equals(r[7])) throw new ClientErrorException("El recorrido ya finalizó",409);
        if(suspendedAt.isBefore(instant(r[5])) || suspendedAt.isAfter(Instant.now().plus(Duration.ofMinutes(5))) || suspendedAt.isBefore(lastResume(runId)))
            throw new BadRequestException("Hora de suspensión inválida");
        em.createNativeQuery("insert into escort_route_run_pause(run_id,suspended_at,reason) values(:run,:at,:reason)")
            .setParameter("run",runId).setParameter("at",suspendedAt).setParameter("reason",reason.isEmpty()?null:reason).executeUpdate();
        em.createNativeQuery("update escort_route_run set status='SUSPENDED',suspended_at=:at where id=:id and instance_country_id=:tenant")
            .setParameter("at",suspendedAt).setParameter("id",runId).setParameter("tenant",tenant.instanceCountryId()).executeUpdate();
        return runResponse(run(runId,employee(),false));
    }

    /** CORE 0061: retoma un recorrido suspendido. Idempotente por runId y resumedAt. */
    @POST @Path("/runs/{runId}/resume") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public Map<String,Object> resume(@PathParam("runId") UUID runId,JsonNode body) {
        Object[] r=run(runId,employee(),true);
        if(r==null) throw new NotFoundException("Recorrido no disponible");
        Instant resumedAt=requiredTime(body,"resumedAt");
        if("ACTIVE".equals(r[7])) {
            if(!resumedAt.equals(lastResume(runId))) throw new ClientErrorException("El recorrido no está suspendido",409);
            return runResponse(r);
        }
        if(!"SUSPENDED".equals(r[7])) throw new ClientErrorException("El recorrido ya finalizó",409);
        Instant suspendedAt=instant(r[8]);
        if(resumedAt.isBefore(suspendedAt) || resumedAt.isAfter(Instant.now().plus(Duration.ofMinutes(5)))) throw new BadRequestException("Hora de reanudación inválida");
        closePause(runId,suspendedAt,resumedAt);
        em.createNativeQuery("update escort_route_run set status='ACTIVE',suspended_at=null,paused_seconds=paused_seconds+:seconds where id=:id and instance_country_id=:tenant")
            .setParameter("seconds",Duration.between(suspendedAt,resumedAt).getSeconds()).setParameter("id",runId)
            .setParameter("tenant",tenant.instanceCountryId()).executeUpdate();
        return runResponse(run(runId,employee(),false));
    }

    record Closure(boolean completed,String observation) {}
    /** Cierre del recorrido: sin `completed` se asume completo (clientes anteriores); incompleto exige observación. */
    static Closure closure(JsonNode body) {
        JsonNode flag=body==null?null:body.get("completed");
        if(flag!=null && !flag.isNull() && !flag.isBoolean()) throw new BadRequestException("completed inválido");
        boolean completed=flag==null || flag.isNull() || flag.asBoolean();
        String observation=text(body,"observation",OBSERVATION_MAX,false);
        if(!completed && observation.length()<OBSERVATION_MIN) throw new BadRequestException("La observación es obligatoria (mínimo "+OBSERVATION_MIN+" caracteres)");
        return new Closure(completed,observation.isEmpty()?null:observation);
    }

    private void closePause(UUID runId,Instant suspendedAt,Instant resumedAt) {
        em.createNativeQuery("update escort_route_run_pause set resumed_at=:resumed,resumed_received_at=now() where run_id=:run and suspended_at=:suspended and resumed_at is null")
            .setParameter("resumed",resumedAt).setParameter("run",runId).setParameter("suspended",suspendedAt).executeUpdate();
    }

    /** Fin de la última pausa (o el epoch si nunca se suspendió). */
    private Instant lastResume(UUID runId) {
        List<?> rows=em.createNativeQuery("select max(resumed_at) from escort_route_run_pause where run_id=:run").setParameter("run",runId).getResultList();
        Object value=rows.isEmpty()?null:rows.get(0);
        return value==null?Instant.EPOCH:instant(value);
    }

    record Point(UUID id,String kind,int order,String name,String description,double latitude,double longitude) {}
    static List<Point> parsePoints(JsonNode array) {
        if(!array.isArray() || array.size()>MAX_POINTS) throw new BadRequestException("La ruta admite hasta 15 hitos");
        List<Point> result=new ArrayList<>(); Set<UUID> ids=new HashSet<>(); int start=0,finish=0,waypoints=0;
        for(int i=0;i<array.size();i++) {
            JsonNode p=array.get(i); UUID id=requiredUuid(p,"pointId");
            if(!ids.add(id)) throw new BadRequestException("Punto repetido");
            String kind=text(p,"kind",16,true).toUpperCase(Locale.ROOT);
            if(!Set.of("START","WAYPOINT","FINISH").contains(kind)) throw new BadRequestException("Tipo de punto inválido");
            int order=requiredInt(p,"order"); if(order!=i) throw new BadRequestException("Orden de puntos inválido");
            if("START".equals(kind)) { start++; if(i!=0) throw new BadRequestException("Inicio debe ser el primer punto"); }
            if("FINISH".equals(kind)) { finish++; if(i!=array.size()-1) throw new BadRequestException("Fin debe ser el último punto"); }
            if("WAYPOINT".equals(kind)) waypoints++;
            result.add(new Point(id,kind,order,text(p,"name",120,true),text(p,"description",200,false),coordinate(p,"latitude",-90,90),coordinate(p,"longitude",-180,180)));
        }
        if(start>1 || finish>1 || waypoints>15 || (result.size()>0 && start!=1)) throw new BadRequestException("Estructura de ruta inválida");
        return result;
    }
    private static boolean ready(List<Point> points) { return points.size()>=2 && "START".equals(points.get(0).kind) && "FINISH".equals(points.get(points.size()-1).kind); }
    private static String canonicalPoints(List<Point> points) { return points.toString(); }
    private static String text(JsonNode node,String field,int max,boolean required) {
        String value=node==null||node.path(field).isMissingNode()||node.path(field).isNull()?"":node.path(field).asText().trim();
        if((required&&value.isEmpty())||value.length()>max) throw new BadRequestException(field+" inválido");
        return value;
    }
    private static int requiredInt(JsonNode node,String field) {
        if(node==null || !node.path(field).isIntegralNumber()) throw new BadRequestException(field+" inválido");
        return node.path(field).asInt();
    }
    private static UUID requiredUuid(JsonNode node,String field) { try { return UUID.fromString(text(node,field,36,true)); } catch(IllegalArgumentException e) { throw new BadRequestException(field+" inválido"); } }
    private static Instant requiredTime(JsonNode node,String field) { try { return Instant.parse(text(node,field,40,true)); } catch(RuntimeException e) { throw new BadRequestException(field+" inválido"); } }
    private static double coordinate(JsonNode node,String field,double min,double max) {
        if(node==null || !node.path(field).isNumber()) throw new BadRequestException(field+" inválido");
        double value=node.path(field).asDouble(); if(!Double.isFinite(value)||value<min||value>max) throw new BadRequestException(field+" inválido");
        return value;
    }
    private static boolean validImage(byte[] data,String type) {
        if("image/jpeg".equals(type)) return data.length>=4 && (data[0]&255)==0xff && (data[1]&255)==0xd8 && (data[data.length-2]&255)==0xff && (data[data.length-1]&255)==0xd9;
        return "image/webp".equals(type) && data.length>=12 && new String(data,0,4,StandardCharsets.US_ASCII).equals("RIFF") && new String(data,8,4,StandardCharsets.US_ASCII).equals("WEBP");
    }
    private static String sha256(byte[] bytes) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); } catch(Exception e) { throw new IllegalStateException(e); } }
    private Object[] route(UUID id,UUID owner,boolean lock) { return route(id,owner,lock,true); }
    /** Las rutas eliminadas (INACTIVE) no existen para el dispositivo: detalle, edición, fotos e inicio responden 404. */
    private Object[] route(UUID id,UUID owner,boolean lock,boolean required) {
        List<?> rows=em.createNativeQuery("select id,instance_country_id,owner_employee_id,status,revision,payload_hash,name,updated_at from escort_route where id=:id and instance_country_id=:tenant and owner_employee_id=:owner and status<>'INACTIVE'"+(lock?" for update":""))
            .setParameter("id",id).setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner).getResultList();
        if(rows.isEmpty()) { if(required) throw new NotFoundException("Ruta no disponible"); return null; }
        return (Object[])rows.get(0);
    }
    private Object[] point(UUID routeId,UUID pointId) {
        List<?> rows=em.createNativeQuery("select id,photo_bucket,photo_key,photo_content_type,photo_sha256 from escort_route_point where route_id=:route and id=:point")
            .setParameter("route",routeId).setParameter("point",pointId).getResultList();
        if(rows.isEmpty()) throw new NotFoundException("Punto no disponible"); return (Object[])rows.get(0);
    }
    private Object[] run(UUID id,UUID owner,boolean lock) {
        List<?> rows=em.createNativeQuery("select id,employee_id,route_id,assignment_id,route_revision,started_at,finished_at,status,suspended_at,paused_seconds,completed,observation from escort_route_run where id=:id and instance_country_id=:tenant and employee_id=:owner"+(lock?" for update":""))
            .setParameter("id",id).setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner).getResultList();
        return rows.isEmpty()?null:(Object[])rows.get(0);
    }
    private UUID activeRun(UUID routeId) {
        List<?> rows=em.createNativeQuery("select id from escort_route_run where instance_country_id=:tenant and route_id=:route and status in ('ACTIVE','SUSPENDED')")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("route",routeId).setMaxResults(1).getResultList();
        return rows.isEmpty()?null:uuid(rows.get(0));
    }
    private UUID activeRunForEmployee(UUID owner) {
        List<?> rows=em.createNativeQuery("select id from escort_route_run where instance_country_id=:tenant and employee_id=:owner and status in ('ACTIVE','SUSPENDED')")
            .setParameter("tenant",tenant.instanceCountryId()).setParameter("owner",owner).setMaxResults(1).getResultList();
        return rows.isEmpty()?null:uuid(rows.get(0));
    }
    private Map<String,Object> detailOf(Object[] route) {
        UUID id=uuid(route[0]);
        List<?> rows=em.createNativeQuery("select id,kind,point_order,name,description,latitude,longitude,photo_sha256 from escort_route_point where route_id=:route order by point_order")
            .setParameter("route",id).getResultList();
        List<Map<String,Object>> points=new ArrayList<>();
        for(Object row:rows) { Object[] p=(Object[])row; Map<String,Object> item=new LinkedHashMap<>();
            item.put("pointId",uuid(p[0])); item.put("kind",p[1]); item.put("order",((Number)p[2]).intValue()); item.put("name",p[3]); item.put("description",p[4]);
            item.put("latitude",((Number)p[5]).doubleValue()); item.put("longitude",((Number)p[6]).doubleValue()); item.put("photoAvailable",p[7]!=null); item.put("photoSha256",p[7]); points.add(item); }
        Map<String,Object> detail=new LinkedHashMap<>(); detail.put("routeId",id); detail.put("name",route[6]); detail.put("status",route[3]);
        detail.put("revision",((Number)route[4]).intValue()); detail.put("updatedAt",instant(route[7])); detail.put("activeRunId",activeRun(id)); detail.put("points",points);
        return detail;
    }
    private static Map<String,Object> runResponse(Object[] r) {
        Map<String,Object> m=new LinkedHashMap<>(); m.put("runId",uuid(r[0])); m.put("status",r[7]); m.put("startedAt",instant(r[5]));
        m.put("finishedAt",r[6]==null?null:instant(r[6])); m.put("routeRevision",((Number)r[4]).intValue());
        m.put("suspendedAt",r[8]==null?null:instant(r[8])); m.put("pausedSeconds",((Number)r[9]).longValue());
        m.put("completed",r[10]); m.put("observation",r[11]); return m;
    }
    private static UUID uuid(Object value) { return value instanceof UUID u?u:UUID.fromString(value.toString()); }
    private static Instant instant(Object value) {
        if(value instanceof Instant i) return i;
        if(value instanceof java.sql.Timestamp t) return t.toInstant();
        if(value instanceof java.time.OffsetDateTime o) return o.toInstant();
        throw new IllegalStateException("Tipo de fecha no soportado: "+value.getClass().getName());
    }
    private record Cursor(Instant at,UUID id) {}
    private static String encodeCursor(Instant at,UUID id) { return Base64.getUrlEncoder().withoutPadding().encodeToString((at+"|"+id).getBytes(StandardCharsets.UTF_8)); }
    private static Cursor decodeCursor(String encoded) {
        try { String[] parts=new String(Base64.getUrlDecoder().decode(encoded),StandardCharsets.UTF_8).split("\\|",2); return new Cursor(Instant.parse(parts[0]),UUID.fromString(parts[1])); }
        catch(RuntimeException e) { throw new BadRequestException("Cursor inválido"); }
    }
}
