package com.cajamarca.sgi.comando.assignments;

import com.cajamarca.sgi.comando.common.BaseEntity;
import jakarta.persistence.*;
import java.time.*;
import java.math.BigDecimal;
import java.util.UUID;

public final class PublicationEntities {
    private PublicationEntities() {}
    @Entity(name="AssignmentPublication") @Table(name="assignment_publication")
    public static class Publication extends BaseEntity {
        @Column(name="assignment_plan_id",nullable=false) public UUID planId;
        @Column(nullable=false) public int version;
        @Column(nullable=false) public boolean active;
        @Column(name="published_at",nullable=false) public Instant publishedAt;
        @Column(name="published_by",nullable=false) public String publishedBy;
        @Column(name="modified_at") public Instant modifiedAt;
        @Column(name="modified_by") public String modifiedBy;
        @Column(name="effective_from",nullable=false) public LocalDate effectiveFrom;
        @Column(nullable=false,columnDefinition="text") public String reason;
        @Column(name="snapshot_json",nullable=false,columnDefinition="text") public String snapshotJson;
        /** FULL: snapshotJson es la foto completa. DELTA: solo los cambios respecto de la versión anterior. */
        @Column(name="snapshot_kind",nullable=false,length=8) public String snapshotKind="FULL";
    }
    @Entity(name="AssignmentRevision") @Table(name="assignment_revision")
    public static class Revision extends BaseEntity {
        @Column(name="assignment_plan_id",nullable=false) public UUID planId;
        @Column(name="base_version",nullable=false) public int baseVersion;
        @Column(name="base_fingerprint",nullable=false,columnDefinition="text") public String baseFingerprint;
        @Column(nullable=false) public String status;
        @Column(name="opened_by",nullable=false) public String openedBy;
        @Column(name="modified_by",nullable=false) public String modifiedBy;
        @Column(name="modified_at",nullable=false) public Instant modifiedAt;
    }
    @Entity(name="AssignmentRevisionEntry") @Table(name="assignment_revision_entry")
    public static class Entry extends BaseEntity {
        @Column(name="revision_id",nullable=false) public UUID revisionId;
        @Column(name="shift_occurrence_id",nullable=false) public UUID shiftId;
        @Column(name="employee_id") public UUID employeeId;
        @Column(name="modified_by",nullable=false) public String modifiedBy;
        @Column(name="modified_at",nullable=false) public Instant modifiedAt;
        @Column(columnDefinition="text") public String reason;
        @Column(name="compatibility_index",precision=5,scale=2) public BigDecimal ic;
        @Column(name="id_score",precision=5,scale=2) public BigDecimal idScore;
        @Column(name="warning_json",nullable=false,columnDefinition="text") public String warningJson;
        /** Turno en la publicación vigente cuando se guardó el cambio: detecta si otro lo cambió después. */
        @Column(name="base_captured",nullable=false) public boolean baseCaptured;
        @Column(name="base_employee_id") public UUID baseEmployeeId;
        @Column(name="base_starts_at") public Instant baseStartsAt;
        @Column(name="base_ends_at") public Instant baseEndsAt;
    }
}
