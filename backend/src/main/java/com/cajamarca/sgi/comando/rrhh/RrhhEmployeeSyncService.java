package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.CompanyMembershipEntity;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.assignments.AssignmentReleaseService;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import jakarta.persistence.LockModeType;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.InternalServerErrorException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@ApplicationScoped
public class RrhhEmployeeSyncService {
    private static final Set<String> SEPARATION_REASONS = Set.of("RESIGNATION", "DISMISSAL", "POINT_CLOSURE", "OTHER");
    private static final Pattern CORPORATE_EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern MOBILE_PHONE = Pattern.compile("^\\+[1-9][0-9]{6,14}$");
    private static final List<String> LOCAL_AVATAR_KEYS = List.of(
        "/avatars/82000000-0000-0000-0000-000000000001.png",
        "/avatars/82000000-0000-0000-0000-000000000002.png",
        "/avatars/82000000-0000-0000-0000-000000000003.png",
        "/avatars/82000000-0000-0000-0000-000000000004.png",
        "/avatars/82000000-0000-0000-0000-000000000005.png",
        "/avatars/82000000-0000-0000-0000-000000000006.png",
        "/avatars/82000000-0000-0000-0000-000000000007.png",
        "/avatars/82000000-0000-0000-0000-000000000008.png",
        "/avatars/82000000-0000-0000-0000-000000000009.png",
        "/avatars/82000000-0000-0000-0000-000000000010.png",
        "/avatars/82000000-0000-0000-0000-000000000011.png",
        "/avatars/82000000-0000-0000-0000-000000000012.png"
    );

    @Inject TenantContext tenant;
    @Inject AssignmentReleaseService assignmentReleaseService;
    @Inject EmployeeSeparationService separations;
    @Inject TransactionSynchronizationRegistry transactions;

    @ConfigProperty(name = "sgi.integrations.rrhh.use-canonical-employee-id", defaultValue = "false")
    boolean useCanonicalEmployeeId;

    @ConfigProperty(name = "sgi.integrations.rrhh.default-company-core-catalog-id")
    UUID defaultCompanyCoreCatalogId;

    /**
     * Apply one versioned SIC:RRHH event. Idempotency-Key is persisted so a retry
     * with the same payload is safe, while reuse of the key with different content
     * is rejected.
     */
    @Transactional
    public void synchronize(RrhhEmployeeEventResource.EmployeeEventRequest request, String idempotencyKey) {
        synchronize(request, idempotencyKey, new EmployeeEventTrace(null, idempotencyKey));
    }

    @Transactional
    public void synchronize(RrhhEmployeeEventResource.EmployeeEventRequest request, String idempotencyKey,
                            EmployeeEventTrace trace) {
        trace.payload(request);
        trace.transactionStarted();
        transactions.registerInterposedSynchronization(new Synchronization() {
            @Override public void beforeCompletion() {}
            @Override public void afterCompletion(int status) { trace.completed(status); }
        });
        try {
            process(request, idempotencyKey, trace);
        } catch (RuntimeException failure) {
            trace.rejected(failure);
            throw failure;
        }
    }

