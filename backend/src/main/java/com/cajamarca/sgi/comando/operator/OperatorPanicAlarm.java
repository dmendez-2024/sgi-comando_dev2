package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="operator_panic_alarm")
public class OperatorPanicAlarm extends BaseEntity {
    @Column(name="assignment_id",nullable=false) public UUID assignmentId;
    @Column(name="employee_id",nullable=false) public UUID employeeId;
    @Column(name="company_id") public UUID companyId;
    @Column(name="point_id",nullable=false) public UUID pointId;
    @Column(name="post_id",nullable=false) public UUID postId;
    @Column(nullable=false,length=160) public String username;
    @Column(name="triggered_at",nullable=false) public Instant triggeredAt;
    @Column(name="source_type",nullable=false,length=16) public String sourceType = "PANIC";
    @Column(name="duress_outcome",length=16) public String duressOutcome;
    @Column(nullable=false,length=24) public String status;
    @Column(name="acknowledged_at") public Instant acknowledgedAt;
    @Column(name="acknowledged_by",length=160) public String acknowledgedBy;
    @Column(name="resolved_at") public Instant resolvedAt;
    @Column(name="resolved_by",length=160) public String resolvedBy;
    @Column(name="resolution_note",length=1000) public String resolutionNote;
}
