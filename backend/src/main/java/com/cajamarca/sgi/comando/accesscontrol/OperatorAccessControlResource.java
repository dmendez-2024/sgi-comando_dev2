package com.cajamarca.sgi.comando.accesscontrol;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.bitacora.LogbookAccreditation;
import com.cajamarca.sgi.comando.bitacora.LogbookProtocol;
import com.cajamarca.sgi.comando.bitacora.LogbookProtocolField;
import com.cajamarca.sgi.comando.bitacora.LogbookProtocolPostScope;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import com.cajamarca.sgi.comando.operator.OperatorContext;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Control de accesos del Operador (SGI: Operador). Igual que el resto de /api/v1/operator: @Authenticated y el
 *  OperatorContext exige IDENT, Rol de operador y la asignación vigente del empleado. */
@Path("/api/v1/operator/access-control") @Authenticated @Produces(MediaType.APPLICATION_JSON)
public class OperatorAccessControlResource {
    private static final ZoneId OPERATING_ZONE=ZoneId.of("America/Guayaquil");
    @Inject TenantContext tenant;
    @Inject OperatorContext operator;
    @Inject EntityManager entityManager;

    public record ResolveRequest(UUID assignmentId,UUID pointId,String qrValue) {}
    public record SearchRequest(UUID assignmentId,UUID pointId,UUID accreditationId,UUID fieldId,String identification) {}
    public record PersonDto(UUID entryId,String identification,String lastNames,String firstNames,String accreditation,String organizationalReference,LocalDate validUntil,String photoBase64) {}
    public record ResolveResponse(String decision,String message,PersonDto person) {}
    public record CatalogEntry(String tokenHash,String identification,String lastNames,String firstNames,String accreditation,String organizationalReference,LocalDate validFrom,LocalDate validUntil,String decision,String message) {}

    @POST @Path("/white-list/lookup") @Consumes(MediaType.APPLICATION_JSON)
    public ResolveResponse lookup(SearchRequest request){
        if(request==null||request.assignmentId()==null||request.pointId()==null||request.accreditationId()==null||request.fieldId()==null||request.identification()==null)
            throw new BadRequestException("Asignación, Punto, acreditación, campo e identificación son obligatorios.");
        PointEntity point=assignedPoint(request.assignmentId(),request.pointId());
        String normalized=request.identification().replaceAll("[^A-Za-z0-9]","").toUpperCase(Locale.ROOT);
        if(normalized.isBlank()||normalized.length()>40)throw new BadRequestException("Ingrese una identificación válida.");
        LogbookAccreditation accreditation=LogbookAccreditation.find("id=?1 and instanceCountryId=?2",request.accreditationId(),tenant.instanceCountryId()).firstResult();
        LogbookProtocolField field=LogbookProtocolField.find("id=?1 and accreditationId=?2 and instanceCountryId=?3",request.fieldId(),request.accreditationId(),tenant.instanceCountryId()).firstResult();
        if(accreditation==null||field==null||!"BUSQUEDA_MANUAL".equals(field.captureMode)||!"IDENTIFICACION".equals(field.section)||!"TEXTO".equals(field.fieldType)||!accreditation.whiteListEnabled)
            throw new BadRequestException("La búsqueda no está configurada para esta acreditación.");
        LogbookProtocol protocol=LogbookProtocol.find("id=?1 and instanceCountryId=?2",accreditation.protocolId,tenant.instanceCountryId()).firstResult();
        if(protocol==null||!"ACTIVO".equals(protocol.status)||!"PAX".equals(protocol.objectType)||!("INGRESO".equals(protocol.applicationType)||"AMBOS".equals(protocol.applicationType))||
            LogbookProtocolPostScope.count("protocolId=?1 and postId=?2 and instanceCountryId=?3",protocol.id,operator.assignment(request.assignmentId(),operator.employee()).post().id,tenant.instanceCountryId())==0)
            throw new BadRequestException("El protocolo no está activo para este Puesto.");
        ServiceEntity service=service(point);
        AccessControlPerson person=AccessControlPerson.find("instanceCountryId=?1 and objectType='PAX' and identificationNormalized=?2",tenant.instanceCountryId(),normalized).firstResult();
        if(person==null)return new ResolveResponse("NOT_FOUND","No se encontró la persona. Puede continuar el registro manualmente.",null);
        List<AccessControlEntry> entries=AccessControlEntry.list("instanceCountryId=?1 and personId=?2 and clientId=?3 and listType='WHITE'",tenant.instanceCountryId(),person.id,service.clientId);
        AccessControlEntry white=entries.stream().filter(row->applies(row.id,point.id)&&valid(row)&&
            (accreditation.name.equalsIgnoreCase(row.accreditation)||accreditation.code.equalsIgnoreCase(row.accreditation)))
            .max(Comparator.comparing(row->row.validUntil)).orElse(null);
        if(white==null)return new ResolveResponse("NOT_APPLICABLE","La persona no tiene autorización vigente para esta acreditación en este Punto.",null);
        AccessControlEntry black=activeBlack(white,point.id);
        if(black!=null)return new ResolveResponse("DENIED",black.observations==null?"La persona tiene prohibido el ingreso a este Punto.":black.observations,
            new PersonDto(white.id,person.identification,person.lastNames,person.firstNames,white.accreditation,white.organizationalReference,white.validUntil,null));
        return new ResolveResponse("AUTHORIZED","Persona encontrada en Lista Blanca. Confirme la identidad antes de continuar.",
            new PersonDto(white.id,person.identification,person.lastNames,person.firstNames,white.accreditation,white.organizationalReference,white.validUntil,
                person.photoData==null||person.photoData.length==0?null:Base64.getEncoder().encodeToString(person.photoData)));
    }

