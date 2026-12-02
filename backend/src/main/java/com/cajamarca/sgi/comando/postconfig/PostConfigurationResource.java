package com.cajamarca.sgi.comando.postconfig;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.ats.AtsPointPackage;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceConfigurationStatus;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.cajamarca.sgi.comando.storage.StandardReferenceImage;
import com.cajamarca.sgi.comando.storage.StandardReferenceImages;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import java.util.*;
import java.time.Instant;

@Path("/api/post-configurations")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class PostConfigurationResource {
    private static final Set<String> POST_TYPES = Set.of("CAA","PAT","VIG","MIX");

    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject SecurityIdentity identity;
    @Inject com.cajamarca.sgi.comando.operator.OperatorEmployeeLookup operatorEmployees;
    @Inject EntityManager entityManager;
    @Inject StandardReferenceImages references;

    public record SkillSet(int attendance,int accessControl,int patrol,int judgement,int tactical,int bearing,int leadership,int customerService) {}
    public record ConfigDto(UUID postId,String postCode,String postName,String postType,String description,String alias,String visualTitle,UUID standardImageId,String standardImageName,String atsLocationKey,String atsLocationLabel,UUID atsPackageId,Double atsLocationX,Double atsLocationY,SkillSet skills,String adjustmentJustification,String configStatus,String updatedBy,boolean stationVisintEnabled,boolean duressProtocolEnabled,Double stationMatchThreshold,Double latitude,Double longitude,Integer radiusM) {}
    public record SaveRequest(String postType,String description,String alias,String visualTitle,String atsLocationKey,String atsLocationLabel,UUID atsPackageId,Double atsLocationX,Double atsLocationY,SkillSet skills,String adjustmentJustification,String configStatus,Boolean stationVisintEnabled,Boolean duressProtocolEnabled,Double stationMatchThreshold,Double latitude,Double longitude,Integer radiusM) {}

    @GET
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","AGENTE_SEGURIDAD","CLIENTE"})
    public List<ConfigDto> list(@QueryParam("pointId") UUID pointId){
        PointEntity point=point(pointId);
        if(identity.hasRole("SUPERVISOR_SEGURIDAD")) requirePointInAssignedRoute(pointId);
        else scope.requireCompany(point.companyId);
        List<PostEntity> posts=PostEntity.list("pointId=?1 and instanceCountryId=?2 order by code",pointId,tenant.instanceCountryId());
        if(posts.isEmpty()) return List.of();
        Set<UUID> ids=new HashSet<>(); for(PostEntity p:posts) ids.add(p.id);
        List<PostOperationalConfig> configs=PostOperationalConfig.list("instanceCountryId=?1 and postId in ?2",tenant.instanceCountryId(),ids);
        Map<UUID,PostOperationalConfig> byPost=new HashMap<>(); for(PostOperationalConfig c:configs) byPost.put(c.postId,c);
        List<ConfigDto> out=new ArrayList<>();
        for(PostEntity post:posts){
            PostOperationalConfig c=byPost.get(post.id);
            out.add(c==null?defaults(post):dto(post,c));
        }
        return out;
    }

    /** Limits Supervisor reads to points contained in the route version pinned at publication or,
     * when the shift has none pinned, the post's active route (same rule as /coordination/posts/{id}/route). */
    private void requirePointInAssignedRoute(UUID pointId){
        UUID employee=operatorEmployees.employeeOf(identity);
        Instant now=Instant.now();
        List<?> allowed=entityManager.createNativeQuery("""
          select 1 from operational_assignment a
          join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
          join assignment_plan ap on ap.id=a.assignment_plan_id and ap.instance_country_id=a.instance_country_id
          join supervision_route r on r.instance_country_id=s.instance_country_id
            and (r.id=s.supervision_route_id and r.status in ('ACTIVE','REPLACED')
              or s.supervision_route_id is null and r.coordination_post_id=s.coordination_post_id and r.status='ACTIVE')
          join supervision_route_point rp on rp.route_id=r.id and rp.instance_country_id=r.instance_country_id
          where a.instance_country_id=:tenant and a.status<>'REMOVED' and ap.status in ('PUBLISHED','CLOSED')
            and coalesce(a.actual_employee_id,a.employee_id)=:employee and rp.point_id=:point
            and s.ends_at>:now and s.starts_at<=:latestStart limit 1
          """).setParameter("tenant",tenant.instanceCountryId()).setParameter("employee",employee).setParameter("point",pointId)
            .setParameter("now",now).setParameter("latestStart",now.plusSeconds(59L*60L)).getResultList();
        if(allowed.isEmpty())throw new ForbiddenException("El Punto no pertenece a tu Ruta de Supervisión vigente");
    }

    @PUT
    @Path("/{postId}")
    @Transactional
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
    public ConfigDto save(@PathParam("postId") UUID postId, SaveRequest request){
        if(request==null) throw new BadRequestException("Solicitud obligatoria");
        PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",postId,tenant.instanceCountryId()).firstResult();
        if(post==null) throw new NotFoundException("Puesto no encontrado");
        PointEntity point=point(post.pointId);
        scope.requireCompany(point.companyId);
        try{
            validate(request,point);
        }catch(BadRequestException error){
            throw validationResponse(error.getMessage());
        }
        PostOperationalConfig config=PostOperationalConfig.find("postId=?1 and instanceCountryId=?2",postId,tenant.instanceCountryId()).firstResult();
        if(config==null){
            config=new PostOperationalConfig();
            config.instanceCountryId=tenant.instanceCountryId();
            config.postId=postId;
        }
        config.postType=request.postType().trim().toUpperCase(Locale.ROOT);
        config.description=blankToEmpty(request.description());
        config.alias=blankToNull(request.alias());
        if(config.alias!=null) post.name=config.alias;
        config.visualTitle=blankToNull(request.visualTitle());
        config.atsLocationKey=blankToEmpty(request.atsLocationKey()).toUpperCase(Locale.ROOT);
        config.atsLocationLabel=blankToEmpty(request.atsLocationLabel());
        config.atsPackageId=request.atsPackageId();
        config.atsLocationX=request.atsLocationX();
        config.atsLocationY=request.atsLocationY();
        SkillSet s=request.skills();
        config.skillAttendance=s.attendance();
        config.skillAccessControl=s.accessControl();
        config.skillPatrol=s.patrol();
        config.skillJudgement=s.judgement();
        config.skillTactical=s.tactical();
        config.skillBearing=s.bearing();
        config.skillLeadership=s.leadership();
        config.skillCustomerService=s.customerService();
        config.adjustmentJustification=blankToNull(request.adjustmentJustification());
        config.configStatus=normalizeStatus(request.configStatus());
        if(Boolean.TRUE.equals(request.stationVisintEnabled())&&StandardReferenceImage.countOf(StandardReferenceImage.POST_CONFIG,postId)==0)
            throw validationResponse("Agrega al menos 1 foto estándar para validar el relevo con VISINT");
        if(request.stationVisintEnabled()!=null) config.stationVisintEnabled=request.stationVisintEnabled();
        if(request.duressProtocolEnabled()!=null) config.duressProtocolEnabled=request.duressProtocolEnabled();
        // Ubicación GPS del Puesto: ambas o ninguna; se guarda tal como viene (vacías = sin ubicación).
        if((request.latitude()==null)!=(request.longitude()==null)) throw validationResponse("Ingresa latitud y longitud del Puesto, o deja ambas vacías");
        if(request.latitude()!=null&&(request.latitude()<-90||request.latitude()>90||request.longitude()<-180||request.longitude()>180))
            throw validationResponse("Coordenadas GPS fuera de rango: latitud entre -90 y 90, longitud entre -180 y 180");
        config.latitude=request.latitude();config.longitude=request.longitude();
        try{config.radiusM=com.cajamarca.sgi.comando.settings.EvidenceLocationSettings.validRadius(request.radiusM(),"del Puesto");}catch(BadRequestException e){throw validationResponse(e.getMessage());}
        if(request.stationMatchThreshold()!=null){Double threshold=com.cajamarca.sgi.comando.visint.MatchThreshold.normalize(request.stationMatchThreshold());com.cajamarca.sgi.comando.visint.MatchThreshold.requireEditorForChange(identity,config.stationMatchThreshold,threshold);config.stationMatchThreshold=threshold;}
        config.updatedByUsername=identity.getPrincipal().getName();
        if(config.id==null) config.persist();
        post.configStatus="CONFIGURED".equals(config.configStatus)?"CONFIGURED":"PENDING";
        ServiceConfigurationStatus.refresh(tenant.instanceCountryId(),point.serviceId);
        return dto(post,config);
    }

    @POST
    @Path("/{postId}/standard-image")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Transactional
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
    public StandardReferenceImages.Dto uploadStandardImage(@PathParam("postId") UUID postId,@org.jboss.resteasy.reactive.RestForm("file") org.jboss.resteasy.reactive.multipart.FileUpload file){
        authorizedPost(postId);
        StandardReferenceImage current=standardImage(postId);
        if(current!=null) references.delete(StandardReferenceImage.POST_CONFIG,postId,current.id);
        StandardReferenceImage image=references.add(tenant.instanceCountryId(),StandardReferenceImage.POST_CONFIG,postId,"post",file);
        return new StandardReferenceImages.Dto(image.id,image.position,image.originalName,image.contentType);
    }

    @GET
    @Path("/{postId}/standard-images")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","AGENTE_SEGURIDAD","CLIENTE"})
    public List<StandardReferenceImages.Dto> listStandardImages(@PathParam("postId") UUID postId){
        authorizedPost(postId);
        return references.dtos(StandardReferenceImage.POST_CONFIG,postId);
    }

    @POST
    @Path("/{postId}/standard-images")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Transactional
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
    public StandardReferenceImages.Dto addStandardImage(@PathParam("postId") UUID postId,@org.jboss.resteasy.reactive.RestForm("file") org.jboss.resteasy.reactive.multipart.FileUpload file){
        authorizedPost(postId);
        if(StandardReferenceImage.countOf(StandardReferenceImage.POST_CONFIG,postId)>=3) throw new BadRequestException("El puesto admite máximo 3 fotos estándar");
        StandardReferenceImage image=references.add(tenant.instanceCountryId(),StandardReferenceImage.POST_CONFIG,postId,"post",file);
        return new StandardReferenceImages.Dto(image.id,image.position,image.originalName,image.contentType);
    }

    public record StandardImageMetadata(String title, String detail) {}

    @PUT
    @Path("/{postId}/standard-image/{imageId}/metadata")
    @Transactional
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
    public StandardReferenceImages.Dto updateStandardImageMetadata(@PathParam("postId") UUID postId,@PathParam("imageId") UUID imageId,StandardImageMetadata input){
        authorizedPost(postId);
        if(input==null) throw new BadRequestException("Título y detalle obligatorios");
        String title=input.title()==null?"":input.title().trim();
        String detail=input.detail()==null?"":input.detail().trim();
        if(title.isEmpty()||detail.isEmpty()) throw new BadRequestException("Ingresa el título y detalle de la foto");
        if(title.length()>120||detail.length()>500) throw new BadRequestException("Título máximo 120 caracteres; detalle máximo 500 caracteres");
        StandardReferenceImage image=references.get(StandardReferenceImage.POST_CONFIG,postId,imageId);
        image.title=title;image.detail=detail;
        return new StandardReferenceImages.Dto(image.id,image.position,image.originalName,image.contentType,image.title,image.detail);
    }

    @GET
    @Path("/{postId}/standard-image/{imageId}")
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION","SUPERVISOR_SEGURIDAD","AGENTE_SEGURIDAD","CLIENTE"})
    public Response readStandardImage(@PathParam("postId") UUID postId,@PathParam("imageId") UUID imageId){
        authorizedPost(postId);
        StandardReferenceImage image=references.get(StandardReferenceImage.POST_CONFIG,postId,imageId);
        return Response.ok(references.read(image)).type(image.contentType).header(HttpHeaders.CACHE_CONTROL,"no-store").build();
    }

    @DELETE
    @Path("/{postId}/standard-image/{imageId}")
    @Transactional
    @RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
    public void deleteStandardImage(@PathParam("postId") UUID postId,@PathParam("imageId") UUID imageId){
        authorizedPost(postId);
        references.delete(StandardReferenceImage.POST_CONFIG,postId,imageId);
    }

    private void authorizedPost(UUID postId){
        PostEntity post=PostEntity.find("id=?1 and instanceCountryId=?2",postId,tenant.instanceCountryId()).firstResult();
        if(post==null) throw new NotFoundException("Puesto no encontrado");
        scope.requireCompany(point(post.pointId).companyId);
    }

    private StandardReferenceImage standardImage(UUID postId){
        return StandardReferenceImage.find("targetType=?1 and targetId=?2 and instanceCountryId=?3",StandardReferenceImage.POST_CONFIG,postId,tenant.instanceCountryId()).firstResult();
    }

    private void validate(SaveRequest request, PointEntity point){
        String type=request.postType()==null?"":request.postType().trim().toUpperCase(Locale.ROOT);
        if(!POST_TYPES.contains(type)) throw new BadRequestException("Tipo de Puesto inválido");
        boolean configured="CONFIGURED".equals(normalizeStatus(request.configStatus()));
        if(configured&&(request.description()==null||request.description().isBlank())) throw new BadRequestException("La descripción es obligatoria");
        if(request.description()!=null&&request.description().trim().length()>600) throw new BadRequestException("La descripción no puede superar 600 caracteres");
        if(request.alias()!=null&&request.alias().trim().length()>120) throw new BadRequestException("El alias no puede superar 120 caracteres");
        if(request.visualTitle()!=null&&request.visualTitle().trim().length()>300) throw new BadRequestException("El título o descripción no puede superar 300 caracteres");
        boolean hasCoordinates=request.atsLocationX()!=null&&request.atsLocationY()!=null;
        if(hasCoordinates){
            if(request.atsLocationX()<0||request.atsLocationX()>1||request.atsLocationY()<0||request.atsLocationY()>1) throw new BadRequestException("La ubicación del Puesto debe estar dentro de los límites del plano ATS");
            if(request.atsPackageId()==null) throw new BadRequestException("La ubicación del Puesto debe vincularse a la versión ATS vigente");
            AtsPointPackage ats=AtsPointPackage.find("id=?1 and pointId=?2 and instanceCountryId=?3 and current=true",request.atsPackageId(),point.id,tenant.instanceCountryId()).firstResult();
            if(ats==null) throw new BadRequestException("La ubicación debe vincularse a la versión ATS vigente del Punto");
        }else if(configured){
            if(request.atsLocationKey()==null||request.atsLocationKey().isBlank()||request.atsLocationLabel()==null||request.atsLocationLabel().isBlank()) throw new BadRequestException("Debe seleccionar la ubicación del Puesto directamente sobre el plano ATS");
        }
        if(request.skills()==null) throw new BadRequestException("Las habilidades son obligatorias");
        validateSkills(request.skills());
    }

    private void validateSkills(SkillSet skills){
        int[] values={skills.attendance(),skills.accessControl(),skills.patrol(),skills.judgement(),skills.tactical(),skills.bearing(),skills.leadership(),skills.customerService()};
        int total=0,fives=0,fours=0;
        for(int value:values){
            if(value<1||value>5) throw new BadRequestException("Cada habilidad debe estar entre 1 y 5 puntos");
            total+=value;
            if(value==5) fives++;
            if(value==4) fours++;
        }
        if(fives>1) throw new BadRequestException("Solo una habilidad puede tener 5 puntos");
        if(fours>2) throw new BadRequestException("Solo dos habilidades pueden tener 4 puntos");
        if(total>22) throw new BadRequestException("La suma de habilidades no puede superar 22 puntos");
    }

    private String normalizeStatus(String status){
        String value=status==null?"DRAFT":status.trim().toUpperCase(Locale.ROOT);
        if(!Set.of("DRAFT","CONFIGURED").contains(value)) throw new BadRequestException("Estado de configuración inválido");
        return value;
    }

    private PointEntity point(UUID pointId){
        if(pointId==null) throw new BadRequestException("pointId obligatorio");
        PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2",pointId,tenant.instanceCountryId()).firstResult();
        if(point==null) throw new NotFoundException("Punto no encontrado");
        return point;
    }

    private ConfigDto defaults(PostEntity post){
        String type=post.name!=null&&post.name.toLowerCase(Locale.ROOT).contains("acceso")?"CAA":post.name!=null&&post.name.toLowerCase(Locale.ROOT).contains("perímetro")?"PAT":"VIG";
        SkillSet skills=template(type);
        StandardReferenceImage image=standardImage(post.id);
        return new ConfigDto(post.id,post.code,post.name,type,"",null,null,image==null?null:image.id,image==null?null:image.originalName,"","",null,null,null,skills,null,"DRAFT",null,false,false,null,null,null,null);
    }

    private SkillSet template(String type){
        return switch(type){
            case "CAA" -> new SkillSet(3,3,1,3,1,3,1,3);
            case "PAT" -> new SkillSet(2,1,3,2,2,1,1,1);
            case "MIX" -> new SkillSet(3,3,3,3,2,3,1,3);
            default -> new SkillSet(2,1,1,2,2,2,1,1);
        };
    }

    private ConfigDto dto(PostEntity post,PostOperationalConfig c){
        StandardReferenceImage image=standardImage(c.postId);
        return new ConfigDto(c.postId,post.code,post.name,c.postType,c.description,c.alias,c.visualTitle,image==null?null:image.id,image==null?null:image.originalName,c.atsLocationKey,c.atsLocationLabel,c.atsPackageId,c.atsLocationX,c.atsLocationY,
            new SkillSet(c.skillAttendance,c.skillAccessControl,c.skillPatrol,c.skillJudgement,c.skillTactical,c.skillBearing,c.skillLeadership,c.skillCustomerService),
            c.adjustmentJustification,c.configStatus,c.updatedByUsername,c.stationVisintEnabled,c.duressProtocolEnabled,c.stationMatchThreshold,c.latitude,c.longitude,c.radiusM);
    }

    private String blankToNull(String value){return value==null||value.isBlank()?null:value.trim();}
    private String blankToEmpty(String value){return value==null?"":value.trim();}

    private BadRequestException validationResponse(String message){
        return new BadRequestException(Response.status(Response.Status.BAD_REQUEST)
            .type(MediaType.APPLICATION_JSON)
            .entity(Map.of("message",message==null||message.isBlank()?"La solicitud no cumple las validaciones requeridas.":message))
            .build());
    }
}