    private void process(RrhhEmployeeEventResource.EmployeeEventRequest request, String idempotencyKey,
                         EmployeeEventTrace trace) {
        validate(request);
        String key = trim(idempotencyKey);
        if (key.isEmpty() || key.length() > 160) {
            throw new BadRequestException("Idempotency-Key es obligatorio y debe tener máximo 160 caracteres.");
        }

        UUID tenantId = tenant.instanceCountryId();
        trace.tenant(tenantId);
        String contentHash = contentHash(request);
        separations.lockEmployeeEventKey(tenantId, key);
        RrhhEmployeeEventReceipt prior = RrhhEmployeeEventReceipt.find(
            "instanceCountryId=?1 and idempotencyKey=?2", tenantId, key
        ).firstResult();
        if (prior != null) {
            EmployeeOperationalSnapshot existing = locateForTrace(tenantId, request);
            trace.located(existing);
            if (!prior.contentHash.equals(contentHash)) {
                throw new WebApplicationException("Idempotency-Key ya fue recibido con contenido distinto.", Response.Status.CONFLICT);
            }
            trace.result("DUPLICATE", "IDEMPOTENCY_REPLAY; originalStatus=" + prior.processingStatus, existing);
            return;
        }

        if (hasSeparationDetails(request)) {
            synchronizeDetailedSeparation(tenantId, request, key, contentHash, trace);
            return;
        }

        Long personaId = sourcePersonaId(request);
        UUID employeeId = resolveEmployeeId(tenantId, request);
        Instant sourceTimestamp = request.updatedFromSourceAt();
        String employmentStatus = trim(request.employmentStatus()).toUpperCase();
        String separationReason = separationReason(request.separationReason());

        EmployeeOperationalSnapshot employeeById = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and employeeId=?2", tenantId, employeeId
        ).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        EmployeeOperationalSnapshot employeeByPersona = personaId == null ? null : EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and personaId=?2", tenantId, personaId
        ).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        trace.located(employeeById != null ? employeeById : employeeByPersona);

        // Another delivery of this employee may have committed while we waited for its lock.
        prior = RrhhEmployeeEventReceipt.find("instanceCountryId=?1 and idempotencyKey=?2", tenantId, key).firstResult();
        if (prior != null) {
            if (!prior.contentHash.equals(contentHash))
                throw new WebApplicationException("Idempotency-Key ya fue recibido con contenido distinto.", Response.Status.CONFLICT);
            trace.result("DUPLICATE", "IDEMPOTENCY_REPLAY_AFTER_LOCK; originalStatus=" + prior.processingStatus,
                employeeById != null ? employeeById : employeeByPersona);
            return;
        }

        if (employeeById != null && employeeByPersona != null
            && !employeeById.id.equals(employeeByPersona.id)) {
            throw new BadRequestException(
                "personaId y employeeId identifican registros distintos; se requiere una migración controlada."
            );
        }

        EmployeeOperationalSnapshot employee = employeeById != null ? employeeById : employeeByPersona;
        if (employee != null && !employee.employeeId.equals(employeeId)) {
            throw new BadRequestException(
                "personaId ya está vinculado a otro employeeId; se requiere una migración controlada antes de activar el identificador canónico."
            );
        }
        if (employee != null && personaId != null) {
            if (employee.personaId != null && !employee.personaId.equals(personaId)) {
                throw new BadRequestException("employeeId ya está vinculado a otro personaId.");
            }
            employee.personaId = personaId;
        }

        if (employee == null && "INACTIVE".equals(employmentStatus)) {
            throw new BadRequestException(
                "No se puede inactivar al colaborador porque no existe en SGI:Comando. Debe sincronizarse primero su activación."
            );
        }

        if (employee != null && "INACTIVE".equals(employmentStatus) && separationReason != null
            && request.separationEffectiveAt() != null
            && separations.recordHistoricalLegacy(employee, separationReason, request.separationEffectiveAt(), sourceTimestamp, key)) {
            recordReceipt(tenantId, key, contentHash, sourceTimestamp, "HISTORICAL_RECORDED");
            trace.result("IGNORED", "HISTORICAL_RECORDED; current profile preserved", employee);
            return;
        }

        if (employee != null && employee.updatedFromSourceAt != null
            && sourceTimestamp.isBefore(employee.updatedFromSourceAt)) {
            recordReceipt(tenantId, key, contentHash, sourceTimestamp, "STALE_IGNORED");
            trace.result("IGNORED", "STALE_IGNORED; incoming timestamp is before stored timestamp", employee);
            return;
        }

        boolean becameInactive = employee != null
            && !"INACTIVE".equalsIgnoreCase(employee.employmentStatus)
            && "INACTIVE".equals(employmentStatus);
        Company sourceCompany = resolveSourceCompany(tenantId, request, employee);

        boolean created = employee == null;
        if (employee == null) {
            employee = new EmployeeOperationalSnapshot();
            employee.instanceCountryId = tenantId;
            employee.employeeId = employeeId;
            employee.personaId = personaId;
            employee.companyId = sourceCompany.id;
            employee.requiredChange = false;
        } else {
            employee.companyId = sourceCompany.id;
        }
        applyProfile(tenantId, employee, request);
        employee.employmentStatus = employmentStatus;
        employee.updatedFromSourceAt = sourceTimestamp;
        if (blank(employee.photoKey)) employee.photoKey = localAvatarKey(employeeId);
        if (!employee.isPersistent()) employee.persist();

        if ("ACTIVE".equals(employmentStatus)) {
            reconcilePrimaryMembership(tenantId, employee, sourceCompany, sourceTimestamp);
        } else {
            closePrimaryMembership(tenantId, employee, sourceTimestamp);
            if (becameInactive) {
                assignmentReleaseService.releaseForEmployeeInactivation(
                    tenantId,
                    employee.employeeId,
                    sourceTimestamp,
                    key
                );
            }
            if (separationReason != null) {
                separations.recordLegacy(tenantId, employee, sourceCompany.id, separationReason,
                    request.separationEffectiveAt() == null ? sourceTimestamp : request.separationEffectiveAt(),
                    sourceTimestamp, key);
            }
        }
        recordReceipt(tenantId, key, contentHash, sourceTimestamp, "APPLIED");
        trace.result(created ? "CREATED" : "UPDATED", "APPLIED", employee);
    }

    private void synchronizeDetailedSeparation(UUID tenantId,
            RrhhEmployeeEventResource.EmployeeEventRequest request, String key, String contentHash,
            EmployeeEventTrace trace) {
        // Acquire separation/employee locks in the same order as the dedicated endpoint.
        EmployeeSeparationService.Result result = separations.receiveFromEmployeeEvent(
            separationRequest(request), key, resolveEmployeeId(tenantId, request));
        EmployeeOperationalSnapshot employee = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and personaId=?2", tenantId, sourcePersonaId(request)).firstResult();
        trace.located(employee);

        if (request.companyCoreCatalogId() != null || !blank(request.companyCode())) {
            Company supplied = resolveSourceCompany(tenantId, request, employee);
            EmployeeSeparationEvent departure = EmployeeSeparationEvent.find(
                "instanceCountryId=?1 and sourceSeparationId=?2", tenantId, request.separationId().trim()).firstResult();
            if (!supplied.id.equals(departure.companyId)) {
                throw new BadRequestException("La Compañía enviada no coincide con la compañía de la desvinculación en SGI.");
            }
        }

        if ("APPLIED".equals(result.status())
            && !request.updatedFromSourceAt().isBefore(employee.updatedFromSourceAt)) {
            applyProfile(tenantId, employee, request);
        }
        recordReceipt(tenantId, key, contentHash, request.updatedFromSourceAt(), result.status());
        trace.result("APPLIED".equals(result.status()) ? "UPDATED"
            : "DUPLICATE".equals(result.status()) ? "DUPLICATE" : "IGNORED", result.status(), employee);
    }

    private EmployeeOperationalSnapshot locateForTrace(UUID tenantId,
            RrhhEmployeeEventResource.EmployeeEventRequest request) {
        return EmployeeOperationalSnapshot.find("instanceCountryId=?1 and employeeId=?2", tenantId,
            resolveEmployeeId(tenantId, request)).firstResult();
    }

    private void applyProfile(UUID tenantId, EmployeeOperationalSnapshot employee,
                              RrhhEmployeeEventResource.EmployeeEventRequest request) {
        String identificationNumber = nullableTrim(request.identificationNumber());
        if (identificationNumber != null) {
            requireUniqueIdentification(tenantId, employee.employeeId, identificationNumber);
            employee.identificationNumber = identificationNumber;
        }
        employee.fullName = request.fullName().trim();
        employee.roleCode = request.roleCode().trim();
        String corporateEmail = nullableTrim(request.corporateEmail());
        if (corporateEmail != null) employee.corporateEmail = corporateEmail;
        applyMobilePhone(employee, request);
        applyGenero(employee, request);
        applyEmploymentDates(employee, request);
    }

    static boolean hasSeparationDetails(RrhhEmployeeEventResource.EmployeeEventRequest request) {
        return request.separationId() != null || request.dueToPointClosure() != null;
    }

    private DhoEmployeeSeparationResource.SeparationRequest separationRequest(
            RrhhEmployeeEventResource.EmployeeEventRequest request) {
        return new DhoEmployeeSeparationResource.SeparationRequest(sourcePersonaId(request), request.separationId(),
            request.separationReason(), request.dueToPointClosure(), request.separationEffectiveAt(), request.updatedFromSourceAt());
    }

    private void reconcilePrimaryMembership(
        UUID tenantId,
        EmployeeOperationalSnapshot employee,
        Company sourceCompany,
        Instant sourceTimestamp
    ) {
        CompanyMembershipEntity membership = CompanyMembershipEntity.find(
            "instanceCountryId=?1 and employeeId=?2 and membershipType='PRIMARY' and endsAt is null",
            tenantId, employee.employeeId
        ).firstResult();

        if (membership != null && !membership.companyId.equals(sourceCompany.id)) {
            membership.endsAt = sourceTimestamp.isBefore(membership.startsAt) ? membership.startsAt : sourceTimestamp;
            membership.persistAndFlush();
            membership = null;
        }

        if (membership == null) {
            membership = new CompanyMembershipEntity();
            membership.instanceCountryId = tenantId;
            membership.companyId = sourceCompany.id;
            membership.employeeId = employee.employeeId;
            membership.membershipType = "PRIMARY";
            membership.startsAt = sourceTimestamp;
            membership.requiredChange = employee.requiredChange;
            membership.roleCode = employee.roleCode;
            membership.persist();
        } else {
            membership.roleCode = employee.roleCode;
            membership.requiredChange = employee.requiredChange;
        }
    }

    private void closePrimaryMembership(
        UUID tenantId,
        EmployeeOperationalSnapshot employee,
        Instant sourceTimestamp
    ) {
        List<CompanyMembershipEntity> memberships = CompanyMembershipEntity.list(
            "instanceCountryId=?1 and employeeId=?2 and membershipType='PRIMARY' and endsAt is null",
            tenantId, employee.employeeId
        );
        for (CompanyMembershipEntity membership : memberships) {
            membership.endsAt = sourceTimestamp.isBefore(membership.startsAt)
                ? membership.startsAt
                : sourceTimestamp;
        }
    }

    /**
     * An explicit company sent by SIC:RRHH is authoritative. During the transition
     * to the new DHO API, a new employee without company data is assigned to the
     * configured default company (Kaibil). Existing employees keep their current
     * company when the event omits it.
     */
    private Company resolveSourceCompany(
        UUID tenantId,
        RrhhEmployeeEventResource.EmployeeEventRequest request,
        EmployeeOperationalSnapshot existingEmployee
    ) {
        Company byCore = null;
        if (request.companyCoreCatalogId() != null) {
            List<Company> rows = Company.list(
                "instanceCountryId=?1 and coreCatalogId=?2", tenantId, request.companyCoreCatalogId()
            );
            if (rows.size() != 1) {
                throw new BadRequestException("companyCoreCatalogId no resuelve exactamente una Compañía SGI del tenant.");
            }
            byCore = rows.getFirst();
        }

        Company byCode = null;
        if (!blank(request.companyCode())) {
            List<Company> rows = Company.list(
                "instanceCountryId=?1 and code=?2", tenantId, request.companyCode().trim()
            );
            if (rows.size() != 1) {
                throw new BadRequestException("companyCode no resuelve exactamente una Compañía SGI del tenant.");
            }
            byCode = rows.getFirst();
        }

        if (byCore != null && byCode != null && !byCore.id.equals(byCode.id)) {
            throw new BadRequestException("companyCoreCatalogId y companyCode identifican Compañías distintas.");
        }
        if (byCore != null) return byCore;
        if (byCode != null) return byCode;

        if (existingEmployee != null && existingEmployee.companyId != null) {
            Company existing = Company.find(
                "instanceCountryId=?1 and id=?2", tenantId, existingEmployee.companyId
            ).firstResult();
            if (existing != null) return existing;
            throw new InternalServerErrorException("La Compañía actual del empleado no existe en el tenant.");
        }

        List<Company> defaultCompanies = Company.list(
            "instanceCountryId=?1 and coreCatalogId=?2", tenantId, defaultCompanyCoreCatalogId
        );
        if (defaultCompanies.size() != 1) {
            throw new InternalServerErrorException(
                "La Compañía predeterminada para SIC:RRHH no resuelve exactamente una Compañía SGI del tenant."
            );
        }
        return defaultCompanies.getFirst();
    }

    private void recordReceipt(
        UUID tenantId,
        String idempotencyKey,
        String contentHash,
        Instant sourceTimestamp,
        String status
    ) {
        RrhhEmployeeEventReceipt receipt = new RrhhEmployeeEventReceipt();
        receipt.instanceCountryId = tenantId;
        receipt.idempotencyKey = idempotencyKey;
        receipt.contentHash = contentHash;
        receipt.sourceUpdatedAt = sourceTimestamp;
        receipt.processingStatus = status;
        receipt.processedAt = Instant.now();
        receipt.persist();
    }

    String contentHash(RrhhEmployeeEventResource.EmployeeEventRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            hashPart(digest, request.employeeId());
            hashPart(digest, request.personaId());
            hashPart(digest, request.canonicalEmployeeId());
            hashPart(digest, trim(request.fullName()));
            hashPart(digest, trim(request.roleCode()));
            hashPart(digest, trim(request.employmentStatus()).toUpperCase());
            hashPart(digest, request.updatedFromSourceAt());
            hashPart(digest, request.companyCoreCatalogId());
            hashPart(digest, trim(request.companyCode()).toUpperCase());
            hashPart(digest, trim(request.separationReason()).toUpperCase());
            hashPart(digest, request.separationEffectiveAt());
            hashPart(digest, trim(request.identificationNumber()));
            hashPart(digest, trim(request.corporateEmail()));
            // Preserve hashes of events received before these optional fields existed.
            if (request.mobilePhone() != null) {
                hashPart(digest, "mobilePhone");
                hashPart(digest, trim(request.mobilePhone()));
            }
            if (request.separationId() != null) {
                hashPart(digest, "separationId");
                hashPart(digest, trim(request.separationId()));
            }
            if (request.dueToPointClosure() != null) {
                hashPart(digest, "dueToPointClosure");
                hashPart(digest, request.dueToPointClosure());
            }
            if (request.birthDate() != null) {
                hashPart(digest, "birthDate");
                hashPart(digest, request.birthDate());
            }
            if (request.employmentStartDate() != null) {
                hashPart(digest, "employmentStartDate");
                hashPart(digest, request.employmentStartDate());
            }
            if (request.genero() != null) {
                hashPart(digest, "genero");
                hashPart(digest, trim(request.genero()));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new InternalServerErrorException("SHA-256 no está disponible.", e);
        }
    }

    private static void hashPart(MessageDigest digest, Object value) {
        digest.update(Objects.toString(value, "").getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0x1f);
    }

    private void requireUniqueIdentification(UUID tenantId, UUID employeeId, String identificationNumber) {
        List<EmployeeOperationalSnapshot> matches = EmployeeOperationalSnapshot.list(
            "instanceCountryId=?1 and upper(identificationNumber)=?2",
            tenantId, identificationNumber.toUpperCase(Locale.ROOT)
        );
        if (matches.stream().anyMatch(row -> !employeeId.equals(row.employeeId))) {
            throw new WebApplicationException(
                "identificationNumber ya está vinculado a otro empleado del país.",
                Response.Status.CONFLICT
            );
        }
    }

    UUID internalEmployeeId(UUID tenantId, Long sourceEmployeeId) {
        String source = "SIC_RRHH|" + tenantId + "|PERSONAS|" + sourceEmployeeId;
        return UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8));
    }

    UUID resolveEmployeeId(UUID tenantId, RrhhEmployeeEventResource.EmployeeEventRequest request) {
        if (useCanonicalEmployeeId) {
            if (request.canonicalEmployeeId() == null) {
                throw new BadRequestException(
                    "canonicalEmployeeId es obligatorio cuando SGI_RRHH_USE_CANONICAL_EMPLOYEE_ID=true."
                );
            }
            return request.canonicalEmployeeId();
        }
        Long personaId = sourcePersonaId(request);
        if (personaId == null) {
            throw new BadRequestException("personaId es obligatorio para derivar el employeeId interno.");
        }
        return internalEmployeeId(tenantId, personaId);
    }

    Long sourcePersonaId(RrhhEmployeeEventResource.EmployeeEventRequest request) {
        return request.personaId() != null ? request.personaId() : request.employeeId();
    }

    String localAvatarKey(UUID employeeId) {
        return LOCAL_AVATAR_KEYS.get(Math.floorMod(employeeId.hashCode(), LOCAL_AVATAR_KEYS.size()));
    }

    static void applyMobilePhone(EmployeeOperationalSnapshot employee,
                              RrhhEmployeeEventResource.EmployeeEventRequest request) {
        validateMobilePhone(request);
        if (request.mobilePhone() != null) employee.mobilePhone = request.mobilePhone().trim();
    }

    static void validateMobilePhone(RrhhEmployeeEventResource.EmployeeEventRequest request) {
        if (request.mobilePhone() != null && !MOBILE_PHONE.matcher(request.mobilePhone().trim()).matches()) {
            throw new BadRequestException("mobilePhone debe incluir + y código de país, con 7 a 15 dígitos y sin separadores.");
        }
    }

    private void validate(RrhhEmployeeEventResource.EmployeeEventRequest request) {
        if (request == null) throw new BadRequestException("El cuerpo del evento es obligatorio.");
        validateEmploymentDates(request.birthDate(), request.employmentStartDate());
        validateMobilePhone(request);
        validateGenero(request);
        if (request.employeeId() != null && request.employeeId() <= 0) {
            throw new BadRequestException("employeeId debe ser mayor que cero cuando se envía.");
        }
        if (request.personaId() != null && request.personaId() <= 0) {
            throw new BadRequestException("personaId debe ser mayor que cero cuando se envía.");
        }
        if (request.employeeId() != null && request.personaId() != null
            && !request.employeeId().equals(request.personaId())) {
            throw new BadRequestException("employeeId legacy y personaId deben contener el mismo personas.id.");
        }
        resolveEmployeeId(tenant.instanceCountryId(), request);
        if (blank(request.fullName())) throw new BadRequestException("fullName es obligatorio.");
        if (request.fullName().trim().length() > 255) {
            throw new BadRequestException("fullName supera el máximo de 255 caracteres.");
        }
        if (blank(request.roleCode())) throw new BadRequestException("roleCode es obligatorio.");
        if (request.roleCode().trim().length() > 80) {
            throw new BadRequestException("roleCode supera el máximo de 80 caracteres.");
        }
        String employmentStatus = trim(request.employmentStatus()).toUpperCase();
        if (!"ACTIVE".equals(employmentStatus) && !"INACTIVE".equals(employmentStatus)) {
            throw new BadRequestException("Solo se sincronizan empleados activos de Seguridad Física.");
        }
        String separationReason = separationReason(request.separationReason());
        if ("ACTIVE".equals(employmentStatus) && separationReason != null) {
            throw new BadRequestException("separationReason solo aplica cuando employmentStatus es INACTIVE.");
        }
        if (request.updatedFromSourceAt() == null) {
            throw new BadRequestException("updatedFromSourceAt es obligatorio.");
        }
        if (hasSeparationDetails(request)) {
            if (!"INACTIVE".equals(employmentStatus)) {
                throw new BadRequestException("separationId y dueToPointClosure solo aplican cuando employmentStatus es INACTIVE.");
            }
            EmployeeSeparationService.validate(separationRequest(request));
        }
        if (!blank(request.companyCode()) && request.companyCode().trim().length() > 80) {
            throw new BadRequestException("companyCode supera el máximo de 80 caracteres.");
        }
        if (request.identificationNumber() != null) {
            String identificationNumber = request.identificationNumber().trim();
            if (identificationNumber.isEmpty()) {
                throw new BadRequestException("identificationNumber no puede estar vacío cuando se envía.");
            }
            if (identificationNumber.length() > 80 || identificationNumber.chars().anyMatch(Character::isISOControl)) {
                throw new BadRequestException("identificationNumber no es válido o supera 80 caracteres.");
            }
        }
        if (request.corporateEmail() != null) {
            String corporateEmail = request.corporateEmail().trim();
            if (corporateEmail.isEmpty()) {
                throw new BadRequestException("corporateEmail no puede estar vacío cuando se envía.");
            }
            if (corporateEmail.length() > 254 || !CORPORATE_EMAIL.matcher(corporateEmail).matches()) {
                throw new BadRequestException("corporateEmail no contiene un correo empresarial válido.");
            }
        }
    }

    static void applyEmploymentDates(EmployeeOperationalSnapshot employee, RrhhEmployeeEventResource.EmployeeEventRequest request) {
        LocalDate birth = request.birthDate() == null ? employee.birthDate : request.birthDate();
        LocalDate start = request.employmentStartDate() == null ? employee.employmentStartDate : request.employmentStartDate();
        validateEmploymentDates(birth,start);
        employee.birthDate = birth;
        employee.employmentStartDate = start;
    }

    static void applyGenero(EmployeeOperationalSnapshot employee,
                             RrhhEmployeeEventResource.EmployeeEventRequest request) {
        validateGenero(request);
        if (request.genero() != null) employee.genero = request.genero().trim();
    }

    static void validateGenero(RrhhEmployeeEventResource.EmployeeEventRequest request) {
        if (request.genero() == null) return;
        String value = request.genero().trim();
        // Los controles se buscan en el texto original: un salto de línea al final no debe desaparecer al recortar.
        if (value.isEmpty() || value.length() > 32 || request.genero().chars().anyMatch(Character::isISOControl)) {
            throw new BadRequestException("genero no puede estar vacío, superar 32 caracteres ni contener controles.");
        }
    }

    static void validateEmploymentDates(LocalDate birth, LocalDate start) {
        LocalDate today = LocalDate.now(ZoneId.of("America/Guayaquil"));
        if (birth != null && birth.isAfter(today)) throw new BadRequestException("birthDate no puede ser futura.");
        if (start != null && start.isAfter(today)) throw new BadRequestException("employmentStartDate no puede ser futura.");
        if (birth != null && start != null && birth.isAfter(start))
            throw new BadRequestException("birthDate no puede ser posterior a employmentStartDate.");
    }

    private static boolean blank(String value) { return value == null || value.trim().isEmpty(); }
    private static String trim(String value) { return value == null ? "" : value.trim(); }
    private static String nullableTrim(String value) { return blank(value) ? null : value.trim(); }
    private static String separationReason(String value) {
        if (blank(value)) return null;
        String normalized = trim(value).toUpperCase();
        if (!SEPARATION_REASONS.contains(normalized)) {
            throw new BadRequestException("separationReason debe ser RESIGNATION, DISMISSAL, POINT_CLOSURE u OTHER.");
        }
        return normalized;
    }
}
