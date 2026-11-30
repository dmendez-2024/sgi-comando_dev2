package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A confirmed coverage gap supplied by an approved operational source. */
@Entity
@Table(name="reporting_coverage_event")
public class ReportingCoverageEvent extends BaseEntity {
    @Column(name="company_id",nullable=false) public UUID companyId;
    @Column(name="point_id",nullable=false) public UUID pointId;
    @Column(name="post_id",nullable=false) public UUID postId;
    @Column(name="shift_occurrence_id",nullable=false) public UUID shiftOccurrenceId;
    @Column(name="assignment_id") public UUID assignmentId;
    @Column(name="absence_confirmed",nullable=false) public boolean absenceConfirmed;
    @Column(name="absence_confirmed_at") public Instant absenceConfirmedAt;
    @Column(name="uncovered_from",nullable=false) public Instant uncoveredFrom;
    @Column(name="uncovered_to") public Instant uncoveredTo;
    @Column(name="replacement_relief_event_id") public UUID replacementReliefEventId;
    @Column(name="critical_post",nullable=false) public boolean criticalPost;
    @Column(name="source_type",nullable=false,length=40) public String sourceType;
    @Column(name="source_event_id",nullable=false,length=160) public String sourceEventId;
    @Column(name="source_payload_hash",length=64) public String sourcePayloadHash;
}
