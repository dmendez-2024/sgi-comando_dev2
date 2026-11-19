package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;

@Entity @Table(name="automatic_report_job")
public class AutomaticReportJob extends BaseEntity {
    @Column(name="report_code",nullable=false) public String reportCode;
    @Column(name="company_id") public UUID companyId;
    @Column(name="scope_key",nullable=false) public String scopeKey;
    @Column(name="operational_date",nullable=false) public LocalDate operationalDate;
    @Column(name="shift_type",nullable=false) public String shiftType;
    @Column(name="scheduled_at",nullable=false) public Instant scheduledAt;
    @Column(nullable=false) public String status;
    @Column(name="next_attempt_at",nullable=false) public Instant nextAttemptAt;
    public int attempts;
    @Column(name="last_error",columnDefinition="text") public String lastError;
}
