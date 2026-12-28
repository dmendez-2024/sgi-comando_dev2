package com.cajamarca.sgi.comando.siccom;

import com.cajamarca.sgi.comando.assignments.AssignmentPlanEntity;
import com.cajamarca.sgi.comando.assignments.NewPostShiftService;
import com.cajamarca.sgi.comando.assignments.AssignmentEventEntity;
import com.cajamarca.sgi.comando.assignments.PointResponsibilityService;
import com.cajamarca.sgi.comando.assignments.AssignmentPublicationService;
import com.cajamarca.sgi.comando.assignments.OperationalAssignmentEntity;
import com.cajamarca.sgi.comando.assignments.PostPlanningCycleSnapshot;
import com.cajamarca.sgi.comando.assignments.PostShiftTemplate;
import com.cajamarca.sgi.comando.assignments.ShiftOccurrenceEntity;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.operations.ClientEntity;
import com.cajamarca.sgi.comando.operations.PointEntity;
import com.cajamarca.sgi.comando.operations.PostEntity;
import com.cajamarca.sgi.comando.operations.ServiceEntity;
import com.cajamarca.sgi.comando.operations.ServiceConfigurationStatus;
import com.cajamarca.sgi.comando.secelec.ElectronicMonitoringCodeAllocation;
import com.cajamarca.sgi.comando.secelec.ElectronicMonitoringDevice;
import com.cajamarca.sgi.comando.secelec.ElectronicMonitoringShift;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

@ApplicationScoped
public class SicComCommercialCatalogService {
  static final String SIC_COM = "SIC_COM";
  static final String ACTIVE = "ACTIVE";
  static final String INACTIVE = "INACTIVE";
  static final String CREATED = "COMMERCIAL_CATALOG_CREATED";
  static final String UPDATED = "COMMERCIAL_CATALOG_UPDATED";
  static final String INACTIVATED = "COMMERCIAL_CATALOG_INACTIVATED";
  static final int MAX_CYCLE_LENGTH_DAYS = 366;
  static final ZoneId OPERATING_ZONE = ZoneId.of("America/Guayaquil");

  @Inject TenantContext tenant;
  @Inject ObjectMapper objectMapper;
  @Inject EntityManager entityManager;
  @Inject PointResponsibilityService pointResponsibilities;
  @Inject AssignmentPublicationService publications;
  @Inject NewPostShiftService newPostShifts;

  public record CatalogEventRequest(
      String eventId,
      String eventType,
      UUID instanceCountryId,
      String commercialVersion,
      Instant occurredAt,
      ClientInput client,
      ServiceInput service,
      List<PointInput> points,
      List<ServiceInput> services) {}

  public record ClientInput(
      String code,
      String name,
      @JsonInclude(JsonInclude.Include.NON_NULL) String taxIdentifier,
      String commercialStatus) {}
  /**
   * {@code points} is used by the batch contract ({@code services[]}).  The
   * top-level points field remains available for the original one-service
   * contract.
   */
  public record ServiceInput(String code, String name, String clientCode, String commercialStatus, List<PointInput> points) {}
  /**
   * Optional CRM/CORE correlation reference. It does not assign an operating
   * Company to the Point; operational assignment remains unchanged.
   */
  public record PointInput(
      String code,
      String name,
      String province,
      String city,
      String status,
      @JsonInclude(JsonInclude.Include.NON_NULL) UUID companyCoreCatalogId,
      List<PostInput> posts) {}
  public record PostInput(
      String code,
      @JsonProperty("code2") @JsonAlias("Code2") String code2,
      String name,
      String format,
      BigDecimal fhe,
      String tier,
      String commercialStatus,
      String securityDomain,
      String postType,
      String product,
      Integer minutesPerDay,
      RotationInput rotation,
      List<ShiftInput> shifts) {}
  public record RotationInput(String code, Integer cycleLengthDays, CcaInput cca) {
    public RotationInput(String code, Integer cycleLengthDays) { this(code, cycleLengthDays, null); }
  }
  /**
   * Ciclo Completo de Asignación calculado por CRM. Con status verified_template o virtual_pool trae cycleDays,
   * restartDay (siempre cycleDays + 1), roles y policy; con status pending solo trae status y reason.
   */
  public record CcaInput(String status, Integer cycleDays, Integer restartDay, Integer roles, String policy, String reason) {}
  public record ShiftInput(String code, String name, LocalTime startTime, LocalTime endTime, Integer dayMask, Boolean active) {}

  public record AppliedEntity(
      String sourceCode,
      @JsonInclude(JsonInclude.Include.NON_NULL) String sourceCode2,
      UUID sgiId,
      String action) {}
  public record ResolvedCompany(UUID coreCatalogId, UUID sgiId) {}
  public record AppliedPoint(
      String sourceCode,
      UUID sgiId,
      String action,
      @JsonInclude(JsonInclude.Include.NON_NULL) ResolvedCompany company,
      List<AppliedEntity> posts) {}
  public record AppliedService(AppliedEntity service, List<AppliedPoint> points) {}
  public record CatalogResponse(
      String status,
      String eventId,
      String commercialVersion,
      AppliedEntity client,
      @JsonInclude(JsonInclude.Include.NON_NULL)
      AppliedEntity service,
      @JsonInclude(JsonInclude.Include.NON_EMPTY)
      List<AppliedPoint> points,
      String correlationId,
      List<String> warnings,
      List<AppliedService> services) {}

  public static final class CatalogException extends RuntimeException {
    private final int status;
    CatalogException(int status, String message) { super(message); this.status = status; }
    public int status() { return status; }
  }

