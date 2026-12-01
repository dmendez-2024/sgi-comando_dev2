package com.cajamarca.sgi.comando.coordination;

import com.cajamarca.sgi.comando.assignments.PostShiftTemplate;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.territory.UserOperationalScope;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;

import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Path("/api/coordination")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD"})
public class CoordinationResource {
    private static final Set<String> TYPES=Set.of("MONITORING","SUPERVISION");
    private static final Set<String> FORMATS=Set.of("24/7","12/7","12/6","12/5");
    private static final Set<String> POST_STATES=Set.of("DRAFT","INACTIVE","ACTIVE");
    private static final Set<String> EXECUTIVE_ROLES=Set.of("PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL");
    private static final Set<String> COMPANY_ROLES=Set.of("COORDINADOR_COMPANIA","ASISTENTE_COORDINACION");
    private static final Set<String> NATIONAL_READ_ROLES=Set.of("DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL");

    @Inject com.cajamarca.sgi.comando.assignments.CoordinationPostShiftService coordinationShifts;
    @Inject TenantContext tenant;
    @Inject EntityManager entityManager;
    @Inject OperationalScopeService scope;
    @Inject SecurityIdentity identity;
    @Inject com.cajamarca.sgi.comando.operator.OperatorEmployeeLookup operatorEmployees;

    public record CompanyDto(UUID id,String code,String name,String companyType,boolean kaibil,boolean canManage){}
    public record ShiftDto(String code,String label,String start,String end){}
    public record RouteSummaryDto(UUID id,String code,String name,int versionNo,String status,int pointCount){}
    public record CoordinationPostDto(UUID id,UUID companyId,String companyName,String code,String name,String postType,String format,String rotation,String shiftStartTime,int dayMask,String status,boolean configurationLocked,List<ShiftDto> shifts,RouteSummaryDto route,String updatedBy){}
    public record CreatePostRequest(UUID companyId,String postType,String name,String format,String shiftStartTime,Integer dayMask){}
    public record SavePostRequest(String name,String format,String shiftStartTime,Integer dayMask,String status){}

    public record OperationalPostDto(UUID id,String code,String name,String format,List<ShiftDto> shifts){}
    public record PointDto(UUID id,String code,String name,String clientName,UUID companyId,String companyName,String status,List<OperationalPostDto> posts,boolean coveredByActiveRoute,boolean newOrUncovered){}
    public record RoutePointDto(UUID id,UUID pointId,int sortOrder,String pointCodeSnapshot,String pointNameSnapshot,String clientName,boolean currentlyOperational){}
    public record RouteDto(UUID id,UUID seriesId,UUID basedOnRouteId,UUID coordinationPostId,String code,String name,int versionNo,String status,String publishedAt,String updatedBy,List<RoutePointDto> points){}
    public record SaveRouteRequest(String name,List<UUID> pointIds){}
    public record CoverageDto(int totalOperationalPoints,int coveredPoints,int uncoveredPoints,List<PointDto> uncovered){}
    public record PreviewPostDto(UUID postId,String code,String name,String format){}
    public record PreviewPointDto(UUID pointId,String code,String name,int activePostCount,int totalPostCount,List<PreviewPostDto> activePosts,boolean included){}
    public record PreviewShiftDto(String code,String label,String start,String end,List<PreviewPointDto> points){}
    public record RoutePreviewDto(UUID routeId,String routeCode,int versionNo,List<PreviewShiftDto> shifts){}

    @GET
    @Path("/companies")
    public List<CompanyDto> companies(){
        if(hasAny(NATIONAL_READ_ROLES)){
            return Company.<Company>list("instanceCountryId=?1 and status='ACTIVE' order by name",tenant.instanceCountryId())
                .stream().map(this::companyDto).toList();
        }
        if(hasAny(COMPANY_ROLES)){
            Set<UUID> allowed=directCompanyIds(scope.scopes());
            if(allowed.isEmpty())return List.of();
            List<Company> rows=Company.list("instanceCountryId=?1 and id in ?2 and status='ACTIVE' order by name",tenant.instanceCountryId(),allowed);
            return rows.stream().filter(c->!isKaibil(c)).map(this::companyDto).toList();
        }
        if(hasAny(EXECUTIVE_ROLES)){
            Company k=kaibil();
            return k==null?List.of():List.of(companyDto(k));
        }
        return List.of();
    }