    @POST @Path("/qr/resolve") @Consumes(MediaType.APPLICATION_JSON)
    public ResolveResponse resolve(ResolveRequest request){
        if(request==null||request.assignmentId()==null||request.pointId()==null||request.qrValue()==null||request.qrValue().isBlank())throw new BadRequestException("Asignación, Punto y código QR son obligatorios.");
        PointEntity point=assignedPoint(request.assignmentId(),request.pointId());ServiceEntity service=service(point);
        String qr=request.qrValue().trim();
        AccessControlPerson person;
        if(isLegacyQr(qr)){
            // QR heredado: MD5 de la identificación. La consulta usa un índice de expresión,
            // sin trasladar MD5 al modelo actual de credenciales revocables.
            @SuppressWarnings("unchecked") List<Object> ids=entityManager.createNativeQuery("SELECT id FROM access_control_person WHERE instance_country_id=:tenant AND object_type='PAX' AND md5(identification)=:legacyHash LIMIT 1")
                .setParameter("tenant",tenant.instanceCountryId()).setParameter("legacyHash",qr.toLowerCase(Locale.ROOT)).getResultList();
            person=ids.isEmpty()?null:AccessControlPerson.find("id=?1 and instanceCountryId=?2",UUID.fromString(ids.get(0).toString()),tenant.instanceCountryId()).firstResult();
        }else{
            String hash=hashQr(qr);
            person=AccessControlPerson.find("instanceCountryId=?1 and qrTokenHash=?2",tenant.instanceCountryId(),hash).firstResult();
        }
        if(person==null||person.qrRevokedAt!=null)return new ResolveResponse("NOT_FOUND","El código QR no corresponde a una persona con credencial vigente.",null);
        List<AccessControlEntry> authorizations=AccessControlEntry.list("instanceCountryId=?1 and personId=?2 and clientId=?3 and listType='WHITE'",tenant.instanceCountryId(),person.id,service.clientId);
        List<AccessControlEntry> applicable=authorizations.stream().filter(row->applies(row.id,point.id)).toList();
        if(applicable.isEmpty())return new ResolveResponse("NOT_APPLICABLE","La persona no tiene autorización para este Punto.",null);
        AccessControlEntry white=applicable.stream().filter(this::valid).max(Comparator.comparing(row->row.validUntil)).orElse(null);
        if(white==null)return new ResolveResponse("NOT_VALID","La persona no tiene una autorización vigente para este Punto.",null);
        AccessControlEntry black=activeBlack(white,point.id);
        if(black!=null)return new ResolveResponse("DENIED",black.observations==null?"La persona tiene prohibido el ingreso a este Punto.":black.observations,
            new PersonDto(white.id,person.identification,person.lastNames,person.firstNames,white.accreditation,white.organizationalReference,white.validUntil,null));
        PersonDto result=new PersonDto(white.id,person.identification,person.lastNames,person.firstNames,white.accreditation,white.organizationalReference,white.validUntil,
            person.photoData==null||person.photoData.length==0?null:Base64.getEncoder().encodeToString(person.photoData));
        return new ResolveResponse("AUTHORIZED","Autorización vigente. Verifique los datos antes de registrar el ingreso.",result);
    }

