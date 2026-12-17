package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name="employee_operational_snapshot")
public class EmployeeOperationalSnapshot extends BaseEntity {
    @Column(name="employee_id", nullable=false) public UUID employeeId;
    @Column(name="persona_id") public Long personaId;
    @Column(name="company_id", nullable=false) public UUID companyId;
    @Column(name="full_name", nullable=false) public String fullName;
    @Column(name="identification_number", length=80) public String identificationNumber;
    @Column(name="corporate_email", length=254) public String corporateEmail;
    @Column(name="mobile_phone", length=16) public String mobilePhone;
    @Column(name="genero", length=32) public String genero;
    @Column(name="birth_date") public LocalDate birthDate;
    @Column(name="employment_start_date") public LocalDate employmentStartDate;
    @Column(name="role_code", nullable=false) public String roleCode;
    @Column(name="employment_status", nullable=false) public String employmentStatus;
    @Column(name="id_score", nullable=false, precision=5, scale=2) public BigDecimal idScore = BigDecimal.ZERO;
    @Column(name="preferred_shift") public String preferredShift;
    @Column(name="required_change", nullable=false) public boolean requiredChange;
    @Column(name="photo_key") public String photoKey;
    @Column(name="updated_from_source_at", nullable=false) public Instant updatedFromSourceAt;
}