    @GET
    @Path("/posts")
    public List<CoordinationPostDto> posts(@QueryParam("companyId") UUID companyId){
        Company c=readableCompany(companyId);
        return postDtos(CoordinationPost.<CoordinationPost>list("instanceCountryId=?1 and companyId=?2 order by code",tenant.instanceCountryId(),c.id),c);
    }

    @POST
    @Path("/posts")
    @Transactional
    public CoordinationPostDto createPost(CreatePostRequest req){
        if(req==null||req.companyId()==null)throw new BadRequestException("Compañía obligatoria.");
        Company c=manageableCompany(req.companyId());
        String type=norm(req.postType(),TYPES,null,"Tipo de Puesto inválido.");
        String format=norm(req.format(),FORMATS,"24/7","Formato inválido.");
        int mask=normalizeDayMask(format,req.dayMask());
        CoordinationPost p=new CoordinationPost();
        p.instanceCountryId=tenant.instanceCountryId();p.companyId=c.id;p.postType=type;p.code=nextPostCode(c,type);p.name=clean(req.name(),"MONITORING".equals(type)?"Nuevo Monitoreo":"Nueva Supervisión");p.format=format;p.rotation=rotationFor(format);p.shiftStartTime=parseTime(req.shiftStartTime(),LocalTime.of(6,0));p.dayMask=mask;p.status="DRAFT";p.updatedByUsername=scope.username();p.persist();
        return postDto(p,c);
    }

    @PUT
    @Path("/posts/{id}")
    @Transactional
    public CoordinationPostDto savePost(@PathParam("id")UUID id,SavePostRequest req){
        CoordinationPost p=post(id);Company c=manageableCompany(p.companyId);if(req==null)throw new BadRequestException("Solicitud obligatoria.");
        String name=clean(req.name(),p.name);String format=norm(req.format(),FORMATS,p.format,"Formato inválido.");LocalTime shiftStartTime=parseTime(req.shiftStartTime(),p.shiftStartTime);int dayMask=normalizeDayMask(format,req.dayMask());String status=norm(req.status(),POST_STATES,p.status,"Estado inválido.");
        if(p.configurationLocked&&(!Objects.equals(p.name,name)||!Objects.equals(p.format,format)||!Objects.equals(p.shiftStartTime,shiftStartTime)||p.dayMask!=dayMask))throw new ClientErrorException("El Puesto quedó bloqueado al activarse y no se puede modificar su configuración. Cree un nuevo Puesto de Coordinación para aplicar otros horarios o formato.",409);
        if("ACTIVE".equals(status)&&"SUPERVISION".equals(p.postType)&&SupervisionRoute.count("instanceCountryId=?1 and coordinationPostId=?2 and status='ACTIVE'",tenant.instanceCountryId(),p.id)==0)throw new BadRequestException("Publique una Ruta de Supervisión antes de activar el Puesto.");
        p.name=name;p.format=format;p.rotation=rotationFor(format);p.shiftStartTime=shiftStartTime;p.dayMask=dayMask;p.status=status;if("ACTIVE".equals(status))p.configurationLocked=true;p.updatedByUsername=scope.username();
        coordinationShifts.ensureForPost(p);
        return postDto(p,c);
    }

    @GET
    @Path("/points")
    public List<PointDto> points(@QueryParam("companyId")UUID companyId){
        Company c=readableCompany(companyId);
        Set<UUID> covered=coveredPointIds(c.id);
        return pointDtos(operationalPoints(c),covered);
    }

    @GET
    @Path("/coverage")
    public CoverageDto coverage(@QueryParam("companyId")UUID companyId){
        Company c=readableCompany(companyId);List<PointEntity> points=operationalPoints(c);Set<UUID> covered=coveredPointIds(c.id);
        List<PointDto> uncovered=pointDtos(points.stream().filter(p->!covered.contains(p.id)).toList(),covered);
        return new CoverageDto(points.size(),points.size()-uncovered.size(),uncovered.size(),uncovered);
    }

    @GET
    @Path("/posts/{postId}/route")
    public RouteDto routeForPost(@PathParam("postId")UUID postId){
        CoordinationPost p=post(postId);
        UUID assignedRouteId=null;
        if(identity.hasRole("SUPERVISOR_SEGURIDAD")) assignedRouteId=requireAssignedSupervisorPost(p);
        else readableCompany(p.companyId);
        requireSupervisor(p);
        SupervisionRoute route=assignedRouteId==null?(hasAny(NATIONAL_READ_ROLES)?currentRoute(p.id):activeRoute(p.id)):assignedRoute(assignedRouteId,p.id);
        return route==null?null:routeDto(route);
    }