    @GET @Path("/catalog")
    public List<CatalogEntry> catalog(@QueryParam("assignmentId") UUID assignmentId,@QueryParam("pointId") UUID pointId){
        PointEntity point=assignedPoint(assignmentId,pointId);ServiceEntity service=service(point);LocalDate today=today();
        List<AccessControlEntry> whites=AccessControlEntry.list("instanceCountryId=?1 and clientId=?2 and listType='WHITE' and status='ACTIVE'",tenant.instanceCountryId(),service.clientId);
        return whites.stream().filter(row->applies(row.id,point.id)&&!today.isBefore(row.validFrom)&&!today.isAfter(row.validUntil)).map(row->new AbstractMap.SimpleEntry<>(row,person(row))).filter(pair->pair.getValue().qrTokenHash!=null&&pair.getValue().qrRevokedAt==null).map(pair->{AccessControlEntry row=pair.getKey();AccessControlPerson person=pair.getValue();AccessControlEntry black=activeBlack(row,point.id);return new CatalogEntry(person.qrTokenHash,person.identification,person.lastNames,person.firstNames,row.accreditation,row.organizationalReference,row.validFrom,row.validUntil,black==null?"AUTHORIZED":"DENIED",black==null?"Autorización vigente.":black.observations);}).toList();
    }

    private AccessControlEntry activeBlack(AccessControlEntry white,UUID pointId){List<AccessControlEntry> rows=AccessControlEntry.list("instanceCountryId=?1 and clientId=?2 and listType='BLACK' and personId=?3",tenant.instanceCountryId(),white.clientId,white.personId);return rows.stream().filter(this::valid).filter(row->applies(row.id,pointId)).findFirst().orElse(null);}
    private AccessControlPerson person(AccessControlEntry row){AccessControlPerson person=AccessControlPerson.find("id=?1 and instanceCountryId=?2",row.personId,tenant.instanceCountryId()).firstResult();if(person==null)throw new NotFoundException("Identidad asociada no encontrada.");return person;}
    private boolean valid(AccessControlEntry row){LocalDate today=today();return "ACTIVE".equals(row.status)&&!today.isBefore(row.validFrom)&&!today.isAfter(row.validUntil);}
    private static LocalDate today(){return LocalDate.now(OPERATING_ZONE);}
    private boolean applies(UUID entryId,UUID pointId){return AccessControlEntryPoint.count("entryId=?1 and pointId=?2 and instanceCountryId=?3 and revokedAt is null",entryId,pointId,tenant.instanceCountryId())>0;}
    private PointEntity assignedPoint(UUID assignmentId,UUID pointId){
        UUID employee=operator.employee();
        if(assignmentId==null||pointId==null)throw new BadRequestException("Asignación y Punto son obligatorios.");
        OperatorContext.Assignment assignment=operator.assignment(assignmentId,employee);
        Instant now=Instant.now();
        if(now.isBefore(assignment.shift().startsAt.minusSeconds(3540))||now.isAfter(assignment.shift().endsAt))
            throw new ForbiddenException("La asignación no está vigente para validar accesos.");
        if(!assignment.point().id.equals(pointId))throw new ForbiddenException("El Punto no corresponde a la asignación vigente.");
        return assignment.point();
    }
    private ServiceEntity service(PointEntity point){ServiceEntity service=ServiceEntity.find("id=?1 and instanceCountryId=?2",point.serviceId,tenant.instanceCountryId()).firstResult();if(service==null)throw new NotFoundException("Servicio no encontrado.");return service;}
    private void requireClient(PointEntity point,UUID clientId){if(!clientId.equals(service(point).clientId))throw new BadRequestException("La autorización pertenece a otro Cliente.");}
    static boolean isLegacyQr(String value){return value!=null&&value.trim().matches("(?i)[0-9a-f]{32}");}
    static String hashQr(String value){String trimmed=value.trim();if(!trimmed.startsWith("SGI-WL1."))throw new BadRequestException("Formato de código QR no reconocido.");try{byte[] token=Base64.getUrlDecoder().decode(trimmed.substring("SGI-WL1.".length()));if(token.length!=32)throw new BadRequestException("Código QR inválido.");return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token));}catch(BadRequestException ex){throw ex;}catch(IllegalArgumentException ex){throw new BadRequestException("Código QR inválido.");}catch(Exception ex){throw new InternalServerErrorException("No fue posible validar el código QR.");}}
}
