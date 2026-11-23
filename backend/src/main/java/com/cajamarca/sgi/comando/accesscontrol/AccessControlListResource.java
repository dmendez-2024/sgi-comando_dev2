package com.cajamarca.sgi.comando.accesscontrol;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import java.time.*;
import java.util.*;
import java.io.ByteArrayOutputStream;
import java.security.*;
import java.io.IOException;
import java.nio.file.Files;
import com.cajamarca.sgi.comando.storage.ImageSniffer;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

@Path("/api/access-control-lists")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed({"PRESIDENTE","GERENCIA_GENERAL","DIRECTOR_OPERACIONES_LATAM","DIRECTOR_OPERACIONES_NACIONAL","DIRECTOR_NACIONAL","DIRECTOR_ZONAL","JEFE_REGIONAL","COORDINADOR_COMPANIA","ASISTENTE_COORDINACION"})
public class AccessControlListResource {
    private static final Set<String> LIST_TYPES=Set.of("WHITE","BLACK"),STATUSES=Set.of("ACTIVE","INACTIVE"),OBJECT_TYPES=Set.of("PAX","VHL","CONT");
    @Inject TenantContext tenant;
    @Inject OperationalScopeService scope;
    @Inject SecurityIdentity identity;
    @Inject EntityManager entityManager;

    public record PointDto(UUID id,String code,String name) {}
    public record RevocationDto(UUID pointId,Instant revokedAt,String revokedBy,String reason) {}
    public record EntryDto(UUID id,UUID clientId,String listType,String objectType,String identification,String lastNames,String firstNames,String accreditation,String organizationalReference,LocalDate validFrom,LocalDate validUntil,String status,String effectiveStatus,String observations,boolean hasPhoto,boolean hasQr,List<UUID> pointIds,List<PointDto> points,List<RevocationDto> revocations,String createdBy,Instant createdAt,String updatedBy,Instant updatedAt) {}
    public record SaveRequest(UUID clientId,String listType,String objectType,String identification,String lastNames,String firstNames,String accreditation,String organizationalReference,LocalDate validFrom,LocalDate validUntil,String status,String observations,List<UUID> pointIds,String photoBase64,String photoContentType,String photoFilename) {}
    public record RevokePointRequest(String reason) {}
    public record ImportResult(int imported) {}
    public record PageDto(List<EntryDto> items,long total,int page,int size) {}

    @ServerExceptionMapper
    public Response importError(WebApplicationException error){
        String message=error.getMessage()==null?"No se pudo procesar la solicitud.":error.getMessage();
        // Tipo explícito: en endpoints que producen xlsx/pdf/png el error debe seguir llegando como JSON legible.
        return Response.status(error.getResponse().getStatus()).type(MediaType.APPLICATION_JSON).entity(Map.of("message",message)).build();
    }