    /** A Supervisor may only read the route of the coordination post in their own published,
     * current (or early-entry) assignment. This does not grant access to coordination management. */
    private UUID requireAssignedSupervisorPost(CoordinationPost post){
        UUID employee=operatorEmployees.employeeOf(identity);
        Instant now=Instant.now();
        List<?> assignments=entityManager.createNativeQuery("""
          select s.supervision_route_id from operational_assignment a
          join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
          join assignment_plan p on p.id=a.assignment_plan_id and p.instance_country_id=a.instance_country_id
          where a.instance_country_id=:tenant and a.status<>'REMOVED' and p.status in ('PUBLISHED','CLOSED')
            and coalesce(a.actual_employee_id,a.employee_id)=:employee and s.coordination_post_id=:post
            and s.ends_at>:now and s.starts_at<=:latestStart limit 1
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employee).setParameter("post",post.id)
            .setParameter("now",now).setParameter("latestStart",now.plusSeconds(59L*60L)).getResultList();
        if(assignments.isEmpty())throw new ForbiddenException("El Puesto de Supervisión no pertenece a tu asignación vigente");
        Object routeId=assignments.get(0);
        return routeId==null?null:UUID.fromString(routeId.toString());
    }

    @POST
    @Path("/posts/{postId}/route")
    @Transactional
    public RouteDto createRoute(@PathParam("postId")UUID postId,SaveRouteRequest req){
        CoordinationPost p=post(postId);manageableCompany(p.companyId);requireSupervisor(p);
        SupervisionRoute existing=currentRoute(p.id);if(existing!=null)return routeDto(existing);
        SupervisionRoute r=new SupervisionRoute();r.id=UUID.randomUUID();r.instanceCountryId=tenant.instanceCountryId();r.seriesId=r.id;r.coordinationPostId=p.id;r.code="RUT-"+p.code;r.name=clean(req==null?null:req.name(),"Ruta "+p.name);r.versionNo=1;r.status="DRAFT";r.updatedByUsername=scope.username();r.persist();
        if(req!=null&&req.pointIds()!=null)saveRoutePoints(r,p,req.pointIds());
        return routeDto(r);
    }

    @PUT
    @Path("/routes/{id}")
    @Transactional
    public RouteDto saveRoute(@PathParam("id")UUID id,SaveRouteRequest req){
        SupervisionRoute r=route(id);CoordinationPost p=post(r.coordinationPostId);manageableCompany(p.companyId);requireSupervisor(p);requireDraftRoute(r);if(req==null)throw new BadRequestException("Solicitud obligatoria.");
        r.name=clean(req.name(),r.name);r.updatedByUsername=scope.username();saveRoutePoints(r,p,req.pointIds()==null?List.of():req.pointIds());return routeDto(r);
    }

    @POST
    @Path("/routes/{id}/fork")
    @Transactional
    public RouteDto forkRoute(@PathParam("id")UUID id){
        SupervisionRoute source=route(id);CoordinationPost p=post(source.coordinationPostId);manageableCompany(p.companyId);requireSupervisor(p);
        SupervisionRoute existing=SupervisionRoute.find("instanceCountryId=?1 and seriesId=?2 and status='DRAFT'",tenant.instanceCountryId(),source.seriesId).firstResult();if(existing!=null)return routeDto(existing);
        SupervisionRoute target=new SupervisionRoute();target.instanceCountryId=tenant.instanceCountryId();target.seriesId=source.seriesId;target.basedOnRouteId=source.id;target.coordinationPostId=source.coordinationPostId;target.code=source.code;target.name=source.name;target.versionNo=source.versionNo+1;target.status="DRAFT";target.updatedByUsername=scope.username();target.persist();
        List<SupervisionRoutePoint> src=routePoints(source.id);for(SupervisionRoutePoint old:src){SupervisionRoutePoint rp=new SupervisionRoutePoint();rp.instanceCountryId=tenant.instanceCountryId();rp.routeId=target.id;rp.pointId=old.pointId;rp.sortOrder=old.sortOrder;rp.pointCodeSnapshot=old.pointCodeSnapshot;rp.pointNameSnapshot=old.pointNameSnapshot;rp.persist();}
        return routeDto(target);
    }

    @POST
    @Path("/routes/{id}/publish")
    @Transactional
    public RouteDto publishRoute(@PathParam("id")UUID id){
        SupervisionRoute r=route(id);CoordinationPost p=post(r.coordinationPostId);manageableCompany(p.companyId);requireSupervisor(p);requireDraftRoute(r);if(routePoints(r.id).isEmpty())throw new BadRequestException("La Ruta debe contener al menos un Punto.");
        List<SupervisionRoute> actives=SupervisionRoute.list("instanceCountryId=?1 and coordinationPostId=?2 and status='ACTIVE'",tenant.instanceCountryId(),p.id);for(SupervisionRoute active:actives)active.status="REPLACED";
        r.status="ACTIVE";r.publishedAt=Instant.now();r.updatedByUsername=scope.username();coordinationShifts.ensureForPost(p);return routeDto(r);
    }

    @GET
    @Path("/routes/{id}/history")
    public List<RouteDto> routeHistory(@PathParam("id")UUID id){SupervisionRoute r=route(id);CoordinationPost p=post(r.coordinationPostId);readableCompany(p.companyId);return SupervisionRoute.<SupervisionRoute>list("instanceCountryId=?1 and seriesId=?2 order by versionNo desc",tenant.instanceCountryId(),r.seriesId).stream().map(this::routeDto).toList();}

    @GET
    @Path("/routes/{id}/preview")
    public RoutePreviewDto preview(@PathParam("id")UUID id){
        SupervisionRoute r=route(id);CoordinationPost cp=post(r.coordinationPostId);readableCompany(cp.companyId);List<SupervisionRoutePoint> rps=routePoints(r.id);
        List<TargetShift> targets=targetShifts(cp);List<PreviewShiftDto> shifts=new ArrayList<>();
        Company routeCompany=Company.find("id=?1 and instanceCountryId=?2",cp.companyId,tenant.instanceCountryId()).firstResult();Set<UUID> operational=routeCompany==null?Set.of():operationalPoints(routeCompany).stream().map(p->p.id).collect(Collectors.toSet());
        // Puntos, puestos y plantillas de la Ruta en 3 consultas: antes se pedían por cada turno, punto y puesto.
        Set<UUID> routePointIds=rps.stream().map(rp->rp.pointId).collect(Collectors.toSet());
        Map<UUID,PointEntity> pointById=routePointIds.isEmpty()?Map.of():PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),routePointIds).stream().collect(Collectors.toMap(p->p.id,Function.identity()));
        Map<UUID,List<PostEntity>> postsByPoint=routePointIds.isEmpty()?Map.of():PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId in ?2 order by code",tenant.instanceCountryId(),routePointIds).stream().collect(Collectors.groupingBy(p->p.pointId));
        Set<UUID> routePostIds=postsByPoint.values().stream().flatMap(List::stream).map(p->p.id).collect(Collectors.toSet());
        Map<UUID,List<PostShiftTemplate>> templatesByPost=routePostIds.isEmpty()?Map.of():PostShiftTemplate.<PostShiftTemplate>list("instanceCountryId=?1 and postId in ?2 and active=true",tenant.instanceCountryId(),routePostIds).stream().collect(Collectors.groupingBy(t->t.postId));
        for(TargetShift target:targets){
            List<PreviewPointDto> points=new ArrayList<>();
            for(SupervisionRoutePoint rp:rps){
                PointEntity point=pointById.get(rp.pointId);
                if(point==null||!operational.contains(rp.pointId)){points.add(new PreviewPointDto(rp.pointId,rp.pointCodeSnapshot,rp.pointNameSnapshot,0,0,List.of(),false));continue;}
                List<PostEntity> posts=postsByPoint.getOrDefault(point.id,List.of());List<PreviewPostDto> active=new ArrayList<>();
                for(PostEntity post:posts){if(postActiveInTarget(templatesByPost.getOrDefault(post.id,List.of()),target,cp.dayMask))active.add(new PreviewPostDto(post.id,post.code,post.name,post.format));}
                points.add(new PreviewPointDto(point.id,point.code,point.name,active.size(),posts.size(),active,!active.isEmpty()));
            }
            shifts.add(new PreviewShiftDto(target.code,target.label,fmt(target.start),fmt(target.end),points));
        }
        return new RoutePreviewDto(r.id,r.code,r.versionNo,shifts);
    }

    private CoordinationPostDto postDto(CoordinationPost p,Company c){SupervisionRoute route="SUPERVISION".equals(p.postType)?currentRoute(p.id):null;return postDto(p,c,route,route==null?0:routePoints(route.id).size());}
    private CoordinationPostDto postDto(CoordinationPost p,Company c,SupervisionRoute route,int routePointCount){RouteSummaryDto rs=route==null?null:new RouteSummaryDto(route.id,route.code,route.name,route.versionNo,route.status,routePointCount);return new CoordinationPostDto(p.id,p.companyId,c.name,p.code,p.name,p.postType,p.format,p.rotation,fmt(p.shiftStartTime),p.dayMask,p.status,p.configurationLocked,shiftDtos(p),rs,p.updatedByUsername);}
    /** Puestos de una Compañía con la Ruta vigente de cada Supervisión en 2 consultas (antes, 2 por Puesto). */
    private List<CoordinationPostDto> postDtos(List<CoordinationPost> posts,Company c){
        Set<UUID> supervisionIds=posts.stream().filter(p->"SUPERVISION".equals(p.postType)).map(p->p.id).collect(Collectors.toSet());
        Map<UUID,List<SupervisionRoute>> routesByPost=supervisionIds.isEmpty()?Map.of():SupervisionRoute.<SupervisionRoute>list("instanceCountryId=?1 and coordinationPostId in ?2 order by versionNo desc",tenant.instanceCountryId(),supervisionIds).stream().collect(Collectors.groupingBy(r->r.coordinationPostId));
        Map<UUID,SupervisionRoute> current=new HashMap<>();
        for(Map.Entry<UUID,List<SupervisionRoute>> e:routesByPost.entrySet()){
            List<SupervisionRoute> rows=e.getValue();SupervisionRoute pick=null;
            for(SupervisionRoute r:rows)if("DRAFT".equals(r.status)){pick=r;break;}
            if(pick==null)for(SupervisionRoute r:rows)if("ACTIVE".equals(r.status)){pick=r;break;}
            if(pick==null&&!rows.isEmpty())pick=rows.get(0);
            if(pick!=null)current.put(e.getKey(),pick);
        }
        Set<UUID> routeIds=current.values().stream().map(r->r.id).collect(Collectors.toSet());
        Map<UUID,Long> pointCount=routeIds.isEmpty()?Map.of():SupervisionRoutePoint.<SupervisionRoutePoint>list("instanceCountryId=?1 and routeId in ?2",tenant.instanceCountryId(),routeIds).stream().collect(Collectors.groupingBy(rp->rp.routeId,Collectors.counting()));
        return posts.stream().map(p->{SupervisionRoute route="SUPERVISION".equals(p.postType)?current.get(p.id):null;return postDto(p,c,route,route==null?0:pointCount.getOrDefault(route.id,0L).intValue());}).toList();
    }
    private RouteDto routeDto(SupervisionRoute r){
        CoordinationPost cp=post(r.coordinationPostId);Company company=Company.find("id=?1 and instanceCountryId=?2",cp.companyId,tenant.instanceCountryId()).firstResult();Set<UUID> operational=company==null?Set.of():operationalPoints(company).stream().map(p->p.id).collect(Collectors.toSet());
        List<SupervisionRoutePoint> routePts=routePoints(r.id);
        Set<UUID> rpIds=routePts.stream().map(rp->rp.pointId).collect(Collectors.toSet());
        Map<UUID,PointEntity> pointById=rpIds.isEmpty()?Map.of():PointEntity.<PointEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),rpIds).stream().collect(Collectors.toMap(p->p.id,Function.identity()));
        List<RoutePointDto> points=routePts.stream().map(rp->{
            PointEntity point=pointById.get(rp.pointId);
            return new RoutePointDto(rp.id,rp.pointId,rp.sortOrder,rp.pointCodeSnapshot,rp.pointNameSnapshot,point==null?null:point.clientName,operational.contains(rp.pointId));
        }).toList();
        return new RouteDto(r.id,r.seriesId,r.basedOnRouteId,r.coordinationPostId,r.code,r.name,r.versionNo,r.status,r.publishedAt==null?null:r.publishedAt.toString(),r.updatedByUsername,points);
    }
    CompanyDto companyDto(Company c){return new CompanyDto(c.id,c.code,c.name,c.companyType,isKaibil(c),canManageCompany(c));}
    /** Puntos con su Compañía, Puestos y turnos en 3 consultas en total (antes, 1 + 1 + 1 por Puesto para cada Punto). */
    private List<PointDto> pointDtos(List<PointEntity> points,Set<UUID> covered){
        if(points.isEmpty())return List.of();
        Set<UUID> companyIds=points.stream().map(p->p.companyId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID,Company> companies=companyIds.isEmpty()?Map.of():Company.<Company>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),companyIds).stream().collect(Collectors.toMap(c->c.id,Function.identity()));
        Set<UUID> pointIds=points.stream().map(p->p.id).collect(Collectors.toSet());
        Map<UUID,List<PostEntity>> postsByPoint=PostEntity.<PostEntity>list("instanceCountryId=?1 and pointId in ?2 order by code",tenant.instanceCountryId(),pointIds).stream().collect(Collectors.groupingBy(p->p.pointId));
        Set<UUID> postIds=postsByPoint.values().stream().flatMap(List::stream).map(p->p.id).collect(Collectors.toSet());
        Map<UUID,List<ShiftDto>> shiftsByPost=postIds.isEmpty()?Map.of():PostShiftTemplate.<PostShiftTemplate>list("instanceCountryId=?1 and postId in ?2 and active=true order by startTime",tenant.instanceCountryId(),postIds).stream()
            .collect(Collectors.groupingBy(t->t.postId,Collectors.mapping(t->new ShiftDto(t.shiftCode,t.shiftName,fmt(t.startTime),fmt(t.endTime)),Collectors.toList())));
        return points.stream().map(point->{
            boolean isCovered=covered.contains(point.id);Company c=point.companyId==null?null:companies.get(point.companyId);
            List<OperationalPostDto> pd=postsByPoint.getOrDefault(point.id,List.of()).stream().map(p->new OperationalPostDto(p.id,p.code,p.name,p.format,shiftsByPost.getOrDefault(p.id,List.of()))).toList();
            return new PointDto(point.id,point.code,point.name,point.clientName,point.companyId,c==null?"—":c.name,point.status,pd,isCovered,!isCovered);
        }).toList();
    }

    private void saveRoutePoints(SupervisionRoute r,CoordinationPost cp,List<UUID> pointIds){List<UUID> unique=new ArrayList<>(new LinkedHashSet<>(pointIds));Map<UUID,PointEntity> allowed=operationalPoints(manageableCompany(cp.companyId)).stream().collect(Collectors.toMap(p->p.id,Function.identity()));for(UUID id:unique)if(!allowed.containsKey(id))throw new BadRequestException("La Ruta contiene un Punto fuera de la Compañía/ámbito permitido.");SupervisionRoutePoint.delete("instanceCountryId=?1 and routeId=?2",tenant.instanceCountryId(),r.id);int order=1;for(UUID id:unique){PointEntity point=allowed.get(id);SupervisionRoutePoint rp=new SupervisionRoutePoint();rp.instanceCountryId=tenant.instanceCountryId();rp.routeId=r.id;rp.pointId=id;rp.sortOrder=order++;rp.pointCodeSnapshot=point.code;rp.pointNameSnapshot=point.name;rp.persist();}}
    private Set<UUID> coveredPointIds(UUID companyId){
        List<CoordinationPost> supervisors=CoordinationPost.list("instanceCountryId=?1 and companyId=?2 and postType='SUPERVISION' and status='ACTIVE'",tenant.instanceCountryId(),companyId);
        Set<UUID> ids=new HashSet<>();if(supervisors.isEmpty())return ids;
        Set<UUID> postIds=supervisors.stream().map(p->p.id).collect(Collectors.toSet());
        // Una Ruta ACTIVE por Puesto (la de mayor versión) y los Puntos de todas en 2 consultas, no 2 por Puesto.
        Map<UUID,SupervisionRoute> routeByPost=new HashMap<>();
        for(SupervisionRoute r:SupervisionRoute.<SupervisionRoute>list("instanceCountryId=?1 and coordinationPostId in ?2 and status='ACTIVE' order by versionNo desc",tenant.instanceCountryId(),postIds))routeByPost.putIfAbsent(r.coordinationPostId,r);
        if(routeByPost.isEmpty())return ids;
        Set<UUID> routeIds=routeByPost.values().stream().map(r->r.id).collect(Collectors.toSet());
        for(SupervisionRoutePoint rp:SupervisionRoutePoint.<SupervisionRoutePoint>list("instanceCountryId=?1 and routeId in ?2",tenant.instanceCountryId(),routeIds))ids.add(rp.pointId);
        return ids;
    }
    private List<PointEntity> operationalPoints(Company c){
        List<PointEntity> rows;
        if(isKaibil(c)){
            Set<UUID> companies=scope.allowedCompanyIds();
            if(scope.countryWide())companies=Company.<Company>list("instanceCountryId=?1 and status='ACTIVE'",tenant.instanceCountryId()).stream().filter(x->!isKaibil(x)).map(x->x.id).collect(Collectors.toSet());
            if(companies.isEmpty())return List.of();
            rows=PointEntity.list("instanceCountryId=?1 and companyId in ?2 and status='ACTIVE' and operationalAssignmentStatus='ASSIGNED' order by name",tenant.instanceCountryId(),companies);
        }else rows=PointEntity.list("instanceCountryId=?1 and companyId=?2 and status='ACTIVE' and operationalAssignmentStatus='ASSIGNED' order by name",tenant.instanceCountryId(),c.id);
        // Servicios activos en una consulta (antes, una por Punto).
        Set<UUID> serviceIds=rows.stream().map(p->p.serviceId).filter(Objects::nonNull).collect(Collectors.toSet());
        if(serviceIds.isEmpty())return List.of();
        Set<UUID> activeServices=ServiceEntity.<ServiceEntity>list("instanceCountryId=?1 and id in ?2",tenant.instanceCountryId(),serviceIds).stream().filter(s->"ACTIVE".equalsIgnoreCase(s.commercialStatus)).map(s->s.id).collect(Collectors.toSet());
        return rows.stream().filter(p->p.serviceId!=null&&activeServices.contains(p.serviceId)).toList();
    }

    private boolean postActiveInTarget(List<PostShiftTemplate> templates,TargetShift target,int coordinationDayMask){for(PostShiftTemplate t:templates){if((t.dayMask&coordinationDayMask)==0)continue;if(overlaps(target.start,target.end,t.startTime,t.endTime))return true;}return false;}
    private boolean overlaps(LocalTime aStart,LocalTime aEnd,LocalTime bStart,LocalTime bEnd){for(int[] a:segments(aStart,aEnd))for(int[] b:segments(bStart,bEnd))if(a[0]<b[1]&&b[0]<a[1])return true;return false;}
    private List<int[]> segments(LocalTime start,LocalTime end){int s=start.getHour()*60+start.getMinute(),e=end.getHour()*60+end.getMinute();if(e>s)return List.of(new int[]{s,e});return List.of(new int[]{s,1440},new int[]{0,e});}

    private List<ShiftDto> shiftDtos(CoordinationPost p){return targetShifts(p).stream().map(s->new ShiftDto(s.code,s.label,fmt(s.start),fmt(s.end))).toList();}
    private List<ShiftDto> postShiftDtos(UUID postId){List<PostShiftTemplate> rows=PostShiftTemplate.list("instanceCountryId=?1 and postId=?2 and active=true order by startTime",tenant.instanceCountryId(),postId);return rows.stream().map(t->new ShiftDto(t.shiftCode,t.shiftName,fmt(t.startTime),fmt(t.endTime))).toList();}
    private record TargetShift(String code,String label,LocalTime start,LocalTime end){}
    private List<TargetShift> targetShifts(CoordinationPost p){LocalTime start=p.shiftStartTime;LocalTime end=start.plusHours(12);if("24/7".equals(p.format))return List.of(new TargetShift("T1","Turno 1 (Día)",start,end),new TargetShift("T2","Turno 2 (Noche)",end,start));return List.of(new TargetShift("T1","Turno operativo",start,end));}

    Company company(UUID id){
        if(id==null)throw new BadRequestException("Compañía obligatoria.");
        Company c=Company.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();
        if(c==null)throw new NotFoundException("Compañía no encontrada.");
        return c;
    }
    Company readableCompany(UUID id){
        if(hasAny(NATIONAL_READ_ROLES))return company(id);
        return manageableCompany(id);
    }
    Company manageableCompany(UUID id){
        Company c=company(id);
        if(!canManageCompany(c))throw new ForbiddenException("Solo puede administrar Coordinación de Kaibil o de sus compañías asociadas, según su perfil.");
        return c;
    }
    private boolean canManageCompany(Company c){
        if(hasAny(NATIONAL_READ_ROLES))return isKaibil(c);
        if(hasAny(COMPANY_ROLES))return !isKaibil(c)&&directCompanyIds(scope.scopes()).contains(c.id);
        return hasAny(EXECUTIVE_ROLES)&&isKaibil(c);
    }
    static Set<UUID> directCompanyIds(List<UserOperationalScope> scopes){
        return scopes.stream().filter(s->"COMPANY".equals(s.scopeType)&&s.scopeId!=null).map(s->s.scopeId).collect(Collectors.toSet());
    }
    private Company kaibil(){return Company.find("instanceCountryId=?1 and (alwaysActive=true or upper(companyType)='COORDINATION')",tenant.instanceCountryId()).firstResult();}
    private boolean isKaibil(Company c){return c!=null&&(c.alwaysActive||"COORDINATION".equalsIgnoreCase(c.companyType));}
    private boolean hasAny(Set<String> roles){for(String r:identity.getRoles())if(roles.contains(r))return true;return false;}
    private CoordinationPost post(UUID id){CoordinationPost p=CoordinationPost.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();if(p==null)throw new NotFoundException("Puesto de Coordinación no encontrado.");return p;}
    private SupervisionRoute route(UUID id){SupervisionRoute r=SupervisionRoute.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();if(r==null)throw new NotFoundException("Ruta de Supervisión no encontrada.");return r;}
    private SupervisionRoute currentRoute(UUID postId){List<SupervisionRoute> rows=SupervisionRoute.list("instanceCountryId=?1 and coordinationPostId=?2 order by versionNo desc",tenant.instanceCountryId(),postId);for(SupervisionRoute r:rows)if("DRAFT".equals(r.status))return r;for(SupervisionRoute r:rows)if("ACTIVE".equals(r.status))return r;return rows.isEmpty()?null:rows.get(0);}
    private SupervisionRoute activeRoute(UUID postId){return SupervisionRoute.find("instanceCountryId=?1 and coordinationPostId=?2 and status='ACTIVE' order by versionNo desc",tenant.instanceCountryId(),postId).firstResult();}
    private SupervisionRoute assignedRoute(UUID routeId,UUID postId){return SupervisionRoute.find("instanceCountryId=?1 and id=?2 and coordinationPostId=?3 and status in ('ACTIVE','REPLACED')",tenant.instanceCountryId(),routeId,postId).firstResult();}
    private List<SupervisionRoutePoint> routePoints(UUID routeId){return SupervisionRoutePoint.list("instanceCountryId=?1 and routeId=?2 order by sortOrder",tenant.instanceCountryId(),routeId);}
    private void requireSupervisor(CoordinationPost p){if(!"SUPERVISION".equals(p.postType))throw new BadRequestException("Solo los Puestos de Supervisión tienen Ruta.");}
    private void requireDraftRoute(SupervisionRoute r){if(!"DRAFT".equals(r.status))throw new ClientErrorException("La Ruta publicada es inmutable. Cree una nueva versión.",409);}
    private String nextPostCode(Company company,String type){
        entityManager.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(:key,0))")
            .setParameter("key","coordination-post:"+tenant.instanceCountryId()+":"+company.id+":"+type).getSingleResult();
        List<CoordinationPost> rows=CoordinationPost.list("instanceCountryId=?1 and companyId=?2 and postType=?3",tenant.instanceCountryId(),company.id,type);
        return formatPostCode(type,rows.stream().map(p->p.code).toList());
    }

    static String formatPostCode(String type,Collection<String> existingCodes){
        String prefix="MONITORING".equals(type)?"MON":"SUP";
        int max=0;
        for(String code:existingCodes){
            if(code==null)continue;
            String[] parts=code.split("-");
            try{max=Math.max(max,Integer.parseInt(parts[parts.length-1]));}catch(NumberFormatException ignored){}
        }
        return prefix+"-"+String.format(Locale.ROOT,"%03d",max+1);
    }
    private String rotationFor(String format){return "12/5".equals(format)?"5-2":"12/6".equals(format)?"6-1":"6-2";}
    private int normalizeDayMask(String format,Integer value){int requiredDays="12/5".equals(format)?5:"12/6".equals(format)?6:0;if(requiredDays>0){int defaultMask=requiredDays==5?31:63;int mask=value==null?defaultMask:value;if(Integer.bitCount(mask)!=requiredDays||mask<1||mask>127)throw new BadRequestException(format+" requiere seleccionar exactamente "+requiredDays+" días.");return mask;}return 127;}
    private String norm(String value,Set<String> allowed,String fallback,String message){String v=value==null||value.isBlank()?fallback:value.trim().toUpperCase(Locale.ROOT);if(v==null||!allowed.contains(v))throw new BadRequestException(message);return v;}
    private String clean(String value,String fallback){return value==null||value.isBlank()?fallback:value.trim();}
    private LocalTime parseTime(String value,LocalTime fallback){if(value==null||value.isBlank())return fallback;try{return LocalTime.parse(value);}catch(Exception e){throw new BadRequestException("Hora inválida. Use HH:mm.");}}
    private String fmt(LocalTime value){return value==null?null:String.format(Locale.ROOT,"%02d:%02d",value.getHour(),value.getMinute());}
}
