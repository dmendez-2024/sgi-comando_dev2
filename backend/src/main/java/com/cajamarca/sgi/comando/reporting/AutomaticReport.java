package com.cajamarca.sgi.comando.reporting;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name="automatic_report")
public class AutomaticReport extends PanacheEntityBase {
    @Id public UUID id;
    @Column(name="instance_country_id",nullable=false) public UUID instanceCountryId;
    @Column(name="job_id",nullable=false) public UUID jobId;
    @Column(name="report_version",nullable=false) public int reportVersion;
    @Column(name="calculation_snapshot_id",nullable=false) public UUID calculationSnapshotId;
    @Column(name="snapshot_json",columnDefinition="text",nullable=false) public String snapshotJson;
    @Column(name="source_sha256",nullable=false) public String sourceSha256;
    @Column(name="pdf_sha256",nullable=false) public String pdfSha256;
    @Column(name="pdf_bytes",nullable=false) public byte[] pdfBytes;
    @Column(nullable=false) public String status;
    @Column(name="generated_at",nullable=false) public Instant generatedAt;
}