  @Transactional
  public CatalogResponse apply(CatalogEventRequest request, String correlationId) {
    validate(request);
    UUID instanceCountryId = tenant.instanceCountryId();
    if (!instanceCountryId.equals(request.instanceCountryId())) {
      throw validation("instanceCountryId no corresponde a la instancia configurada.");
    }

    String contentHash = contentHash(request);
    // Una segunda copia del mismo evento espera aquí a que termine la primera y recibe la respuesta ya registrada.
    entityManager.createNativeQuery("select pg_advisory_xact_lock(hashtext(?1))")
        .setParameter(1, instanceCountryId + ":SIC_COM_EVENT:" + request.eventId())
        .getSingleResult();
    SicComCommercialEventReceipt receipt = SicComCommercialEventReceipt.find(
        "instanceCountryId=?1 and eventId=?2", instanceCountryId, request.eventId()).firstResult();
    if (receipt != null) {
      if (!receipt.contentHash.equals(contentHash)) {
        throw conflict("eventId ya fue recibido con contenido distinto.");
      }
      return readRecordedResponse(receipt);
    }

    Upsert<ClientEntity> client = upsertClient(instanceCountryId, request.client(), request.commercialVersion());
    // La inactivación comercial cascada: un cliente, servicio o punto INACTIVE deja inactivos todos sus puestos,
    // igual que el estado efectivo que muestra ServiceOverviewResource.
    boolean clientInactive = INACTIVE.equals(commercialStatus(request.client().commercialStatus()));
    List<AppliedService> appliedServices = new ArrayList<>();
    for (ServicePayload payload : servicePayloads(request)) {
      Upsert<ServiceEntity> service = upsertService(instanceCountryId, payload.service(), client.value, request.commercialVersion());
      boolean serviceInactive = clientInactive || INACTIVE.equals(commercialStatus(payload.service().commercialStatus()));
      List<AppliedPoint> appliedPoints = new ArrayList<>();
      Set<UUID> servicesToRefresh = new HashSet<>();
      servicesToRefresh.add(service.value.id);
      for (PointInput pointInput : payload.points()) {
        ResolvedCompany company = resolveCompany(instanceCountryId, pointInput.companyCoreCatalogId());
        PointUpsert point = upsertPoint(instanceCountryId, pointInput, service.value, client.value.name);
        boolean pointInactive = serviceInactive || INACTIVE.equals(commercialStatus(pointInput.status()));
        if (point.previousServiceId != null) servicesToRefresh.add(point.previousServiceId);
        List<AppliedEntity> appliedPosts = new ArrayList<>();
        for (PostInput postInput : safe(pointInput.posts())) {
          boolean postInactive = pointInactive || INACTIVE.equals(commercialStatus(postInput.commercialStatus()));
          if (isElectronic(postInput)) {
            Upsert<ElectronicMonitoringDevice> device = upsertElectronicDevice(instanceCountryId, postInput, pointInput, request.client(), point.value, request.commercialVersion());
            applyElectronicShiftSnapshot(instanceCountryId, device.value, postInput, request.commercialVersion(), UPDATED.equals(request.eventType()));
            if (postInactive) {
              ElectronicMonitoringShift.update("active=false where instanceCountryId=?1 and deviceId=?2",
                  instanceCountryId, device.value.id);
            }
            appliedPosts.add(applied(device.value.code, device.value.sourceCode2, device.value.id, device.action));
          } else {
            PostEntity previous = blank(postInput.code()) ? null : PostEntity.find(
                "instanceCountryId=?1 and code=?2", instanceCountryId, postInput.code()).firstResult();
            if (previous != null) entityManager.refresh(previous, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            boolean formatChanged = previous != null && postInput.format() != null
                && !Objects.equals(previous.format, postInput.format());
            Upsert<PostEntity> post = upsertPost(instanceCountryId, postInput, pointInput, request.client(), point.value);
            applyPlanningSnapshot(instanceCountryId, post.value, postInput, request.commercialVersion(), UPDATED.equals(request.eventType()), formatChanged, request.eventId());
            if (postInactive) releaseInactivePost(instanceCountryId, post.value, request.commercialVersion(), request.eventId());
            appliedPosts.add(applied(post.value.code, postInput.code2(), post.value.id, post.action));
          }
        }
        appliedPoints.add(new AppliedPoint(pointInput.code(), point.value.id, point.action, company, appliedPosts));
      }
      servicesToRefresh.forEach(serviceId -> ServiceConfigurationStatus.refresh(instanceCountryId, serviceId));
      appliedServices.add(new AppliedService(applied(service.value.code, service.value.id, service.action), appliedPoints));
    }

    boolean legacyRequest = request.service() != null;
    AppliedService legacyService = legacyRequest ? appliedServices.getFirst() : null;
    CatalogResponse response = new CatalogResponse(
        "APPLIED", request.eventId(), request.commercialVersion(),
        applied(request.client().code(), client.value.id, client.action),
        legacyService == null ? null : legacyService.service(),
        legacyService == null ? List.of() : legacyService.points(),
        correlationId, List.of(), appliedServices);
    recordReceipt(instanceCountryId, request, contentHash, response);
    return response;
  }

  private Upsert<ClientEntity> upsertClient(UUID instanceCountryId, ClientInput input, String version) {
    ClientEntity client = ClientEntity.find("instanceCountryId=?1 and code=?2", instanceCountryId, input.code()).firstResult();
    if (client == null) {
      List<ClientEntity> legacy = ClientEntity.list(
          "instanceCountryId=?1 and sourceSystem='LEGACY' and lower(name)=lower(?2)", instanceCountryId, input.name());
      if (legacy.size() == 1) client = legacy.getFirst();
    }
    boolean created = client == null;
    if (created) {
      client = new ClientEntity();
      client.instanceCountryId = instanceCountryId;
    }
    client.code = input.code();
    client.name = input.name();
    if (input.taxIdentifier() != null && !input.taxIdentifier().isBlank()) {
      client.taxIdentifier = input.taxIdentifier().trim();
    }
    client.commercialStatus = commercialStatus(input.commercialStatus());
    client.sourceSystem = SIC_COM;
    client.sourceVersion = version;
    if (created) client.persist();
    return new Upsert<>(client, created ? "CREATED" : "UPDATED");
  }

  private Upsert<ServiceEntity> upsertService(UUID instanceCountryId, ServiceInput input, ClientEntity client, String version) {
    ServiceEntity service = ServiceEntity.find("instanceCountryId=?1 and code=?2", instanceCountryId, input.code()).firstResult();
    boolean created = service == null;
    if (created) {
      service = new ServiceEntity();
      service.instanceCountryId = instanceCountryId;
      service.configStatus = "TO_CONFIGURE";
    }
    service.code = input.code();
    service.name = input.name();
    service.clientId = client.id;
    service.clientName = client.name;
    service.commercialStatus = commercialStatus(input.commercialStatus());
    service.sourceSystem = SIC_COM;
    service.sourceVersion = version;
    if (created) service.persist();
    return new Upsert<>(service, created ? "CREATED" : "UPDATED");
  }

  private PointUpsert upsertPoint(UUID instanceCountryId, PointInput input, ServiceEntity service, String clientName) {
    PointEntity point = PointEntity.find("instanceCountryId=?1 and code=?2", instanceCountryId, input.code()).firstResult();
    boolean created = point == null;
    UUID previousServiceId = !created && !point.serviceId.equals(service.id) ? point.serviceId : null;
    if (created) {
      point = new PointEntity();
      point.instanceCountryId = instanceCountryId;
      point.serviceId = service.id;
      point.companyId = null;
      point.operationalAssignmentStatus = "PENDING";
      point.receivedFromSicComAt = Instant.now();
    } else if (previousServiceId != null) {
      // SIC:COM is the source of truth for the commercial Service → Point relation.
      // Preserve the point identity and its operational assignment/configuration.
      point.serviceId = service.id;
    }
    point.code = input.code();
    point.name = input.name();
    point.province = input.province();
    point.city = input.city();
    point.clientName = clientName;
    point.status = commercialStatus(input.status());
    if (created) point.persist();
    return new PointUpsert(point, created ? "CREATED" : previousServiceId == null ? "UPDATED" : "MOVED", previousServiceId);
  }

  /** Resolves CORE to the local SGI company ID without touching point.company_id. */
  private ResolvedCompany resolveCompany(UUID instanceCountryId, UUID coreCatalogId) {
    if (coreCatalogId == null) return null;
    Company company = Company.find(
        "instanceCountryId=?1 and coreCatalogId=?2 and status=?3",
        instanceCountryId, coreCatalogId, ACTIVE).firstResult();
    if (company == null) {
      throw unprocessable("points.companyCoreCatalogId no corresponde a una Compañía activa de esta instancia.");
    }
    return new ResolvedCompany(company.coreCatalogId, company.id);
  }

  private Upsert<PostEntity> upsertPost(
      UUID instanceCountryId, PostInput input, PointInput pointInput, ClientInput clientInput, PointEntity point) {
    String inboundCode = blankToNull(input.code());
    PostEntity post = inboundCode == null ? null
        : PostEntity.find("instanceCountryId=?1 and code=?2", instanceCountryId, inboundCode).firstResult();
    if (inboundCode != null && post == null) {
      throw validation("posts.code solo puede identificar un Puesto SGI existente; omítalo para crear uno nuevo.");
    }
    boolean created = post == null;
    if (!created && !post.pointId.equals(point.id)) {
      throw conflict("El Puesto " + input.code() + " pertenece a otro Punto.");
    }
    if (created) {
      post = new PostEntity();
      post.instanceCountryId = instanceCountryId;
      post.pointId = point.id;
      post.configStatus = "TO_CONFIGURE";
      if (blank(input.name()) || blank(input.format()) || input.fhe() == null || blank(input.tier())) {
        throw validation("Un Puesto nuevo requiere name, format, fhe y tier.");
      }
      try {
        post.code = nextGeneratedPostCode(instanceCountryId, pointInput, clientInput);
      } catch (IllegalArgumentException e) {
        throw validation(e.getMessage());
      }
    }
    if (input.code2() != null) post.code2 = blankToNull(input.code2());
    if (input.name() != null) post.name = input.name();
    if (input.format() != null) post.format = input.format();
    if (input.fhe() != null) post.fhe = input.fhe();
    if (input.tier() != null) post.tier = input.tier();
    post.commercialStatus = commercialStatus(input.commercialStatus());
    if (INACTIVE.equals(post.commercialStatus)) {
      PostShiftTemplate.update("active=false where instanceCountryId=?1 and postId=?2", instanceCountryId, post.id);
    }
    if (created) post.persist();
    return new Upsert<>(post, created ? "CREATED" : "UPDATED");
  }

  /** Un dispositivo comercial OBSINT no es un puesto operativo ni genera asignaciones de guardias. */
  private Upsert<ElectronicMonitoringDevice> upsertElectronicDevice(
      UUID instanceCountryId, PostInput input, PointInput pointInput, ClientInput clientInput, PointEntity point, String version) {
    String sourceCode2 = required(input.code2(), "posts.code2");
    ElectronicMonitoringDevice device = ElectronicMonitoringDevice.find(
        "instanceCountryId=?1 and sourceCode2=?2", instanceCountryId, sourceCode2).firstResult();
    boolean created = device == null;
    if (!created && !device.pointId.equals(point.id)) {
      throw conflict("El Dispositivo " + sourceCode2 + " pertenece a otro Punto.");
    }
    if (created) {
      device = new ElectronicMonitoringDevice();
      device.instanceCountryId = instanceCountryId;
      device.pointId = point.id;
      device.code = nextElectronicDeviceCode(instanceCountryId, pointInput, clientInput);
      device.configStatus = "TO_CONFIGURE";
    }
    device.sourceCode2 = sourceCode2;
    device.postType = blankToNull(input.postType()) == null ? "OBSINT" : input.postType().trim().toUpperCase(Locale.ROOT);
    device.name = required(input.name(), "posts.name");
    device.format = required(input.format(), "posts.format");
    device.product = blankToNull(input.product());
    device.minutesPerDay = input.minutesPerDay();
    device.commercialStatus = commercialStatus(input.commercialStatus());
    device.sourceVersion = version;
    if (INACTIVE.equals(device.commercialStatus)) {
      ElectronicMonitoringShift.update("active=false where instanceCountryId=?1 and deviceId=?2", instanceCountryId, device.id);
    }
    if (created) device.persist();
    return new Upsert<>(device, created ? "CREATED" : "UPDATED");
  }

  private String nextGeneratedPostCode(
      UUID instanceCountryId, PointInput point, ClientInput client) {
    // El código operativo se compone de Provincia + Ciudad + Cliente + Punto.
    // El Puesto no interviene: varios Puestos del mismo Punto comparten la base
    // y se distinguen por su secuencia.
    String baseCode = PostCodeGenerator.baseCode(point.province(), point.city(), client.name(), point.name());
    String signature = PostCodeGenerator.sourceSignature(point.province(), point.city(), client.name(), point.name());

    // All allocators for a base share a transaction-scoped PostgreSQL advisory lock.
    // This prevents two simultaneous SIC:COM events from receiving the same suffix.
    entityManager.createNativeQuery("select pg_advisory_xact_lock(hashtext(?1))")
        .setParameter(1, instanceCountryId + ":" + baseCode)
        .getSingleResult();

    PostCodeAllocation allocation = PostCodeAllocation.find(
        "instanceCountryId=?1 and baseCode=?2 and sourceSignature=?3", instanceCountryId, baseCode, signature).firstResult();
    if (allocation == null) {
      allocation = new PostCodeAllocation();
      allocation.instanceCountryId = instanceCountryId;
      allocation.baseCode = baseCode;
      allocation.sourceSignature = signature;
      allocation.discriminator = nextDiscriminator(instanceCountryId, baseCode);
      allocation.lastSequence = 0;
      allocation.persist();
    }

    int sequence = allocation.lastSequence;
    String code;
    do {
      sequence++;
      code = baseCode + allocation.discriminator + sequence;
      if (code.length() > 64) throw unprocessable("El código generado para el Puesto supera los 64 caracteres.");
    } while (PostEntity.count("instanceCountryId=?1 and code=?2", instanceCountryId, code) > 0);
    allocation.lastSequence = sequence;
    return code;
  }

  private String nextElectronicDeviceCode(UUID instanceCountryId, PointInput point, ClientInput client) {
    String baseCode = PostCodeGenerator.baseCode(point.province(), point.city(), client.name(), point.name());
    String signature = PostCodeGenerator.sourceSignature(point.province(), point.city(), client.name(), point.name());
    entityManager.createNativeQuery("select pg_advisory_xact_lock(hashtext(?1))")
        .setParameter(1, instanceCountryId + ":ELECTRONIC:" + baseCode).getSingleResult();
    ElectronicMonitoringCodeAllocation allocation = ElectronicMonitoringCodeAllocation.find(
        "instanceCountryId=?1 and baseCode=?2 and sourceSignature=?3", instanceCountryId, baseCode, signature).firstResult();
    if (allocation == null) {
      allocation = new ElectronicMonitoringCodeAllocation();
      allocation.instanceCountryId = instanceCountryId;
      allocation.baseCode = baseCode;
      allocation.sourceSignature = signature;
      allocation.discriminator = nextElectronicDiscriminator(instanceCountryId, baseCode);
      allocation.lastSequence = 0;
      allocation.persist();
    }
    int sequence = allocation.lastSequence;
    String code;
    do {
      if (++sequence > 999) throw unprocessable("Se agotó la secuencia de dispositivos de seguridad electrónica para " + baseCode + ".");
      code = baseCode + allocation.discriminator + "-SE-%03d".formatted(sequence);
    } while (ElectronicMonitoringDevice.count("instanceCountryId=?1 and code=?2", instanceCountryId, code) > 0);
    allocation.lastSequence = sequence;
    return code;
  }

  private String nextElectronicDiscriminator(UUID instanceCountryId, String baseCode) {
    Set<String> used = new HashSet<>(ElectronicMonitoringCodeAllocation.<ElectronicMonitoringCodeAllocation>list(
        "instanceCountryId=?1 and baseCode=?2", instanceCountryId, baseCode).stream().map(x -> x.discriminator).toList());
    for (int index = 0; ; index++) {
      String candidate = PostCodeGenerator.discriminator(index);
      if (!used.contains(candidate)) return candidate;
    }
  }

  private String nextDiscriminator(UUID instanceCountryId, String baseCode) {
    Set<String> used = new HashSet<>(PostCodeAllocation.<PostCodeAllocation>list(
        "instanceCountryId=?1 and baseCode=?2", instanceCountryId, baseCode)
        .stream().map(allocation -> allocation.discriminator).toList());
    for (int index = 0; ; index++) {
      String candidate = PostCodeGenerator.discriminator(index);
      if (!used.contains(candidate)) return candidate;
    }
  }

  /**
   * A commercial update carries the complete current shift set for its Post. New
   * templates are created, while an incoming code with the same calendar as one
   * active template renames that template instead of replacing the operational
   * shift and releasing its personnel.
   */
  private void applyPlanningSnapshot(UUID instanceCountryId, PostEntity post, PostInput input, String version, boolean replaceShiftSet, boolean formatChanged, String eventId) {
    boolean initialSchedule = PostShiftTemplate.count("instanceCountryId=?1 and postId=?2", instanceCountryId, post.id) == 0;
    boolean revisedSchedule = formatChanged;
    if (input.rotation() != null) {
      PostPlanningCycleSnapshot cycle = PostPlanningCycleSnapshot.find("instanceCountryId=?1 and postId=?2", instanceCountryId, post.id).firstResult();
      if (cycle == null) {
        cycle = new PostPlanningCycleSnapshot();
        cycle.instanceCountryId = instanceCountryId;
        cycle.postId = post.id;
      }
      cycle.rotationCode = required(input.rotation().code(), "rotation.code");
      cycle.cycleLengthDays = input.rotation().cycleLengthDays();
      if (cycle.cycleLengthDays == null || cycle.cycleLengthDays < 1 || cycle.cycleLengthDays > MAX_CYCLE_LENGTH_DAYS) {
        throw unprocessable("rotation.cycleLengthDays debe estar entre 1 y " + MAX_CYCLE_LENGTH_DAYS + ".");
      }
      // El snapshot refleja el último catálogo recibido: una rotación sin cca borra el cca anterior.
      CcaInput cca = input.rotation().cca();
      validateCca(cca, "rotation.cca");
      cycle.ccaStatus = cca == null ? null : blankToNull(cca.status());
      cycle.ccaCycleDays = cca == null ? null : cca.cycleDays();
      cycle.ccaRestartDay = cca == null ? null : cca.restartDay();
      cycle.ccaRoles = cca == null ? null : cca.roles();
      cycle.ccaPolicy = cca == null ? null : blankToNull(cca.policy());
      cycle.ccaReason = cca == null ? null : blankToNull(cca.reason());
      cycle.sourceSystem = SIC_COM;
      cycle.sourceVersion = version;
      if (cycle.id == null) cycle.persist();
    }
    boolean hadTemplates = PostShiftTemplate.count("instanceCountryId=?1 and postId=?2",instanceCountryId,post.id)>0;
    List<ShiftInput> receivedShifts = safe(input.shifts());
    List<PostShiftTemplate> activeTemplates = PostShiftTemplate.list(
        "instanceCountryId=?1 and postId=?2 and active=true", instanceCountryId, post.id);
    Set<String> receivedShiftCodes = new HashSet<>();
    for (ShiftInput shiftInput : receivedShifts) receivedShiftCodes.add(required(shiftInput.code(), "shifts.code"));
    Set<UUID> matchedTemplates = new HashSet<>();
    for (ShiftInput shiftInput : receivedShifts) {
      String receivedCode = required(shiftInput.code(), "shifts.code");
      PostShiftTemplate previous = activeTemplates.stream()
          .filter(template -> Objects.equals(template.shiftCode, receivedCode)).findFirst().orElse(null);
      boolean renamedCode = false;
      // Only a complete UPDATED snapshot may rename an existing operational turn.
      // CREATED remains additive when it is used as an upsert for an existing Post.
      if (previous == null && replaceShiftSet) {
        List<PostShiftTemplate> sameCalendar = activeTemplates.stream()
            .filter(template -> !matchedTemplates.contains(template.id))
            // A code explicitly present in this payload still owns its template.
            .filter(template -> !receivedShiftCodes.contains(template.shiftCode))
            .filter(template -> sameOperationalCalendar(template, shiftInput)).toList();
        // Do not guess when two current turns have the same calendar.
        if (sameCalendar.size() == 1) {
          previous = sameCalendar.getFirst();
          renamedCode = true;
        }
      }
      if (previous != null) matchedTemplates.add(previous.id);
      boolean scheduleChanged = previous != null && (formatChanged || previous.active != shiftInput.active()
          || !Objects.equals(previous.startTime, shiftInput.startTime())
          || !Objects.equals(previous.endTime, shiftInput.endTime()) || previous.dayMask != shiftInput.dayMask());
      revisedSchedule |= scheduleChanged || (previous == null && hadTemplates);
      PostShiftTemplate shift = previous;
      if (scheduleChanged) {
        previous.active = false;
        entityManager.flush(); // Free the current code before inserting the immutable replacement.
        shift = null;
      }
      if (shift == null) {
        shift = new PostShiftTemplate();
        shift.instanceCountryId = instanceCountryId; shift.postId = post.id;
        shift.commercialVersion = version;
        if (!initialSchedule && (replaceShiftSet || scheduleChanged || hadTemplates)) shift.effectiveFromDate = LocalDate.now(OPERATING_ZONE).plusDays(1);
      }
      if (renamedCode) renameFutureOccurrenceCode(instanceCountryId, shift, receivedCode, version);
      shift.shiftCode = receivedCode;
      shift.shiftName = required(shiftInput.name(), "shifts.name");
      shift.startTime = shiftInput.startTime(); shift.endTime = shiftInput.endTime();
      if (shift.startTime == null || shift.endTime == null) throw validation("shifts.startTime y shifts.endTime son obligatorios.");
      shift.dayMask = shiftInput.dayMask(); shift.active = shiftInput.active();
      if (shift.id == null) shift.persist();
    }
    if (replaceShiftSet) {
      for (PostShiftTemplate existing : PostShiftTemplate.<PostShiftTemplate>list(
          "instanceCountryId=?1 and postId=?2 and active=true", instanceCountryId, post.id)) {
        if (!receivedShiftCodes.contains(existing.shiftCode)) existing.active = false;
      }
    }
    // The receiver also permits upserts in CREATED events. An actual revision of
    // an existing schedule must follow the same historical/cutoff guarantees.
    if (initialSchedule) {
      newPostShifts.ensureForPost(post);
    } else if (replaceShiftSet || revisedSchedule) {
      reconcileFutureOccurrences(instanceCountryId, post, version, formatChanged, eventId);
    }
  }

  /** A code change alone is not a schedule revision: days, hours and active state must all be identical. */
  private boolean sameOperationalCalendar(PostShiftTemplate template, ShiftInput input) {
    return template.active == input.active() && Objects.equals(template.startTime, input.startTime())
        && Objects.equals(template.endTime, input.endTime()) && template.dayMask == input.dayMask();
  }

  /** Keep future cells and their assignments; only their commercial code/version changes. */
  private void renameFutureOccurrenceCode(UUID instanceCountryId, PostShiftTemplate template, String code, String version) {
    Instant cutoff = LocalDate.now(OPERATING_ZONE).plusDays(1).atStartOfDay(OPERATING_ZONE).toInstant();
    for (ShiftOccurrenceEntity occurrence : ShiftOccurrenceEntity.<ShiftOccurrenceEntity>list(
        "instanceCountryId=?1 and templateId=?2 and required=true and startsAt>=?3",
        instanceCountryId, template.id, cutoff)) {
      occurrence.shiftCode = code;
      occurrence.commercialVersion = version;
    }
  }

  /** Conserva el historial comercial de horarios del dispositivo; no materializa turnos de personal. */
  private void applyElectronicShiftSnapshot(UUID instanceCountryId, ElectronicMonitoringDevice device, PostInput input, String version, boolean replaceShiftSet) {
    for (ShiftInput shiftInput : safe(input.shifts())) {
      ElectronicMonitoringShift shift = ElectronicMonitoringShift.find(
          "instanceCountryId=?1 and deviceId=?2 and shiftCode=?3", instanceCountryId, device.id, required(shiftInput.code(), "shifts.code")).firstResult();
      if (shift == null) {
        shift = new ElectronicMonitoringShift();
        shift.instanceCountryId = instanceCountryId;
        shift.deviceId = device.id;
        shift.shiftCode = required(shiftInput.code(), "shifts.code");
      }
      shift.shiftName = required(shiftInput.name(), "shifts.name");
      shift.startTime = shiftInput.startTime();
      shift.endTime = shiftInput.endTime();
      shift.dayMask = shiftInput.dayMask();
      shift.active = shiftInput.active();
      shift.commercialVersion = version;
      if (shift.id == null) shift.persist();
    }
    if (replaceShiftSet) {
      Set<String> received = new HashSet<>();
      for (ShiftInput shift : safe(input.shifts())) received.add(required(shift.code(), "shifts.code"));
      for (ElectronicMonitoringShift existing : ElectronicMonitoringShift.<ElectronicMonitoringShift>list(
          "instanceCountryId=?1 and deviceId=?2 and active=true", instanceCountryId, device.id)) {
        if (!received.contains(existing.shiftCode)) existing.active = false;
      }
    }
  }

  /**
   * Inactivación comercial efectiva (el puesto, o su punto, servicio o cliente, llegó INACTIVE): apaga las plantillas
   * y libera los turnos futuros ya generados, igual que un cambio de horario. Sin esto, los turnos publicados de un
   * puesto inactivo seguían exigiendo relevos, consignas y patrullas en la Consola.
   */
  private void releaseInactivePost(UUID instanceCountryId, PostEntity post, String version, String eventId) {
    PostShiftTemplate.update("active=false where instanceCountryId=?1 and postId=?2", instanceCountryId, post.id);
    reconcileFutureOccurrences(instanceCountryId, post, version, true, eventId, "Inactivación comercial desde ");
  }

  /** Revisions preserve the published snapshot and old occurrences/assignments, including their original times. */
  private void reconcileFutureOccurrences(UUID instanceCountryId, PostEntity post, String version,
      boolean releaseWholePost, String eventId) {
    reconcileFutureOccurrences(instanceCountryId, post, version, releaseWholePost, eventId,
        "Cambio comercial de turno/horario desde ");
  }

  private void reconcileFutureOccurrences(UUID instanceCountryId, PostEntity post, String version,
      boolean releaseWholePost, String eventId, String releaseReasonPrefix) {
    LocalDate cutoff = LocalDate.now(OPERATING_ZONE).plusDays(1);
    Instant cutoffInstant = cutoff.atStartOfDay(OPERATING_ZONE).toInstant();
    Map<UUID, PostShiftTemplate> templates = new LinkedHashMap<>();
    for (PostShiftTemplate template : PostShiftTemplate.<PostShiftTemplate>list(
        "instanceCountryId=?1 and postId=?2 and active=true", instanceCountryId, post.id)) {
      templates.put(template.id, template);
    }
    Set<LocalDate> dates = new java.util.TreeSet<>();
    PointEntity point = PointEntity.findById(post.pointId);
    List<AssignmentPlanEntity> plans = point == null || point.companyId == null ? List.of() : AssignmentPlanEntity.list(
        "instanceCountryId=?1 and companyId=?2 and status<>'CLOSED' and weekStart>=?3 order by weekStart,id",
        instanceCountryId, point.companyId, cutoff.minusDays(6));
    Map<LocalDate, AssignmentPlanEntity> planByDate = new HashMap<>();
    for (AssignmentPlanEntity plan : plans) {
      // Serialize with publication/assignment writes, keeping the original publication untouched.
      entityManager.refresh(plan, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
      for (int i = 0; i < 7; i++) {
        LocalDate date = plan.weekStart.plusDays(i);
        if (!date.isBefore(cutoff)) { dates.add(date); planByDate.put(date, plan); }
      }
    }
    List<ShiftOccurrenceEntity> future = ShiftOccurrenceEntity.list(
        "instanceCountryId=?1 and postId=?2 and required=true and startsAt>=?3 order by localDate,startsAt",
        instanceCountryId, post.id, cutoffInstant);
    future.stream().map(this::localDateOf).filter(d -> !d.isBefore(cutoff)).forEach(dates::add);
    Set<UUID> changedPlans = new HashSet<>();
    for (LocalDate date : dates) {
      Map<UUID, ShiftOccurrenceEntity> retained = new HashMap<>();
      Map<UUID, ShiftOccurrenceEntity> replacements = new HashMap<>();
      for (ShiftOccurrenceEntity old : future) {
        if (!date.equals(localDateOf(old)) || date.isBefore(cutoff)) continue;
        PostShiftTemplate template = templates.get(old.templateId);
        if (template == null) template = templates.values().stream()
            .filter(t -> Objects.equals(t.shiftCode, old.shiftCode)).findFirst().orElse(null);
        ShiftOccurrenceEntity replacement = null;
        if (template != null && appliesOn(template, date)) {
          replacement = replacements.get(template.id);
          if (replacement == null) {
            replacement = new ShiftOccurrenceEntity(); replacement.id = UUID.randomUUID();
            replacement.instanceCountryId = instanceCountryId; replacement.postId = post.id;
            replacement.localDate = date; replacement.required = true;
            applyTemplate(replacement, template, version);
            replacements.put(template.id, replacement);
          }
        }
        boolean sameSchedule = replacement != null && Objects.equals(old.templateId, replacement.templateId)
            && Objects.equals(old.startsAt, replacement.startsAt) && Objects.equals(old.endsAt, replacement.endsAt)
            && Objects.equals(old.shiftCode, replacement.shiftCode);
        if (sameSchedule && !releaseWholePost && !retained.containsKey(template.id)) {
          retained.put(template.id, old);
          continue;
        }
        List<OperationalAssignmentEntity> assignments = OperationalAssignmentEntity.list(
            "instanceCountryId=?1 and shiftOccurrenceId=?2 and status<>'REMOVED'", instanceCountryId, old.id);
        Map<String,Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId); payload.put("postId", post.id);
        payload.put("effectiveFromDate", cutoff); payload.put("previousShift", shiftHistory(old));
        payload.put("replacementShift", replacement == null ? null : shiftHistory(replacement));
        payload.put("commercialVersion", version);
        for (OperationalAssignmentEntity assignment : assignments) {
          payload.put("previousAssignmentStatus", assignment.status);
          payload.put("previousAssignment", assignmentHistory(assignment));
          assignment.status = "REMOVED";
          assignment.reassignmentReason = releaseReasonPrefix + cutoff;
          commercialEvent(instanceCountryId, assignment.assignmentPlanId, old, assignment,
              "ASSIGNMENT_RELEASED_FOR_COMMERCIAL_CHANGE", payload);
          changedPlans.add(assignment.assignmentPlanId);
        }
        AssignmentPlanEntity plan = planByDate.get(date);
        if (plan != null) {
          commercialEvent(instanceCountryId, plan.id, old, null, "SHIFT_SUPERSEDED_BY_COMMERCIAL_CHANGE", payload);
          changedPlans.add(plan.id);
        }
        // Keep the old row, its template and all foreign keys for historical consultation.
        old.required = false;
      }
      entityManager.flush(); // Release the partial unique template/date key before inserting the replacement.
      for (PostShiftTemplate template : templates.values()) {
        if (!appliesOn(template, date) || retained.containsKey(template.id)) continue;
        ShiftOccurrenceEntity next = replacements.get(template.id);
        if (next == null) {
          next = new ShiftOccurrenceEntity();
          next.instanceCountryId = instanceCountryId; next.postId = post.id; next.localDate = date; next.required = true;
          applyTemplate(next, template, version);
        }
        next.persist();
        AssignmentPlanEntity plan = planByDate.get(date);
        if (plan != null) {
          commercialEvent(instanceCountryId, plan.id, next, null, "SHIFT_CREATED_FOR_COMMERCIAL_CHANGE",
              Map.of("eventId", eventId, "effectiveFromDate", cutoff, "shift", shiftHistory(next)));
          changedPlans.add(plan.id);
        }
      }
    }
    entityManager.flush();
    for (AssignmentPlanEntity plan : plans) {
      if (!changedPlans.contains(plan.id)) continue;
      // Preserve responsible-person decisions for today, even if another agent became unavailable.
      List<ShiftOccurrenceEntity> pointShifts = ShiftOccurrenceEntity.list(
          "instanceCountryId=?1 and postId in (select p.id from PostEntity p where p.pointId=?2 and p.instanceCountryId=?1) "
              + "and startsAt>=?3 and startsAt<?4",
          instanceCountryId, point.id, plan.weekStart.atStartOfDay(OPERATING_ZONE).toInstant(),
          plan.weekStart.plusDays(7).atStartOfDay(OPERATING_ZONE).toInstant());
      if ("PUBLISHED".equals(plan.status)) pointResponsibilities.synchronizePointFrom(plan, point, pointShifts, SIC_COM, cutoffInstant);
      publications.capture(plan,SIC_COM,"Actualización comercial de turnos",null);
    }
  }

  private Map<String,Object> shiftHistory(ShiftOccurrenceEntity shift) {
    Map<String,Object> data = new LinkedHashMap<>();
    data.put("id", shift.id); data.put("templateId", shift.templateId); data.put("localDate", shift.localDate);
    data.put("shiftCode", shift.shiftCode); data.put("shiftName", shift.shiftName);
    data.put("startsAt", shift.startsAt); data.put("endsAt", shift.endsAt);
    data.put("commercialVersion", shift.commercialVersion);
    return data;
  }

  private Map<String,Object> assignmentHistory(OperationalAssignmentEntity assignment) {
    Map<String,Object> data = new LinkedHashMap<>();
    data.put("id", assignment.id); data.put("planId", assignment.assignmentPlanId);
    data.put("employeeId", assignment.employeeId); data.put("actualEmployeeId", assignment.actualEmployeeId);
    data.put("status", assignment.status); data.put("assignedBy", assignment.assignedByUsername);
    data.put("assignedAt", assignment.assignedAt); data.put("actualAssignedBy", assignment.actualAssignedByUsername);
    data.put("actualAssignedAt", assignment.actualAssignedAt); data.put("reassignmentReason", assignment.reassignmentReason);
    data.put("compatibilityIndex", assignment.compatibilityIndex); data.put("idScore", assignment.idScore);
    data.put("warningJson", assignment.warningJson);
    return data;
  }

  private void commercialEvent(UUID tenantId, UUID planId, ShiftOccurrenceEntity shift,
      OperationalAssignmentEntity assignment, String type, Map<String,?> payload) {
    AssignmentEventEntity event = new AssignmentEventEntity();
    event.instanceCountryId = tenantId; event.assignmentPlanId = planId; event.shiftOccurrenceId = shift.id;
    event.assignmentId = assignment == null ? null : assignment.id;
    event.originalEmployeeId = assignment == null ? null : assignment.effectiveEmployeeId();
    event.actorUsername = SIC_COM; event.eventType = type; event.reason = "Actualización comercial de turno/horario";
    event.payloadJson = write(payload); event.occurredAt = Instant.now(); event.persist();
  }

  private LocalDate localDateOf(ShiftOccurrenceEntity occurrence) {
    return occurrence.localDate != null ? occurrence.localDate : occurrence.startsAt.atZone(OPERATING_ZONE).toLocalDate();
  }

  private boolean appliesOn(PostShiftTemplate template, LocalDate date) {
    int dayBit = 1 << (date.getDayOfWeek().getValue() - 1);
    return (template.dayMask & dayBit) != 0 && (template.effectiveFromDate == null || !date.isBefore(template.effectiveFromDate));
  }

  private void applyTemplate(ShiftOccurrenceEntity occurrence, PostShiftTemplate template, String version) {
    ZonedDateTime start = occurrence.localDate.atTime(template.startTime).atZone(OPERATING_ZONE);
    LocalDate endDate = !template.endTime.isAfter(template.startTime) ? occurrence.localDate.plusDays(1) : occurrence.localDate;
    occurrence.templateId = template.id;
    occurrence.shiftCode = template.shiftCode;
    occurrence.shiftName = template.shiftName;
    occurrence.startsAt = start.toInstant();
    occurrence.endsAt = endDate.atTime(template.endTime).atZone(OPERATING_ZONE).toInstant();
    occurrence.commercialVersion = version;
  }


  private void recordReceipt(UUID instanceCountryId, CatalogEventRequest request, String hash, CatalogResponse response) {
    SicComCommercialEventReceipt receipt = new SicComCommercialEventReceipt();
    receipt.instanceCountryId = instanceCountryId;
    receipt.eventId = request.eventId();
    receipt.contentHash = hash;
    receipt.commercialVersion = request.commercialVersion();
    receipt.processingStatus = "APPLIED";
    receipt.responseJson = write(response);
    receipt.occurredAt = request.occurredAt();
    receipt.processedAt = Instant.now();
    receipt.persist();
  }

  private CatalogResponse readRecordedResponse(SicComCommercialEventReceipt receipt) {
    try {
      return objectMapper.readValue(receipt.responseJson, CatalogResponse.class);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo leer el recibo comercial persistido.", e);
    }
  }

  private void validate(CatalogEventRequest request) {
    if (request == null) throw validation("Body obligatorio.");
    required(request.eventId(), "eventId");
    required(request.commercialVersion(), "commercialVersion");
    if (request.instanceCountryId() == null || request.occurredAt() == null) throw validation("instanceCountryId y occurredAt son obligatorios.");
    if (!List.of(CREATED, UPDATED, INACTIVATED).contains(request.eventType())) throw validation("eventType no soportado.");
    if (request.client() == null) throw validation("client es obligatorio.");
    required(request.client().code(), "client.code"); required(request.client().name(), "client.name");
    if (request.client().taxIdentifier() != null && request.client().taxIdentifier().trim().length() > 32) {
      throw unprocessable("client.taxIdentifier admite máximo 32 caracteres.");
    }
    boolean batchRequest = !safe(request.services()).isEmpty();
    if (batchRequest && (request.service() != null || !safe(request.points()).isEmpty())) {
      throw validation("Use service y points, o services, pero no ambos formatos en el mismo evento.");
    }
    if (!batchRequest && (request.service() == null || safe(request.points()).isEmpty())) {
      throw validation("client, service y points son obligatorios; alternativamente envíe services.");
    }

    boolean inactivation = INACTIVE.equals(commercialStatus(request.client().commercialStatus()));
    Set<String> pointCodes = new HashSet<>();
    for (ServicePayload payload : servicePayloads(request)) {
      ServiceInput service = payload.service();
      if (service == null) throw validation("services no puede contener valores nulos.");
      required(service.code(), "services.code"); required(service.name(), "services.name");
      if (!request.client().code().equals(service.clientCode())) throw unprocessable("services.clientCode debe coincidir con client.code.");
      if (payload.points().isEmpty()) throw validation("services.points es obligatorio.");
      inactivation |= INACTIVE.equals(commercialStatus(service.commercialStatus()));
      for (PointInput point : payload.points()) {
        if (point == null) throw validation("services.points no puede contener valores nulos.");
        required(point.code(), "points.code"); required(point.name(), "points.name"); required(point.province(), "points.province"); required(point.city(), "points.city");
        if (!pointCodes.add(point.code())) throw validation("Un Punto no puede pertenecer a más de un Servicio en el mismo evento: " + point.code() + ".");
        if (safe(point.posts()).isEmpty()) throw validation("points.posts es obligatorio.");
        inactivation |= INACTIVE.equals(commercialStatus(point.status()));
        for (PostInput post : point.posts()) {
          if (post == null) throw validation("points.posts no puede contener valores nulos.");
          boolean postInactive = INACTIVE.equals(commercialStatus(post.commercialStatus()));
          inactivation |= postInactive;
          if (!postInactive || !INACTIVATED.equals(request.eventType())) {
            required(post.name(), "posts.name"); required(post.format(), "posts.format");
            if (isElectronic(post)) {
              required(post.code2(), "posts.code2");
              if (post.minutesPerDay() != null && (post.minutesPerDay() < 1 || post.minutesPerDay() > 1440)) {
                throw unprocessable("posts.minutesPerDay debe estar entre 1 y 1440.");
              }
              if (!INACTIVATED.equals(request.eventType()) || !safe(post.shifts()).isEmpty()) validateShifts(post);
            } else {
              if (post.fhe() == null || post.tier() == null) throw validation("posts.fhe y posts.tier son obligatorios.");
              boolean hasPlanning = post.rotation() != null || !safe(post.shifts()).isEmpty();
              if (!INACTIVATED.equals(request.eventType()) || hasPlanning) validatePlanning(post);
            }
          }
        }
      }
    }
    if (INACTIVATED.equals(request.eventType()) && !inactivation) {
      throw unprocessable("Un evento de inactivacion debe marcar explicitamente al menos una entidad como INACTIVE.");
    }
  }

  private void validatePlanning(PostInput post) {
    if (post.rotation() == null) throw validation("posts.rotation es obligatorio.");
    required(post.rotation().code(), "posts.rotation.code");
    Integer cycleLengthDays = post.rotation().cycleLengthDays();
    if (cycleLengthDays == null || cycleLengthDays < 1 || cycleLengthDays > MAX_CYCLE_LENGTH_DAYS) {
      throw unprocessable("posts.rotation.cycleLengthDays debe estar entre 1 y " + MAX_CYCLE_LENGTH_DAYS + ".");
    }
    validateCca(post.rotation().cca(), "posts.rotation.cca");
    validateShifts(post);
  }

  /**
   * cca es opcional. Un cca pending no trae ciclo y no se valida: no debe hacer fallar el catálogo. En los demás
   * estados, cycleDays (si llega) debe ser un ciclo válido y restartDay (si llega) es cycleDays + 1.
   */
  private void validateCca(CcaInput cca, String field) {
    if (cca == null) return;
    String status = blankToNull(cca.status());
    if (status != null && status.length() > 40) throw unprocessable(field + ".status admite hasta 40 caracteres.");
    String policy = blankToNull(cca.policy());
    if (policy != null && policy.length() > 120) throw unprocessable(field + ".policy admite hasta 120 caracteres.");
    if ("pending".equalsIgnoreCase(status)) return;
    Integer cycleDays = cca.cycleDays();
    if (cycleDays != null && (cycleDays < 1 || cycleDays > MAX_CYCLE_LENGTH_DAYS)) {
      throw unprocessable(field + ".cycleDays debe estar entre 1 y " + MAX_CYCLE_LENGTH_DAYS + ".");
    }
    if (cca.restartDay() != null && (cycleDays == null || cca.restartDay() != cycleDays + 1)) {
      throw unprocessable(field + ".restartDay debe ser cycleDays + 1.");
    }
    if (cca.roles() != null && cca.roles() < 1) throw unprocessable(field + ".roles debe ser mayor que cero.");
  }

  private boolean isElectronic(PostInput post) {
    return "ELECTRONIC".equalsIgnoreCase(blankToNull(post.securityDomain()))
        || "OBSINT".equalsIgnoreCase(blankToNull(post.postType()));
  }

  private void validateShifts(PostInput post) {
    List<ShiftInput> shifts = safe(post.shifts());
    if (shifts.isEmpty()) throw validation("posts.shifts debe incluir al menos un turno.");
    for (ShiftInput shift : shifts) {
      required(shift.code(), "posts.shifts.code");
      required(shift.name(), "posts.shifts.name");
      if (shift.startTime() == null || shift.endTime() == null) {
        throw validation("posts.shifts.startTime y posts.shifts.endTime son obligatorios.");
      }
      if (shift.dayMask() == null) throw validation("posts.shifts.dayMask es obligatorio.");
      if (shift.active() == null) throw validation("posts.shifts.active es obligatorio.");
    }
  }

  private String commercialStatus(String value) {
    if (value == null || value.isBlank()) return ACTIVE;
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    if (!ACTIVE.equals(normalized) && !INACTIVE.equals(normalized)) throw validation("commercialStatus/status solo admite ACTIVE o INACTIVE.");
    return normalized;
  }

  private String required(String value, String field) {
    if (value == null || value.isBlank()) throw validation(field + " es obligatorio.");
    return value.trim();
  }

  private String blankToNull(String value) { return blank(value) ? null : value.trim(); }
  private boolean blank(String value) { return value == null || value.isBlank(); }

  private <T> List<T> safe(List<T> values) { return values == null ? List.of() : values; }
  private List<ServicePayload> servicePayloads(CatalogEventRequest request) {
    if (!safe(request.services()).isEmpty()) {
      return request.services().stream()
          .map(service -> new ServicePayload(service, service == null ? List.of() : safe(service.points())))
          .toList();
    }
    return request.service() == null ? List.of() : List.of(new ServicePayload(request.service(), safe(request.points())));
  }
  private AppliedEntity applied(String code, UUID id, String action) {
    return applied(code, null, id, action);
  }

  private AppliedEntity applied(String code, String sourceCode2, UUID id, String action) {
    return new AppliedEntity(code, sourceCode2, id, action);
  }
  private CatalogException validation(String message) { return new CatalogException(400, message); }
  private CatalogException conflict(String message) { return new CatalogException(409, message); }
  private CatalogException unprocessable(String message) { return new CatalogException(422, message); }

  private String contentHash(CatalogEventRequest request) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(write(request).getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible.", e);
    }
  }

  private String write(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar el evento comercial.", e);
    }
  }

  private record Upsert<T>(T value, String action) {}
  private record PointUpsert(PointEntity value, String action, UUID previousServiceId) {}
  private record ServicePayload(ServiceInput service, List<PointInput> points) {}
}