    @GET @Path("/template") @Produces("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    public Response template(@QueryParam("clientId") UUID clientId,@QueryParam("listType") String listType,@QueryParam("pointId") UUID pointId){
        // pointId es opcional por compatibilidad con clientes que aún no lo envían; si llega, se valida el Punto real.
        requireClient(clientId);if(pointId!=null)pointForClient(pointId,clientId);boolean white="WHITE".equals(normalizeDefault(listType,LIST_TYPES,"WHITE","Tipo de lista inválido"));
        try(XSSFWorkbook workbook=new XSSFWorkbook();ByteArrayOutputStream output=new ByteArrayOutputStream()){
            Sheet sheet=workbook.createSheet("Autorizaciones");
            String[] headers=white?
                new String[]{"Identificación *","Apellidos *","Nombres *","Acreditación *","Organización / área / cargo","Inicio de vigencia *","Fin de vigencia *","Observaciones"}:
                new String[]{"Identificación *","Apellidos *","Nombres *","Acreditación *","Organización / área / cargo","Puntos permitidos","Inicio de vigencia *","Fin de vigencia *","Observaciones"};
            Row header=sheet.createRow(0);CellStyle headerStyle=workbook.createCellStyle();
            Font whiteFont=workbook.createFont();whiteFont.setBold(true);whiteFont.setColor(IndexedColors.WHITE.getIndex());
            headerStyle.setFillForegroundColor(IndexedColors.BLACK.getIndex());headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);headerStyle.setFont(whiteFont);
            for(int i=0;i<headers.length;i++){Cell cell=header.createCell(i);cell.setCellValue(headers[i]);cell.setCellStyle(headerStyle);}
            sheet.createFreezePane(0,1);
            CellStyle textStyle=workbook.createCellStyle();textStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
            for(int column:white?new int[]{0,5,6}:new int[]{0,5,6,7})sheet.setDefaultColumnStyle(column,textStyle);
            Sheet help=workbook.createSheet("Instrucciones");
            String[] instructions=white?
                new String[]{"Complete solo la hoja Autorizaciones; no cambie los encabezados.","Las columnas con * son obligatorias. Las demás pueden quedar vacías.","Cada persona se autoriza únicamente en el Punto desde el que se realiza la carga.","Fechas: AAAA-MM-DD o DD/MM/AAAA. Todas las autorizaciones se crean ACTIVAS.","Fotos opcionales: adjúntelas en la pantalla y nombre cada archivo con la identificación exacta: 0912345678.jpg.","Cada identificación puede aparecer una sola vez. Máximo 500 personas y 5 MB por foto."}:
                new String[]{"Complete solo la hoja Autorizaciones; no cambie los encabezados.","Las columnas con * son obligatorias. Las demás pueden quedar vacías.","Si Puntos permitidos queda vacío se usa el Punto actual.","Fechas: AAAA-MM-DD o DD/MM/AAAA. Todas las restricciones se crean ACTIVAS.","Para varios Puntos use los códigos de la hoja Puntos separados por punto y coma (;). Incluya el Punto actual.","Fotos opcionales: adjúntelas en la pantalla y nombre cada archivo con la identificación exacta: 0912345678.jpg.","Cada identificación puede aparecer una sola vez. Máximo 500 personas y 5 MB por foto."};
            for(int i=0;i<instructions.length;i++)help.createRow(i).createCell(0).setCellValue(instructions[i]);help.setColumnWidth(0,23000);
            for(int i=0;i<headers.length;i++)sheet.setColumnWidth(i,i==headers.length-1?9500:6000);
            if(!white){Sheet points=workbook.createSheet("Puntos");points.createRow(0).createCell(0).setCellValue("Código");points.getRow(0).createCell(1).setCellValue("Nombre");
                int row=1;for(PointEntity point:accessiblePoints(pointsForClient(clientId))){Row item=points.createRow(row++);item.createCell(0).setCellValue(point.code);item.createCell(1).setCellValue(point.name);}
                points.setColumnWidth(0,6500);points.setColumnWidth(1,12000);}
            workbook.write(output);
            return Response.ok(output.toByteArray()).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"plantilla-control-accesos.xlsx\"").build();
        }catch(IOException error){throw new InternalServerErrorException("No fue posible generar la plantilla.",error);}
    }

    @POST @Path("/import") @Consumes(MediaType.MULTIPART_FORM_DATA) @Transactional
    public ImportResult importWorkbook(@RestForm("clientId") UUID clientId,@RestForm("listType") String listType,@RestForm("pointId") UUID pointId,
                                       @RestForm("file") FileUpload file,@RestForm("photos") List<FileUpload> photos) throws IOException {
        requireClient(clientId);pointForClient(pointId,clientId);String type=normalize(listType,LIST_TYPES,"Tipo de lista inválido");
        if(file==null||file.fileName()==null||file.size()>2*1024*1024||!file.fileName().toLowerCase(Locale.ROOT).endsWith(".xlsx"))throw new BadRequestException("Seleccione una plantilla .xlsx de máximo 2 MB.");
        Map<String,FileUpload> images=new HashMap<>();long totalPhotoBytes=0;
        if(photos!=null&&photos.size()>500)throw new BadRequestException("Adjunte máximo 500 fotografías.");
        for(FileUpload photo:photos==null?List.<FileUpload>of():photos){
            if(photo.fileName()==null)throw new BadRequestException("Una fotografía no tiene nombre de archivo.");
            String name=photo.fileName();int dot=name.lastIndexOf('.');String photoIdentity=normalizeIdentity(dot>0?name.substring(0,dot):name);
            if(photoIdentity.isBlank())throw new BadRequestException("La fotografía "+name+" debe llevar la identificación de la persona como nombre.");
            totalPhotoBytes+=photo.size();
            if(totalPhotoBytes>25L*1024*1024)throw new BadRequestException("Las fotografías de una importación no pueden superar 25 MB en total.");
            if(photo.size()>5*1024*1024||!Set.of("image/jpeg","image/png","image/webp").contains(ImageSniffer.detect(photo.uploadedFile())))throw new BadRequestException("Las fotos deben ser JPG, PNG o WebP de máximo 5 MB.");
            if(images.putIfAbsent(photoIdentity,photo)!=null)throw new BadRequestException("Hay dos fotografías para la identificación "+photoIdentity+". Adjunte solo una.");
        }
        List<SaveRequest> records=new ArrayList<>();List<Integer> recordLines=new ArrayList<>();Set<String> identities=new HashSet<>(),usedPhotos=new HashSet<>();DataFormatter format=new DataFormatter(Locale.ROOT);
        try(Workbook workbook=WorkbookFactory.create(file.uploadedFile().toFile())){
            Sheet sheet=workbook.getSheet("Autorizaciones");if(sheet==null)throw new BadRequestException("La hoja Autorizaciones no existe.");
            boolean white="WHITE".equals(type);
            String[] expected=white?
                new String[]{"Identificación *","Apellidos *","Nombres *","Acreditación *","Organización / área / cargo","Inicio de vigencia *","Fin de vigencia *","Observaciones"}:
                new String[]{"Identificación *","Apellidos *","Nombres *","Acreditación *","Organización / área / cargo","Puntos permitidos","Inicio de vigencia *","Fin de vigencia *","Observaciones"};
            String[] technical=white?
                new String[]{"identificacion","apellidos","nombres","acreditacion","organizacion_area_cargo","inicio_vigencia","fin_vigencia","observaciones"}:
                new String[]{"identificacion","apellidos","nombres","acreditacion","organizacion_area_cargo","puntos_codigos","inicio_vigencia","fin_vigencia","observaciones"};
            Row header=sheet.getRow(0);for(int i=0;i<expected.length;i++){String actual=header==null?"":format.formatCellValue(header.getCell(i)).trim();if(!expected[i].equals(actual)&&!technical[i].equals(actual))throw new BadRequestException("La columna "+(i+1)+" debe llamarse «"+expected[i]+"». Descargue la plantilla actual y copie sus datos allí.");}
            Map<String,UUID> pointByCode=new HashMap<>();if(!white)for(PointEntity point:pointsForClient(clientId))pointByCode.put(point.code.toUpperCase(Locale.ROOT),point.id);
            if(sheet.getLastRowNum()>1000)throw new BadRequestException("La plantilla contiene demasiadas filas. Máximo 500 personas.");
            for(int number=1;number<=sheet.getLastRowNum();number++){
                Row row=sheet.getRow(number);if(row==null)continue;
                String[] value=new String[expected.length];boolean blank=true;for(int i=0;i<value.length;i++){value[i]=format.formatCellValue(row.getCell(i)).trim();if(!value[i].isBlank())blank=false;}if(blank)continue;
                if(records.size()>=500)throw new BadRequestException("La importación admite máximo 500 personas.");
                int line=number+1;List<UUID> pointIds=new ArrayList<>();if(white||value[5].isBlank())pointIds.add(pointId);else for(String code:value[5].split(";")){UUID id=pointByCode.get(code.trim().toUpperCase(Locale.ROOT));if(id==null)throw new BadRequestException("Fila "+line+", Puntos permitidos: no existe el Punto "+code.trim()+". Consulte la hoja Puntos.");if(!pointIds.contains(id))pointIds.add(id);}
                if(!pointIds.contains(pointId))throw new BadRequestException("Fila "+line+", Puntos permitidos: incluya el Punto desde el que está importando.");
                String identity=normalizeIdentity(value[0]);FileUpload photo=images.get(identity);
                if(photo!=null&&!usedPhotos.add(identity))throw new BadRequestException("Fila "+line+": la foto ya está asignada a otra persona.");
                String base64=photo==null?null:Base64.getEncoder().encodeToString(Files.readAllBytes(photo.uploadedFile()));
                int dateColumn=white?5:6;
                LocalDate from=parseImportDate(row.getCell(dateColumn),format,line,"Inicio de vigencia"),until=parseImportDate(row.getCell(dateColumn+1),format,line,"Fin de vigencia");
                SaveRequest request=new SaveRequest(clientId,type,"PAX",value[0],value[1],value[2],value[3],value[4],from,until,"ACTIVE",value[dateColumn+2],pointIds,base64,photo==null?null:photo.contentType(),photo==null?null:photo.fileName());
                try{validate(request,null);validateWhiteAgainstBlack(request);}catch(WebApplicationException error){throw new BadRequestException("Fila "+line+": "+error.getMessage());}
                if(!identities.add(identity))throw new BadRequestException("Fila "+line+": identificación repetida en el archivo.");
                records.add(request);
                recordLines.add(line);
            }
        }catch(WebApplicationException error){throw error;}catch(Exception error){throw new BadRequestException("No fue posible leer el Excel. Verifique la plantilla y vuelva a intentarlo.");}
        if(records.isEmpty())throw new BadRequestException("La plantilla no tiene personas para importar.");
        for(String name:images.keySet())if(!usedPhotos.contains(name))throw new BadRequestException("La fotografía "+images.get(name).fileName()+" no coincide con ninguna identificación del Excel. Renombre el archivo con la identificación exacta.");
        for(int index=0;index<records.size();index++)try{create(records.get(index));}catch(WebApplicationException error){throw new BadRequestException("Fila "+recordLines.get(index)+": "+error.getMessage());}
        return new ImportResult(records.size());
    }

    private static LocalDate parseImportDate(Cell cell,DataFormatter format,int line,String column){
        if(cell!=null && cell.getCellType()==CellType.NUMERIC && DateUtil.isCellDateFormatted(cell))
            return cell.getLocalDateTimeCellValue().toLocalDate();
        String raw=format.formatCellValue(cell).trim();
        try{return LocalDate.parse(raw);}catch(Exception ignored){}
        try{return LocalDate.parse(raw,java.time.format.DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT));}
        catch(Exception ignored){throw new BadRequestException("Fila "+line+", "+column+": ingrese una fecha válida (AAAA-MM-DD o DD/MM/AAAA).");}
    }

    @GET
    public PageDto list(@QueryParam("clientId") UUID clientId,@QueryParam("listType") String listType,@QueryParam("pointId") UUID pointId,@QueryParam("status") String status,@QueryParam("q") String query,@QueryParam("accreditation") String accreditation,@QueryParam("createdFrom") String createdFromText,@QueryParam("createdUntil") String createdUntilText,@QueryParam("sharedPointId") UUID sharedPointId,@QueryParam("page") @DefaultValue("0") int page,@QueryParam("size") @DefaultValue("30") int size){
        requireClient(clientId);String type=normalize(listType,LIST_TYPES,"Tipo de lista inválido");
        LocalDate createdFrom=parseDate(createdFromText),createdUntil=parseDate(createdUntilText);
        if(createdFrom!=null&&createdUntil!=null&&createdUntil.isBefore(createdFrom))throw new BadRequestException("La fecha final no puede ser anterior a la inicial.");
        if(page<0||page>1_000_000||size<1||size>100)throw new BadRequestException("Página o tamaño inválido (máximo 100). ");
        if(pointId!=null)pointForClient(pointId,clientId);
        if(sharedPointId!=null)pointForClient(sharedPointId,clientId);
        StringBuilder where=new StringBuilder("e.instance_country_id = :tenant AND e.client_id = :client AND e.list_type = :type");
        Map<String,Object> params=new HashMap<>();params.put("tenant",tenant.instanceCountryId());params.put("client",clientId);params.put("type",type);
        if(pointId!=null){where.append(" AND EXISTS (SELECT 1 FROM access_control_entry_point ep WHERE ep.entry_id=e.id AND ep.instance_country_id=:tenant AND ep.point_id=:point)");params.put("point",pointId);}
        if(sharedPointId!=null){where.append(" AND EXISTS (SELECT 1 FROM access_control_entry_point sp WHERE sp.entry_id=e.id AND sp.instance_country_id=:tenant AND sp.point_id=:shared AND sp.revoked_at IS NULL)");params.put("shared",sharedPointId);}
        if(query!=null&&!query.isBlank()){where.append(" AND (lower(p.identification) LIKE :search ESCAPE '!' OR lower(p.first_names) LIKE :search ESCAPE '!' OR lower(p.last_names) LIKE :search ESCAPE '!')");params.put("search","%"+query.trim().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");}
        if(accreditation!=null&&!accreditation.isBlank()){where.append(" AND lower(e.accreditation)=:accreditation");params.put("accreditation",accreditation.trim().toLowerCase(Locale.ROOT));}
        ZoneId zone=ZoneId.of("America/Guayaquil");
        if(createdFrom!=null){where.append(" AND e.created_at >= :from");params.put("from",createdFrom.atStartOfDay(zone).toInstant());}
        if(createdUntil!=null){where.append(" AND e.created_at < :until");params.put("until",createdUntil.plusDays(1).atStartOfDay(zone).toInstant());}
        if(status!=null&&!status.isBlank()){
            String state=normalize(status,STATUSES,"Estado inválido");
            String revoked=pointId==null?"false":"EXISTS (SELECT 1 FROM access_control_entry_point rp WHERE rp.entry_id=e.id AND rp.instance_country_id=:tenant AND rp.point_id=:point AND rp.revoked_at IS NOT NULL)";
            where.append("ACTIVE".equals(state)?" AND e.status='ACTIVE' AND NOT ("+revoked+")":" AND (e.status='INACTIVE' OR "+revoked+")");
        }
        String from=" FROM access_control_entry e JOIN access_control_person p ON p.id=e.person_id AND p.instance_country_id=e.instance_country_id WHERE "+where;
        Query countQuery=entityManager.createNativeQuery("SELECT count(*)"+from);params.forEach(countQuery::setParameter);
        long total=((Number)countQuery.getSingleResult()).longValue();
        Query dataQuery=entityManager.createNativeQuery("SELECT e.id,e.client_id,e.list_type,e.object_type,p.identification,p.last_names,p.first_names,e.accreditation,e.organizational_reference,e.valid_from,e.valid_until,e.status,e.observations,(p.photo_data IS NOT NULL),(p.qr_png IS NOT NULL AND p.qr_revoked_at IS NULL),e.created_by_username,e.created_at,e.updated_by_username,e.updated_at"+from+" ORDER BY e.updated_at DESC,e.id DESC");
        params.forEach(dataQuery::setParameter);dataQuery.setFirstResult(page*size);dataQuery.setMaxResults(size);
        @SuppressWarnings("unchecked") List<Object[]> data=dataQuery.getResultList();
        if(data.isEmpty())return new PageDto(List.of(),total,page,size);
        List<UUID> entryIds=data.stream().map(row->(UUID)row[0]).toList();
        Query linksQuery=entityManager.createNativeQuery("SELECT ep.entry_id,ep.point_id,ep.revoked_at,ep.revoked_by_username,ep.revocation_reason,pt.code,pt.name FROM access_control_entry_point ep LEFT JOIN point pt ON pt.id=ep.point_id AND pt.instance_country_id=ep.instance_country_id WHERE ep.instance_country_id=:tenant AND ep.entry_id IN (:ids)");
        linksQuery.setParameter("tenant",tenant.instanceCountryId());linksQuery.setParameter("ids",entryIds);
        @SuppressWarnings("unchecked") List<Object[]> links=linksQuery.getResultList();
        Map<UUID,List<PointDto>> activePoints=new HashMap<>();Map<UUID,List<RevocationDto>> revocations=new HashMap<>();
        for(Object[] link:links){UUID entryId=(UUID)link[0],linkedPoint=(UUID)link[1];if(link[2]!=null){revocations.computeIfAbsent(entryId,key->new ArrayList<>()).add(new RevocationDto(linkedPoint,toInstant(link[2]),(String)link[3],(String)link[4]));}else if(link[5]!=null){activePoints.computeIfAbsent(entryId,key->new ArrayList<>()).add(new PointDto(linkedPoint,(String)link[5],(String)link[6]));}}
        LocalDate today=LocalDate.now(zone);List<EntryDto> items=new ArrayList<>(data.size());
        for(Object[] row:data){UUID id=(UUID)row[0];List<PointDto> rowPoints=activePoints.getOrDefault(id,List.of()).stream().sorted(Comparator.comparing(PointDto::name)).toList();LocalDate validFrom=toDate(row[9]),validUntil=toDate(row[10]);String rowStatus=(String)row[11];String effective=!"ACTIVE".equals(rowStatus)?"INACTIVE":today.isAfter(validUntil)?"EXPIRED":today.isBefore(validFrom)?"SCHEDULED":!validUntil.isAfter(today.plusDays(30))?"EXPIRING":"VALID";items.add(new EntryDto(id,(UUID)row[1],(String)row[2],(String)row[3],(String)row[4],(String)row[5],(String)row[6],(String)row[7],(String)row[8],validFrom,validUntil,rowStatus,effective,(String)row[12],Boolean.TRUE.equals(row[13]),"WHITE".equals(row[2])&&Boolean.TRUE.equals(row[14]),rowPoints.stream().map(PointDto::id).toList(),rowPoints,revocations.getOrDefault(id,List.of()),(String)row[15],toInstant(row[16]),(String)row[17],toInstant(row[18])));}
        return new PageDto(items,total,page,size);
    }
    private static LocalDate toDate(Object value){return value instanceof LocalDate date?date:((java.sql.Date)value).toLocalDate();}
    private static Instant toInstant(Object value){if(value instanceof Instant instant)return instant;if(value instanceof java.time.OffsetDateTime date)return date.toInstant();return ((java.sql.Timestamp)value).toInstant();}

    @GET @Path("/accreditations")
    public List<String> accreditations(@QueryParam("clientId") UUID clientId,@QueryParam("listType") String listType,@QueryParam("pointId") UUID pointId){
        requireClient(clientId);String type=normalize(listType,LIST_TYPES,"Tipo de lista inválido");pointForClient(pointId,clientId);
        Query sql=entityManager.createNativeQuery("SELECT DISTINCT e.accreditation FROM access_control_entry e JOIN access_control_entry_point ep ON ep.entry_id=e.id AND ep.instance_country_id=e.instance_country_id WHERE e.instance_country_id=:tenant AND e.client_id=:client AND e.list_type=:type AND ep.point_id=:point AND e.accreditation IS NOT NULL AND e.accreditation<>'' ORDER BY e.accreditation");
        sql.setParameter("tenant",tenant.instanceCountryId());sql.setParameter("client",clientId);sql.setParameter("type",type);sql.setParameter("point",pointId);
        @SuppressWarnings("unchecked") List<String> result=sql.getResultList();return result;
    }

    @GET @Path("/shared-points")
    public List<PointDto> sharedPoints(@QueryParam("clientId") UUID clientId,@QueryParam("listType") String listType,@QueryParam("pointId") UUID pointId){
        requireClient(clientId);String type=normalize(listType,LIST_TYPES,"Tipo de lista inválido");pointForClient(pointId,clientId);
        Query sql=entityManager.createNativeQuery("SELECT DISTINCT p.id,p.code,p.name FROM access_control_entry e JOIN access_control_entry_point current_link ON current_link.entry_id=e.id AND current_link.instance_country_id=e.instance_country_id AND current_link.point_id=:point JOIN access_control_entry_point shared ON shared.entry_id=e.id AND shared.instance_country_id=e.instance_country_id AND shared.point_id<>:point AND shared.revoked_at IS NULL JOIN point p ON p.id=shared.point_id AND p.instance_country_id=e.instance_country_id WHERE e.instance_country_id=:tenant AND e.client_id=:client AND e.list_type=:type ORDER BY p.name");
        sql.setParameter("tenant",tenant.instanceCountryId());sql.setParameter("client",clientId);sql.setParameter("type",type);sql.setParameter("point",pointId);
        @SuppressWarnings("unchecked") List<Object[]> rows=sql.getResultList();return rows.stream().map(row->new PointDto((UUID)row[0],(String)row[1],(String)row[2])).toList();
    }

    @GET @Path("/qr/pdf") @Produces("application/pdf")
    public Response qrPdf(@QueryParam("clientId") UUID clientId,@QueryParam("pointId") UUID pointId,@QueryParam("status") String status,@QueryParam("q") String query,@QueryParam("accreditation") String accreditation,@QueryParam("createdFrom") String createdFrom,@QueryParam("createdUntil") String createdUntil,@QueryParam("sharedPointId") UUID sharedPointId){
        pointForClient(pointId,clientId);
        List<EntryDto> selected=new ArrayList<>();
        for(int page=0;;page++){
            PageDto batch=list(clientId,"WHITE",pointId,status,query,accreditation,createdFrom,createdUntil,sharedPointId,page,100);
            for(EntryDto row:batch.items())if(row.pointIds().contains(pointId)&&"ACTIVE".equals(row.status())&&row.hasQr()&&!"EXPIRED".equals(row.effectiveStatus())&&!"SCHEDULED".equals(row.effectiveStatus()))selected.add(row);
            if(selected.size()>500||((long)(page+1)*100)>=batch.total())break;
        }
        if(selected.isEmpty())throw new BadRequestException("No hay autorizaciones vigentes con QR para los filtros seleccionados.");
        if(selected.size()>500)throw new BadRequestException("La descarga admite hasta 500 autorizaciones. Acota los filtros.");
        List<AccessControlQrPdf.Item> items=selected.stream().map(row->{AccessControlPerson person=person(entry(row.id()));return new AccessControlQrPdf.Item(row.identification(),row.lastNames(),row.firstNames(),row.accreditation(),row.validUntil(),person.qrPng);}).toList();
        byte[] pdf=AccessControlQrPdf.render(items,pointForClient(pointId,clientId).name,user());
        return Response.ok(pdf,"application/pdf").header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"QR-lista-blanca-"+LocalDate.now(ZoneId.of("America/Guayaquil"))+".pdf\"").build();
    }

    @GET @Path("/points")
    public List<PointDto> points(@QueryParam("clientId") UUID clientId){requireClient(clientId);return accessiblePoints(pointsForClient(clientId)).stream().map(p->new PointDto(p.id,p.code,p.name)).toList();}

    @POST @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public EntryDto create(SaveRequest request){validate(request,null);validateWhiteAgainstBlack(request);AccessControlPerson person=personFor(request,null);AccessControlEntry row=new AccessControlEntry();row.id=UUID.randomUUID();row.instanceCountryId=tenant.instanceCountryId();row.personId=person.id;apply(row,request,true);row.createdByUsername=user();row.updatedByUsername=user();if("WHITE".equals(row.listType)&&person.qrTokenHash==null)generateQr(person);row.persistAndFlush();replacePoints(row,request.pointIds());return dto(row);}

    @PUT @Path("/{id}") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public EntryDto update(@PathParam("id") UUID id,SaveRequest request){AccessControlEntry row=entry(id);validate(request,row);validateWhiteAgainstBlack(request);AccessControlPerson person=personFor(request,row);row.personId=person.id;apply(row,request,false);row.updatedByUsername=user();replacePoints(row,request.pointIds());return dto(row);}

    @POST @Path("/{id}/points/{pointId}/revoke") @Consumes(MediaType.APPLICATION_JSON) @Transactional
    public EntryDto revokePoint(@PathParam("id") UUID id,@PathParam("pointId") UUID pointId,RevokePointRequest request){
        AccessControlEntry row=entry(id);requireClient(row.clientId);pointForClient(pointId,row.clientId);
        if(!"WHITE".equals(row.listType))throw new BadRequestException("Solo se puede retirar una autorización de Lista Blanca.");
        if(request==null||blank(request.reason()))throw new BadRequestException("Indica el motivo del retiro de la autorización.");
        String reason=request.reason().trim();if(reason.length()>500)throw new BadRequestException("El motivo no puede superar 500 caracteres.");
        AccessControlEntryPoint link=AccessControlEntryPoint.find("entryId=?1 and pointId=?2 and instanceCountryId=?3",id,pointId,tenant.instanceCountryId()).firstResult();
        if(link==null||link.revokedAt!=null)throw new ClientErrorException("La autorización ya no está activa en este Punto.",409);
        link.revokedAt=Instant.now();link.revokedByUsername=user();link.revocationReason=reason;
        row.updatedByUsername=user();row.updatedAt=Instant.now();return dto(row);
    }

    @GET @Path("/{id}/photo") @Produces("image/*")
    public Response photo(@PathParam("id") UUID id){AccessControlEntry row=entry(id);requireClient(row.clientId);AccessControlPerson person=person(row);if(person.photoData==null||person.photoData.length==0)throw new NotFoundException("La persona no tiene fotografía registrada.");String filename=person.photoFilename==null?"foto":person.photoFilename.replace("\"","");return Response.ok(person.photoData,person.photoContentType==null?"image/jpeg":person.photoContentType).header(HttpHeaders.CONTENT_DISPOSITION,"inline; filename=\""+filename+"\"").build();}

    @GET @Path("/{id}/qr") @Produces("image/png")
    public Response qr(@PathParam("id") UUID id){AccessControlEntry row=entry(id);requireClient(row.clientId);AccessControlPerson person=person(row);if(!"WHITE".equals(row.listType)||person.qrPng==null||person.qrRevokedAt!=null)throw new NotFoundException("La persona no tiene un código QR vigente.");return Response.ok(person.qrPng,"image/png").header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"QR-"+person.identification.replaceAll("[^A-Za-z0-9]","")+".png\"").build();}

    @POST @Path("/{id}/qr/regenerate") @Transactional
    public EntryDto regenerateQr(@PathParam("id") UUID id){AccessControlEntry row=entry(id);requireClient(row.clientId);if(!"WHITE".equals(row.listType))throw new BadRequestException("Solo las personas de Lista Blanca pueden tener código QR.");AccessControlPerson person=person(row);generateQr(person);person.updatedByUsername=user();return dto(row);}

    @DELETE @Path("/{id}/qr") @Transactional
    public EntryDto revokeQr(@PathParam("id") UUID id){AccessControlEntry row=entry(id);requireClient(row.clientId);if(!"WHITE".equals(row.listType))throw new BadRequestException("Solo las personas de Lista Blanca pueden tener código QR.");AccessControlPerson person=person(row);person.qrRevokedAt=Instant.now();person.updatedByUsername=user();return dto(row);}

    private void apply(AccessControlEntry row,SaveRequest request,boolean creating){row.clientId=request.clientId();row.listType=normalize(request.listType(),LIST_TYPES,"Tipo de lista inválido");row.objectType=normalizeDefault(request.objectType(),OBJECT_TYPES,"PAX","Objeto inválido");row.identification=request.identification().trim();row.identificationNormalized=normalizeIdentity(row.identification);row.lastNames=request.lastNames().trim();row.firstNames=request.firstNames().trim();row.accreditation=request.accreditation().trim();row.organizationalReference=clean(request.organizationalReference());row.validFrom=request.validFrom();row.validUntil=request.validUntil();row.status=normalizeDefault(request.status(),STATUSES,"ACTIVE","Estado inválido");row.observations=clean(request.observations());if(request.photoBase64()!=null&&!request.photoBase64().isBlank()){String raw=request.photoBase64();int comma=raw.indexOf(',');if(comma>=0)raw=raw.substring(comma+1);try{row.photoData=Base64.getDecoder().decode(raw);}catch(IllegalArgumentException ex){throw new BadRequestException("La fotografía no tiene un formato válido.");}if(row.photoData.length>5*1024*1024)throw new BadRequestException("La fotografía no puede superar 5 MB.");row.photoContentType=clean(request.photoContentType());row.photoFilename=clean(request.photoFilename());}else if(creating){row.photoData=null;}}
    private AccessControlPerson personFor(SaveRequest request,AccessControlEntry existing){
        String objectType=normalizeDefault(request.objectType(),OBJECT_TYPES,"PAX","Objeto inválido");
        String identity=normalizeIdentity(request.identification());
        AccessControlPerson person=AccessControlPerson.find("instanceCountryId=?1 and objectType=?2 and identificationNormalized=?3",tenant.instanceCountryId(),objectType,identity).firstResult();
        boolean creating=person==null;
        if(creating){person=new AccessControlPerson();person.id=UUID.randomUUID();person.instanceCountryId=tenant.instanceCountryId();person.objectType=objectType;person.identificationNormalized=identity;person.createdByUsername=user();}
        String identification=request.identification().trim(),lastNames=request.lastNames().trim(),firstNames=request.firstNames().trim();
        boolean changed=creating||!Objects.equals(person.identification,identification)||!Objects.equals(person.lastNames,lastNames)||!Objects.equals(person.firstNames,firstNames);
        person.identification=identification;person.lastNames=lastNames;person.firstNames=firstNames;
        if(request.photoBase64()!=null&&!request.photoBase64().isBlank()){
            String raw=request.photoBase64();int comma=raw.indexOf(',');if(comma>=0)raw=raw.substring(comma+1);
            try{person.photoData=Base64.getDecoder().decode(raw);}catch(IllegalArgumentException ex){throw new BadRequestException("La fotografía no tiene un formato válido.");}
            if(person.photoData.length>5*1024*1024)throw new BadRequestException("La fotografía no puede superar 5 MB.");
            person.photoContentType=clean(request.photoContentType());person.photoFilename=clean(request.photoFilename());
            changed=true;
        }
        if(changed)person.updatedByUsername=user();
        if(creating)person.persistAndFlush();
        return person;
    }
    private void validate(SaveRequest request,AccessControlEntry existing){
        if(request==null)throw new BadRequestException("Solicitud obligatoria.");
        requireClient(request.clientId());
        if(blank(request.identification())||blank(request.lastNames())||blank(request.firstNames())||blank(request.accreditation()))throw new BadRequestException("Identificación, apellidos, nombres y acreditación son obligatorios.");
        String type=normalize(request.listType(),LIST_TYPES,"Tipo de lista inválido");
        if(request.validFrom()==null||request.validUntil()==null)throw new BadRequestException("La vigencia es obligatoria.");
        if(request.validUntil().isBefore(request.validFrom()))throw new BadRequestException("La fecha fin no puede ser anterior a la fecha de inicio.");
        if(request.pointIds()==null||request.pointIds().isEmpty())throw new BadRequestException("Seleccione al menos un Punto.");
        request.pointIds().forEach(id->pointForClient(id,request.clientId()));
        String identity=normalizeIdentity(request.identification());
        if(existing!=null&&!existing.identificationNormalized.equals(identity))throw new BadRequestException("La identificación de una persona no puede modificarse. Registre una identidad nueva.");
        List<AccessControlEntry> periods=AccessControlEntry.list("instanceCountryId=?1 and clientId=?2 and listType=?3 and objectType=?4 and identificationNormalized=?5 and validFrom<=?6 and validUntil>=?7",tenant.instanceCountryId(),request.clientId(),type,normalizeDefault(request.objectType(),OBJECT_TYPES,"PAX","Objeto inválido"),identity,request.validUntil(),request.validFrom());
        Set<UUID> requested=new HashSet<>(request.pointIds());
        for(AccessControlEntry period:periods){
            if(existing!=null&&period.id.equals(existing.id))continue;
            List<AccessControlEntryPoint> links=AccessControlEntryPoint.list("entryId=?1 and instanceCountryId=?2 and revokedAt is null",period.id,tenant.instanceCountryId());
            if(links.stream().anyMatch(link->requested.contains(link.pointId)))throw new ClientErrorException("La persona ya tiene una autorización con vigencia superpuesta en uno de los puntos seleccionados.",409);
        }
    }
    private void replacePoints(AccessControlEntry row,List<UUID> pointIds){
        if(!"WHITE".equals(row.listType)){
            AccessControlEntryPoint.delete("entryId=?1 and instanceCountryId=?2",row.id,tenant.instanceCountryId());
            for(UUID pointId:new LinkedHashSet<>(pointIds)){AccessControlEntryPoint link=new AccessControlEntryPoint();link.entryId=row.id;link.pointId=pointId;link.instanceCountryId=tenant.instanceCountryId();link.createdAt=Instant.now();link.persist();}
            return;
        }
        Set<UUID> requested=new LinkedHashSet<>(pointIds);
        List<AccessControlEntryPoint> existing=AccessControlEntryPoint.list("entryId=?1 and instanceCountryId=?2",row.id,tenant.instanceCountryId());
        for(AccessControlEntryPoint link:existing){
            if(link.revokedAt!=null&&requested.contains(link.pointId))throw new ClientErrorException("La autorización fue retirada de este Punto. Registre una nueva vigencia para volver a autorizarla.",409);
            if(link.revokedAt==null&&!requested.contains(link.pointId))throw new BadRequestException("Para quitar un Punto, utilice Retirar autorización y registre el motivo.");
            requested.remove(link.pointId);
        }
        for(UUID pointId:requested){AccessControlEntryPoint link=new AccessControlEntryPoint();link.entryId=row.id;link.pointId=pointId;link.instanceCountryId=tenant.instanceCountryId();link.createdAt=Instant.now();link.persist();}
    }
    private void validateWhiteAgainstBlack(SaveRequest request){if(!"WHITE".equalsIgnoreCase(request.listType()))return;String identity=normalizeIdentity(request.identification());String objectType=normalizeDefault(request.objectType(),OBJECT_TYPES,"PAX","Objeto inválido");List<AccessControlEntry> restrictions=AccessControlEntry.list("instanceCountryId=?1 and clientId=?2 and listType='BLACK' and status='ACTIVE' and objectType=?3 and identificationNormalized=?4",tenant.instanceCountryId(),request.clientId(),objectType,identity);Set<UUID> requested=new HashSet<>(request.pointIds());for(AccessControlEntry restriction:restrictions){List<AccessControlEntryPoint> links=AccessControlEntryPoint.list("entryId=?1 and instanceCountryId=?2 and revokedAt is null",restriction.id,tenant.instanceCountryId());for(AccessControlEntryPoint link:links)if(requested.contains(link.pointId)){PointEntity point=pointForClient(link.pointId,request.clientId());throw new ClientErrorException("No se puede autorizar a la persona: mantiene una restricción activa en el Punto "+point.name+". Desactive primero el registro de Lista Negra.",409);}}}
    private EntryDto dto(AccessControlEntry row){
        AccessControlPerson person=person(row);
        List<AccessControlEntryPoint> links=AccessControlEntryPoint.list("entryId=?1 and instanceCountryId=?2",row.id,tenant.instanceCountryId());
        List<PointDto> points=new ArrayList<>();
        List<RevocationDto> revocations=new ArrayList<>();
        for(AccessControlEntryPoint link:links){
            if(link.revokedAt!=null){revocations.add(new RevocationDto(link.pointId,link.revokedAt,link.revokedByUsername,link.revocationReason));continue;}
            PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2",link.pointId,tenant.instanceCountryId()).firstResult();
            if(point!=null)points.add(new PointDto(point.id,point.code,point.name));
        }
        points.sort(Comparator.comparing(PointDto::name));
        LocalDate today=LocalDate.now(ZoneId.of("America/Guayaquil"));
        String effective=!"ACTIVE".equals(row.status)?"INACTIVE":today.isAfter(row.validUntil)?"EXPIRED":today.isBefore(row.validFrom)?"SCHEDULED":!row.validUntil.isAfter(today.plusDays(30))?"EXPIRING":"VALID";
        return new EntryDto(row.id,row.clientId,row.listType,row.objectType,person.identification,person.lastNames,person.firstNames,row.accreditation,row.organizationalReference,row.validFrom,row.validUntil,row.status,effective,row.observations,person.photoData!=null&&person.photoData.length>0,"WHITE".equals(row.listType)&&person.qrPng!=null&&person.qrRevokedAt==null,points.stream().map(PointDto::id).toList(),points,revocations,row.createdByUsername,row.createdAt,row.updatedByUsername,row.updatedAt);
    }
    private void generateQr(AccessControlPerson person){try{byte[] token=new byte[32];SecureRandom.getInstanceStrong().nextBytes(token);String encoded=Base64.getUrlEncoder().withoutPadding().encodeToString(token);person.qrTokenHash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token));BitMatrix matrix=new QRCodeWriter().encode("SGI-WL1."+encoded,BarcodeFormat.QR_CODE,640,640);ByteArrayOutputStream output=new ByteArrayOutputStream();MatrixToImageWriter.writeToStream(matrix,"PNG",output);person.qrPng=output.toByteArray();person.qrGeneratedAt=Instant.now();person.qrRevokedAt=null;Arrays.fill(token,(byte)0);}catch(Exception ex){throw new InternalServerErrorException("No fue posible generar el código QR.",ex);}}
    private AccessControlPerson person(AccessControlEntry row){AccessControlPerson person=AccessControlPerson.find("id=?1 and instanceCountryId=?2",row.personId,tenant.instanceCountryId()).firstResult();if(person==null)throw new NotFoundException("Identidad asociada no encontrada.");return person;}
    private AccessControlEntry entry(UUID id){AccessControlEntry row=AccessControlEntry.find("id=?1 and instanceCountryId=?2",id,tenant.instanceCountryId()).firstResult();if(row==null)throw new NotFoundException("Registro no encontrado.");return row;}
    /**
     * El Cliente es accesible si el usuario alcanza al menos uno de sus Puntos. Un Cliente puede tener Puntos de
     * varias Compañías; validar un Punto cualquiera (firstResult sin orden) negaba el acceso al Coordinador de una
     * de ellas según el orden en que la base devolviera las filas.
     */
    private void requireClient(UUID clientId){
        if(clientId==null)throw new BadRequestException("Cliente obligatorio.");
        if(ServiceEntity.count("clientId=?1 and instanceCountryId=?2",clientId,tenant.instanceCountryId())==0)throw new NotFoundException("Cliente sin servicios disponibles.");
        List<PointEntity> points=pointsForClient(clientId);
        if(!points.isEmpty()&&accessiblePoints(points).isEmpty())throw new ForbiddenException("La Compañía no está asociada al usuario.");
    }
    /** Puntos cuya Compañía está en el alcance del usuario (los roles de Compañía, solo sus Compañías asignadas). */
    private List<PointEntity> accessiblePoints(List<PointEntity> points){
        Set<UUID> allowed=scope.allowedCompanyIdsForCompanyRoles();
        return points.stream().filter(point->point.companyId!=null&&allowed.contains(point.companyId)).toList();
    }
    private List<PointEntity> pointsForClient(UUID clientId){List<ServiceEntity> services=ServiceEntity.list("clientId=?1 and instanceCountryId=?2",clientId,tenant.instanceCountryId());Set<UUID> ids=new HashSet<>(services.stream().map(s->s.id).toList());return ids.isEmpty()?List.of():PointEntity.<PointEntity>list("serviceId in ?1 and instanceCountryId=?2 order by name",ids,tenant.instanceCountryId());}
    private PointEntity pointForClient(UUID pointId,UUID clientId){PointEntity point=PointEntity.find("id=?1 and instanceCountryId=?2",pointId,tenant.instanceCountryId()).firstResult();if(point==null)throw new NotFoundException("Punto no encontrado.");ServiceEntity service=ServiceEntity.find("id=?1 and instanceCountryId=?2",point.serviceId,tenant.instanceCountryId()).firstResult();if(service==null||!clientId.equals(service.clientId))throw new BadRequestException("El Punto no pertenece al Cliente seleccionado.");scope.requireCompanyForCompanyRoles(point.companyId);return point;}
    private String user(){return identity.getPrincipal().getName();}
    private static String normalize(String value,Set<String> allowed,String message){if(blank(value))throw new BadRequestException(message);String normalized=value.trim().toUpperCase(Locale.ROOT);if(!allowed.contains(normalized))throw new BadRequestException(message);return normalized;}
    private static String normalizeDefault(String value,Set<String> allowed,String fallback,String message){return blank(value)?fallback:normalize(value,allowed,message);}
    private static String normalizeIdentity(String value){return value==null?"":value.replaceAll("[^A-Za-z0-9]","").toUpperCase(Locale.ROOT);}
    private static String clean(String value){return value==null?null:value.trim();}
    private static LocalDate parseDate(String value){if(blank(value))return null;try{return LocalDate.parse(value);}catch(Exception error){throw new BadRequestException("Fecha de creación inválida. Usa el formato AAAA-MM-DD.");}}
    private static boolean blank(String value){return value==null||value.isBlank();}
}
