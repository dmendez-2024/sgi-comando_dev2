package com.cajamarca.sgi.comando.rrhh;

import com.cajamarca.sgi.comando.assignments.AssignmentReleaseService;
import com.cajamarca.sgi.comando.assignments.CompanyMembershipEntity;
import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

import static com.cajamarca.sgi.comando.rrhh.DhoEmployeeSeparationResource.SeparationRequest;

/** Both inbound contracts write the same departure ledger under an employee row lock. */
@ApplicationScoped
public class EmployeeSeparationService {
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    @Inject AssignmentReleaseService assignments;

    public record Result(String separationId, String status) {}

    @Transactional
    public Result receive(SeparationRequest raw, String idempotencyKey) {
        SeparationRequest request = validate(raw);
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.trim().length() > 160)
            throw error(400, "INVALID_IDEMPOTENCY_KEY");
        String key = idempotencyKey.trim();
        UUID tenantId = tenant.instanceCountryId();
        String hash = hash(request);
        // Serialize duplicate delivery keys even when they refer to different people.
        lock("receipt|" + tenantId + "|" + key);
        DhoEmployeeSeparationReceipt receipt = DhoEmployeeSeparationReceipt.find(
            "instanceCountryId=?1 and idempotencyKey=?2", tenantId, key).firstResult();
        if (receipt != null) {
            if (!hash.equals(receipt.contentHash)) throw error(409, "IDEMPOTENCY_KEY_REUSED");
            return new Result(receipt.separationId, receipt.processingStatus);
        }
        Result result = apply(request, key, null);
        return receipt(tenantId, key, hash, request, result.status());
    }

    /** employee-events owns its transport receipt, while both routes share business rules and lock order. */
    @Transactional
    public Result receiveFromEmployeeEvent(SeparationRequest raw, String key, UUID expectedEmployeeId) {
        return apply(validate(raw), key, expectedEmployeeId);
    }

    public void lockEmployeeEventKey(UUID tenantId, String key) {
        lock("employee-event-receipt|" + tenantId + "|" + key);
    }

    private Result apply(SeparationRequest request, String key, UUID expectedEmployeeId) {
        UUID tenantId = tenant.instanceCountryId();
        String hash = hash(request);
        lock("separation|" + tenantId + "|" + request.separationId());
        List<EmployeeOperationalSnapshot> employees = EmployeeOperationalSnapshot.find(
            "instanceCountryId=?1 and personaId=?2", tenantId, request.personaId())
            .withLock(LockModeType.PESSIMISTIC_WRITE).list();
        if (employees.isEmpty()) throw error(404, "EMPLOYEE_NOT_FOUND");
        if (employees.size() != 1) throw error(409, "AMBIGUOUS_EMPLOYEE");
        EmployeeOperationalSnapshot employee = employees.getFirst();
        if (expectedEmployeeId != null && !expectedEmployeeId.equals(employee.employeeId))
            throw error(400, "EMPLOYEE_IDENTITY_MISMATCH");
        EmployeeSeparationEvent event = EmployeeSeparationEvent.find(
            "instanceCountryId=?1 and sourceSeparationId=?2", tenantId, request.separationId()).firstResult();
        if (event != null && !event.employeeId.equals(employee.employeeId))
            throw error(409, "SEPARATION_ID_REUSED");
        if (event != null) {
            if (hash.equals(event.sourcePayloadHash)) return new Result(request.separationId(), "DUPLICATE");
            if (request.updatedFromSourceAt().isBefore(event.sourceUpdatedAt))
                return new Result(request.separationId(), "STALE_IGNORED");
            if (!request.updatedFromSourceAt().isAfter(event.sourceUpdatedAt))
                throw error(409, "SOURCE_TIMESTAMP_CONFLICT");
            // Changing a date can affect another employment spell and requires reconciliation.
            if (!request.separationEffectiveAt().equals(event.effectiveAt))
                throw error(409, "SEPARATION_DATE_CONFLICT");
        } else {
            event = matchingEvent(employee, request.separationEffectiveAt());
            if (event != null && event.sourceSeparationId != null)
                throw error(409, "EMPLOYMENT_SPELL_ALREADY_SEPARATED");
        }

        UUID companyId = companyAt(employee, request.separationEffectiveAt(), event);
        if (event == null) {
            event = new EmployeeSeparationEvent();
            event.instanceCountryId = tenantId;
            event.employeeId = employee.employeeId;
            // Namespace differs from legacy transport keys; receipt table owns new delivery keys.
            event.sourceIdempotencyKey = "DHO:" + UUID.randomUUID();
        }
        event.companyId = companyId;
        event.sourceSeparationId = request.separationId();
        event.separationReason = request.separationReason();
        event.dueToPointClosure = request.dueToPointClosure();
        event.effectiveAt = request.separationEffectiveAt();
        event.sourceUpdatedAt = request.updatedFromSourceAt();
        event.sourcePayloadHash = hash;
        if (!event.isPersistent()) event.persist();

        boolean laterMembership = CompanyMembershipEntity.count(
            "instanceCountryId=?1 and employeeId=?2 and membershipType='PRIMARY' and startsAt>?3",
            tenantId, employee.employeeId, event.effectiveAt) > 0;
        boolean newerActiveState = "ACTIVE".equals(employee.employmentStatus)
            && employee.updatedFromSourceAt != null
            && employee.updatedFromSourceAt.isAfter(request.updatedFromSourceAt());
        String status = "APPLIED";
        if (laterMembership || newerActiveState) {
            // Still keep the historical departure, without disabling a later rehire.
            status = "HISTORICAL_RECORDED";
        } else {
            boolean becameInactive = !"INACTIVE".equals(employee.employmentStatus);
            employee.employmentStatus = "INACTIVE";
            if (employee.updatedFromSourceAt == null || request.updatedFromSourceAt().isAfter(employee.updatedFromSourceAt))
                employee.updatedFromSourceAt = request.updatedFromSourceAt();
            List<CompanyMembershipEntity> memberships = CompanyMembershipEntity.list(
                "instanceCountryId=?1 and employeeId=?2 and membershipType='PRIMARY' and startsAt<=?3 "
                    + "and (endsAt is null or endsAt>?3)", tenantId, employee.employeeId, event.effectiveAt);
            for (CompanyMembershipEntity membership : memberships) membership.endsAt = event.effectiveAt;
            // Only planning that starts in the future is released; past/current shifts are retained.
            if (becameInactive) assignments.releaseForEmployeeInactivation(
                tenantId, employee.employeeId, request.updatedFromSourceAt(), key);
        }
        return new Result(request.separationId(), status);
    }

    /** Called by employee-events while holding the same employee lock. DHO detail is authoritative. */
    public void recordLegacy(UUID tenantId, EmployeeOperationalSnapshot employee, UUID companyId,
                             String reason, Instant effectiveAt, Instant sourceUpdatedAt, String key) {
        effectiveAt = effectiveAt.truncatedTo(ChronoUnit.MICROS);
        EmployeeSeparationEvent event = matchingEvent(employee, effectiveAt);
        if (event != null && event.sourceSeparationId != null) return;
        if (event != null && sourceUpdatedAt.isBefore(event.sourceUpdatedAt)) return;
        if (event == null) {
            event = new EmployeeSeparationEvent();
            event.instanceCountryId = tenantId;
            event.employeeId = employee.employeeId;
            event.sourceIdempotencyKey = key;
            event.companyId = companyId;
            event.effectiveAt = effectiveAt;
        }
        event.separationReason = reason;
        event.dueToPointClosure = "POINT_CLOSURE".equals(reason);
        event.sourceUpdatedAt = sourceUpdatedAt;
        if (!event.isPersistent()) event.persist();
    }

    /** A delayed legacy departure must not deactivate a later employment spell. */
    public boolean recordHistoricalLegacy(EmployeeOperationalSnapshot employee, String reason, Instant effectiveAt,
                                           Instant sourceUpdatedAt, String key) {
        if (!"ACTIVE".equals(employee.employmentStatus)
            || CompanyMembershipEntity.count("instanceCountryId=?1 and employeeId=?2 and membershipType='PRIMARY' and startsAt>?3",
                employee.instanceCountryId, employee.employeeId, effectiveAt) == 0) return false;
        effectiveAt = effectiveAt.truncatedTo(ChronoUnit.MICROS);
        EmployeeSeparationEvent prior = matchingEvent(employee, effectiveAt);
        UUID companyId = companyAt(employee, effectiveAt, prior);
        recordLegacy(employee.instanceCountryId, employee, companyId, reason, effectiveAt, sourceUpdatedAt, key);
        return true;
    }

    private EmployeeSeparationEvent matchingEvent(EmployeeOperationalSnapshot employee, Instant effectiveAt) {
        List<EmployeeSeparationEvent> exact = EmployeeSeparationEvent.list(
            "instanceCountryId=?1 and employeeId=?2 and effectiveAt=?3",
            employee.instanceCountryId, employee.employeeId, effectiveAt);
        if (exact.size() > 1) throw error(409, "AMBIGUOUS_SEPARATION");
        if (!exact.isEmpty()) return exact.getFirst();
        // Legacy messages may have used updatedFromSourceAt instead of the effective date.
        // Match only within a known PRIMARY membership interval, never by name or company alone.
        List<CompanyMembershipEntity> history = history(employee);
        CompanyMembershipEntity membership = history.stream().filter(m -> !m.startsAt.isAfter(effectiveAt))
            .max(Comparator.comparing(m -> m.startsAt)).orElse(null);
        if (membership == null) {
            if (EmployeeSeparationEvent.count("instanceCountryId=?1 and employeeId=?2",
                employee.instanceCountryId, employee.employeeId) > 0) throw error(409, "AMBIGUOUS_SEPARATION");
            return null;
        }
        Instant nextStart = history.stream().map(m -> m.startsAt).filter(t -> t.isAfter(effectiveAt))
            .min(Comparator.naturalOrder()).orElse(null);
        List<EmployeeSeparationEvent> candidates = nextStart == null
            ? EmployeeSeparationEvent.list("instanceCountryId=?1 and employeeId=?2 and effectiveAt>=?3",
                employee.instanceCountryId, employee.employeeId, membership.startsAt)
            : EmployeeSeparationEvent.list("instanceCountryId=?1 and employeeId=?2 and effectiveAt>=?3 and effectiveAt<?4",
                employee.instanceCountryId, employee.employeeId, membership.startsAt, nextStart);
        if (candidates.size() > 1) throw error(409, "AMBIGUOUS_SEPARATION");
        return candidates.isEmpty() ? null : candidates.getFirst();
    }

    private UUID companyAt(EmployeeOperationalSnapshot employee, Instant at, EmployeeSeparationEvent prior) {
        List<CompanyMembershipEntity> history = history(employee);
        Set<UUID> covering = history.stream().filter(m -> !m.startsAt.isAfter(at)
            && (m.endsAt == null || !m.endsAt.isBefore(at))).map(m -> m.companyId).collect(Collectors.toSet());
        UUID companyId;
        if (covering.size() > 1) throw error(409, "AMBIGUOUS_COMPANY");
        if (covering.size() == 1) companyId = covering.iterator().next();
        else if (prior != null) companyId = prior.companyId;
        else if (history.isEmpty() && employee.updatedFromSourceAt != null && !at.isBefore(employee.updatedFromSourceAt))
            companyId = employee.companyId;
        else throw error(409, "COMPANY_AT_SEPARATION_NOT_FOUND");
        if (Company.count("instanceCountryId=?1 and id=?2", employee.instanceCountryId, companyId) != 1)
            throw error(409, "COMPANY_NOT_FOUND");
        return companyId;
    }

    private List<CompanyMembershipEntity> history(EmployeeOperationalSnapshot employee) {
        return CompanyMembershipEntity.list("instanceCountryId=?1 and employeeId=?2 and membershipType='PRIMARY'",
            employee.instanceCountryId, employee.employeeId);
    }

    private Result receipt(UUID tenantId, String key, String hash, SeparationRequest request, String status) {
        DhoEmployeeSeparationReceipt receipt = new DhoEmployeeSeparationReceipt();
        receipt.instanceCountryId = tenantId;
        receipt.idempotencyKey = key;
        receipt.contentHash = hash;
        receipt.separationId = request.separationId();
        receipt.processingStatus = status;
        receipt.processedAt = Instant.now();
        receipt.persist();
        return new Result(request.separationId(), status);
    }

    private void lock(String value) {
        em.createNativeQuery("select pg_advisory_xact_lock(hashtextextended(cast(?1 as text), 0))")
            .setParameter(1, value).getSingleResult();
    }

    static SeparationRequest validate(SeparationRequest request) {
        if (request == null) throw error(400, "MISSING_BODY");
        if (request.personaId() == null || request.personaId() <= 0) throw error(400, "INVALID_PERSONA_ID");
        if (request.separationId() == null || request.separationId().isBlank()
            || request.separationId().trim().length() > 160
            || request.separationId().chars().anyMatch(Character::isISOControl)) throw error(400, "INVALID_SEPARATION_ID");
        String reason = request.separationReason() == null ? "" : request.separationReason().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("RESIGNATION", "DISMISSAL").contains(reason)) throw error(400, "INVALID_SEPARATION_REASON");
        if (request.dueToPointClosure() == null) throw error(400, "MISSING_POINT_CLOSURE_FLAG");
        if (request.separationEffectiveAt() == null || request.updatedFromSourceAt() == null)
            throw error(400, "MISSING_SOURCE_DATES");
        if (request.separationEffectiveAt().isAfter(Instant.now())) throw error(400, "FUTURE_SEPARATION_NOT_SUPPORTED");
        if (request.updatedFromSourceAt().isBefore(request.separationEffectiveAt()))
            throw error(400, "SOURCE_UPDATE_BEFORE_SEPARATION");
        return new SeparationRequest(request.personaId(), request.separationId().trim(), reason,
            request.dueToPointClosure(), request.separationEffectiveAt().truncatedTo(ChronoUnit.MICROS),
            request.updatedFromSourceAt().truncatedTo(ChronoUnit.MICROS));
    }

    static String hash(SeparationRequest request) {
        String canonical = request.personaId() + "\u001f" + request.separationId() + "\u001f"
            + request.separationReason() + "\u001f" + request.dueToPointClosure() + "\u001f"
            + request.separationEffectiveAt() + "\u001f" + request.updatedFromSourceAt();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception failure) { throw new IllegalStateException("No se pudo calcular la huella de desvinculación", failure); }
    }

    static WebApplicationException error(int status, String code) {
        return new WebApplicationException(Response.status(status).type(MediaType.APPLICATION_JSON)
            .entity(Map.of("code", code, "message", code)).build());
    }
}
