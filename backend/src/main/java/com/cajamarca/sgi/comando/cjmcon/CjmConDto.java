package com.cajamarca.sgi.comando.cjmcon;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Cuerpos del contrato CJM_CON_SGI_COM_0001…0004 v1 (camelCase, fechas ISO 8601 en UTC, días AAAA-MM-DD). */
public final class CjmConDto {
    private CjmConDto() {}

    public record CompanyRef(UUID companyId, String code, String name) {}
    public record ClientRef(UUID clientId, String code, String name) {}
    public record PointRef(UUID pointId, String code, String name, String city) {}
    /** {@code targetType}: OPERATIONAL_POST (puesto de un punto) o COORDINATION_POST (monitoreo o supervisión, sin punto). */
    public record PostRef(UUID postId, String code, String name, String targetType) {}
    public record ShiftRef(UUID assignmentId, String shiftCode, String shiftName, String rotationCode, Instant startsAt, Instant endsAt) {}

    // ---------- 0001 · asignación vigente ----------
    /** {@code status}: ASSIGNED o UNASSIGNED. Con UNASSIGNED, client, point, post y shift van en null; company es la de la persona. */
    public record CurrentAssignment(long personaId, UUID instanceCountryId, Instant generatedAt, String status, CompanyRef company,
                                    ClientRef client, PointRef point, PostRef post, ShiftRef shift, Instant updatedAt) {}
    public record AssignmentSummary(long personaId, String status, CompanyRef company, PointRef point, Instant updatedAt) {}
    public record AssignmentList(UUID instanceCountryId, Instant generatedAt, List<AssignmentSummary> items) {}

    // ---------- 0002 · historial operativo ----------
    public record Side(String code, String name) {}
    /** {@code type}: COMPANY_CHANGE, POINT_CHANGE o SHIFT_CHANGE. */
    public record HistoryItem(String type, Instant effectiveAt, Side from, Side to, String detail) {}
    public record History(long personaId, List<HistoryItem> items, long total, int page, int limit) {}

    // ---------- 0003 · turnos y horas ----------
    public record ShiftsSummary(long personaId, LocalDate from, LocalDate to, int shiftsPlanned, int shiftsWorked,
                                BigDecimal hoursWorked, Instant generatedAt) {}

    // ---------- 0004 · compañías y puntos ----------
    public record PointItem(UUID pointId, String code, String name, String city, String clientName, String operationalStatus,
                            Instant updatedAt) {}
    /** {@code companyType} COORDINATION o {@code alwaysActive} marcan las compañías que no son de seguridad regular (Kaibil, Comando). */
    public record CompanyItem(UUID companyId, String code, String name, String status, String companyType, boolean alwaysActive,
                              Instant updatedAt, List<PointItem> points) {}
    public record Companies(UUID instanceCountryId, Instant generatedAt, List<CompanyItem> items) {}
}
